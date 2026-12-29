"""Launch the installed Forge 1.8.9 with an isolated game directory (test-data/game).

Uses the launcher's own jars read-only and an offline test name; no account data is read.
Usage: launch_test_client.py [--game NAME] [--timeout SEC] [--heap 3G] [--until REGEX] [-Dkey=value ...]
--until stops the client it started as soon as a log line matches (success).
"""
import ctypes, json, os, pathlib, re, shutil, subprocess, sys, time, zipfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
MC = pathlib.Path(os.environ['APPDATA']) / '.minecraft'
FORGE = '1.8.9-forge1.8.9-11.15.1.2318-1.8.9'
GAME = ROOT / 'test-data' / 'game'
JAVA = next((ROOT / '.tools').glob('jdk8*')) / 'bin' / 'java.exe'


def allowed(lib):
    ok = not lib.get('rules')
    for r in lib.get('rules', []):
        if r.get('os', {}).get('name', 'windows') == 'windows':
            ok = r['action'] == 'allow'
    return ok


class Memory(ctypes.Structure):
    _fields_ = [('cb', ctypes.c_ulong), ('faults', ctypes.c_ulong)] + [(n, ctypes.c_size_t) for n in (
        'PeakWorkingSetSize', 'WorkingSetSize', 'a', 'b', 'c', 'd', 'PagefileUsage', 'PeakPagefileUsage')]


def peak_memory(process):
    m = Memory(); m.cb = ctypes.sizeof(m)
    ctypes.windll.kernel32.K32GetProcessMemoryInfo(ctypes.c_void_p(int(process._handle)), ctypes.byref(m), m.cb)
    return m.PeakWorkingSetSize >> 20, m.PeakPagefileUsage >> 20


def maven_path(name):
    g, a, v, *c = name.split(':')
    return f"{g.replace('.', '/')}/{a}/{v}/{a}-{v}{'-' + c[0] if c else ''}.jar"


def main():
    global GAME
    args = sys.argv[1:]
    if '--game' in args:  # separate folder, so several clients can run at once
        i = args.index('--game'); GAME = ROOT / 'test-data' / ('game-' + args[i + 1]); del args[i:i + 2]
    timeout = 150
    if '--timeout' in args:
        i = args.index('--timeout'); timeout = int(args[i + 1]); del args[i:i + 2]
    heap = '3G'
    if '--heap' in args:
        i = args.index('--heap'); heap = args[i + 1]; del args[i:i + 2]
    until = None
    if '--until' in args:
        i = args.index('--until'); until = re.compile(args[i + 1]); del args[i:i + 2]
    load = lambda v: json.loads((MC / 'versions' / v / f'{v}.json').read_text())
    forge, vanilla = load(FORGE), load('1.8.9')
    natives = GAME / 'natives'; natives.mkdir(parents=True, exist_ok=True)
    cp, seen, missing = [], set(), []
    for lib in forge['libraries'] + vanilla['libraries']:
        if not allowed(lib) or lib.get('clientreq') is False:
            continue
        nat = lib.get('natives', {}).get('windows')
        if nat:
            nat = nat.replace('${arch}', '64')
            p = MC / 'libraries' / lib['downloads']['classifiers'][nat]['path']
            with zipfile.ZipFile(p) as z:
                for n in z.namelist():
                    if n.endswith('.dll') and not (natives / n).exists():
                        z.extract(n, natives)
            if 'artifact' not in lib['downloads']:
                continue
        key = ':'.join(lib['name'].split(':')[:2])
        if key in seen:
            continue
        seen.add(key)
        p = MC / 'libraries' / maven_path(lib['name'])
        (cp if p.exists() else missing).append(str(p))
    if missing:
        print('missing libraries:', *missing, sep='\n  ')
    cp.append(str(MC / 'versions' / FORGE / f'{FORGE}.jar'))
    mods = GAME / 'mods'; mods.mkdir(exist_ok=True)
    for f in mods.glob('*.jar'):
        f.unlink()
    jars = [j for j in (ROOT / 'build/libs').glob('replayexport-*.jar') if 'sources' not in j.name and 'dev' not in j.name]
    if os.environ.get('MOD_JAR'): jars = [pathlib.Path(os.environ['MOD_JAR'])]   # another build, such as a release
    for j in jars + list((ROOT / 'libs').glob('replaymod-*.jar')):
        shutil.copy2(j, mods)
    if os.environ.get('WITHOUT_CORE'):   # the mod as if Forge had not loaded its core plugin
        for j in mods.glob('replayexport-*.jar'):
            with zipfile.ZipFile(j) as z: files = [(i, z.read(i)) for i in z.infolist() if i.filename != 'META-INF/MANIFEST.MF']
            with zipfile.ZipFile(j, 'w', zipfile.ZIP_DEFLATED) as z: [z.writestr(i, d) for i, d in files]
    opt = GAME / 'options.txt'
    if not opt.exists():
        opt.write_text('soundCategory_master:0.0\npauseOnLostFocus:false\nrenderDistance:12\nsnooperEnabled:false\nenableVsync:false\nmaxFps:260\n')
    cmd = [str(JAVA), f'-Xmx{heap}', f'-Xloggc:{GAME}/gc.log', f'-Djava.library.path={natives}', *args, '-cp', ';'.join(cp), forge['mainClass'],
           '--username', 'ExportTest', '--version', FORGE, '--gameDir', str(GAME), '--assetsDir', str(MC / 'assets'),
           '--assetIndex', vanilla['assetIndex']['id'], '--uuid', '0' * 32, '--accessToken', '0', '--userProperties', '{}',
           '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker']
    t = time.time()
    with open(GAME / 'client.log', 'w', encoding='utf8') as log:
        p = subprocess.Popen(cmd, cwd=GAME, stdout=log, stderr=subprocess.STDOUT)
        code, peak = None, (0, 0)
        while code is None:
            time.sleep(0.5)
            peak = max(peak, peak_memory(p))
            code = p.poll()
            if code is None and until and until.search((GAME / 'client.log').read_text('utf8', 'replace')):
                p.kill(); p.wait(); code = 0
            elif code is None and (GAME / 'client.log').stat().st_size > 20_000_000:
                p.kill(); p.wait(); code = 'stopped, it logs errors without end'
            elif code is None and time.time() - t > timeout:
                p.kill(); p.wait(); code = 'timeout'
    used = [int(k) for k in re.findall(r'->(\d+)K\(\d+K\), [\d.]+ secs', (GAME / 'gc.log').read_text('utf8', 'replace'))]
    print(f'client exit: {code} after {time.time() - t:.0f}s, peak memory {peak[0]} MB, committed {peak[1]} MB, '
          f'Java heap after GC at most {max(used, default=0) // 1024} MB of {heap}')
    sys.exit(0 if code == 0 else 1)


main()
