package com.replayexport189.capture;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelWolf;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.entity.RendererLivingEntity;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Lets the exporter see every model part Minecraft draws, without changing Minecraft's code or models.
 * ModelRenderer.render reads its public childModels list right after drawing itself, while its matrix is still active.
 * The list is swapped for one with the same content that reports this moment. {@link #uninstall} puts everything back.
 */
final class ModelHooks {
    interface Listener {
        boolean active();

        void part(ModelRenderer part, ModelRenderer parent);

        /** @param layer null while the main model is drawn */
        void layer(LayerRenderer<?> layer);
    }

    private static final String[] LAYERS = {"layerRenderers", "field_177097_h"};
    private static final Field[] WOLF = {ReflectionHelper.findField(ModelWolf.class, "wolfTail", "field_78180_g"),
            ReflectionHelper.findField(ModelWolf.class, "wolfHeadMain", "field_78185_a")};

    private final Listener listener;
    private final Map<ModelRenderer, String> names = new IdentityHashMap<ModelRenderer, String>();
    private final Map<ModelRenderer, List<ModelRenderer>> children = new IdentityHashMap<ModelRenderer, List<ModelRenderer>>();
    private final Map<RendererLivingEntity<?>, List<LayerRenderer<?>>> layers =
            new IdentityHashMap<RendererLivingEntity<?>, List<LayerRenderer<?>>>();
    private final Map<ModelWolf, ModelRenderer[]> wolves = new IdentityHashMap<ModelWolf, ModelRenderer[]>();
    private final Map<Object, Boolean> visited = new IdentityHashMap<Object, Boolean>();
    private final Map<String, String> readable = new HashMap<String, String>();
    private final List<ChildList> stack = new ArrayList<ChildList>();

    ModelHooks(RenderManager manager, Listener listener) throws IOException, IllegalAccessException {
        this.listener = listener;
        BufferedReader in = new BufferedReader(new InputStreamReader(
                ModelHooks.class.getResourceAsStream("/assets/replayexport189/model_names.txt"), "UTF-8"));
        try {
            for (String line; (line = in.readLine()) != null; ) readable.put(line.split(" ")[0], line.split(" ")[1]);
        } finally {
            in.close();
        }
        visit(manager.entityRenderMap, "");
        visit(manager.getSkinMap(), "");
        visit(TileEntityRendererDispatcher.instance.mapSpecialRenderers, "");
    }

    /** The part's field name in the model class, such as bipedHead. */
    String name(ModelRenderer part) {
        String n = names.get(part);
        return n != null ? n : part.boxName != null ? part.boxName : "part";
    }

    void reset() {
        stack.clear();
    }

    private void visit(Object o, String name) throws IllegalAccessException {
        if (o == null) return;
        if (o instanceof Map) {
            for (Object v : new ArrayList<Object>(((Map<?, ?>) o).values())) visit(v, name);
        } else if (o instanceof Collection) {
            int i = 0;
            for (Object v : new ArrayList<Object>((Collection<?>) o)) visit(v, name + "_" + i++);
        } else if (o instanceof Object[]) {
            for (int i = 0; i < Array.getLength(o); i++) visit(Array.get(o, i), name + "_" + i);
        } else if (o instanceof ModelRenderer) {
            ModelRenderer part = (ModelRenderer) o;
            if (!name.startsWith("_") && !names.containsKey(part)) names.put(part, name);
            if (children.containsKey(part)) return;
            children.put(part, part.childModels);
            List<ModelRenderer> before = part.childModels;
            part.childModels = new ChildList(part, before);
            if (before != null) for (int i = 0; i < before.size(); i++) visit(before.get(i), name + "_child" + i);
        } else if (o instanceof ModelBase || o instanceof Render || o instanceof LayerRenderer
                || o instanceof TileEntitySpecialRenderer) {
            if (visited.put(o, true) != null) return;
            if (o instanceof ModelWolf) hookWolf((ModelWolf) o);
            for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (f.getType().isPrimitive() || f.getName().startsWith("this$")) continue;
                    f.setAccessible(true);
                    Object v = f.get(Modifier.isStatic(f.getModifiers()) ? null : o);
                    // boxList comes last, for parts that have no field of their own
                    if (v != null && !(o instanceof ModelBase && v == ((ModelBase) o).boxList)) {
                        String n = readable.get(f.getName());
                        visit(v, n == null ? f.getName() : n);
                    }
                }
            }
            if (o instanceof ModelBase) visit(((ModelBase) o).boxList, "");
            if (o instanceof RendererLivingEntity) hookLayers((RendererLivingEntity<?>) o);
        }
    }

    private void hookLayers(RendererLivingEntity<?> r) {
        List<LayerRenderer<?>> before = ReflectionHelper.getPrivateValue(RendererLivingEntity.class, r, LAYERS);
        layers.put(r, before);
        setLayers(r, new LayerList(before));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void setLayers(RendererLivingEntity<?> r, List<LayerRenderer<?>> list) {
        ReflectionHelper.setPrivateValue(RendererLivingEntity.class, (RendererLivingEntity) r, list, LAYERS);
    }

    /** The wolf's head and tail are the only parts drawn by renderWithRotation, which ignores childModels. */
    private void hookWolf(ModelWolf wolf) throws IllegalAccessException {
        ModelRenderer[] real = new ModelRenderer[WOLF.length];
        List<ModelRenderer> boxes = new ArrayList<ModelRenderer>(wolf.boxList);
        for (int i = 0; i < WOLF.length; i++) {
            real[i] = (ModelRenderer) WOLF[i].get(wolf);
            WOLF[i].set(wolf, reporting(wolf, real[i]));
        }
        wolf.boxList.clear();
        wolf.boxList.addAll(boxes);
        wolves.put(wolf, real);
    }

    private ModelRenderer reporting(ModelWolf wolf, ModelRenderer real) {
        ModelRenderer part = new ModelRenderer(wolf) {
            @Override
            public void renderWithRotation(float scale) {
                super.renderWithRotation(scale);
                if (!listener.active() || isHidden || !showModel) return;
                float degrees = 180F / (float) Math.PI;
                GlStateManager.pushMatrix(); // the same steps again, for the matrix
                GlStateManager.translate(rotationPointX * scale, rotationPointY * scale, rotationPointZ * scale);
                GlStateManager.rotate(rotateAngleY * degrees, 0, 1, 0);
                GlStateManager.rotate(rotateAngleX * degrees, 1, 0, 0);
                GlStateManager.rotate(rotateAngleZ * degrees, 0, 0, 1);
                listener.part(this, null);
                GlStateManager.popMatrix();
            }
        };
        part.cubeList = real.cubeList;
        part.setRotationPoint(real.rotationPointX, real.rotationPointY, real.rotationPointZ);
        part.textureWidth = real.textureWidth;
        part.textureHeight = real.textureHeight;
        return part;
    }

    void uninstall() throws IllegalAccessException {
        for (Map.Entry<ModelRenderer, List<ModelRenderer>> e : children.entrySet()) e.getKey().childModels = e.getValue();
        for (Map.Entry<RendererLivingEntity<?>, List<LayerRenderer<?>>> e : layers.entrySet()) setLayers(e.getKey(), e.getValue());
        for (Map.Entry<ModelWolf, ModelRenderer[]> e : wolves.entrySet()) {
            for (int i = 0; i < WOLF.length; i++) WOLF[i].set(e.getKey(), e.getValue()[i]);
        }
    }

    private final class ChildList extends ArrayList<ModelRenderer> {
        private final ModelRenderer owner;
        private int next;

        ChildList(ModelRenderer owner, List<ModelRenderer> content) {
            this.owner = owner;
            if (content != null) addAll(content);
        }

        /** Called by the loop header in ModelRenderer.render: once right after the part is drawn, then per child. */
        @Override
        public int size() {
            int n = super.size();
            if (!listener.active()) return n;
            if (stack.isEmpty() || stack.get(stack.size() - 1) != this) {
                listener.part(owner, stack.isEmpty() ? null : stack.get(stack.size() - 1).owner);
                next = 0;
                stack.add(this);
            }
            if (next >= n) stack.remove(stack.size() - 1);
            return n;
        }

        @Override
        public ModelRenderer get(int i) {
            next = i + 1;
            return super.get(i);
        }
    }

    private final class LayerList extends ArrayList<LayerRenderer<?>> {
        LayerList(List<LayerRenderer<?>> content) {
            super(content);
        }

        @Override
        public Iterator<LayerRenderer<?>> iterator() {
            final Iterator<LayerRenderer<?>> it = super.iterator();
            return new Iterator<LayerRenderer<?>>() {
                @Override
                public boolean hasNext() {
                    boolean more = it.hasNext();
                    if (!more) listener.layer(null);
                    return more;
                }

                @Override
                public LayerRenderer<?> next() {
                    LayerRenderer<?> l = it.next();
                    listener.layer(l);
                    return l;
                }

                @Override
                public void remove() {
                    it.remove();
                }
            };
        }
    }
}
