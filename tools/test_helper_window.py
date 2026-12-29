"""Undo, the menu, the 3D view and the Text Editor route need a real window: blender --python tools/test_helper_window.py -- a.replay outdir
Run after test_helper.py in the same profile (both add-ons installed). Also measures how fast the window plays."""
import os, sys, time, traceback
import bpy
a, out = sys.argv[sys.argv.index('--') + 1:]; os.makedirs(out, exist_ok=True); log = open(os.path.join(out, 'window.txt'), 'w')
here = os.path.dirname(os.path.abspath(__file__)); bad = []


def check(name, ok, info=''):
    print('PASS' if ok else 'FAIL', name, '|', info, file=log, flush=True)
    if not ok: bad.append(name)


def shot(n): bpy.ops.wm.redraw_timer(type='DRAW_WIN_SWAP', iterations=2); bpy.ops.screen.screenshot(filepath=os.path.join(out, n))


def steps():
    w = bpy.context.window_manager.windows[0]
    view = lambda: next(x for x in w.screen.areas if x.type == 'VIEW_3D')
    import addon_utils
    addon_utils.extensions_refresh()
    for m in ('worldexport_blender', 'replay189_helper'): addon_utils.enable('bl_ext.user_default.' + m, default_set=True)
    with bpy.context.temp_override(window=w):
        for o in list(bpy.data.objects): bpy.data.objects.remove(o)
        bpy.ops.ed.undo_push(message='start'); yield 0.5
        bpy.ops.replay189.import_replay('EXEC_DEFAULT', True, filepath=a); yield 1
        sc = bpy.context.scene
        check('import in a window', bool(sc.camera), f'{len(sc.objects)} objects')
        s = view().spaces.active
        check('view looks through the camera with materials', s.region_3d.view_perspective == 'CAMERA' and s.shading.type == 'MATERIAL')
        sc.frame_set(301); yield 6
        lit = [o for o in sc.objects if 'mc_light' in o]; graph = bpy.context.evaluated_depsgraph_get()
        same = [o.name for o in lit if 'mc_light' in o.evaluated_get(graph) and list(o['mc_light']) == list(o.evaluated_get(graph)['mc_light'])]
        check('the open view knows the light of every character', lit and len(same) == len(lit), f'{len(same)} of {len(lit)}')
        shot('window.png'); yield 0.5
        bpy.ops.wm.call_menu(name='TOPBAR_MT_file_import'); yield 1
        shot('menu.png'); yield 0.5
        shown = []; count = lambda *_: shown.append(time.time()); bpy.app.handlers.frame_change_post.append(count)
        sc.sync_mode = 'NONE'; sc.frame_set(sc.frame_start); bpy.ops.screen.animation_play(); yield 8
        bpy.ops.screen.animation_cancel(restore_frame=False); bpy.app.handlers.frame_change_post.remove(count)
        late = [t for t in shown if t > shown[0] + 3]
        check('plays in the window', len(late) > 10, f'{(len(late) - 1) / (late[-1] - late[0]):.0f} frames per second of {sc.render.fps}, Material Preview, {bpy.context.window.width} x {bpy.context.window.height} window')
        n = len(sc.objects); bpy.ops.ed.undo(); yield 1
        check('undo removes the whole import', not bpy.context.scene.objects, f'{n} -> {len(bpy.context.scene.objects)}')
        bpy.ops.ed.redo(); yield 1
        check('redo brings it back', len(bpy.context.scene.objects) == n and bool(bpy.context.scene.camera)); 
        bpy.ops.ed.undo(); yield 1
        bpy.context.scene.render.fps = 60; bpy.ops.worldexport.import_replay(filepath=a); yield 1
        bpy.ops.preferences.addon_disable(module='bl_ext.user_default.replay189_helper')
        t = bpy.data.texts.load(os.path.join(here, '..', 'blender', 'setup_replay_camera.py')); area = view(); area.type = 'TEXT_EDITOR'; area.spaces.active.text = t; yield 1
        windows = len(bpy.context.window_manager.windows)
        with bpy.context.temp_override(window=w, area=area, region=next(r for r in area.regions if r.type == 'WINDOW')): bpy.ops.text.run_script()
        yield 1.5
        check('Run Script opens the file picker', len(bpy.context.window_manager.windows) > windows or any(x.type == 'FILE_BROWSER' for x in w.screen.areas))
        bpy.ops.replay189.setup_camera(filepath=a); check('script sets the scene up', bool(bpy.context.scene.camera))


bpy.context.preferences.view.show_splash = False
run = steps()


def tick():
    try:
        return next(run)
    except StopIteration:
        pass
    except Exception:
        traceback.print_exc(file=log); bad.append('error')
    print('SUMMARY', 'ALL PASSED' if not bad else bad, file=log, flush=True); os._exit(1 if bad else 0)


bpy.app.timers.register(tick, first_interval=1)
