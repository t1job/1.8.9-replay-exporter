"""Packs the Blender helper as an extension: pack_helper.py out.zip"""
import pathlib, sys, zipfile
R = pathlib.Path(__file__).resolve().parent.parent
with zipfile.ZipFile(sys.argv[1], 'w', zipfile.ZIP_DEFLATED) as z:
    for name, src in (('blender_manifest.toml', 'blender/blender_manifest.toml'), ('__init__.py', 'blender/setup_replay_camera.py'), ('LICENSE', 'LICENSE')):
        z.write(R / src, name)
print(sys.argv[1])
