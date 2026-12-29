"""Builds release/ReplayExport-1.8.9-<version>/ and its .zip from the finished jar: make_release.py"""
import hashlib, pathlib, re, shutil, subprocess, sys, zipfile
R = pathlib.Path(__file__).resolve().parent.parent
read = lambda p: (R / p).read_text(encoding='utf8')
version = re.search(r'mod_version=(\S+)', read('gradle.properties'))[1]
helper = re.search(r'\nversion = "(.+?)"', read('blender/blender_manifest.toml'))[1]
assert f'VERSION = "{version}"' in read('src/main/java/com/replayexport189/ReplayExportMod.java'), 'mod version differs'
assert f'"version": ({helper.replace(".", ", ")})' in read('blender/setup_replay_camera.py'), 'helper version differs'
assert f'empty[MARK] = "{helper}"' in read('blender/setup_replay_camera.py'), 'version in the scene differs'
jars = list((R / 'build/libs').glob('*.jar')); assert [j.name for j in jars] == [f'replayexport-1.8.9-{version}.jar'], jars
with zipfile.ZipFile(jars[0]) as z:
    foreign = [n for n in z.namelist() if not re.match(r'(META-INF|assets|assets/replayexport189|com|com/replayexport189)(/|$)|mcmod\.info$|LICENSE', n) or n.startswith('com/') and not 'com/replayexport189/'.startswith(n) and not n.startswith('com/replayexport189/')]
    assert not foreign, foreign
    assert f'"version": "{version}"' in z.read('mcmod.info').decode()

out = R / 'release' / f'ReplayExport-1.8.9-{version}'
if out.exists(): shutil.rmtree(out)  # only ever holds what this script puts there
(out / 'minecraft').mkdir(parents=True); (out / 'blender').mkdir(); (out / 'docs/images').mkdir(parents=True)
shutil.copy2(jars[0], out / 'minecraft')
subprocess.run([sys.executable, '-I', str(R / 'tools/pack_helper.py'), str(out / f'blender/replay189_helper-{helper}.zip')], check=True, stdout=subprocess.DEVNULL)
shutil.copy2(R / 'blender/setup_replay_camera.py', out / 'blender'); shutil.copy2(R / 'LICENSE', out); shutil.copy2(R / 'README.md', out)
for d in ('Installation', 'Exporting', 'Blender', 'Known_Limitations', 'Dependencies', 'Changelog', 'File_Format', 'Release_Checklist'):
    text = read(f'docs/{d}.md'); (out / f'docs/{d}.md').write_text(text, encoding='utf8', newline='\n')
    for i in re.findall(r'\((images/[^)]+)\)', text): shutil.copy2(R / 'docs' / i, out / 'docs/images')
for i in re.findall(r'\((docs/images/[^)]+)\)', read('README.md')): shutil.copy2(R / i, out / i)
with zipfile.ZipFile(out / f'source-{version}.zip', 'w', zipfile.ZIP_DEFLATED) as z:  # the GPL asks for it
    for top in ('src', 'blender', 'tools', 'gradle', 'build.gradle', 'settings.gradle', 'gradle.properties', 'gradlew', 'gradlew.bat', 'LICENSE', 'README.md', '.gitignore', '.gitattributes'):
        p = R / top
        for f in sorted(p.rglob('*')) if p.is_dir() else [p]:
            if f.is_file() and '__pycache__' not in f.parts: z.write(f, f.relative_to(R).as_posix())
    for f in sorted((out / 'docs').rglob('*')):
        if f.is_file(): z.write(f, f.relative_to(out).as_posix())

for d in out.rglob('*.md'):  # every link inside the package must work
    for link in re.findall(r'\]\((?!https?:)([^)#]+)', d.read_text(encoding='utf8')):
        assert (d.parent / link).exists(), (d.name, link)
names = [f.relative_to(out).as_posix() for f in out.rglob('*') if f.is_file()] + zipfile.ZipFile(out / f'source-{version}.zip').namelist()
bad = [n for n in names if re.search(r'\.(mcpr|replay|blend|pyc)$|replaymod-.*\.jar|worldexport', n)]; assert not bad, bad
me = pathlib.Path.home().name.encode()
with zipfile.ZipFile(out / f'source-{version}.zip') as z: bad = [n for n in z.namelist() if me in z.read(n)]
assert not bad, ('user name in', bad)
files = sorted(f for f in out.rglob('*') if f.is_file())
(out / 'SHA256.txt').write_text(''.join(f'{hashlib.sha256(f.read_bytes()).hexdigest()}  {f.relative_to(out).as_posix()}\n' for f in files), newline='\n')
pack = pathlib.Path(shutil.make_archive(str(out), 'zip', out.parent, out.name))
print(read(out / 'SHA256.txt')); print(pack, pack.stat().st_size, 'bytes', hashlib.sha256(pack.read_bytes()).hexdigest())
