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
q = lambda t: re.sub(r'[^\x00-\x7f]', '?', t)
API = int(sh('getprop ro.build.version.sdk'))
OLD = API < 23
def has(want, got):
    got = got or ''
    return any(w in got or (OLD and q(w) in got) for w in want.split('|'))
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
        if last and not has('מתחבר לגשר|בודק אם יש|מוריד דרך|צריך לאשר את', last): return last, seen
    return last, seen
def press(): tap(show('btnBridge'))
adb('root'); time.sleep(3); adb('wait-for-device')
print(adb('install', '-r', '-g', sys.argv[1]) if int(sh('getprop ro.build.version.sdk')) >= 23 else adb('install', '-r', sys.argv[1]))
screen(); check('hidden without the bridge', lambda x: x == (True, True), (show('btnDownload') is not None, find('btnBridge') is None))
print(adb('install', '-r', sys.argv[2]))
mode('nocomputer'); screen()
check('shown with the bridge', lambda x: x and has('לטלפון בלי אינטרנט', x), status())
press(); time.sleep(3)
check('approval screen', lambda x: x, find(text='APPROVE_ME') is not None)
sh('input keyevent 4'); check('refused', lambda x: has('בלי אישור', x), settle()[0])
press(); time.sleep(3); tap(find(text='APPROVE_ME')); time.sleep(1)
check('approved, no computer', lambda x: has('אין מחשב מחובר', x), settle()[0])
date = lambda: (show('tvDataInfo').get('text'))
before = date()
for m, w in (('html', 'JSON'), ('404', 'לא נמצא'), ('cut', 'החיבור למחשב נקטע'), ('die', 'נקטע|נסגר'), ('old', 'כבר מעודכנים')):
    mode(m); adb('logcat', '-c'); press(); r, seen = settle()
    check(m, lambda x: has(w, x), r); check(m + ' kept the data', lambda x: x == before, date())
    print('   ', re.findall(r'served .*', adb('logcat', '-d', '-s', 'FAKE:I')), sorted(seen)); time.sleep(3)
mode('ok'); adb('logcat', '-c'); press(); r, seen = settle(90)
check('updated', lambda x: '2099-01-01' in x and has('עודכנו', x), r); check('new date shown', lambda x: '2099-01-01' in x, date())
print('   ', re.findall(r'served .*', adb('logcat', '-d', '-s', 'FAKE:I')), sorted(seen))
check('community saved', lambda x: '2099-01-02' in x, sh('cat /data/data/%s/files/community.json' % APP)[:200])
press(); check('again: up to date', lambda x: has('כבר מעודכנים', x), settle()[0])
# מקשים בלבד: יורדים עם החץ עד הכפתור, אישור, והפוקוס נשאר עליו
screen(); foc = lambda: [n.get('resource-id').split('/')[-1] for n in nodes() if n.get('focused') == 'true']
for i in range(20):
    sh('input keyevent 20')
    if foc() == ['btnBridge']: break
check('reached by keys', lambda x: x == ['btnBridge'], foc())
adb('logcat', '-c'); sh('input keyevent 66'); r = settle()[0]
check('works by keys', lambda x: has('כבר מעודכנים', x), r); check('focus stays', lambda x: x == ['btnBridge'], foc())
mode('ok'); press(); sh('input keyevent 4'); time.sleep(8)
check('left in the middle: no crash', lambda x: 'FATAL' not in x, '\n'.join(l for l in adb('logcat', '-d').splitlines() if 'FATAL' in l or APP + '.' in l and 'at ' in l)[:1500])
# ---- הגשר האמיתי ----
def shot(name): os.makedirs('shots', exist_ok=True); open('shots/%s-%d.png' % (name, API), 'wb').write(subprocess.run(['adb','exec-out' if API >= 21 else 'shell','screencap -p'],stdout=subprocess.PIPE).stdout)
def texts(): return [((n.get('text') or n.get('content-desc') or ''), n.get('package')) for n in nodes() if n.get('text') or n.get('content-desc')]
def top(): return ' '.join(re.findall(r'(?:mFocusedActivity|mResumedActivity|topResumedActivity)[^\n]*', sh('dumpsys activity activities'))[:1])
print(adb('uninstall', 'com.btbridge.app')); sh('pm clear ' + APP)
if len(sys.argv) > 3:
    print(adb('install', '-r', sys.argv[3])); print(re.findall(r'versionName=\S+', sh('dumpsys package com.btbridge.app'))[:1])
    screen(); check('REAL shown', lambda x: has('לטלפון בלי אינטרנט', x), status())
    press(); time.sleep(6); shot('real-approve'); print(top()); print(texts())
    check('REAL approval screen', lambda x: 'AppApproveActivity' in x, top())
    sh('input keyevent 4'); check('REAL refused', lambda x: has('בלי אישור', x), settle()[0])
    press(); time.sleep(5)
    b = [n for n in nodes() if (n.get('text') or '') in ('אשר', q('אשר'))]
    check('REAL approve button', lambda x: x, len(b) == 1)
    if b: tap(b[0]); time.sleep(3)
    r, seen = settle(); check('REAL approved, no computer', lambda x: has('אין מחשב מחובר', x), r); print(sorted(seen))
    press(); time.sleep(1); r, seen = settle(); check('REAL second time: no question', lambda x: has('אין מחשב מחובר', x), r); print(sorted(seen), top())
    sh('am force-stop com.btbridge.app'); press(); r = settle()[0]; print('after a force-stop:', r)
    for i in range(4):
        if has('אין מחשב מחובר', r): break
        time.sleep(20 if i else 0); press(); r = settle()[0]; print('   try again', i + 1, r)
    check('REAL works again after the bridge was force-stopped', lambda x: has('אין מחשב מחובר', x), r)
    # מקשים בלבד במסך האישור
    adb('uninstall', 'com.btbridge.app'); adb('install', '-r', sys.argv[3]); screen(); press(); time.sleep(5)
    def on():
        f = [n for n in nodes() if n.get('focused') == 'true' and n.get('clickable') == 'true']
        return [d.get('text') for d in f[-1].iter() if d.get('text')] if f else []
    trail = []
    for k in (0, 20, 20, 22, 21, 20, 19, 61, 61, 61):
        if k: sh('input keyevent %d' % k); time.sleep(.5)
        trail.append((k, on()))
        if trail[-1][1] in (['אשר'], [q('אשר')]): break
    print('keys:', trail)
    sh('input keyevent 66'); time.sleep(3); check('REAL approved by keys', lambda x: has('אין מחשב מחובר', x), settle()[0])
    crash = [l for l in adb('logcat', '-d').splitlines() if 'FATAL' in l]; check('REAL no crash', lambda x: not x, crash); shot('real-end')
sys.exit(1 if fails else 0)
