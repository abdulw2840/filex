"""Uses the release build through its screen, the way a person would, and looks at what came of it with another PDF library."""
import os
import re
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

import fitz

n = 0


def adb(*a, timeout=60):
    return subprocess.run(['adb', *a], capture_output=True, timeout=timeout).stdout


def sh(cmd):
    return adb('shell', cmd).decode('utf-8', 'replace')


def shot(name):
    global n
    n += 1
    with open(f'out/{n:02d}-{name}.png', 'wb') as f:
        f.write(adb('exec-out', 'screencap', '-p'))
    print(f'  {n:02d} {name}', flush=True)


def fail(why):
    shot('failed')
    print('::error::' + why)
    print('on the screen:', [l[0] for l in screen(2)])
    sys.exit(1)


def screen(tries=8):
    """Everything on the screen that has a text or a description, with its middle and its box."""
    for _ in range(tries):
        if 'dumped' in sh('uiautomator dump /sdcard/ui.xml 2>&1').lower():
            try:
                root = ET.fromstring(adb('exec-out', 'cat', '/sdcard/ui.xml'))
            except ET.ParseError:
                continue
            out = []
            for x in root.iter('node'):
                b = [int(v) for v in re.findall(r'-?\d+', x.get('bounds', ''))]
                if len(b) == 4:
                    for t in {x.get('text', ''), x.get('content-desc', '')} - {''}:
                        out.append((t, ((b[0] + b[2]) // 2, (b[1] + b[3]) // 2), b))
            return out
        time.sleep(1)
    return []


def find(label, last=False, timeout=25, part=False):
    end = time.time() + timeout
    while True:
        l = [x for x in screen() if (label in x[0] if part else x[0] == label)]
        if l:
            return max(l, key=lambda x: x[1][1]) if last else l[0]
        if time.time() > end:
            fail(f'"{label}" is nowhere on the screen')


def tap(label, last=False, wait=1.2, part=False):
    x, y = find(label, last, part=part)[1]
    sh(f'input tap {x} {y}')
    time.sleep(wait)


def write(text):
    sh("input text '" + text.replace(' ', '%s') + "'")
    time.sleep(1)


def start(*a):
    sh('am start -W -n com.filex.app/.MainActivity ' + ' '.join(a))
    time.sleep(2)


def questions():
    """Answers what filex asks or explains the first time it's used."""
    for _ in range(6):
        l = [x for x in screen() if x[0] in ('Use recycle bin', 'Got it', 'Not now')]
        if not l:
            return
        print(f'  answered: {l[0][0]}')
        sh(f'input tap {l[0][1][0]} {l[0][1][1]}')
        time.sleep(1.5)


def turned(how):
    """The phone on its side (1) or upright (0), until the picture really has that shape."""
    for _ in range(5):
        sh(f'settings put system user_rotation {how}; cmd window user-rotation lock {how} 2>&1; wm set-user-rotation lock {how} 2>&1')
        time.sleep(3)
        w, h = struct.unpack('>II', adb('exec-out', 'screencap', '-p')[16:24])
        if (w > h) == (how == 1):
            return
    fail('the screen did not turn')


def restarts():
    """How often Android has made filex's window anew."""
    return len(re.findall(r'relaunch.*com\.filex\.app', adb('logcat', '-b', 'events', '-d').decode('utf-8', 'replace')))


languages = [' --locales de-DE', '']


def anew():
    """Another language: for that, Android makes the window anew."""
    was = restarts()
    languages.append(languages.pop(0))
    sh('cmd locale set-app-locales com.filex.app --user 0' + languages[-1])
    for _ in range(20):
        time.sleep(0.5)
        if restarts() > was:
            time.sleep(2.5)
            return
    fail('Android did not make the window anew')


def edit(name):
    sh(f'am start -W -n com.filex.app/.EditInFilex -a android.intent.action.VIEW -t text/plain -d file:///sdcard/Download/{name}')
    time.sleep(2.5)


def back_to(label):
    """Back, once more if the first one only closed the keyboard."""
    for _ in range(3):
        sh('input keyevent BACK')
        time.sleep(1.5)
        if any(x[0] == label for x in screen()):
            return
    find(label, timeout=1)


def newest(pattern):
    name = sh(f'ls -t /sdcard/FileX/PDF/ | grep -E "{pattern}" | head -1').strip()
    if not name:
        fail('nothing was saved')
    adb('pull', f'/sdcard/FileX/PDF/{name}', 'out/' + name)
    return 'out/' + name


def pixels(doc, i):
    return doc[i].get_pixmap(dpi=50, colorspace=fitz.csGRAY)


def unlike(a, i, b, k):
    """How much of a page is different, in another renderer than Android's."""
    p, q = pixels(a, i), pixels(b, k)
    if (p.width, p.height) != (q.width, q.height):
        return 1.0
    return sum(abs(x - y) > 60 for x, y in zip(p.samples, q.samples)) / len(p.samples)


original = fitz.open('paper.pdf')
count = len(original)

print('A PDF opened from another app, then changed', flush=True)
start('-a android.intent.action.VIEW -t application/pdf -d file:///sdcard/Download/paper.pdf')
find(f'Page 1 of {count}')
shot('viewer')
tap('More')
shot('menu')
tap('Live editing', wait=3)
find('Rotate page 1')
shot('live')
tap('Text')
write('Checked by hand')
shot('typing')
tap('Done')
shot('typed')
tap('Done')
tap('Sign', wait=2)
x, y = find('Sign here')[1]
for a, b in ((-200, -120), (-60, 90), (80, -90)):
    sh(f'input swipe {x + a} {y + b} {x + a + 130} {y - b} 300')
shot('signing')
tap('Put it on the page', wait=2)
shot('signed')
tap('Done')
tap('Save', wait=2)
shot('save')
tap('Save', last=True)
find('Keep editing', timeout=90)
shot('saved')
made = fitz.open(newest('^paper_edited.*pdf$'))
assert len(made) == count, len(made)
assert 'Checked by hand' in made[0].get_text(), 'the text that was written'
assert original[0].get_text().split()[:8] == made[0].get_text().split()[:8], 'the text that was there'
off = max(unlike(original, i, made, i) for i in range(1, count))
print(f'  the other pages differ by {off:.4f} at most')
assert off < 0.002, 'the other pages look different'
made[0].get_pixmap(dpi=90).save('out/saved-page-1.png')

print('Saved again, smaller', flush=True)
tap('Keep editing')
tap('Save', wait=2)
tap('Options')
tap('Smaller')
tap('Save', last=True)
find('Keep editing', timeout=120)
shot('saved-smaller')
tap('Open', wait=3)
shot('opened')
sh('input keyevent BACK')
time.sleep(2)
find('Rotate page 1')

print('And with a password', flush=True)
tap('Save', wait=2)
tap('Options')
tap('Protect with a password', wait=1.5)
tap('Password')
write('sesame')
# The keyboard covers the second field, and goes on to it.
sh('input keyevent ENTER')
time.sleep(1)
find('Repeat password')
write('sesame')
sh('input keyevent BACK')
time.sleep(1.5)
shot('password')
# With all options open, the button can be further down.
w, h = [int(v) for v in re.findall(r'\d+', sh('wm size'))[-2:]]
sh(f'input swipe {w // 2} {h * 7 // 10} {w // 2} {h * 3 // 10} 400')
time.sleep(1)
tap('Save', last=True)
find('Keep editing', timeout=120)
shot('protected')
made = fitz.open(newest('^paper_edited.*pdf$'))
assert made.needs_pass, 'it opens without the password'
assert made.authenticate('sesame'), 'the password is wrong'
assert len(made) == count and 'Checked by hand' in made[0].get_text(), 'what was protected'
tap('Keep editing')

print('Pages carried around', flush=True)
size = [int(v) for v in re.findall(r'\d+', sh('wm size'))[-2:]]
w, h = size
sh(f'input draganddrop {w // 2} {h // 2} {w - 40} {h // 2} 3500')
time.sleep(2)
shot('carried')
tap('Pages', wait=2)
shot('all-pages')
a, b = find('Page 2')[1], find('Page 7')[1]
sh(f'input draganddrop {a[0]} {a[1]} {b[0]} {b[1]} 2000')
time.sleep(1.5)
shot('moved')
tap('Back', wait=2)
tap('Read', wait=2)
sh(f'input swipe {w // 2} {h * 3 // 4} {w // 2} {h // 4} 400')
time.sleep(2)
shot('read')
tap('Edit', wait=2)

print('The phone on its side, and back', flush=True)
turned(1)
shot('sideways')
turned(0)
shot('upright')

print('A new window, with unsaved work in it', flush=True)
find('Not saved')
anew()
find('Not saved')
shot('new-window')
anew()
find('Not saved')
was = restarts()
sh('settings put system font_scale 1.3')
time.sleep(3)
find('Not saved')
shot('larger-letters')
sh('settings put system font_scale 1.0')
time.sleep(3)
assert restarts() == was, 'larger letters took a new window'

print('Text that is not saved yet', flush=True)
sh("echo 'first line' > /sdcard/Download/notes.txt; echo 'another file' > /sdcard/Download/other.txt")
edit('notes.txt')
find('notes.txt')
sh(f'input tap {w // 2} {h // 3}')
time.sleep(1)
write('typed by hand')
find('notes.txt •')
shot('text')
anew()
find('notes.txt •')
shot('text-in-a-new-window')
edit('other.txt')
find('other.txt')
shot('another-text')
back_to('notes.txt •')
print('Its folder, with that text still unsaved', flush=True)
sh('am start -W -n com.filex.app/.LocateInFilex -a android.intent.action.VIEW -t text/plain -d file:///sdcard/Download/other.txt')
time.sleep(2.5)
questions()
find('other.txt')
shot('files-in-front')
back_to('notes.txt •')
tap('Save', wait=2)
text = sh('cat /sdcard/Download/notes.txt')
assert 'typed by hand' in text and 'first line' in text, text
back_to('Not saved')

print('Unsaved work when the app is ended', flush=True)
time.sleep(3)
sh('am force-stop com.filex.app')
start('-a android.intent.action.MAIN -c android.intent.category.LAUNCHER')
time.sleep(3)
questions()
shot('home')
tap('Menu')
if not any(x[0] == 'PDF tools' for x in screen()):
    sh(f'input swipe {w // 3} {h * 3 // 4} {w // 3} {h // 3} 400')
    time.sleep(1)
shot('drawer')
tap('PDF tools', wait=2)
questions()
shot('tools')
tap('Live editing', wait=2)
find('Not saved yet')
shot('not-saved-yet')
tap('Go on', wait=4)
find('Not saved')
shot('went-on')
print('Everything did what it should')
