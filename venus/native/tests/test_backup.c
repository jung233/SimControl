#define _GNU_SOURCE
#include <assert.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>

static int write_calls, fsync_calls, close_calls, link_calls, unlink_calls;
static int fail_write_at, fail_fsync_at, fail_close_at, fail_link_at, fail_unlink_at;
static int short_write_once;

static int test_openat(int d, const char *p, int f, mode_t m);
static ssize_t test_read(int fd, void *b, size_t n);
static ssize_t test_write(int fd, const void *b, size_t n);
static ssize_t test_pread(int fd, void *b, size_t n, off_t o);
static int test_fsync(int fd);
static int test_close(int fd);
static int test_linkat(int od, const char *op, int nd, const char *np, int f);
static int test_unlinkat(int d, const char *p, int f);

#define VC_OPENAT test_openat
#define VC_READ test_read
#define VC_WRITE test_write
#define VC_PREAD test_pread
#define VC_FSYNC test_fsync
#define VC_CLOSE test_close
#define VC_LINKAT test_linkat
#define VC_UNLINKAT test_unlinkat
#define VENUS_COUNTRY_NO_MAIN
#include "../venus-country.c"

static int test_openat(int d, const char *p, int f, mode_t m) { return openat(d,p,f,m); }
static ssize_t test_read(int fd, void *b, size_t n) { return read(fd,b,n); }
static ssize_t test_write(int fd, const void *b, size_t n) {
    ++write_calls;
    if (write_calls==fail_write_at) { errno=EIO; return -1; }
    if (short_write_once) { short_write_once=0; if (n>1) n/=2; }
    return write(fd,b,n);
}
static ssize_t test_pread(int fd, void *b, size_t n, off_t o) { return pread(fd,b,n,o); }
static int test_fsync(int fd) {
    ++fsync_calls;
    if (fsync_calls==fail_fsync_at) { errno=EIO; return -1; }
    return fsync(fd);
}
static int test_close(int fd) {
    ++close_calls;
    int rc=close(fd);
    if (close_calls==fail_close_at) { errno=EIO; return -1; }
    return rc;
}
static int test_linkat(int od, const char *op, int nd, const char *np, int f) {
    ++link_calls;
    if (link_calls==fail_link_at) { errno=EIO; return -1; }
    return linkat(od,op,nd,np,f);
}
static int test_unlinkat(int d, const char *p, int f) {
    ++unlink_calls;
    if (unlink_calls==fail_unlink_at) { errno=EIO; return -1; }
    return unlinkat(d,p,f);
}

static void reset_faults(void) {
    write_calls=fsync_calls=close_calls=link_calls=unlink_calls=0;
    fail_write_at=fail_fsync_at=fail_close_at=fail_link_at=fail_unlink_at=0;
    short_write_once=0;
}

static void fill(uint8_t *data, uint8_t fill_byte, const char *country) {
    memset(data,fill_byte,SIZE);
    data[ISO]=(uint8_t)country[0];
    data[ISO+1]=(uint8_t)country[1];
    memset(data+ISO+2,0,8);
}

static int no_temp_files(int d) {
    int copy=openat(d,".",O_RDONLY|O_DIRECTORY|O_CLOEXEC);
    if (copy<0) return 0;
    DIR *dirp=fdopendir(copy);
    if (!dirp) { close(copy); return 0; }
    int ok=1;
    struct dirent *entry;
    while ((entry=readdir(dirp))!=NULL) {
        if (!strcmp(entry->d_name,".") || !strcmp(entry->d_name,"..") ||
            !strcmp(entry->d_name,"sip0.bin")) continue;
        ok=0;
    }
    closedir(dirp);
    return ok;
}

static int read_backup(int d, uint8_t *data) {
    int fd=openat(d,"sip0.bin",O_RDONLY|O_NOFOLLOW);
    if (fd<0) return 0;
    struct stat st;
    int ok=!fstat(fd,&st) && st.st_size==SIZE && read(fd,data,SIZE)==SIZE;
    close(fd);
    return ok;
}

static void make_dir(char path[64], int *d) {
    strcpy(path,"/tmp/venus-backup-XXXXXX");
    assert(mkdtemp(path));
    *d=open(path,O_RDONLY|O_DIRECTORY);
    assert(*d>=0);
}

static void remove_dir(int d, const char *path) {
    if (unlinkat(d,"sip0.bin",0)) assert(errno==ENOENT);
    close(d);
    assert(rmdir(path)==0);
}

int main(void) {
    const char *name="sip0.bin";
    uint8_t original[SIZE], second[SIZE], saved[2], actual[SIZE];
    fill(original,0x31,"US");
    fill(second,0x72,"JP");

    char path[64]; int d;
    make_dir(path,&d);
    reset_faults(); short_write_once=1;
    assert(backup_at(d,name,original,1,saved));
    assert(write_calls>=2 && !memcmp(saved,"US",2));
    assert(read_backup(d,actual) && !memcmp(actual,original,SIZE));
    struct stat st; assert(!fstatat(d,name,&st,AT_SYMLINK_NOFOLLOW));
    assert(S_ISREG(st.st_mode) && (st.st_mode&0777)==0600);
    assert(no_temp_files(d));
    reset_faults();
    assert(backup_at(d,name,second,1,saved));
    assert(read_backup(d,actual) && !memcmp(actual,original,SIZE));
    assert(!memcmp(saved,"US",2) && no_temp_files(d));
    remove_dir(d,path);

    /* Pre-commit failures close the descriptor, remove the temporary file, and retain an old backup. */
    const int failures[]={1,2,3,4};
    for (size_t i=0;i<sizeof(failures)/sizeof(failures[0]);++i) {
        make_dir(path,&d);
        reset_faults();
        assert(backup_at(d,name,original,1,saved));
        reset_faults();
        if (failures[i]==1) fail_write_at=1;
        if (failures[i]==2) fail_fsync_at=1;
        if (failures[i]==3) fail_close_at=1;
        if (failures[i]==4) fail_link_at=1;
        assert(!backup_at(d,name,second,1,saved));
        assert(close_calls==1 && no_temp_files(d));
        assert(read_backup(d,actual) && !memcmp(actual,original,SIZE));
        remove_dir(d,path);
    }

    /* Directory flush or temporary unlink errors after the atomic link preserve the complete new file. */
    for (int fail_kind=1;fail_kind<=2;++fail_kind) {
        make_dir(path,&d);
        reset_faults();
        fail_fsync_at=fail_kind==1 ? 2 : 0;
        fail_unlink_at=fail_kind==2 ? 1 : 0;
        assert(!backup_at(d,name,original,1,saved));
        assert(read_backup(d,actual) && !memcmp(actual,original,SIZE));
        assert(no_temp_files(d));
        remove_dir(d,path);
    }

    make_dir(path,&d);
    reset_faults();
    memset(original,0,SIZE);
    original[8]=1; original[9]=2; original[ROAM]=2;
    assert(service_valid(original));
    assert(!roaming_backup(d,original,1));
    assert(roaming_backup(d,original,0));
    original[ROAM]=1;
    assert(roaming_backup(d,original,1));
    original[40]=1;
    assert(!roaming_backup(d,original,1));
    assert(!roaming_backup(d,original,0));
    original[ROAM]=0;
    assert(!service_valid(original));
    assert(!unlinkat(d,"se0-OS2.0.3.0.UKBMIXM.bin",0));
    remove_dir(d,path);
    puts("PASS: isolated roaming backup, atomic creation, fault injection and cleanup");
    return 0;
}
