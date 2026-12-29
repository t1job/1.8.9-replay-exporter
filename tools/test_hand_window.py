"""The switches for arms and items in the camera panel of a real window: blender --python tools/test_hand_window.py -- hand.replay skin.png outdir
Needs a profile with the official add-on and the packed helper installed (see test_helper.py). The arm has to be there before the first item."""
import json, os, sys, traceback, zipfile
import bpy
a, skin, out = sys.argv[sys.argv.index('--') + 1:]; os.makedirs(out, exist_ok=True); log = open(os.path.join(out, 'hand_window.txt'), 'w'); bad = []


def check(name, ok, detail=''):
    print('PASS' if ok else 'FAIL', name, '|', detail, file=log, flush=True)
    if not ok: bad.append(name)


def shot(n): bpy.ops.wm.redraw_timer(type='DRAW_WIN_SWAP', iterations=2); bpy.ops.screen.screenshot(filepath=os.path.join(out, n))


def seen():
    g = bpy.context.evaluated_depsgraph_get()
    return sorted(o.name for o in bpy.context.scene.objects if o.parent and o.parent.name == 'First-Person Hand' and not o.hide_viewport and len(o.evaluated_get(g).data.polygons))


def steps():
    import addon_utils
    addon_utils.extensions_refresh()
    for m in ('worldexport_blender', 'replay189_helper'): addon_utils.enable('bl_ext.user_default.' + m, default_set=True)
    w = bpy.context.window_manager.windows[0]; view = next(x for x in w.screen.areas if x.type == 'VIEW_3D'); side = next(r for r in view.regions if r.type == 'UI')
    with bpy.context.temp_override(window=w, area=view, region=next(r for r in view.regions if r.type == 'WINDOW')):
        for o in list(bpy.data.objects): bpy.data.objects.remove(o)
        view.spaces.active.show_region_ui = True; yield 1
        bpy.ops.replay189.import_replay('EXEC_DEFAULT', True, filepath=a); yield 2
        side.active_panel_category = 'Replay'; view.spaces.active.shading.type = 'MATERIAL'; sc = bpy.context.scene; first = sc.objects['First-Person Camera']; yield 1
        item = next(o for o in sc.objects if o.name.startswith('Held ')); arm = sc.objects['First-Person Right Arm']; frames = range(sc.frame_start, sc.frame_end, 5); at = {}
        for f in frames:
            sc.frame_set(f)
            for o in (item, arm): at.setdefault(o.name, []).extend([f] * (not o.hide_viewport))
        held_at = at[item.name][len(at[item.name]) // 2]; sc.frame_set(at[arm.name][len(at[arm.name]) // 3]); yield 0.5
        check('third person shows no hand', not seen(), seen()); bpy.ops.replay189.switch_camera('EXEC_DEFAULT', True, first=True); yield 1
        arms = seen(); check('first person shows the arm', arms == ['First-Person Right Arm', 'First-Person Right Sleeve'], arms); shot('hand_arm.png')
        def toggle(kind, on): first[f'replay189_show_{kind}'] = on; first.update_tag()  # what a click on the button does
        toggle('sleeves', False); yield 0.5; check('sleeve off', seen() == arms[:1], seen()); toggle('sleeves', True); toggle('arms', False); yield 0.5; check('arms off takes the sleeve along', not seen(), seen()); toggle('arms', True); yield 0.5
        check('arms on', seen() == arms); bpy.ops.ed.undo_push(message='x')
        check('own skin', bpy.ops.replay189.arm_skin('EXEC_DEFAULT', True, filepath=skin) == {'FINISHED'}); yield 1; shot('hand_skin.png'); node = lambda: bpy.context.scene.objects['First-Person Right Arm'].material_slots[0].material.node_tree.nodes['Picture'].image.name
        name = node(); bpy.ops.ed.undo(); yield 1; check('undo brings the old skin back', node() != name, (name, node())); bpy.ops.ed.redo(); yield 1; check('redo', node() == name); sc = bpy.context.scene; first = sc.objects['First-Person Camera']
        bpy.ops.replay189.arm_skin('EXEC_DEFAULT', True, reset=True); check('skin of the recording', node() != name)
        f = held_at; sc.frame_set(f); yield 1; held = seen(); check('the item', len(held) == 1 and held[0].startswith('Held '), held); shot('hand_item.png')
        first['replay189_show_items'] = False; first.update_tag(); yield 0.5; check('items off', not seen(), seen()); first['replay189_show_items'] = True; first.update_tag(); yield 0.5; check('items on', seen() == held)
        wrong = []; count = [0]
        def look(scene, *_):
            count[0] += 1; s = seen()
            if bool(s) != any(not o.hide_viewport for o in scene.objects if o.parent and o.parent.name == 'First-Person Hand'): wrong.append(scene.frame_current)
        bpy.app.handlers.frame_change_post.append(look); sc.frame_set(sc.frame_start); bpy.ops.screen.animation_play(); yield 4
        bpy.ops.screen.animation_cancel(restore_frame=False); bpy.app.handlers.frame_change_post.remove(look); check('playback', count[0] > 60 and not wrong, f'{count[0]} frames in 4 s, wrong {wrong[:5]}')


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
