import re, subprocess, sys, time, os, xml.etree.ElementTree as ET
APP = 'com.meir.minyanimkrovim'
def adb(*a, ok=True):
    r = subprocess.run(['adb'] + list(a), stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=120)
    return r.stdout.decode('utf-8', 'replace')
def sh(c): return adb('shell', c)
def nodes():
    for _ in range(5):
        sh('uiautomator dump /data/local/tmp/u.xml')
        x = adb('shell', 'cat /data/local/tmp/u.xml')
        try: return list(ET.fromstring(x[x.index('<?xml'):].encode()).iter('node'))
        except Exception: time.sleep(1)
    return []
def find(rid=None, text=None):
    for n in nodes():
        if (rid and n.get('resource-id') == APP + ':id/' + rid) or (text and text.lower() == (n.get('text') or '').lower()): return n
def show(rid=None, text=None):
    for _ in range(8):
        n = find(rid, text)
        if n is not None: return n
        sh('input swipe 160 400 160 150 300')
def tap(n):
    a = list(map(int, re.findall(r'\d+', n.get('bounds')))); sh('input tap %d %d' % ((a[0]+a[2])//2, (a[1]+a[3])//2))
def mode(m): sh('am broadcast -n com.btbridge.app/.Mode --es mode ' + m)
def screen():
    sh('am force-stop ' + APP); print(sh('am start -W -n %s/.AreaActivity' % APP)); time.sleep(4)
    print('top:', re.findall(r'mFocusedActivity.*|mResumedActivity.*|topResumedActivity.*', sh('dumpsys activity activities'))[:2], len(nodes()), 'nodes')
    os.makedirs('shots', exist_ok=True); open('shots/start-%d.png' % time.time(), 'wb').write(subprocess.run(['adb','exec-out','screencap -p'],stdout=subprocess.PIPE).stdout)
fails = 0
import atexit; atexit.register(lambda: print(adb('logcat','-d','*:E')[-6000:]) if fails else None)
def check(name, want, got):
    global fails
    good = want(got); fails += not good
    print('PASS' if good else 'FAIL', name, '|', got, flush=True)
def status(): n = show('tvBridge'); return None if n is None else n.get('text')
def settle(limit=60):
    t = time.time(); last = ''; seen = set()
    while time.time() - t < limit:
        last = status() or ''; seen.add(last)
        if not re.search('מתחבר|בודק|מוריד דרך|צריך לאשר', last): return last, seen
    return last, seen
def press(): tap(show('btnBridge'))
adb('root'); time.sleep(3); adb('wait-for-device')
print(adb('install', '-r', '-g', sys.argv[1]) if int(sh('getprop ro.build.version.sdk')) >= 23 else adb('install', '-r', sys.argv[1]))
screen(); check('hidden without the bridge', lambda x: x == (True, True), (show('btnDownload') is not None, find('btnBridge') is None))
print(adb('install', '-r', sys.argv[2]))
mode('nocomputer'); screen()
check('shown with the bridge', lambda x: x and 'לטלפון בלי אינטרנט' in x, status())
press(); time.sleep(3)
check('approval screen', lambda x: x, find(text='APPROVE_ME') is not None)
sh('input keyevent 4'); check('refused', lambda x: 'בלי אישור' in x, settle()[0])
press(); time.sleep(3); tap(find(text='APPROVE_ME')); time.sleep(1)
check('approved, no computer', lambda x: 'אין מחשב מחובר' in x, settle()[0])
date = lambda: (show('tvDataInfo').get('text'))
before = date()
for m, w in (('html', 'JSON'), ('404', 'לא נמצא'), ('cut', 'החיבור למחשב נקטע'), ('die', 'נקטע|נסגר'), ('old', 'כבר מעודכנים')):
    mode(m); adb('logcat', '-c'); press(); r, seen = settle()
    check(m, lambda x: re.search(w, x), r); check(m + ' kept the data', lambda x: x == before, date())
    print('   ', re.findall(r'served .*', adb('logcat', '-d', '-s', 'FAKE:I')), sorted(seen)); time.sleep(3)
mode('ok'); adb('logcat', '-c'); press(); r, seen = settle(90)
check('updated', lambda x: '2099-01-01' in x and 'עודכנו' in x, r); check('new date shown', lambda x: '2099-01-01' in x, date())
print('   ', re.findall(r'served .*', adb('logcat', '-d', '-s', 'FAKE:I')), sorted(seen))
check('community saved', lambda x: '2099-01-02' in x, sh('head -c 200 /data/data/%s/files/community.json' % APP))
press(); check('again: up to date', lambda x: 'כבר מעודכנים' in x, settle()[0])
# מקשים בלבד: יורדים עם החץ עד הכפתור, אישור, והפוקוס נשאר עליו
screen(); foc = lambda: [n.get('resource-id').split('/')[-1] for n in nodes() if n.get('focused') == 'true']
for i in range(20):
    sh('input keyevent 20')
    if foc() == ['btnBridge']: break
check('reached by keys', lambda x: x == ['btnBridge'], foc())
adb('logcat', '-c'); sh('input keyevent 66'); r = settle()[0]
check('works by keys', lambda x: 'כבר מעודכנים' in x, r); check('focus stays', lambda x: x == ['btnBridge'], foc())
mode('ok'); press(); sh('input keyevent 4'); time.sleep(8)
check('left in the middle: no crash', lambda x: 'FATAL' not in x, '\n'.join(l for l in adb('logcat', '-d').splitlines() if 'FATAL' in l or APP + '.' in l and 'at ' in l)[:1500])
os.makedirs('shots', exist_ok=True); screen(); show('tvBridge'); open('shots/area-%s.png' % sh('getprop ro.build.version.sdk').strip(), 'wb').write(subprocess.run(['adb','exec-out','screencap -p'],stdout=subprocess.PIPE).stdout)
sys.exit(1 if fails else 0)
