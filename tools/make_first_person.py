"""Synthetic recording for the first-person camera: what the real recordings lack. FOR TESTING ONLY, not real gameplay.
make_first_person.py template.mcpr out.mcpr config.json export.replay

Actor: looks straight up and down, sprints with speed II, sneaks, dives, sleeps, gets hurt, draws a bow, dies.
Visitor: leaves and comes back. Prisoner: stands in a closed room. Walker: leaves the exported area.
"""
import os
text = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'make_moving.py'), encoding='utf8').read()
exec(text.split('fill(-6, 40', 1)[0])
END = 14000
fill(-6, 40, 64, 79, -4, 22, 0)
fill(24, 27, 64, 67, 4, 7, 9)                        # a pool
W[30, 64, 5] = 26 << 4 | 10; W[30, 64, 6] = 26 << 4 | 2  # a bed, head towards -z
fill(32, 36, 64, 68, 14, 18, 1); fill(33, 35, 64, 67, 15, 17, 0)  # a closed stone room
classic = [p for p in profiles().values() if not p[2] and not p[3]]


def speed(t, e, v):
    send(t, b'\x20' + varint(e) + struct.pack('>i', 1) + string('generic.movementSpeed') + struct.pack('>d', v) + varint(0))


a = player(4, 3, 'Actor', classic[0], yaw=0); m = Mover(a, 4, 64, 3)
for i, p in enumerate((-90, -45, 0, 45, 90, 90, 30, 0)):
    m.go(200 + 150 * i, 4, 64, 3, yaw=40 * i, pitch=p)
speed(1500, a, 0.14); send(1500, b'\x1c' + varint(a) + meta(b0=8))   # sprinting with speed II
for i in range(40):
    m.go(1500 + 50 * i, 4 + 0.35 * i, 64, 3 + 0.05 * i, yaw=-90 + i, pitch=3)
speed(3500, a, 0.1); send(3500, b'\x1c' + varint(a) + meta(b0=2))    # sneaking
for i in range(30):
    m.go(3500 + 50 * i, 18 + 0.06 * i, 64, 5, yaw=-90, pitch=10)
send(5000, b'\x1c' + varint(a) + meta(b0=0))
for i in range(30):                                                  # under water and out again
    m.go(5000 + 50 * i, 20 + 0.3 * i, 64, 6, yaw=-90, pitch=-10 + i)
send(6700, b'\x0a' + varint(a) + position(30, 64, 5))                # to bed, and up again
send(8200, b'\x0b' + varint(a) + b'\2')
m.go(8250, 31.5, 64, 9, yaw=120)
for t in (8600, 9150, 9700):
    send(t, b'\x1a' + struct.pack('>ib', a, 2))                      # hurt
equip(a, t=10200, hand=item(261)); send(10250, b'\x1c' + varint(a) + meta(b0=16))  # draws a bow
send(11600, b'\x1c' + varint(a) + meta(b0=0)); send(12200, b'\x1c' + varint(a) + meta(f6=0.0)); send(12200, b'\x1a' + struct.pack('>ib', a, 3))

v = player(8, 12, 'Visitor', classic[1], yaw=90); mv = Mover(v, 8, 64, 12)
for i in range(60):
    mv.go(500 + 50 * i, 8 - 0.1 * i, 64, 12, yaw=90 + 3 * i)
send(4000, b'\x13' + varint(1) + varint(v))
next_id[0] = (keep := next_id[0]) and v - 1; player(12, 14, 'Visitor', classic[1], yaw=-60, t=7000); next_id[0] = keep
mv.at = [12 * 32, 64 * 32, 14 * 32]
for i in range(60):
    mv.go(7500 + 50 * i, 12 + 0.1 * i, 64, 14, yaw=-60 - 2 * i)
player(34.5, 16.5, 'Prisoner', classic[2], yaw=30)
w = player(2, 18, 'Walker', classic[3], yaw=90); mw = Mover(w, 2, 64, 18)
for i in range(200):
    mw.go(500 + 50 * i, 2 - 0.2 * i, 66, 18, yaw=90)

z = -20
exec('torch = (18' + rest.split('\ntorch = (18', 1)[1].split('\npath = []', 1)[0].replace("end = 2000 * ROWS + 1000", "end = END + 2000").replace('SYNTHETIC CHARACTER TEST', 'SYNTHETIC FIRST-PERSON TEST'))
path = [{'at': 0, 'replayTime': 100, 'x': 10, 'y': 73, 'z': 30, 'yaw': 180, 'pitch': 28, 'roll': 0},
        {'at': END - 1000, 'replayTime': END - 900, 'x': 26, 'y': 72, 'z': 28, 'yaw': 190, 'pitch': 26, 'roll': 8}]
json.dump({'replay': target, 'out': export, 'radius': 1, 'screenshots': [], 'path': path}, open(config, 'w'), indent=1)
print('packets', len(out), 'ids', a, v, w, 'last', END)
