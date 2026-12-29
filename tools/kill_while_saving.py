"""Starts an export with the test client and kills it as soon as the .part file grows: kill_while_saving.py name"""
import pathlib, subprocess, sys, time
R = pathlib.Path(__file__).resolve().parent.parent; n = sys.argv[1]; d = R / 'test-data/exports' / n; d.mkdir(parents=True, exist_ok=True)
for f in d.glob('*.replay*'): f.unlink()
(d / f'{n}.replay').write_text('an older, good export')
p = subprocess.Popen([sys.executable, '-I', str(R / 'tools/launch_test_client.py'), '--game', n, '--timeout', '150', f'-Dreplayexport.auto={(R / "test-data/auto" / (n + ".json")).as_posix()}'], stdout=subprocess.DEVNULL)
t = time.time()
while time.time() - t < 150 and p.poll() is None:
    part = d / f'{n}.replay.part'
    if part.exists() and part.stat().st_size > 500000:
        subprocess.run(['taskkill', '/T', '/F', '/PID', str(p.pid)], capture_output=True); print('killed while saving, part file', part.stat().st_size, 'bytes'); break
    time.sleep(0.005)
time.sleep(1); print('folder:', {f.name: f.stat().st_size for f in d.glob('*.replay*')}, '| older export:', (d / f'{n}.replay').read_text(errors='replace')[:30])
