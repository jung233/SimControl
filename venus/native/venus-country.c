// SPDX-License-Identifier: GPL-3.0
// DIAG transport from iniwex5/VoWiFiX, 990ba9b046b472ac7941d4a87262ccf15dc20df9.
#define main upstream_cli_main
#include "vowifix_efs.c"
#undef main
#include <sys/wait.h>

#ifndef VC_OPENAT
#define VC_OPENAT openat
#endif
#ifndef VC_READ
#define VC_READ read
#endif
#ifndef VC_WRITE
#define VC_WRITE write
#endif
#ifndef VC_PREAD
#define VC_PREAD pread
#endif
#ifndef VC_FSYNC
#define VC_FSYNC fsync
#endif
#ifndef VC_CLOSE
#define VC_CLOSE close
#endif
#ifndef VC_LINKAT
#define VC_LINKAT linkat
#endif
#ifndef VC_UNLINKAT
#define VC_UNLINKAT unlinkat
#endif

static const char sip[] = "/nv/item_files/ims/ims_sip_config";
static const char sip_second[] = "/nv/item_files/ims/ims_sip_config_Subscription01";
static const char dir[] = "/data/adb/simcontrol-venus";
enum { SIZE = 1024, ISO = 0x3e, ROAM = 13 };
static const char service[] = EFS_SE_PATH_SLOT0;

static int iso_pair(const uint8_t *s) {
    return s[0]>='A' && s[0]<='Z' && s[1]>='A' && s[1]<='Z';
}

static int field_valid(const uint8_t *s) {
    return (iso_pair(s) || (!s[0] && !s[1])) && !memcmp(s+2,(uint8_t[8]){0},8);
}

enum { SIM_IGNORE, SIM_MATCH, SIM_SINGLE };
static int supported(const char *target, int require_airplane, int require_sim_match) {
    const char *airplane = require_airplane ? "1" : "0";
    const char *sim_match = require_sim_match==SIM_SINGLE ? "2" : require_sim_match ? "1" : "0";
    pid_t p = fork();
    if (p < 0) return 0;
    if (!p) {
        execl("/system/bin/sh","sh","-c",
            "PATH=/system/bin; [ \"$(getprop ro.product.device)\" = venus ] && "
            "[ \"$(getprop ro.build.version.incremental)\" = OS2.0.3.0.UKBMIXM ] && "
            "[ \"$(sha256sum /vendor/firmware_mnt/image/modem.mdt | cut -d' ' -f1)\" = "
            "5e5f7e02db335b80bac820c4a6c436daea8b17b53460f7b639a713f5fa458de9 ] && "
            "{ [ \"$1\" = 0 ] || [ \"$(settings get global airplane_mode_on)\" = 1 ]; } && "
            "{ [ \"$2\" != 2 ] || [ \"$(getprop gsm.sim.state)\" = LOADED,ABSENT ]; } && "
            "{ [ \"$2\" = 0 ] || { [ \"$(getprop gsm.sim.state | cut -d, -f1)\" = LOADED ] && "
            "[ \"$(getprop gsm.sim.operator.iso-country | cut -d, -f1 | tr a-z A-Z)\" = \"$0\" ]; }; }",
            target ? target : "", airplane, sim_match, (char *)NULL);
        _exit(127);
    }
    int status;
    return waitpid(p,&status,0)==p && WIFEXITED(status) && !WEXITSTATUS(status);
}

static int snapshot_file(diag_ctx_t *c, const char *path, uint8_t *out) {
    uint8_t *buf = NULL;
    size_t n = 0;
    int ok = !efs_read_all_mem(c,path,&buf,&n) && n == SIZE;
    if (ok) memcpy(out,buf,SIZE);
    free(buf);
    return ok;
}

static int snapshot(diag_ctx_t *c, uint8_t *out) {
    return snapshot_file(c,sip,out);
}

static int write_all_fd(int fd, const uint8_t *data, size_t len) {
    size_t done = 0;
    while (done < len) {
        ssize_t n = VC_WRITE(fd,data+done,len-done);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return 0;
        done += (size_t)n;
    }
    return 1;
}

static int read_exact_fd(int fd, uint8_t *data, size_t len) {
    size_t done = 0;
    while (done < len) {
        ssize_t n = VC_READ(fd,data+done,len-done);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return 0;
        done += (size_t)n;
    }
    return 1;
}

static int read_exact_at(int fd, uint8_t *data, size_t len) {
    size_t done = 0;
    while (done < len) {
        ssize_t n = VC_PREAD(fd,data+done,len-done,(off_t)done);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return 0;
        done += (size_t)n;
    }
    return 1;
}

static int unlink_temp_at(int d, const char *name) {
    for (int attempt=0; attempt<3; ++attempt) {
        if (!VC_UNLINKAT(d,name,0) || errno == ENOENT) return 1;
        if (errno != EINTR) return 0;
    }
    return 0;
}

/* Return 1 for commit, 0 when the destination already exists, and -1 on error. */
static int create_backup_at(int d, const char *name, const uint8_t *data) {
    static unsigned long serial;
    char temp[192];
    struct stat st;
    uid_t owner = geteuid();
    int fd = -1, have_temp = 0, result = -1;

    for (int attempt=0; attempt<32; ++attempt) {
        unsigned long id = ++serial;
        int n = snprintf(temp,sizeof(temp),".%s.tmp.%ld.%lu",name,(long)getpid(),id);
        if (n < 0 || (size_t)n >= sizeof(temp)) return -1;
        fd = VC_OPENAT(d,temp,O_RDWR|O_CREAT|O_EXCL|O_NOFOLLOW|O_CLOEXEC,0600);
        if (fd >= 0) { have_temp=1; break; }
        if (errno != EEXIST) return -1;
    }
    if (fd < 0) return -1;

    if (fstat(fd,&st) || !S_ISREG(st.st_mode) || st.st_uid!=owner || (st.st_mode&077) ||
        !write_all_fd(fd,data,SIZE) || fstat(fd,&st) || st.st_size!=SIZE ||
        st.st_uid!=owner || (st.st_mode&077) || VC_FSYNC(fd)) goto done;

    uint8_t check[SIZE];
    if (!read_exact_at(fd,check,SIZE) || memcmp(check,data,SIZE)) goto done;
    {
        int close_result = VC_CLOSE(fd);
        fd = -1;
        if (close_result) goto done;
    }

    if (VC_LINKAT(d,temp,d,name,0)) {
        if (errno == EEXIST) result = 0;
        goto done;
    }
    if (VC_FSYNC(d)) goto done;
    if (!unlink_temp_at(d,temp)) goto done;
    have_temp = 0;
    if (VC_FSYNC(d)) goto done;
    result = 1;

done:
    if (fd >= 0) {
        int close_result = VC_CLOSE(fd);
        fd = -1;
        if (close_result) result = -1;
    }
    if (have_temp) {
        if (unlink_temp_at(d,temp)) {
            have_temp = 0;
            /* Persist cleanup, and retry a directory flush after a transient failure. */
            (void)VC_FSYNC(d);
        } else {
            result = -1;
        }
    }
    return result;
}

static int backup_at(int d, const char *name, const uint8_t *data, int create,
                     uint8_t *saved) {
    struct stat st;
    uid_t owner = geteuid();
    int created = 0;
    if (create) {
        int cr = create_backup_at(d,name,data);
        if (cr < 0) return 0;
        created = cr == 1;
    }

    int fd = VC_OPENAT(d,name,O_RDONLY|O_NOFOLLOW|O_NONBLOCK|O_CLOEXEC,0);
    if (fd < 0) return 0;
    uint8_t old[SIZE], extra;
    int valid = !fstat(fd,&st) && S_ISREG(st.st_mode) && st.st_uid==owner &&
        !(st.st_mode&077) && st.st_size==SIZE && read_exact_fd(fd,old,SIZE);
    if (valid) {
        ssize_t n;
        do { n=VC_READ(fd,&extra,1); } while (n<0 && errno==EINTR);
        valid = n==0 && field_valid(old+ISO);
    }
    int close_ok = VC_CLOSE(fd)==0;
    if (!close_ok || !valid || (created && memcmp(old,data,SIZE))) return 0;
    memcpy(saved,old+ISO,2);
    return 1;
}

static int backup(const uint8_t *data, int create, uint8_t *saved) {
    struct stat st;
    if (mkdir(dir,0700) && errno != EEXIST) return 0;
    int d = open(dir,O_DIRECTORY|O_NOFOLLOW|O_RDONLY|O_CLOEXEC);
    if (d < 0) return 0;
    if (fstat(d,&st) || !S_ISDIR(st.st_mode) || st.st_uid!=geteuid() || (st.st_mode&077)) {
        close(d);
        return 0;
    }
    const char *name = "sip0-OS2.0.3.0.UKBMIXM.bin";
    int ok = backup_at(d,name,data,create,saved);
    int close_ok = close(d)==0;
    return ok && close_ok;
}

static int put_field(diag_ctx_t *c, const uint8_t *record, int roaming) {
    const char *path=roaming ? service : sip;
    int32_t off=roaming ? ROAM : ISO, count=roaming ? 1 : 2;
    uint8_t body[8+sizeof service+sizeof sip] = {1}; // O_WRONLY
    int32_t r[1024] = {0};
    size_t path_len=strlen(path)+1;
    memcpy(body+8,path,path_len);
    int n = send_efs_cmd(c,EFS2_DIAG_OPEN,body,8+path_len,(uint8_t *)r,sizeof r);
    if (n<12 || r[1]<0 || r[2]) return 0;
    int32_t fd = r[1];
    memcpy(body,&fd,4);
    memcpy(body+4,&off,4);
    memcpy(body+8,record+off,count);
    n = send_efs_cmd(c,EFS2_DIAG_WRITE,body,8+count,(uint8_t *)r,sizeof r);
    int ok = n>=20 && r[1]==fd && r[2]==off && r[3]==count && !r[4];
    n = send_efs_cmd(c,EFS2_DIAG_CLOSE,(uint8_t *)&fd,4,(uint8_t *)r,sizeof r);
    return ok && n>=8 && !r[1];
}

static const char *display(const uint8_t *s) {
    return s[0] ? (const char *)s : "--";
}

/* Keep the whole EFS mutation and its readback/rollback outside the short command deadline. */
static int write_field(diag_ctx_t *c, const uint8_t *expected,
                       const uint8_t *original, uint8_t *now, int roaming) {
    const char *path=roaming ? service : sip;
    sig_atomic_t was_critical = g_efs_write_critical;
    g_efs_write_critical = 1;

    int write_ok = put_field(c,expected,roaming);
    int sync_ok = efs_sync(c)==0;
    g_efs_write_critical = 1;
    int read_ok = snapshot_file(c,path,now);
    if (write_ok && sync_ok && read_ok && !memcmp(expected,now,SIZE)) {
        g_efs_write_critical = was_critical;
        return 1;
    }

    /* A failed acknowledgement or readback can still follow a partial EFS write. */
    g_efs_write_critical = 1;
    int rollback_write_ok = put_field(c,original,roaming);
    int rollback_sync_ok = efs_sync(c)==0;
    g_efs_write_critical = 1;
    int rollback_read_ok = snapshot_file(c,path,now);
    g_efs_write_critical = was_critical;
    if (rollback_write_ok && rollback_sync_ok && rollback_read_ok &&
        !memcmp(original,now,SIZE)) return 0;
    return -1;
}

static int operate(diag_ctx_t *c, int action, const char *target) {
    uint8_t orig[SIZE], now[SIZE], expected[SIZE];
    uint8_t saved[2];
    if (!snapshot(c,orig) || !field_valid(orig+ISO)) return 10;
    if (action==2 && !backup(orig,0,saved)) return 12;
    const uint8_t *goal=action==1 ? (const uint8_t *)target : saved;
    if (!action || !memcmp(orig+ISO,goal,2)) {
        printf("country=%.2s changed=0\n",display(orig+ISO));
        return 0;
    }
    if (action==1 && !backup(orig,1,saved)) return 12;
    if (!snapshot(c,now) || memcmp(orig,now,SIZE)) return 13;
    char write_target[3] = {(char)goal[0],(char)goal[1],0};
    if (!supported(action==1 ? write_target : NULL,1,action==1)) return 12;
    memcpy(expected,orig,SIZE);
    memcpy(expected+ISO,goal,2);
    int result = write_field(c,expected,orig,now,0);
    if (result < 0) return 15;
    if (!result) return 16;
    printf("country=%.2s changed=1 verified=1024\n",display(now+ISO));
    return 0;
}

static int service_valid(const uint8_t *s) {
    return s[8]==1 && (s[9]==1 || s[9]==2) && (s[ROAM]==1 || s[ROAM]==2);
}

static int roaming_backup(int d, const uint8_t *orig, int restore) {
    const char *file="se0-OS2.0.3.0.UKBMIXM.bin";
    if(!restore && create_backup_at(d,file,orig)<0)return 0;
    int fd=VC_OPENAT(d,file,O_RDONLY|O_NOFOLLOW|O_NONBLOCK|O_CLOEXEC,0);
    if(fd<0)return 0;
    uint8_t saved[SIZE]; struct stat st;
    int ok=!fstat(fd,&st) && S_ISREG(st.st_mode) && st.st_uid==geteuid() &&
           !(st.st_mode&077) && st.st_size==SIZE && read_exact_fd(fd,saved,SIZE) &&
           service_valid(saved) && saved[ROAM]==2;
    if(VC_CLOSE(fd) || !ok)return 0;
    saved[ROAM]=orig[ROAM];
    return !memcmp(saved,orig,SIZE);
}

static int roaming_field(diag_ctx_t *c,const char *target,int restore) {
    uint8_t orig[SIZE],expected[SIZE],now[SIZE];
    if(!snapshot_file(c,service,orig) || !service_valid(orig))return 10;
    if(orig[ROAM]==(restore?2:1)){
        printf("roaming=%u changed=0\n",orig[ROAM]);return 0;
    }
    int d=open(dir,O_DIRECTORY|O_RDONLY|O_CLOEXEC|O_NOFOLLOW);
    if(d<0)return 12;
    int backed=roaming_backup(d,orig,restore);
    if(close(d) || !backed)return 12;
    int offline=0;
    if(qmi_read_cell_status(QMI_SUBS_PRIMARY,&offline) || !offline ||
       !supported(target,1,SIM_SINGLE))return 17;
    if(!snapshot_file(c,service,now) || memcmp(orig,now,SIZE))return 13;
    memcpy(expected,orig,SIZE);
    expected[ROAM]=restore ? 2 : 1;
    int result=write_field(c,expected,orig,now,1);
    if(result!=1)return result<0 ? 15 : 16;
    printf("roaming=%u changed=1 verified=1024\n",now[ROAM]);
    return 0;
}

#ifndef VENUS_COUNTRY_NO_MAIN
int main(int argc,char **argv) {
    if (argc<2 || geteuid()) return 2;
    if (argc==2 && (!strcmp(argv[1],"nas0") || !strcmp(argv[1],"nas1"))) {
        set_cmd_timeout_sec(5);
        return qmi_query_cell_status(argv[1][3]=='0'?REFRESH_SLOT_0:REFRESH_SLOT_1)==0 ? 0 : 6;
    }
    int refresh = !strcmp(argv[1],"refresh0");
    int restore_roam=!strcmp(argv[1],"restore-roaming0");
    int roam=restore_roam || !strcmp(argv[1],"roaming0");
    int action = roam ? 5 : refresh ? 4 : !strcmp(argv[1],"read") ? 0 : !strcmp(argv[1],"sync") ? 1 :
                 !strcmp(argv[1],"restore") ? 2 : !strcmp(argv[1],"read1") ? 3 : -1;
    int single=refresh || roam;
    if (action<0 || argc!=((action==1 || single)?3:2)) return 2;
    const char *target=(action==1 || single)?argv[2]:NULL;
    if(target && (strlen(target)!=2 || !iso_pair((const uint8_t *)target)))return 2;
    if (!supported(target,action==1 || action==2 || single,
                   single ? SIM_SINGLE : action==1 ? SIM_MATCH : SIM_IGNORE)) return 3;
    signal(SIGPIPE,SIG_IGN);
    umask(077);
    if (mkdir(dir,0700) && errno!=EEXIST) return 4;
    struct stat st;
    if (lstat(dir,&st) || !S_ISDIR(st.st_mode) || st.st_uid || (st.st_mode&077)) return 4;
    int busy=0, lock=acquire_diag_lock("/data/adb/simcontrol-venus/diag.lock",3000,&busy);
    if (lock<0) return 4;
    set_cmd_timeout_sec(12);
    diag_ctx_t c;
    if (diag_open(&c,DIAG_BACKEND_DIAG_ROUTER,DIAG_MODE_AUTO)) return 5;
    int result;
    if(roam) {
        result=roaming_field(&c,target,restore_roam);
    } else if(refresh) {
        uint8_t buf[SIZE];
        int match=snapshot(&c,buf) && field_valid(buf+ISO) && !memcmp(buf+ISO,target,2);
        diag_close(&c);
        int offline=0;
        set_cmd_timeout_sec(35);
        if (!match || qmi_read_cell_status(QMI_SUBS_PRIMARY,&offline) || !offline ||
            !supported(target,1,SIM_SINGLE)) result=17;
        else result=qmi_trigger_modem_efs_refresh(REFRESH_SLOT_0,MCFG_TYPE_SW,
                                                  MCFG_ACTIVATION_REFRESH_ONLY)==0 ? 0 : 18;
        close(lock);
        return result;
    } else if(action==3) {
        uint8_t buf[SIZE];
        result=snapshot_file(&c,sip_second,buf) && field_valid(buf+ISO) ? 0 : 10;
        if(!result)printf("country=%.2s changed=0\n",display(buf+ISO));
    } else result=operate(&c,action,target);
    diag_close(&c);
    close(lock);
    if (result) fprintf(stderr,"country_error=%d\n",result);
    return result;
}
#endif
