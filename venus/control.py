"""Control the installed Xiaomi 11 edition from a Root-authorized ADB session."""
import argparse
import json
import re
import subprocess
import sys
import time

if not sys.stdout.isatty():
    sys.stdout.reconfigure(encoding='utf-8')

package = 'io.github.wificalling.simcontrol.venus'
parser = argparse.ArgumentParser()
parser.add_argument('--serial')
actions = {'reopen':'reopenVenus', 'retry':'retryWifiOnly', 'sim':'syncVenusSim', 'sim-dns':'syncVenusSimDns',
           'restore':'restoreVenus', 'status':'refreshStatus'}
parser.add_argument('--venus', choices=actions, help='卡 1 单卡触发、恢复与查询')
parser.add_argument('--slot', type=int, choices=(1, 2))
parser.add_argument('setting', nargs='?', choices=('radio', 'data', 'wfc', 'mode', 'roaming', 'roamMode'))
parser.add_argument('value', nargs='?', type=int, choices=(0, 1, 2))
args = parser.parse_args()
adb = ['adb'] + (['-s', args.serial] if args.serial else [])

def shell(command):
    return subprocess.check_output(adb + ['shell', command], encoding='utf-8', errors='replace', timeout=30).strip()

if args.venus:
    if args.slot or args.setting or args.value is not None:
        parser.error('请单独使用 --venus')
    result = shell(f"su -c 'content call --uri content://{package}.config --method {actions[args.venus]}'")
    if 'queued=true' not in result:
        parser.error(result or '任务提交失败')
    deadline = time.monotonic() + 145
    last = ''
    while time.monotonic() < deadline:
        raw = shell(f'dumpsys activity provider {package}/io.github.wificalling.simcontrol.ConfigProvider')
        values = dict(re.findall(r'^\s*([\w.]+)=(.*)$', raw, re.M))
        phase = values.get('s0.phase', '')
        if phase and phase != last:
            print(phase, flush=True)
            last = phase
        if values.get('venusBusy') == 'false':
            print(json.dumps({k:v for k,v in values.items() if k.startswith('s0.') or
                              k in ('wifi','airplane','phoneLive')}, ensure_ascii=False, indent=2))
            if args.venus == 'status':
                raise SystemExit(0 if values.get('phoneLive') == 'true' else 1)
            if args.venus == 'restore':
                iso = values.get('s0.efsSnapshot', '')
                raise SystemExit(0 if iso and phase == '卡 1 持久地区已回读 ' + iso else 1)
            raise SystemExit(0 if '连续三次确认 IWLAN' in phase else 2)
        time.sleep(2)
    parser.error('任务超时，请查询状态')

path = shell('pm path ' + package).removeprefix('package:')
if not re.fullmatch(r'/data/app/[a-zA-Z0-9_~./=+-]+/base\.apk', path):
    parser.error('请先安装 SimControl-venus.apk')

def query(params=''):
    command = f"su -c 'CLASSPATH={path} app_process /system/bin {package}.VenusBridge {params}'"
    output = shell(command)
    for line in reversed(output.splitlines()):
        if line.lstrip().startswith('{'):
            try:
                data = json.loads(line)
                break
            except json.JSONDecodeError:
                continue
    else:
        parser.error('请检查 Root 授权和 VenusBridge 输出')
    if 'error' in data:
        parser.error(data['error'])
    return data

state = query()
if args.setting or args.slot or args.value is not None:
    if not args.setting or not args.slot or args.value is None:
        parser.error('请同时指定 --slot、设置项和值')
    slot = args.slot - 1
    sub = state[f'sim{slot}']['sub']
    if sub < 0:
        parser.error('当前卡槽无活动订阅')
    state = query(f'{slot} {sub} {args.setting} {args.value}')
print(json.dumps(state, indent=2, ensure_ascii=False))
if 'warning' in state:
    raise SystemExit(1)
