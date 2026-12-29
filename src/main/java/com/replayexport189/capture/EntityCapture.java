package com.replayexport189.capture;

import com.replaymod.core.mixin.MinecraftAccessor;
import com.replaymod.replay.camera.CameraEntity;
import com.replayexport189.ReplayExportMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.client.particle.EntityPickupFX;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderFireball;
import net.minecraft.client.renderer.entity.RenderFish;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.entity.RenderSnowball;
import net.minecraft.client.renderer.entity.RenderXPOrb;
import net.minecraft.client.renderer.entity.RendererLivingEntity;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityMinecartTNT;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumChatFormatting;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.FutureTask;

/**
 * Runs Minecraft's own renderer for every entity at every sample and keeps what it drew. Poses, equipment, armour,
 * capes, hurt and death animations therefore are the game's; nothing here computes a pose. {@link EntityWriter} turns
 * the result into rigs and meshes.
 */
public final class EntityCapture {
    /** Different shapes one entity may show before it counts as an effect with animated geometry. */
    private static final int MAX_SHAPES = 64;
    private static final int MAX_COLORS = 8;
    private static final Method COLOR_MULTIPLIER = ReflectionHelper.findMethod(RendererLivingEntity.class, null,
            new String[]{"getColorMultiplier", "func_77030_a"}, EntityLivingBase.class, float.class, float.class);

    private static final Field PICKED = ReflectionHelper.findField(EntityPickupFX.class, "field_174840_a");
    private static final Field PICKER = ReflectionHelper.findField(EntityPickupFX.class, "field_174843_ax");
    private static final Field PICKUP_AGE = ReflectionHelper.findField(EntityPickupFX.class, "age", "field_70594_ar");
    private static final Field PICKUP_LIFE = ReflectionHelper.findField(EntityPickupFX.class, "maxAge", "field_70593_as");
    private static final Field PICKUP_HEIGHT = ReflectionHelper.findField(EntityPickupFX.class, "field_174841_aA");

    /** What makes two draws in different samples the same object. */
    private static final class Key {
        final Object shape;
        final Draw.Surface surface;
        final LayerRenderer<?> layer;
        final boolean mirrored;
        final int occurrence;

        Key(Object shape, Draw.Surface surface, LayerRenderer<?> layer, boolean mirrored, int occurrence) {
            this.shape = shape;
            this.surface = surface;
            this.layer = layer;
            this.mirrored = mirrored;
            this.occurrence = occurrence;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Key)) return false;
            Key k = (Key) o;
            return k.shape.equals(shape) && k.surface.equals(surface) && k.layer == layer && k.mirrored == mirrored
                    && k.occurrence == occurrence;
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(new Object[]{shape, surface, System.identityHashCode(layer), mirrored, occurrence});
        }
    }

    /** One object of an entity: a model part or an item, with its matrix at every sample where it was visible. */
    static final class Piece {
        Draw first;
        boolean mirrored;
        String name;
        Samples matrices = new Samples(12);
    }

    static final class Track {
        String name;
        String type;
        boolean player;
        final Map<Key, List<Piece>> byKey = new LinkedHashMap<Key, List<Piece>>();
        final List<Piece> pieces = new ArrayList<Piece>();
        /** Per step, like the matrices. Light, tint and shadow strength are per exported sample. */
        final Samples positions = new Samples(3);
        /** Matrix the model's own parts are placed in: body rotation, death, size. */
        final Samples roots = new Samples(12);
        final TreeMap<Integer, Integer> light = new TreeMap<Integer, Integer>();
        /** r g b a laid over the entity: red when hurt, white for creepers about to explode. */
        final TreeMap<Integer, float[]> overlay = new TreeMap<Integer, float[]>();
        /** Size, height, strength. */
        final Samples shadows = new Samples(3);
        /** The same as the first-person player sees it: shadows fade with the distance from the viewer. */
        final Samples eyesShadows = new Samples(3);
        int shapes;
    }

    final Map<Object, Track> tracks = new LinkedHashMap<Object, Track>();
    /** What could not be exported, with the reason; ends up in the log. */
    public final Set<String> unsupported = new TreeSet<String>();
    public final Set<String> warnings = new TreeSet<String>();
    final DrawRecorder recorder;
    public final Lightmap lightmap;
    final int steps;
    /** Also capture things that fly to whoever picks them up. The game counts them among the particles. */
    public boolean pickups;
    private long skinWaitBudgetMs = 15000;
    public long nanos;
    /** The first-person player, and where the game would measure distances from in that view. Null without one. */
    private EntityPlayer own;
    double[] eyes;
    /** Yaw and pitch of the first-person view and of the camera, at the steps in which something turns to the viewer. */
    final Samples views = new Samples(4);
    private double[] view;

    /** @param steps capture steps per exported sample; those between two samples only refine the motion */
    public EntityCapture(Minecraft mc, float partial, int steps) throws Exception {
        this.steps = steps;
        lightmap = new Lightmap(mc, partial);
        recorder = new DrawRecorder(mc.getRenderManager(), lightmap);
    }

    public void stop() throws IllegalAccessException {
        recorder.uninstall();
    }

    /** @param own the player of the first-person camera, or null */
    public void sample(Minecraft mc, int[] origin, int tick, float partial, EntityPlayer own) throws Exception {
        List<Entity> entities = new ArrayList<Entity>(mc.theWorld.loadedEntityList);
        for (Entity e : entities) if (e instanceof AbstractClientPlayer) prepareSkin(mc, (AbstractClientPlayer) e);
        long started = System.nanoTime();
        entities.addAll(mc.theWorld.weatherEffects); // lightning
        RenderManager manager = mc.getRenderManager();
        Entity view = mc.getRenderViewEntity();
        boolean hideGui = mc.gameSettings.hideGUI, shadows = mc.gameSettings.entityShadows;
        mc.gameSettings.hideGUI = true; // no name tags
        mc.gameSettings.entityShadows = true;
        this.own = own;
        if (own != null) {
            int perspective = mc.gameSettings.thirdPersonView;
            mc.gameSettings.thirdPersonView = 0;
            manager.cacheActiveRenderInfo(mc.theWorld, mc.fontRendererObj, own, null, mc.gameSettings, partial);
            mc.gameSettings.thirdPersonView = perspective;
            eyes = new double[]{manager.viewerPosX, manager.viewerPosY, manager.viewerPosZ};
            this.view = new double[]{manager.playerViewY, manager.playerViewX, 0, 0};
        }
        manager.cacheActiveRenderInfo(mc.theWorld, mc.fontRendererObj, view, null, mc.gameSettings, partial);
        if (own != null) {
            this.view[2] = manager.playerViewY;
            this.view[3] = manager.playerViewX;
        }
        GlState.pushAll();
        GL11.glEnable(GL30.GL_RASTERIZER_DISCARD); // the renderers run, but no pixels are drawn
        mc.entityRenderer.enableLightmap();
        Set<Object> seen = new HashSet<Object>();
        try {
            for (Entity e : entities) {
                if (e instanceof CameraEntity || e.isDead) continue;
                Object key = e instanceof EntityPlayer ? e.getUniqueID() : e.getClass().getName() + ":" + e.getEntityId();
                if (!seen.add(key)) {
                    key = "copy:" + e.getEntityId();
                    seen.add(key);
                }
                sample(manager, key, e, origin, tick, partial, e.isBurning() ? 15728880 : e.getBrightnessForRender(partial));
            }
            if (pickups) for (EntityFX fx : ParticleCapture.layers(mc)[3][1]) if (fx instanceof EntityPickupFX) pickup(manager, (EntityPickupFX) fx, seen, origin, tick, partial);
        } finally {
            recorder.end();
            mc.entityRenderer.disableLightmap();
            RenderHelper.disableStandardItemLighting();
            GlStateManager.disableBlend();
            GlStateManager.enableCull();
            GlStateManager.color(1, 1, 1, 1);
            GL11.glDisable(GL30.GL_RASTERIZER_DISCARD);
            GlState.popAll();
            mc.gameSettings.hideGUI = hideGui;
            mc.gameSettings.entityShadows = shadows;
        }
        nanos += System.nanoTime() - started;
    }

    /** What somebody picks up flies to them for three more ticks, although it is not in the world any more. As EntityPickupFX draws it. */
    private void pickup(RenderManager manager, EntityPickupFX fx, Set<Object> seen, int[] origin, int tick, float partial) throws Exception {
        Entity e = (Entity) PICKED.get(fx), to = (Entity) PICKER.get(fx);
        Object key = e.getClass().getName() + ":" + e.getEntityId();
        if (!seen.add(key)) return;
        float f = (PICKUP_AGE.getInt(fx) + partial) / PICKUP_LIFE.getInt(fx);
        f *= f;
        double x = e.posX, y = e.posY, z = e.posZ, lx = e.lastTickPosX, ly = e.lastTickPosY, lz = e.lastTickPosZ;
        try {
            e.posX = e.lastTickPosX = x + (to.lastTickPosX + (to.posX - to.lastTickPosX) * partial - x) * f;
            e.posY = e.lastTickPosY = y + (to.lastTickPosY + (to.posY - to.lastTickPosY) * partial + PICKUP_HEIGHT.getFloat(fx) - y) * f;
            e.posZ = e.lastTickPosZ = z + (to.lastTickPosZ + (to.posZ - to.lastTickPosZ) * partial - z) * f;
            sample(manager, key, e, origin, tick, partial, fx.getBrightnessForRender(partial));
        } finally {
            e.posX = x;
            e.posY = y;
            e.posZ = z;
            e.lastTickPosX = lx;
            e.lastTickPosY = ly;
            e.lastTickPosZ = lz;
        }
    }

    private static String type(Entity e) {
        String s = EntityList.getEntityString(e);
        return e instanceof EntityPlayer ? "Player" : s != null ? s : e.getClass().getSimpleName().replaceAll("^Entity", "");
    }

    @SuppressWarnings("unchecked")
    private void sample(RenderManager manager, Object key, Entity e, int[] origin, int tick, float partial, int packed) throws Exception {
        String type = type(e);
        Render<Entity> render = (Render<Entity>) (Render<?>) manager.getEntityRenderObject(e);
        if (render == null) {
            unsupported.add(type + ": the game has no renderer for it");
            return;
        }
        if (e.ticksExisted == 0) { // as RenderManager.renderEntityStatic does for new entities
            e.lastTickPosX = e.posX;
            e.lastTickPosY = e.posY;
            e.lastTickPosZ = e.posZ;
        }
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.loadIdentity();
        GlStateManager.enableTexture2D();
        GlStateManager.disableBlend();
        GlStateManager.enableAlpha();
        GlStateManager.enableCull();
        GlStateManager.color(1, 1, 1, 1);
        RenderHelper.enableStandardItemLighting();
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, packed & 0xFFFF, packed >> 16 & 0xFFFF);
        FixedRandom.frame(manager, e, tick);
        double[] eyesShadow = own == null || e == own ? null : eyesShadow(manager, render, e, partial);
        recorder.begin();
        int body;
        try {
            float yaw = e.prevRotationYaw + (e.rotationYaw - e.prevRotationYaw) * partial;
            render.doRender(e, 0, 0, 0, yaw, partial);
            body = recorder.draws.size();
            recorder.layer(null);
            GlStateManager.disableBlend();
            GlStateManager.color(1, 1, 1, 1);
            render.doRenderShadowAndFire(e, 0, 0, 0, yaw, partial);
        } catch (RuntimeException x) {
            ReplayExportMod.LOGGER.error("Could not capture " + type, x);
            unsupported.add(type + ": its renderer failed (" + x + ")");
            return;
        } finally {
            recorder.end();
        }
        for (String s : recorder.skipped) unsupported.add(type + ": " + s);
        if (own != null) turning(render, body, tick);
        if (recorder.draws.isEmpty()) {
            if (!e.isInvisible() && recorder.skipped.isEmpty() && !tracks.containsKey(key))
                unsupported.add(type + ": the game's renderer drew nothing that can be exported");
            return;
        }
        boolean finite = !Double.isNaN(e.posX + e.posY + e.posZ + e.lastTickPosX + e.lastTickPosY + e.lastTickPosZ);
        for (Draw d : recorder.draws) for (double v : d.matrix) finite &= !Double.isNaN(v) && !Double.isInfinite(v);
        if (!finite) { // a fireball without a direction, for example; the game cannot show it either
            unsupported.add(type + ": the game gives it no valid position");
            return;
        }
        Track t = tracks.get(key);
        if (t == null) {
            tracks.put(key, t = new Track());
            t.player = e instanceof EntityPlayer;
            t.type = type;
            String label = t.player ? e.getName() : type;
            if (e instanceof EntityItem && ((EntityItem) e).getEntityItem() != null) label += "_" + itemName(((EntityItem) e).getEntityItem());
            if (!t.player || key instanceof String) label += "_" + e.getEntityId();
            t.name = EnumChatFormatting.getTextWithoutFormattingCodes(label).replace('.', '_').replaceAll("\\s", "_");
        }
        t.positions.put(tick, new double[]{
                e.lastTickPosX + (e.posX - e.lastTickPosX) * partial - origin[0],
                e.lastTickPosY + (e.posY - e.lastTickPosY) * partial - origin[1],
                e.lastTickPosZ + (e.posZ - e.lastTickPosZ) * partial - origin[2]});
        if (tick % steps == 0) t.light.put(tick / steps, lightmap.apply(255, 255, 255, packed & 0xFFFF, packed >> 16 & 0xFFFF));
        float[] overlay = overlay(e, render, partial);
        if (overlay != null && tick % steps == 0) t.overlay.put(tick / steps, overlay);
        if (recorder.shadow != null) t.shadows.put(tick, recorder.shadow);
        if (eyesShadow != null) t.eyesShadows.put(tick, eyesShadow);
        store(t, e, tick);
    }

    /** @return the shadow as it is in the first-person view, or null */
    private double[] eyesShadow(RenderManager manager, Render<Entity> render, Entity e, float partial) {
        double x = manager.viewerPosX, y = manager.viewerPosY, z = manager.viewerPosZ;
        recorder.begin();
        try {
            manager.viewerPosX = eyes[0];
            manager.viewerPosY = eyes[1];
            manager.viewerPosZ = eyes[2];
            render.doRenderShadowAndFire(e, 0, 0, 0, 0, partial);
        } finally {
            recorder.end();
            manager.viewerPosX = x;
            manager.viewerPosY = y;
            manager.viewerPosZ = z;
            GlStateManager.disableBlend();
            GlStateManager.color(1, 1, 1, 1);
        }
        return recorder.shadow;
    }

    /** Notes what the game turns to the viewer, which is somebody else in the first-person view. */
    private void turning(Render<?> render, int body, int tick) {
        boolean flat = render instanceof RenderSnowball || render instanceof RenderFireball || render instanceof RenderXPOrb || render instanceof RenderFish;
        boolean any = false;
        for (int i = 0; i < recorder.draws.size(); i++) {
            Draw d = recorder.draws.get(i);
            d.turning = i >= body ? 2 : flat && !d.surface.texture.equals(Draw.PLAIN) ? 1 : 0; // a fishing line is plain
            any |= d.turning > 0;
        }
        if (any) views.put(tick, view);
    }

    /** The tint RendererLivingEntity.setBrightness has just used. */
    private float[] overlay(Entity e, Render<?> render, float partial) throws Exception {
        if ((e instanceof EntityTNTPrimed || e instanceof EntityMinecartTNT) && recorder.flash != null) return recorder.flash;
        if (!(e instanceof EntityLivingBase) || !(render instanceof RendererLivingEntity)) return null;
        EntityLivingBase living = (EntityLivingBase) e;
        int color = (Integer) COLOR_MULTIPLIER.invoke(render, living, living.getBrightness(partial), partial);
        if (living.hurtTime <= 0 && living.deathTime <= 0 && color >>> 24 == 0) return null;
        FloatBuffer b = ReflectionHelper.getPrivateValue(RendererLivingEntity.class, (RendererLivingEntity<?>) render,
                "brightnessBuffer", "field_177095_g");
        return new float[]{b.get(0), b.get(1), b.get(2), b.get(3)};
    }

    private void store(Track t, Entity e, int tick) {
        Map<Key, Integer> counts = new HashMap<Key, Integer>();
        for (Draw d : recorder.draws) {
            boolean mirrored = Affine.det(d.matrix) < 0;
            Object shape = d.part != null ? d.part : d.geometry;
            if (d.part != null && d.parent == null && !t.roots.has(tick)) t.roots.put(tick, base(d));
            Key plain = new Key(shape, d.surface, d.layer, mirrored, 0);
            Integer n = counts.get(plain);
            counts.put(plain, n == null ? 1 : n + 1);
            Key key = new Key(shape, d.surface, d.layer, mirrored, n == null ? 0 : n);
            List<Piece> same = t.byKey.get(key);
            if (same == null) {
                if (d.geometry != null && ++t.shapes > MAX_SHAPES) {
                    unsupported.add(t.type + ": effect with animated geometry");
                    continue;
                }
                t.byKey.put(key, same = new ArrayList<Piece>());
            }
            Piece piece = null;
            for (Piece p : same) {
                // Polygons keep the colour they had first; parts get one object per colour (dyed armour, sheep)
                if (d.part == null || p.first.rgb == d.rgb || same.size() >= MAX_COLORS) piece = p;
            }
            if (piece == null) {
                piece = new Piece();
                piece.first = d;
                piece.mirrored = mirrored;
                piece.name = d.part == null ? stackName(e, d) : null;
                same.add(piece);
                t.pieces.add(piece);
            }
            if (mirrored) for (int i = 0; i < 3; i++) d.matrix[i * 4] = -d.matrix[i * 4];
            piece.matrices.put(tick, d.matrix);
        }
    }

    /** The part's matrix without its own rotation point and angles. */
    private static double[] base(Draw d) {
        ModelRenderer p = d.part;
        double s = 0.0625;
        double[] local = Affine.compose(new double[]{p.rotationPointX * s + p.offsetX, p.rotationPointY * s + p.offsetY,
                p.rotationPointZ * s + p.offsetZ, 1, 0, 0, 0, 1, 1, 1});
        double[] q = com.replayexport189.format.Quat.zyx(p.rotateAngleZ, p.rotateAngleY, p.rotateAngleX);
        local = Affine.mul(local, Affine.compose(new double[]{0, 0, 0, q[0], q[1], q[2], q[3], 1, 1, 1}));
        return Affine.mul(d.matrix, Affine.inverse(local));
    }

    static String itemName(ItemStack stack) {
        Object id = Item.itemRegistry.getNameForObject(stack.getItem());
        return id == null ? "item" : id.toString().replaceAll("^minecraft:", "").replaceAll("[^A-Za-z0-9_-]", "_");
    }

    /** Names the worn or held item after what it is, if the entity has one that fits. */
    private static String stackName(Entity e, Draw d) {
        if (e instanceof EntityItem && ((EntityItem) e).getEntityItem() != null) return itemName(((EntityItem) e).getEntityItem());
        if (!(e instanceof EntityLivingBase) || d.layer == null) return null;
        String layer = d.layer.getClass().getSimpleName();
        ItemStack stack = ((EntityLivingBase) e).getEquipmentInSlot(d.layer instanceof net.minecraft.client.renderer.entity.layers.LayerCustomHead ? 4 : 0);
        return stack == null ? layer : itemName(stack);
    }

    /** Skins and capes download in the background; the arm width (and so the mesh) depends on them. */
    private void prepareSkin(Minecraft mc, AbstractClientPlayer p) throws InterruptedException {
        if (p instanceof CameraEntity || tracks.containsKey(p.getUniqueID())) return;
        NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(p.getUniqueID());
        if (info == null || !info.getGameProfile().getProperties().containsKey("textures")) return;
        boolean cape = false;
        for (com.mojang.authlib.properties.Property x : info.getGameProfile().getProperties().get("textures"))
            cape |= new String(org.apache.commons.codec.binary.Base64.decodeBase64(x.getValue()), java.nio.charset.StandardCharsets.UTF_8).contains("\"CAPE\"");
        info.getLocationSkin();
        long start = System.currentTimeMillis();
        while ((!info.hasLocationSkin() || cape && info.getLocationCape() == null)
                && System.currentTimeMillis() - start < Math.min(4000, skinWaitBudgetMs)) {
            Queue<FutureTask<?>> tasks = ((MinecraftAccessor) mc).getScheduledTasks();
            synchronized (tasks) {
                while (!tasks.isEmpty()) tasks.poll().run();
            }
            Thread.sleep(10);
        }
        skinWaitBudgetMs -= System.currentTimeMillis() - start;
        if (!info.hasLocationSkin()) warnings.add("Skin of " + p.getName() + " did not load; default skin used");
        else if (cape && info.getLocationCape() == null) warnings.add("Cape of " + p.getName() + " did not load");
    }
}
