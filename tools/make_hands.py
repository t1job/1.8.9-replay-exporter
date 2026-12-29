"""Synthetic recording for first-person arms and items: what the real recordings lack. FOR TESTING ONLY, not real gameplay.
make_hands.py template.mcpr out.mcpr [bare]   prints the players' entity ids; the test setups come from make_hand_tests.py

Slim (narrow arms) uses one item after the other, 1.5 s each; Wide (classic arms) runs, jumps, swings and switches.
bare: Wide has switched the outer layer of the right sleeve off, and on again at 27 s.
"""
import math, os, sys
BARE = sys.argv[3:] == ['bare']
sys.argv = [sys.argv[0], sys.argv[1], sys.argv[2], os.devnull, '']
text = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'make_moving.py'), encoding='utf8').read()
exec(text.split('fill(-6, 40', 1)[0])
fill(-6, 40, 64, 79, -4, 22, 0)
fill(28, 31, 64, 67, 4, 7, 9)   # a pool
all_skins = list(profiles().values()); slim = [p for p in all_skins if p[2]]; wide = [p for p in all_skins if not p[2]]
s = player(8, 9, 'Slim', slim[0], yaw=150); ms = Mover(s, 8, 64, 9)
use = lambda e, t, on: send(t, b'\x1c' + varint(e) + meta(b0=16 if on else 0))
swing = lambda e, t: send(t, b'\x0b' + varint(e) + b'\0')
hold = lambda t, i, **k: equip(s, t=t, hand=item(i, **k))
STAGES = []


def stage(name, i, **k):
    t = 500 + 1500 * len(STAGES); STAGES.append((name, t)); hold(t, i, **k); return t


t = stage('sword', 276); [swing(s, t + 500 + 300 * n) for n in range(3)]
t = stage('blocking', 276, nbt=ENCHANT); use(s, t + 500, 1); swing(s, t + 800); use(s, t + 1300, 0)
t = stage('eating', 364); use(s, t + 200, 1); use(s, t + 1450, 0)
t = stage('drinking', 373, damage=8193); use(s, t + 200, 1); use(s, t + 1450, 0)
t = stage('bow', 261); use(s, t + 200, 1); use(s, t + 1400, 0)
t = stage('enchanted_bow', 261, nbt=ENCHANT); use(s, t + 200, 1); use(s, t + 1400, 0)
t = stage('golden_apple', 322, damage=1); use(s, t + 300, 1); use(s, t + 1400, 0)
t = stage('grass', 2); swing(s, t + 700)
stage('glass', 20); stage('chest', 54); stage('torch', 50); stage('stained_glass', 160, damage=14); stage('skull', 397, damage=2)
stage('banner', 425, damage=4); stage('compass', 345); stage('clock', 347); stage('leather', 299, nbt=dye(0x3366CC)); stage('sea_lantern', 169)
t = stage('rod', 346)
hook = thing(90, 6, 65, 5, data=s, v=(-.1, .1, -.2), t=t + 500); send(t + 1400, b'\x13' + varint(1) + varint(hook))
t = stage('map', 358, damage=3); swing(s, t + 900)
draw = lambda n: bytes((((x // 16 + y // 16 + n) % 13 + 1) * 4 + (x + y) % 4) for y in range(128) for x in range(128))
for n in range(4):
    icons = bytes([0 << 4 | n * 3, 20 + 10 * n, 256 - 30 + 5 * n]) + bytes([4 << 4 | 8, 40, 30])
    send(t - 400 + 500 * n, b'\x34' + varint(3) + b'\1' + varint(2) + icons + bytes([128, 128, 0, 0]) + varint(16384) + draw(n))
t = stage('fire', 0); equip(s, t=t, hand=struct.pack('>h', -1)); send(t + 300, b'\x1c' + varint(s) + meta(b0=1)); send(t + 1000, b'\x1c' + varint(s) + meta(b0=0)); swing(s, t + 400)
t = stage('hurt', 276); send(t + 400, b'\x1a' + struct.pack('>ib', s, 2)); swing(s, t + 500)
END = 500 + 1500 * len(STAGES) + 500
for t in range(100, END, 50):   # looks around, up and down, all the time
    a = t / 1000; ms.go(t, 8 + 1.5 * math.sin(a * .9), 64, 9 + 1.2 * math.cos(a * .7), yaw=150 + 100 * math.sin(a * .8), pitch=50 * math.sin(a * 1.3))

w = player(4, 3, 'Wide', wide[0], yaw=-90); mw = Mover(w, 4, 64, 3); LAYERS = lambda t, bits: send(t, b'\x1c' + varint(w) + meta(b10=bits))
if BARE: LAYERS(60, 0x77); LAYERS(27000, 0x7f)
ITEMS = (0, 267, 0, 1, 268, 0, 258, 0)
for n in range(END // 1700):
    i = ITEMS[n % 8]; t = 700 + 1700 * n; equip(w, t=t, hand=item(i) if i else struct.pack('>h', -1)); swing(w, t + 600); swing(w, t + 850)
for t in range(100, END, 50):   # a lap: runs, jumps over the straight parts, goes through the pool
    a = t / 1000 * (.55 if t < END / 2 else .3); x, z_ = 19 + 13 * math.cos(a), 9 + 7 * math.sin(a); high = max(0, math.sin(t / 1000 * 3.2)) * 1.2 if int(t / 2500) % 2 else 0
    mw.go(t, x, 64 + high, z_, yaw=math.degrees(a), pitch=15 * math.sin(a * 2.3))
    if t % 5000 == 100: send(t, b'\x1c' + varint(w) + meta(b0=8 if t < END / 2 else 0))

z = -20
exec('torch = (18' + rest.split('\ntorch = (18', 1)[1].split('\npath = []', 1)[0].replace("end = 2000 * ROWS + 1000", "end = END + 2000").replace('SYNTHETIC CHARACTER TEST', 'SYNTHETIC HAND TEST'))
print('Slim', s, 'Wide', w, 'end', END); print(' '.join(f'{n}={t}' for n, t in STAGES))
