"""The camera panel, cuts during playback and undo need a real window: blender --python tools/test_first_person_window.py -- pov.replay outdir
Needs a profile with the official add-on and the packed helper installed (see test_helper.py)."""
import json, os, sys, traceback, zipfile
import bpy
a, out = sys.argv[sys.argv.index('--') + 1:]; os.makedirs(out, exist_ok=True); log = open(os.path.join(out, 'first_person_window.txt'), 'w'); bad = []
info = json.loads(zipfile.ZipFile(a).read('first_person.json'))


def check(name, ok, detail=''):
    print('PASS' if ok else 'FAIL', name, '|', detail, file=log, flush=True)
    if not ok: bad.append(name)


def shot(n): bpy.ops.wm.redraw_timer(type='DRAW_WIN_SWAP', iterations=2); bpy.ops.screen.screenshot(filepath=os.path.join(out, n))


def body():
    """faces of the own body that the open 3D view shows"""
    g = bpy.context.evaluated_depsgraph_get()
    return sum(len(p.evaluated_get(g).data.polygons) for n in info['hide'] for p in bpy.context.scene.objects[n].children_recursive if p.type == 'MESH' and not p.hide_viewport)


def steps():
    import addon_utils
    addon_utils.extensions_refresh()
    for m in ('worldexport_blender', 'replay189_helper'): addon_utils.enable('bl_ext.user_default.' + m, default_set=True)
    w = bpy.context.window_manager.windows[0]; view = next(x for x in w.screen.areas if x.type == 'VIEW_3D'); side = next(r for r in view.regions if r.type == 'UI')
    inside = lambda: bpy.context.temp_override(window=w, area=view, region=next(r for r in view.regions if r.type == 'WINDOW'))
    with inside():
        for o in list(bpy.data.objects): bpy.data.objects.remove(o)
        view.spaces.active.show_region_ui = True; yield 1
        bpy.ops.ed.undo_push(message='start'); check('buttons are off without a replay', not bpy.ops.replay189.switch_camera.poll()); yield 0.5
        bpy.ops.replay189.import_replay('EXEC_DEFAULT', True, filepath=a); yield 2
        side.active_panel_category = 'Replay'; yield 1
        shot('panel_third.png'); sc = bpy.context.scene; third = sc.camera; first = sc.objects['First-Person Camera']
        f = next(f for f in range(60, sc.frame_end, 30) if not sc.frame_set(f) and body()); sc.frame_set(f); yield 0.5
        n = body(); bpy.ops.replay189.switch_camera('EXEC_DEFAULT', True, first=True); yield 1
        check('first person hides the own body in the open view', sc.camera == first and body() == 0 and n > 0, n); shot('panel_first.png'); yield 0.5
        check('the view looks through the camera', view.spaces.active.region_3d.view_perspective == 'CAMERA')
        bpy.ops.ed.undo(); yield 1; sc = bpy.context.scene
        check('undo switches back', sc.camera.name == 'Minecraft Camera' and body() == n, (sc.camera.name, body())); bpy.ops.ed.redo(); yield 1; sc = bpy.context.scene
        check('redo switches again', sc.camera.name == 'First-Person Camera' and body() == 0, (sc.camera.name, body()))
        sc.camera = sc.objects['Minecraft Camera']; yield 1
        check('camera picked in the scene settings: the view follows', body() == n, body())
        for g in (20, 40, 60): sc.frame_set(f + g); bpy.ops.replay189.switch_camera('EXEC_DEFAULT', True, first=g != 40, cut=True)
        yield 0.5; shot('panel_cuts.png')
        check('cuts are timeline markers', [(m.frame, m.camera.name[0]) for m in sorted(sc.timeline_markers, key=lambda m: m.frame)] == [(sc.frame_start, 'M'), (f + 20, 'F'), (f + 40, 'M'), (f + 60, 'F')])
        seen = []
        def look(scene, *_): seen.append((scene.frame_current, scene.camera.name[0], body()))
        bpy.app.handlers.frame_change_post.append(look); sc.frame_set(f); sc.sync_mode = 'NONE'; bpy.ops.screen.animation_play(); yield 5
        bpy.ops.screen.animation_cancel(restore_frame=False); bpy.app.handlers.frame_change_post.remove(look)
        wrong = [s for s in seen if f <= s[0] < f + 100 and (s[1] != ('F' if f + 20 <= s[0] < f + 40 or s[0] >= f + 60 else 'M') or (s[2] > 0) != (s[1] == 'M'))]
        check('playing over the cuts never shows a wrong frame', len(seen) > 60 and not wrong, f'{len(seen)} frames, wrong {wrong[:4]}')
        sc.frame_set(f + 30); bpy.ops.replay189.switch_camera('EXEC_DEFAULT', True, first=False)
        check('switching inside a shot changes that shot only', [m.camera.name[0] for m in sorted(sc.timeline_markers, key=lambda m: m.frame)] == ['M', 'M', 'M', 'F'])
        bpy.ops.replay189.remove_cuts('EXEC_DEFAULT', True); check('cuts can be removed', not sc.timeline_markers and sc.camera.name == 'Minecraft Camera')
        bpy.ops.preferences.addon_disable(module='bl_ext.user_default.replay189_helper')
        check('disabling the helper removes panel and handlers', not hasattr(bpy.types, 'REPLAY189_PT_cameras') and not [h for hs in (bpy.app.handlers.frame_change_pre, bpy.app.handlers.depsgraph_update_post) for h in hs if 'replay189' in (h.__module__ or '')])
        bpy.ops.preferences.addon_enable(module='bl_ext.user_default.replay189_helper')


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
