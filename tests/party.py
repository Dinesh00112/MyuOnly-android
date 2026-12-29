"""Tests party mode with two emulators, emulator-5554 as the main phone and emulator-5556 as a guest. Run by .github/workflows/party.yml.
The songs are made-up tones, put where downloads are kept, so nothing is asked of YouTube."""
import html, json, os, re, socket, statistics, subprocess, sys, time
from threading import Thread

OUT = sys.argv[1]
HOST, GUEST = 5554, 5556
APP = 'local.musicplayer'
bad = []

def run(*words, **more): return subprocess.run(words, capture_output=True, text=True, timeout=60, **more).stdout
def sh(p, words): return run('adb', '-s', f'emulator-{p}', 'shell', words)
def say(ok, words):
    print('PASS' if ok else 'FAIL', words, flush=True)
    if not ok: bad.append(words)

def screen(p):
    for _ in range(4):
        text = sh(p, 'uiautomator dump /sdcard/u.xml >/dev/null 2>&1; cat /sdcard/u.xml; rm -f /sdcard/u.xml')
        if '<node' in text: break
    found = []
    for node in re.findall(r'<node[^>]*>', text):
        get = lambda name: html.unescape((re.search(rf' {name}="([^"]*)"', node) or [0, ''])[1])
        place = list(map(int, re.findall(r'\d+', get('bounds'))))
        for words in (get('text'), get('content-desc')):
            if words: found.append((words, place))
    return found
def named(p, name):
    """The words and the place of a view, by its name in the layout. Also tells apart views that lie over each other."""
    for _ in range(4):
        found = re.search(rf'<node[^>]*:id/{name}"[^>]*>', sh(p, 'uiautomator dump /sdcard/u.xml >/dev/null 2>&1; cat /sdcard/u.xml; rm -f /sdcard/u.xml'))
        if found: return re.search(' content-desc="([^"]*)"', found[0])[1] or re.search(' text="([^"]*)"', found[0])[1], list(map(int, re.findall(r'\d+', re.search(' bounds="([^"]*)"', found[0])[1])))
    return '', [0, 0, 0, 0]
def press(p, name):
    a, b, c, d = named(p, name)[1]; sh(p, f'input tap {(a + c) // 2} {(b + d) // 2}')
def words(p): return [t for t, _ in screen(p)]
def tap(p, name, tries=8):
    for _ in range(tries):
        now = screen(p)
        for same in (lambda t: t == name, lambda t: t.startswith(name)):
            for t, (a, b, c, d) in now:
                if same(t): sh(p, f'input tap {(a + c) // 2} {(b + d) // 2}'); return True
        time.sleep(1)
    shot(p, f'missing-{p}-{name}'); say(False, f'"{name}" is not on the screen of {p}: {[t for t, _ in now]}')
def wait(p, pattern, seconds=30):
    end = time.time() + seconds
    while time.time() < end:
        now = words(p)
        for t in now:
            if re.search(pattern, t): return t
        time.sleep(1)
    shot(p, f'waited-{p}'); print('on screen:', now); return None
def shot(p, name):
    with open(f'{OUT}/{re.sub("[^a-zA-Z0-9-]", "_", name)}.png', 'wb') as f: f.write(subprocess.run(['adb', '-s', f'emulator-{p}', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
def log(p): return [l for l in sh(p, 'logcat -d -v epoch').splitlines() if re.search(' MusicPlayer|E AndroidRuntime', l)]

def clock(p):
    """How far this computer's clock is ahead of the phone's, to about 10 ms."""
    best = (9, 0)
    for _ in range(25):
        a = time.monotonic(); up = float(sh(p, 'cat /proc/uptime').split()[0]); b = time.monotonic()
        best = min(best, (b - a, (a + b) / 2 - up))
    return best[1] * 1000

SONGS = [dict(id=f'testsong00{i}', title=f'Song {i}', channel='Tester', seconds=s) for i, s in ((1, 60), (2, 45), (3, 200), (9, 200))]
def prepare(p, songs):
    sh(p, f'logcat -G 4M; logcat -c; am force-stop {APP}; run-as {APP} mkdir -p files/songs shared_prefs')
    for one in SONGS:
        run('adb', '-s', f'emulator-{p}', 'push', f'{OUT}/{one["id"]}.audio', '/data/local/tmp/')
        sh(p, f'chmod 644 /data/local/tmp/{one["id"]}.audio; run-as {APP} cp /data/local/tmp/{one["id"]}.audio files/songs/')
    text = lambda name, value: f'<string name="{name}">{html.escape(json.dumps(value))}</string>'
    yes = lambda *names: ''.join(f'<boolean name="{n}" value="true" />' for n in names)
    prefs = f'<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map>{text("choices", {})}{text("songs", songs)}{text("downloads", SONGS)}<int name="current" value="0" />{yes("notices asked", "gestures told")}<boolean name="similar" value="false" /></map>'
    run('adb', '-s', f'emulator-{p}', 'shell', f'run-as {APP} sh -c "cat > shared_prefs/playlist.xml"', input=prefs)
    sh(p, 'svc power stayon true; input keyevent KEYCODE_WAKEUP')
    sh(p, f'pm grant {APP} android.permission.POST_NOTIFICATIONS; am start -n {APP}/.MainActivity')

def places(p, since):
    """Where the phone said its song was: song, place, and when by this computer's clock."""
    return [(m[1], int(m[2]), int(m[3]) + ahead[p]) for l in log(p) if (m := re.search(r'Party: place (\S+) (\d+) (\d+)', l)) and int(m[3]) + ahead[p] > since]
def together(name, limit, seconds=22):
    since = time.monotonic() * 1000
    time.sleep(seconds)
    ours, theirs = places(HOST, since), places(GUEST, since)
    off = [(at - place) - (at2 - place2) for song, place, at in ours for song2, place2, at2 in theirs if song == song2 and abs(at - at2) < 6000]
    middle = statistics.median(off) if off else None
    say(off and abs(middle) < limit, f'{name}: the guest is {middle} ms ahead (allowed {limit}), {len(theirs)} readings')

def make_code():
    tap(HOST, 'Library'); tap(HOST, 'Party mode'); tap(HOST, 'Start a party')
    say(wait(HOST, 'mobile data or any Wi-Fi', 30), 'the main phone reached a relay')
    code = wait(HOST, r'^\d{3} \d{3}$'); shot(HOST, 'main-phone'); return code.replace(' ', '')

class Fake:
    """A guest without a phone."""
    def __init__(self, code, i):
        self.s = socket.create_connection(('127.0.0.1', 47700), 5); self.s.settimeout(6); self.f = self.s.makefile()
        self.say(t='join', v=1, code=code, name=f'Fake {i}', id=f'fake{i}')
    def say(self, **words): self.s.sendall((json.dumps(words) + '\n').encode())
    def hear(self): return json.loads(self.f.readline() or '{"t":"closed"}')

jobs = [Thread(target=prepare, args=a) for a in ((HOST, SONGS[:3]), (GUEST, SONGS[3:]))]
[j.start() for j in jobs]; [j.join() for j in jobs]
ahead = {p: clock(p) for p in (HOST, GUEST)}
time.sleep(5)

try:
    print('--- Over the internet, with a typed code')
    code = make_code(); sh(HOST, 'input keyevent 4')
    tap(HOST, 'Play')
    tap(GUEST, 'Library'); tap(GUEST, 'Party mode'); shot(GUEST, 'menu'); tap(GUEST, 'Type a code'); time.sleep(1); sh(GUEST, f'input text {code}'); tap(GUEST, 'Join')
    say(wait(GUEST, 'At the party of', 40), 'the guest joined through a relay')
    together('relay', 120); shot(GUEST, 'guest')
    time.sleep(12)
    together('after the next song began by itself', 120, 18)
    sh(GUEST, 'input keyevent 4')
    tap(HOST, 'Next'); together('after skipping', 120)
    tap(HOST, 'Pause'); time.sleep(3)
    say('state=PLAYING' not in sh(GUEST, f'dumpsys media_session | grep -A12 "{APP}"').replace('(3)', ''), 'the guest pauses with the main phone')
    tap(HOST, 'Play'); together('after a pause', 120)
    tap(GUEST, 'Pause'); time.sleep(4); shot(GUEST, 'alone'); say('Play' in words(GUEST), 'the guest can pause alone')
    tap(GUEST, 'Play'); together('after the guest rejoined', 120)
    tap(HOST, 'Party mode'); tap(HOST, 'End the party'); time.sleep(4)
    say('Song 9' in words(GUEST), 'the guest has its own list back'); shot(GUEST, 'guest-after')

    print('--- The big screen of a phone on its side')
    sh(HOST, 'input keyevent 127') # the main phone keeps its songs for the last part
    sh(GUEST, 'settings put secure immersive_mode_confirmations confirmed') # Android's own hint, shown once
    CLOSE = 'Close the big screen'
    sh(GUEST, 'settings put system accelerometer_rotation 0; settings put system user_rotation 1')
    say(wait(GUEST, CLOSE, 15), 'the big screen appears'); shot(GUEST, 'hud')
    before = named(GUEST, 'hudPlay')[0]; press(GUEST, 'hudPlay'); time.sleep(3); now = named(GUEST, 'hudPlay')[0]
    say({before, now} == {'Play', 'Pause'}, f'its big button works: {before}, then {now}')
    press(GUEST, 'hudMirror'); time.sleep(1); shot(GUEST, 'hud-mirror')
    press(GUEST, 'hudPlay'); time.sleep(3); say(named(GUEST, 'hudPlay')[0] == before, 'its big button works while mirrored')
    press(GUEST, 'hudMirror'); time.sleep(1)
    press(GUEST, 'hudClose'); time.sleep(2); say(CLOSE not in words(GUEST), 'it closes'); shot(GUEST, 'hud-closed')
    sh(GUEST, 'settings put system user_rotation 0'); time.sleep(3)
    sh(GUEST, 'settings put system user_rotation 1'); say(wait(GUEST, CLOSE, 15), 'it comes back at the next turn')
    sh(GUEST, 'settings put system user_rotation 0'); time.sleep(3); say(CLOSE not in words(GUEST), 'it leaves when the phone is upright')

    print('--- The dim full screen')
    zen = lambda: sh(GUEST, 'settings get global zen_mode').strip()
    sh(GUEST, f'cmd notification allow_listener {APP}/{APP}.Notices')
    if not named(GUEST, 'openCalm')[0]: tap(GUEST, 'Song 9'); time.sleep(2)
    if named(GUEST, 'play')[0] == 'Play': press(GUEST, 'play')
    press(GUEST, 'openCalm'); time.sleep(2); shot(GUEST, 'full-screen-hint'); time.sleep(6); shot(GUEST, 'full-screen')
    say(bool(named(GUEST, 'calmBar')[1][2]), 'the full screen shows'); say(zen() == '1', f'the usual pop-ups are held back: {zen()}')
    print('brightness:', re.findall(r'(?i)screenBrightness(?:Override)?[^,;]{0,30}=0\.\d+|sbrt=\S+', sh(GUEST, 'dumpsys window windows; dumpsys power | grep -i override'))[:3])
    sh(GUEST, "cmd notification post -t Hello tag Interrupting"); time.sleep(1); shot(GUEST, 'full-screen-notification-1'); shot(GUEST, 'full-screen-notification-2')
    say('Hello' in words(GUEST), 'a notification shows in the card'); time.sleep(8)
    say('Hello' not in words(GUEST), 'the card leaves'); shot(GUEST, 'full-screen-mark')
    sh(GUEST, 'input tap 540 1500'); time.sleep(2); say(named(GUEST, 'play')[0] == 'Pause' and named(GUEST, 'calmBar')[1][2], 'a single touch does nothing')
    sh(GUEST, 'input swipe 540 1600 540 1000 150'); time.sleep(2); say(named(GUEST, 'play')[0] == 'Play', 'a swipe up pauses')
    sh(GUEST, 'input swipe 540 1000 540 1600 150'); time.sleep(2); say(named(GUEST, 'play')[0] == 'Pause', 'a swipe down plays')
    sh(GUEST, 'input keyevent 3'); time.sleep(3); say(zen() == '0', 'notifications come again when the app is left')
    sh(GUEST, f'am start -n {APP}/.MainActivity'); time.sleep(4); say(zen() == '1', 'and are held back again in the full screen')
    sh(GUEST, 'input tap 540 1500; input tap 540 1500'); time.sleep(3); say(zen() == '0' and not named(GUEST, 'calmBar')[1][2], 'a double tap leaves the full screen')
    sh(HOST, 'settings put secure immersive_mode_confirmations confirmed; input keyevent 4'); time.sleep(1); press(HOST, 'openCalm'); time.sleep(2)
    if 'Not now' in words(HOST): shot(HOST, 'full-screen-question'); tap(HOST, 'Not now'); time.sleep(1)
    before = named(HOST, 'calmTitle')[0]; sh(HOST, 'input swipe 200 1500 900 1500 150'); time.sleep(3); now = named(HOST, 'calmTitle')[0]
    sh(HOST, 'input swipe 900 1500 200 1500 150'); time.sleep(3); after = named(HOST, 'calmTitle')[0]
    say(before and now and before != now and after == before, f'swipes change the song: {before}, {now}, {after}')
    sh(HOST, 'input keyevent 4'); time.sleep(2); tap(HOST, 'Party mode'); time.sleep(1)

    say('Notices' not in sh(GUEST, "dumpsys notification | sed -n '/Live notification listeners/,/Snoozed/p'"), 'notifications are heard only in the full screen')

    print('--- Directly, with the link of the QR code')
    sh(HOST, 'input keyevent 126')
    tap(HOST, 'Start a party'); code = wait(HOST, r'^\d{3} \d{3}$').replace(' ', '')
    run('adb', '-s', f'emulator-{HOST}', 'forward', 'tcp:47700', 'tcp:47655')
    sh(GUEST, f"am start -a android.intent.action.VIEW -d 'myuonly://join?c={code}&p=47700&a=10.0.2.2' {APP}")
    tap(GUEST, 'Join'); say(wait(GUEST, 'At the party of', 30), 'the guest joined directly')
    say(not any('relay' in l.lower() for l in log(GUEST)[-8:]), 'without a relay')
    together('direct', 60)
    fakes = [Fake(code, i) for i in range(10)]
    got = [f.hear() for f in fakes]
    say(sorted(g['t'] for g in got) == ['in'] * 9 + ['no'] and any(g.get('why') == 'full' for g in got), f'ten guests fit and the eleventh does not: {[g["t"] for g in got]}')
    say(wait(HOST, '10 of 10 joined', 10), 'the main phone shows ten guests'); shot(HOST, 'full')
    for f in fakes: f.f.close(); f.s.close()
    time.sleep(3); wrong = '000000' if code != '000000' else '111111'
    got = [Fake(str(int(wrong) + i).zfill(6), 1).hear().get('why') for i in range(6)]
    say(got == ['code'] * 5 + ['wait'], f'wrong codes are stopped: {got}')
    say(wait(HOST, '1 of 10 joined', 10), 'guests that left are gone')
    sh(HOST, f'am force-stop {APP}'); time.sleep(9)
    say(wait(GUEST, 'Looking for', 10), 'the guest looks for a lost main phone')
except Exception as e:
    import traceback; traceback.print_exc(); say(False, f'the test broke: {e!r}')

for p in (HOST, GUEST):
    lines = log(p); open(f'{OUT}/log-{p}.txt', 'w').write('\n'.join(lines))
    say(not any('FATAL' in l for l in lines), f'no crash on {p}')
print(f'{len(bad)} failed'); sys.exit(bool(bad))
