"""Updates a released version to a new one on an emulator, and checks that nothing the person had is lost.
upgrade.py OLD.apk NEW.apk OUT. Needs an emulator that allows adb root. The songs are made-up tones."""
import hashlib, html, json, re, subprocess, sys, time
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape, quoteattr
OLD, NEW, OUT = sys.argv[1:4]
APP = 'local.musicplayer'; HOME = f'/data/data/{APP}'
LISTS = ['liked', 'recent', 'hidden', 'playlists', 'heard', 'diary', 'songs', 'downloads', 'downloading']
bad = []
def say(ok, words):
    print('PASS' if ok else 'FAIL', words, flush=True)
    if not ok: bad.append(words)
def adb(*w): return subprocess.run(['adb', *w], capture_output=True, timeout=120)
def sh(w): return adb('shell', w).stdout.decode(errors='replace')

now = int(time.time() * 1000)
def song(i, **more): return dict(id=f'testsong{i:03}', title=f'Pāṭa {i} “q” & <b> ♥', channel=f'Singer {i % 7}, Composer {i % 3}', seconds=60 + i, art='', **more)
data = dict(
    liked=[song(i) for i in range(60)], recent=[song(i) for i in range(100)], hidden=[song(i) for i in range(200, 220)],
    playlists=[dict(id=f'list-{n}', name=f'My list {n} తెలుగు 🎵', songs=json.dumps([song(i) for i in range(n, n + 40)], ensure_ascii=False)) for n in range(12)],
    heard=[dict(song=song(i), plays=i % 30 + 1, skips=i % 4, last=now - i * 3600_000) for i in range(900)],
    diary=[dict(time=now - (1500 - i) * 1800_000, seconds=100 + i % 90, song=song(i % 300), mood='LOVE') for i in range(1500)],
    songs=[song(i) for i in range(6)], downloads=[song(i) for i in range(8)], downloading=[song(i) for i in range(20, 23)])
settings = [('choices', json.dumps(dict(languages=['Telugu', 'Hindi'], artists=['S. P. Balasubrahmanyam'], actors=['Chiranjeevi']))), ('order', 'newest')]
numbers = dict(accent=3, quality=2, repeat=2, current=2, theme=2)
switches = {'gestures': False, 'similar': False, 'lyrics': False, 'haptics': False, 'gestures told': True, 'notices asked': True, 'notices explained': True, 'toured': True, 'beat': False, 'google backup': True}

def xml():
    rows = [f'<string name={quoteattr(n)}>{escape(json.dumps(v, ensure_ascii=False))}</string>' for n, v in data.items()]
    rows += [f'<string name={quoteattr(n)}>{escape(v)}</string>' for n, v in settings]
    rows += [f'<int name={quoteattr(n)} value="{v}" />' for n, v in numbers.items()] + [f'<boolean name={quoteattr(n)} value="{str(v).lower()}" />' for n, v in switches.items()]
    rows += ['<set name="downloads paused">' + ''.join(f'<string>testsong{i:03}</string>' for i in range(20, 23)) + '</set>']
    return "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n" + '\n'.join(rows) + '\n</map>\n'

def prefs(name):
    text = adb('exec-out', 'cat', f'{HOME}/shared_prefs/{name}').stdout.decode()
    out = {}
    for one in ET.fromstring(text):
        out[one.get('name')] = sorted(x.text for x in one) if one.tag == 'set' else one.text if one.tag == 'string' else one.get('value')
    return out
def snapshot():
    """Everything the app keeps, wherever this version keeps it."""
    files = sh(f'cd {HOME} && find shared_prefs files -type f').split('\n')
    kept = {'prefs': {f[13:]: prefs(f[13:]) for f in files if f.startswith('shared_prefs/') and f.endswith('.xml')}}
    main = kept['prefs'].get('playlist.xml', {})
    kept['lists'] = {}
    for name in LISTS:
        if name in main: kept['lists'][name] = json.loads(main.pop(name))
        elif f'files/library/{name}.json' in files: kept['lists'][name] = json.loads(adb('exec-out', 'cat', f'{HOME}/files/library/{name}.json').stdout.decode())
    kept['songs'] = dict(reversed(l.split()) for l in sh(f'cd {HOME}/files/songs && md5sum *').splitlines())
    kept['damaged'] = [f for f in files if f.endswith('.damaged')]
    return kept
def flat(name, entries):
    """The same for every version: numbers that JSON writes in more than one way, and a mood worked out again later, do not count."""
    def one(e):
        e = dict(e)
        if 'songs' in e: e['songs'] = [one(s) for s in json.loads(e['songs'])]
        if 'song' in e: e['song'] = one(e['song'])
        e.pop('mood', None)
        if e.get('queued') is False: e.pop('queued')
        return e
    return [one(e) for e in entries]
def start(name, seconds=14):
    sh('logcat -c'); sh(f'am start -W -n {APP}/.MainActivity'); time.sleep(seconds)
    pid = sh(f'pidof {APP}').strip()
    crash = [l for l in sh('logcat -d -s AndroidRuntime:E MusicPlayer:W').splitlines() if 'AndroidRuntime' in l or 'was not' in l or 'damaged' in l]
    open(f'{OUT}/{name}.png', 'wb').write(adb('exec-out', 'screencap', '-p').stdout)
    say(bool(pid) and not crash, f'{name}: runs without a crash or a storage problem'); print('\n'.join(crash[:15]))
def stop(): sh('input keyevent HOME'); time.sleep(3); sh(f'am force-stop {APP}'); time.sleep(1)
def screen():
    for _ in range(6):
        text = sh('uiautomator dump /sdcard/u.xml >/dev/null 2>&1; cat /sdcard/u.xml; rm -f /sdcard/u.xml')
        if '<node' in text: break
    found = []
    for node in re.findall(r'<node[^>]*>', text):
        get = lambda n: html.unescape((re.search(rf' {n}="([^"]*)"', node) or [0, ''])[1])
        box = list(map(int, re.findall(r'\d+', get('bounds'))))
        found += [(w, box) for w in (get('text'), get('content-desc')) if w]
    return found
def tap(name):
    for _ in range(6):
        for test in (lambda t: t == name, lambda t: t.startswith(name)):
            for t, (a, b, c, d) in reversed(screen()):
                if test(t): sh(f'input tap {(a + c) // 2} {(b + d) // 2}'); time.sleep(2); return True
        time.sleep(1)
    print('not on the screen:', name, [t for t, _ in screen()]); return False

adb('root'); time.sleep(3); adb('wait-for-device')
sh('svc wifi disable; svc data disable')   # nothing may be fetched again: what is there has to be there
for s in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'): sh(f'settings put global {s} 0')
print(adb('install', OLD).stdout.decode().strip())
sh(f'pm grant {APP} android.permission.POST_NOTIFICATIONS')
version = lambda: re.search(r'versionName=(\S+)', sh(f'dumpsys package {APP}'))[1]
old = version()
open('/tmp/playlist.xml', 'w').write(xml()); adb('push', '/tmp/playlist.xml', '/data/local/tmp/')
sh(f'mkdir -p {HOME}/shared_prefs {HOME}/files/songs; cp /data/local/tmp/playlist.xml {HOME}/shared_prefs/')
for i in range(8):
    f = f'/tmp/testsong{i:03}.audio'
    subprocess.run(['ffmpeg', '-y', '-loglevel', 'error', '-f', 'lavfi', '-i', f'sine=frequency={220 + 40 * i}:duration={60 + i}', '-ac', '2', '-c:a', 'aac', '-f', 'mp4', f], check=True)
    adb('push', f, f'{HOME}/files/songs/')
sh(f'''echo '["old search"]' > /dev/null; echo "<map><string name=\\"recent\\">[&quot;old search&quot;]</string></map>" > {HOME}/shared_prefs/search.xml''')
owner = sh(f'stat -c %u {HOME}').strip()
sh(f'chown -R {owner}:{owner} {HOME}/shared_prefs {HOME}/files; restorecon -RF {HOME}')

# The old version is used twice, so that everything is as it leaves it.
start(f'old {old} first'); stop(); start(f'old {old} again'); stop()
before = snapshot()
json.dump(before, open(f'{OUT}/before.json', 'w'), ensure_ascii=False, indent=1)
for name in LISTS: say(flat(name, before['lists'].get(name, [])) == flat(name, data[name]) or name == 'diary', f'{old} itself kept {name} ({len(before["lists"].get(name, []))})')

print(adb('install', '-r', NEW).stdout.decode().strip())
new = version(); say(new != old, f'updated {old} to {new} in place, same key')
def compare(when):
    after = snapshot()
    json.dump(after, open(f'{OUT}/after {when}.json', 'w'), ensure_ascii=False, indent=1)
    for name in LISTS:
        a, b = flat(name, before['lists'].get(name, [])), flat(name, after['lists'].get(name, []))
        say(a == b, f'{when}: {name}, {len(a)} before and {len(b)} after')
    # An unfinished download (.part) is started again by every version, so only finished files count.
    had, has = ({f: h for f, h in kept['songs'].items() if not f.endswith('.part')} for kept in (before, after))
    say(len(had) == 8 and had == has, f'{when}: {len(has)} downloaded files, byte for byte; unfinished before: {[f for f in before["songs"] if f.endswith(".part")]}')
    for file, all in before['prefs'].items():
        lost = {k: (v, after['prefs'].get(file, {}).get(k)) for k, v in all.items() if after['prefs'].get(file, {}).get(k) != v}
        say(not lost, f'{when}: {len(all)} settings in {file}' + (f', different: {lost}' if lost else ''))
    say(after['damaged'] == [], f'{when}: nothing put aside as damaged')
compare('installed')
start(f'new {new} first', 20); stop(); compare('opened once')
start(f'new {new} again', 12); 
# On the screen too, without internet
for name in ('Skip', 'Got it', 'Not now', 'Later'):
    if any(t == name for t, _ in screen()): tap(name)
tap('Library'); time.sleep(3)
open(f'{OUT}/library.png', 'wb').write(adb('exec-out', 'screencap', '-p').stdout)
print('library:', [t for t, _ in screen()][:60])
if tap('Downloads'):
    time.sleep(2); seen = [t for t, _ in screen()]
    open(f'{OUT}/downloads.png', 'wb').write(adb('exec-out', 'screencap', '-p').stdout)
    say(any('Pāṭa' in t for t in seen), f'downloaded songs are on the screen: {[t for t in seen if "Pāṭa" in t][:8]}')
    tap('Pāṭa 0'); time.sleep(8)
    state = sh('dumpsys media_session'); playing = re.findall(r'state=PlaybackState \{state=(?:PLAYING\()?(\d+)\)?, position=(\d+)', state)
    open(f'{OUT}/playing.png', 'wb').write(adb('exec-out', 'screencap', '-p').stdout)
    say(any(s == '3' for s, _ in playing), f'a downloaded song plays without internet: {playing}')
else: say(False, 'the downloads could not be opened')
stop(); after = snapshot()
for name in ('liked', 'hidden', 'playlists', 'downloads'): say(flat(name, before['lists'][name]) == flat(name, after['lists'].get(name, [])), f'after use: {name}')
print(f'{len(bad)} problems'); [print(' -', b) for b in bad]
sys.exit(bool(bad))
