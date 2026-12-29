"""The particle panel in a real window, editing one particle, undo, playback: blender --python tools/test_particles_window.py -- particles.replay outdir
Needs a profile with the official add-on and the packed helper installed (see test_helper.py)."""
import os, sys, time, traceback
import bpy
a, out = sys.argv[sys.argv.index('--') + 1:]; os.makedirs(out, exist_ok=True); log = open(os.path.join(out, 'particles_window.txt'), 'w'); bad = []


def check(name, ok, detail=''):
    print('PASS' if ok else 'FAIL', name, '|', detail, file=log, flush=True)
    if not ok: bad.append(name)


def shot(n): bpy.ops.wm.redraw_timer(type='DRAW_WIN_SWAP', iterations=2); bpy.ops.screen.screenshot(filepath=os.path.join(out, n))
def types(): return [o for o in bpy.context.scene.objects if 'replay189_particles' in o and o.type == 'MESH']
def root(): return bpy.context.scene.objects['Particles']


def seen():
    g = bpy.context.evaluated_depsgraph_get(); return {o['replay189_particles']: len(o.evaluated_get(g).data.polygons) for o in types() if len(o.evaluated_get(g).data.polygons)}


def steps():
    import addon_utils
    addon_utils.extensions_refresh()
    for m in ('worldexport_blender', 'replay189_helper'): addon_utils.enable('bl_ext.user_default.' + m, default_set=True)
    w = bpy.context.window_manager.windows[0]; view = next(x for x in w.screen.areas if x.type == 'VIEW_3D'); side = next(r for r in view.regions if r.type == 'UI')
    with bpy.context.temp_override(window=w, area=view, region=next(r for r in view.regions if r.type == 'WINDOW')):
        for o in list(bpy.data.objects): bpy.data.objects.remove(o)
        view.spaces.active.show_region_ui = True; yield 1
        bpy.ops.replay189.import_replay('EXEC_DEFAULT', True, filepath=a); yield 2
        side.active_panel_category = 'Replay'; view.spaces.active.shading.type = 'MATERIAL'; view.spaces.active.region_3d.view_perspective = 'CAMERA'; sc = bpy.context.scene; yield 1
        best = max(range(sc.frame_start, sc.frame_end, max(1, (sc.frame_end - sc.frame_start) // 40)), key=lambda f: (sc.frame_set(f), len(seen()))[1]); sc.frame_set(best); yield 1; full = seen()
        check('particles are there', sum(full.values()) > 3, f'frame {best}: {full}'); shot('particles_all.png')
        def turn(key, v): root()[key] = v; root().update_tag()  # what a click on the button does
        turn('show', False); yield .5; check('all off', not seen(), seen()); shot('particles_off.png'); turn('show', True); yield .5; check('all on', seen() == full)
        kind = max(full, key=full.get); obj = next(o for o in types() if o['replay189_particles'] == kind); bpy.ops.ed.undo_push(message='start')
        check('edit button', bpy.ops.replay189.edit_particles('EXEC_DEFAULT', True, name=obj.name) == {'FINISHED'} and bpy.context.mode == 'EDIT_MESH', bpy.context.mode); yield 1; shot('particles_edit.png')
        n = len(obj.data.vertices); bpy.ops.mesh.select_all(action='SELECT'); bpy.ops.mesh.delete(type='VERT'); bpy.ops.object.mode_set(mode='OBJECT'); yield .5
        check('deleted by hand', kind not in seen() and len(seen()) == len(full) - 1); bpy.ops.ed.undo_push(message='deleted'); bpy.ops.ed.undo(); yield 1
        check('undo', seen() == full or bpy.context.mode == 'EDIT_MESH', bpy.context.mode)
        if bpy.context.mode == 'EDIT_MESH': bpy.ops.object.mode_set(mode='OBJECT'); yield .5
        obj = next(o for o in types() if o['replay189_particles'] == kind); check('all back after undo', seen() == full and len(obj.data.vertices) == n, f'{len(obj.data.vertices)} of {n}')
        bpy.ops.ed.redo(); yield 1; check('redo', kind not in seen()); bpy.ops.ed.undo(); yield 1
        if bpy.context.mode == 'EDIT_MESH': bpy.ops.object.mode_set(mode='OBJECT'); yield .5
        sc = bpy.context.scene; count = [0]; look = lambda *_: count.__setitem__(0, count[0] + 1)
        for on in (True, False):
            turn('show', on); sc.frame_set(sc.frame_start); yield .5; count[0] = 0; bpy.app.handlers.frame_change_post.append(look); t = time.time(); bpy.ops.screen.animation_play(); yield 5
            bpy.ops.screen.animation_cancel(restore_frame=False); bpy.app.handlers.frame_change_post.remove(look); rate = count[0] / (time.time() - t); check('playback with particles' if on else 'playback without', rate > 15, f'{rate:.0f} frames per second in the 3D view (scene: {sc.render.fps})')


bpy.context.preferences.view.show_splash = False
run = steps()


def tick():
    try: return next(run)
    except StopIteration: pass
    except Exception: traceback.print_exc(file=log); bad.append('error')
    print('SUMMARY', 'ALL PASSED' if not bad else bad, file=log, flush=True); os._exit(1 if bad else 0)


bpy.app.timers.register(tick, first_interval=1)
