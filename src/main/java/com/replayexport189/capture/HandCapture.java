package com.replayexport189.capture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.replayexport189.format.HandFile;
import com.replayexport189.format.ReplayArchive;
import com.replaymod.replay.ReplayModReplay;
import com.replaymod.replay.camera.CameraEntity;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.model.ModelPlayer;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.ItemRenderer;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.entity.RenderPlayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureClock;
import net.minecraft.client.renderer.texture.TextureCompass;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MathHelper;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

/**
 * Captures the arm and the held item one player sees. The game's own first-person renderer draws them, with an equip
 * animation and arm sway of its own for this view, and {@link DrawRecorder} notes what was drawn where. For that moment
 * the camera entity stands in for the player, as when spectating in ReplayMod; everything is put back afterwards.
 */
final class HandCapture {
    private static final Method SWAY = ReflectionHelper.findMethod(CameraEntity.class, null, new String[]{"updateArmYawAndPitch"});
    private static final Method WRAP = ReflectionHelper.findMethod(CameraEntity.class, null, new String[]{"wrapArmYaw"});
    private static final Method HURT = ReflectionHelper.findMethod(EntityRenderer.class, null,
            new String[]{"hurtCameraEffect", "func_78482_e"}, float.class);
    private static final Method BOB = ReflectionHelper.findMethod(EntityRenderer.class, null,
            new String[]{"setupViewBobbing", "func_78475_f"}, float.class);
    private static final Field STACK = ReflectionHelper.findField(ItemRenderer.class, "itemToRender", "field_78453_b");
    private static final Field EQUIPPED = ReflectionHelper.findField(ItemRenderer.class, "equippedProgress", "field_78454_c");
    private static final Field LAST_EQUIPPED = ReflectionHelper.findField(ItemRenderer.class, "prevEquippedProgress", "field_78451_d");
    private static final Field SLOT = ReflectionHelper.findField(ItemRenderer.class, "equippedItemSlot", "field_78450_g");
    private static final Field IN_USE = ReflectionHelper.findField(EntityPlayer.class, "itemInUse", "field_71074_e");
    private static final Field IN_USE_COUNT = ReflectionHelper.findField(EntityPlayer.class, "itemInUseCount", "field_71072_f");
    private static final Field FRAME = ReflectionHelper.findField(TextureAtlasSprite.class, "frameCounter", "field_110973_g");
    private static final Field ANIMATION = ReflectionHelper.findField(TextureAtlasSprite.class, "animationMetadata", "field_110982_k");
    /** Blender cannot show pictures of any height; 128 maps are 16384 pixels. */
    private static final int MAX_FRAMES = 128;
    private static final String[][] ARMS = {{"bipedRightArm", "right", "arm"}, {"bipedRightArmwear", "right", "sleeve"},
            {"bipedLeftArm", "left", "arm"}, {"bipedLeftArmwear", "left", "sleeve"}};

    /** A picture that pieces use, with the frame shown at each step if it moves. */
    private static final class Picture {
        String file;
        TextureAtlasSprite sprite;
        final List<int[]> frames = new ArrayList<int[]>();
        int width, height;
        final List<int[]> changes = new ArrayList<int[]>();

        void show(int step, int frame) {
            if (changes.isEmpty() || changes.get(changes.size() - 1)[1] != frame) changes.add(new int[]{step, frame});
        }
    }

    private static final class Piece {
        String name, side, kind;
        Draw first;
        boolean cull, worn = true;
        final Samples matrices = new Samples(12);
        /** Animated pictures on it. */
        final List<Picture> moving = new ArrayList<Picture>();
    }

    private final boolean arms, items;
    private ItemRenderer renderer;
    private float yaw, pitch, lastYaw, lastPitch;
    private double needle, needleSpeed;
    private int needleFrame;
    private final Random random = new Random(0);

    private final Map<Object, Piece> pieces = new LinkedHashMap<Object, Piece>();
    private final Map<String, Picture> pictures = new LinkedHashMap<String, Picture>();
    /** Per step: field of view of the hand, light, replay time. */
    private final List<double[]> rows = new ArrayList<double[]>();
    final Set<String> unsupported = new TreeSet<String>();
    /** Steps in which the game would have laid something over the whole view. */
    int underWater, burning, insideBlock;
    long nanos;

    HandCapture(boolean arms, boolean items, double ticksPerStep) {
        this.arms = arms;
        this.items = items;
        this.ticksPerStep = ticksPerStep;
    }

    private interface Look {
        void run() throws Exception;
    }

    /** Lets the camera entity, through which the game draws the hand, be this player for a moment. */
    private void standIn(Minecraft mc, EntityPlayer p, Look look) throws Exception {
        EntityPlayerSP c = mc.thePlayer;
        double[] at = {c.posX, c.posY, c.posZ, c.prevPosX, c.prevPosY, c.prevPosZ, c.lastTickPosX, c.lastTickPosY, c.lastTickPosZ};
        float[] turn = {c.rotationYaw, c.rotationPitch, c.prevRotationYaw, c.prevRotationPitch,
                c.renderArmYaw, c.renderArmPitch, c.prevRenderArmYaw, c.prevRenderArmPitch};
        net.minecraft.entity.player.InventoryPlayer inventory = c.inventory;
        Object inUse = IN_USE.get(c);
        int count = IN_USE_COUNT.getInt(c);
        net.minecraft.entity.projectile.EntityFishHook hook = c.fishEntity;
        try {
            place(c, new double[]{p.posX, p.posY, p.posZ, p.prevPosX, p.prevPosY, p.prevPosZ, p.lastTickPosX, p.lastTickPosY, p.lastTickPosZ},
                    new float[]{p.rotationYaw, p.rotationPitch, p.prevRotationYaw, p.prevRotationPitch, yaw, pitch, lastYaw, lastPitch});
            c.inventory = p.inventory;
            IN_USE.set(c, IN_USE.get(p));
            IN_USE_COUNT.setInt(c, IN_USE_COUNT.getInt(p));
            c.fishEntity = p.fishEntity; // a cast fishing rod looks different; ReplayMod itself forgets this
            look.run();
            yaw = c.renderArmYaw;
            pitch = c.renderArmPitch;
            lastYaw = c.prevRenderArmYaw;
            lastPitch = c.prevRenderArmPitch;
        } finally {
            place(c, at, turn);
            c.inventory = inventory;
            IN_USE.set(c, inUse);
            IN_USE_COUNT.setInt(c, count);
            c.fishEntity = hook;
        }
    }

    private static void place(EntityPlayerSP c, double[] at, float[] turn) {
        c.posX = at[0];
        c.posY = at[1];
        c.posZ = at[2];
        c.prevPosX = at[3];
        c.prevPosY = at[4];
        c.prevPosZ = at[5];
        c.lastTickPosX = at[6];
        c.lastTickPosY = at[7];
        c.lastTickPosZ = at[8];
        c.rotationYaw = turn[0];
        c.rotationPitch = turn[1];
        c.prevRotationYaw = turn[2];
        c.prevRotationPitch = turn[3];
        c.renderArmYaw = turn[4];
        c.renderArmPitch = turn[5];
        c.prevRenderArmYaw = turn[6];
        c.prevRenderArmPitch = turn[7];
    }

    /** Right before a game tick, while the game looks through the player. */
    void tick(final Minecraft mc, final EntityPlayer p, boolean appeared) throws Exception {
        if (renderer == null) renderer = new ItemRenderer(mc);
        if (appeared) { // as ReplayMod does for a player it did not show before: nothing is being drawn out
            yaw = lastYaw = p.rotationYaw;
            pitch = lastPitch = p.rotationPitch;
            EQUIPPED.setFloat(renderer, 1);
            LAST_EQUIPPED.setFloat(renderer, 1);
            STACK.set(renderer, p.inventory.getCurrentItem());
            SLOT.setInt(renderer, p.inventory.currentItem);
        }
        turnNeedle(p);
        standIn(mc, p, new Look() {
            @Override
            public void run() throws Exception {
                SWAY.invoke(mc.thePlayer);
                renderer.updateEquippedItem();
            }
        });
    }

    /** As TextureCompass.updateCompass, whose only needle follows the camera that is used right now. */
    private void turnNeedle(EntityPlayer p) {
        double angle;
        if (p.worldObj.provider.isSurfaceWorld()) {
            BlockPos spawn = p.worldObj.getSpawnPoint();
            double x = spawn.getX() - p.posX, z = spawn.getZ() - p.posZ;
            angle = -((p.rotationYaw % 360.0 - 90) * Math.PI / 180 - Math.atan2(z, x));
        } else {
            angle = random.nextDouble() * Math.PI * 2; // it spins at random there
        }
        double way = angle - needle;
        while (way < -Math.PI) way += Math.PI * 2;
        while (way >= Math.PI) way -= Math.PI * 2;
        needleSpeed = (needleSpeed + MathHelper.clamp_double(way, -1, 1) * 0.1) * 0.8;
        needle += needleSpeed;
    }

    /** The player is not there or the game would not draw a hand. */
    void nothing() {
        rows.add(null);
    }

    /** While the game looks through the player. @param fov the field of view the game draws the hand with */
    void sample(final Minecraft mc, final EntityPlayer p, final EntityCapture entities, final WorldTextures atlas, int step,
                final float partial, double fov) throws Exception {
        if (p.isInsideOfMaterial(Material.water)) underWater++;
        if (p.isBurning()) burning++;
        if (p.isEntityInsideOpaqueBlock()) insideBlock++;
        if (renderer == null || p.isPlayerSleeping() || p.isSpectator()) {
            nothing();
            return;
        }
        final DrawRecorder recorder = entities.recorder;
        long started = System.nanoTime();
        GlState.pushAll();
        GL11.glEnable(GL30.GL_RASTERIZER_DISCARD); // the renderer runs, but no pixels are drawn
        mc.entityRenderer.enableLightmap();
        try {
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            GlStateManager.loadIdentity();
            GlStateManager.enableTexture2D();
            GlStateManager.disableBlend();
            GlStateManager.enableAlpha();
            GlStateManager.enableCull();
            GlStateManager.color(1, 1, 1, 1);
            standIn(mc, p, new Look() {
                @Override
                public void run() throws Exception {
                    WRAP.invoke(mc.thePlayer);
                    HURT.invoke(mc.entityRenderer, partial); // the same steps as in EntityRenderer.renderHand
                    if (mc.gameSettings.viewBobbing) BOB.invoke(mc.entityRenderer, partial);
                    recorder.begin();
                    recorder.culling = true;
                    renderer.renderItemInFirstPerson(partial);
                }
            });
        } finally {
            recorder.end();
            recorder.culling = false;
            mc.entityRenderer.disableLightmap();
            RenderHelper.disableStandardItemLighting();
            GlStateManager.disableBlend();
            GlStateManager.enableCull();
            GlStateManager.color(1, 1, 1, 1);
            GL11.glDisable(GL30.GL_RASTERIZER_DISCARD);
            GlState.popAll();
        }
        int light = entities.lightmap.apply(255, 255, 255, (int) OpenGlHelper.lastBrightnessX, (int) OpenGlHelper.lastBrightnessY);
        rows.add(new double[]{fov, (light >> 16 & 255) / 255.0, (light >> 8 & 255) / 255.0, (light & 255) / 255.0,
                ReplayModReplay.instance.getReplayHandler().getReplaySender().currentTimeStamp()});
        for (String s : recorder.skipped) unsupported.add("first-person hand: " + s);
        store(recorder, atlas, step);
        nanos += System.nanoTime() - started;
    }

    private void store(DrawRecorder recorder, WorldTextures atlas, int step) throws IllegalAccessException {
        Map<Object, Integer> counts = new HashMap<Object, Integer>();
        for (Draw d : recorder.draws) {
            String[] arm = null;
            if (d.part != null) for (String[] a : ARMS) if (a[0].equals(recorder.hooks.name(d.part))) arm = a;
            if (arm != null ? !arms : !items) continue;
            Object plain = arm != null ? arm[0] : Arrays.asList(d.part != null ? d.part : d.geometry, d.surface, d.cull, d.rgb);
            Integer n = counts.get(plain);
            counts.put(plain, n == null ? 1 : n + 1);
            Object key = n == null ? plain : Arrays.asList(plain, n);
            Piece p = pieces.get(key);
            if (p == null) {
                pieces.put(key, p = new Piece());
                ItemStack stack = (ItemStack) STACK.get(renderer);
                p.kind = arm != null ? arm[2] : "item";
                p.side = arm != null ? arm[1] : "right";
                p.name = arm != null ? arm[1] + "_" + arm[2] : stack == null ? "item" : EntityCapture.itemName(stack);
                p.cull = d.cull;
                pictures(p, d, atlas);
            }
            p.first = d; // the skin may have arrived in the meantime
            p.matrices.put(step, d.matrix);
            for (Picture m : p.moving) m.show(step, frame(m, recorder, (int) Math.floor(step * ticksPerStep + 1e-6)));
        }
    }

    /** Finds out which moving pictures a new piece shows. */
    private void pictures(Piece p, Draw d, WorldTextures atlas) throws IllegalAccessException {
        if (d.surface.texture.equals(Draw.ATLAS) && d.geometry != null) {
            for (int q = 0; q < d.geometry.rgb.length / 4; q++) {
                TextureAtlasSprite s = atlas.spriteOf(Arrays.copyOfRange(d.geometry.uv, q * 8, q * 8 + 8));
                if (s == null || !s.hasAnimationMetadata() || s.getFrameCount() < 2) continue;
                Picture m = picture(s.getIconName());
                m.sprite = s;
                AnimationMetadataSection a = (AnimationMetadataSection) ANIMATION.get(s);
                if (a != null && a.isInterpolate()) unsupported.add("soft fading between the pictures of " + s.getIconName() + " in the hand; it changes in steps");
                if (!p.moving.contains(m)) p.moving.add(m);
            }
        } else if (d.surface.texture.startsWith("minecraft:dynamic/")) { // maps are drawn by the game itself
            p.moving.add(picture(d.surface.texture));
        }
    }

    private Picture picture(String name) {
        Picture m = pictures.get(name);
        if (m == null) pictures.put(name, m = new Picture());
        return m;
    }

    private final double ticksPerStep;

    private int frame(Picture m, DrawRecorder recorder, int tick) throws IllegalAccessException {
        TextureAtlasSprite s = m.sprite;
        if (s instanceof TextureCompass) {
            int n = s.getFrameCount(), i = (int) ((needle / (Math.PI * 2) + 1) * n) % n;
            return i < 0 ? i + n : i;
        }
        if (s != null) {
            AnimationMetadataSection a = (AnimationMetadataSection) ANIMATION.get(s);
            if (a != null && !(s instanceof TextureClock)) {
                int[] times = new int[a.getFrameCount() == 0 ? s.getFrameCount() : a.getFrameCount()], frames = new int[times.length];
                for (int i = 0; i < times.length; i++) {
                    times[i] = a.getFrameTimeSingle(i);
                    frames[i] = a.getFrameCount() == 0 ? i : a.getFrameIndex(i);
                }
                return Math.min(s.getFrameCount() - 1, HandFile.frame(tick, times, frames));
            }
            int i = FRAME.getInt(s);
            return Math.min(s.getFrameCount() - 1, a == null || a.getFrameCount() == 0 ? i : a.getFrameIndex(i));
        }
        for (Map.Entry<String, Picture> e : pictures.entrySet()) {
            if (e.getValue() != m) continue;
            int[] now = read(m, recorder.location(e.getKey()));
            for (int i = m.frames.size() - 1; i >= 0; i--) if (Arrays.equals(m.frames.get(i), now)) return i;
            if (m.frames.size() == MAX_FRAMES) {
                unsupported.add("changes on a map in the hand after the first " + MAX_FRAMES);
                return MAX_FRAMES - 1;
            }
            m.frames.add(now);
            return m.frames.size() - 1;
        }
        throw new IllegalStateException();
    }

    private static int[] read(Picture m, ResourceLocation location) {
        Minecraft mc = Minecraft.getMinecraft();
        if (location == null || mc.getTextureManager().getTexture(location) == null) {
            m.width = m.height = 1;
            return new int[]{-1};
        }
        mc.getTextureManager().bindTexture(location);
        int[] size = new int[2], argb = GlState.boundTexture(size);
        m.width = size[0];
        m.height = size[1];
        return argb;
    }

    // ---- writing ----

    boolean empty() {
        return pieces.isEmpty();
    }

    /** For the log: how many separate objects there are. */
    int objects() {
        return pieces.size();
    }

    void write(ReplayArchive archive, DrawRecorder recorder, WorldTextures atlas, int samplesPerSecond, int steps, Set<String> warnings)
            throws IOException, IllegalAccessException {
        HandFile file = new HandFile(rows);
        JsonArray list = new JsonArray(), textures = new JsonArray();
        List<String> used = new ArrayList<String>();
        List<Picture> order = new ArrayList<Picture>();
        String skinModel = null;
        sleeves();
        for (Piece p : pieces.values()) {
            JsonObject o = new JsonObject();
            int same = 1;
            String name = p.name;
            while (used.contains(name)) name = p.name + "_" + ++same;
            used.add(name);
            o.addProperty("name", name);
            o.addProperty("kind", p.kind);
            o.addProperty("side", p.side);
            o.addProperty("flags", p.first.surface.flags);
            o.addProperty("cull", p.cull);
            List<double[]> matrices = new ArrayList<double[]>();
            for (int i = 0; i < p.matrices.size(); i++) matrices.add(p.matrices.value(i));
            if (p.kind.equals("item")) {
                double[] c = p.first.part != null ? new double[3] : EntityWriter.centre(p.first.geometry.xyz);
                EntityCapture.Piece shape = new EntityCapture.Piece();
                shape.first = p.first;
                List<float[][]> quads = EntityWriter.quads(shape, c);
                double[] turn = Affine.straight(matrices);
                for (int i = 0; i < matrices.size(); i++) {
                    double[] m = Affine.mul(matrices.get(i), Affine.translation(c[0], c[1], c[2]));
                    matrices.set(i, turn == null ? m : Affine.mul(m, turn));
                }
                mesh(o, quads, turn, p, atlas, order, recorder);
                if (p.first.geometry != null && p.first.geometry.normals != null) normals(o, quads, p.first.geometry.normals, turn);
            } else {
                skinModel = arm(o, p, recorder, order, atlas);
                if (p.kind.equals("sleeve")) o.addProperty("worn", p.worn);
            }
            double error = 0;
            for (int i = 0; i < matrices.size(); i++) {
                double[] m = matrices.get(i), trs = Affine.decompose(m);
                error = Math.max(error, Affine.maxDifference(Affine.compose(trs), m));
                matrices.set(i, trs);
            }
            file.piece(p.matrices, matrices);
            if (error > 1e-3) warnings.add("The game skews " + name + " in the first-person hand; exported without the skew");
            o.addProperty("rows", matrices.size());
            list.add(o);
        }
        for (Picture m : order) {
            JsonObject o = new JsonObject();
            o.addProperty("file", m.file);
            o.addProperty("frames", m.frames.size());
            if (m.frames.size() > 1) {
                JsonArray changes = new JsonArray();
                for (int[] c : m.changes) {
                    JsonArray row = new JsonArray();
                    row.add(new JsonPrimitive(c[0]));
                    row.add(new JsonPrimitive(c[1]));
                    changes.add(row);
                }
                o.add("changes", changes);
            }
            textures.add(o);
            int[] all = new int[m.width * m.height * m.frames.size()];
            for (int i = 0; i < m.frames.size(); i++) System.arraycopy(m.frames.get(i), 0, all, i * m.width * m.height, m.width * m.height);
            archive.putFile(m.file, GlState.png(all, m.width, m.height * m.frames.size()));
        }
        JsonObject o = new JsonObject();
        o.addProperty("samplesPerSecond", samplesPerSecond);
        o.addProperty("betweenSteps", steps);
        o.addProperty("poses", rows.size());
        if (skinModel != null) o.addProperty("model", skinModel);
        o.add("textures", textures);
        o.add("pieces", list);
        boolean glint = false;
        for (Piece p : pieces.values()) glint |= p.first.surface.has(Draw.Surface.GLINT);
        if (glint) {
            Picture m = new Picture();
            int[] argb = read(m, new ResourceLocation("textures/misc/enchanted_item_glint.png"));
            archive.putFile(HandFile.GLINT, GlState.png(argb, m.width, m.height));
            o.addProperty("glint", HandFile.GLINT);
        }
        archive.putExtra("hand", 1);
        archive.putJson(HandFile.JSON, o);
        archive.putFile(HandFile.DATA, file.bytes());
    }

    /** A sleeve the player has switched off is exported too, but marked: another skin in Blender may need it. */
    private void sleeves() {
        for (String[] a : ARMS) {
            Piece arm = pieces.get(a[0]), sleeve = pieces.get(a[0] + "wear");
            if (arm == null || !a[2].equals("arm")) continue;
            if (sleeve != null) continue; // seen at least once; there only while it is worn
            sleeve = new Piece();
            sleeve.kind = "sleeve";
            sleeve.side = a[1];
            sleeve.name = a[1] + "_sleeve";
            sleeve.worn = false;
            sleeve.first = new Draw();
            sleeve.first.surface = arm.first.surface;
            for (RenderPlayer r : Minecraft.getMinecraft().getRenderManager().getSkinMap().values())
                if (part(r.getMainModel(), arm) == arm.first.part) sleeve.first.part = part(r.getMainModel(), sleeve);
            if (sleeve.first.part == null) continue;
            for (int i = 0; i < arm.matrices.size(); i++) sleeve.matrices.put(arm.matrices.step(i), arm.matrices.value(i)); // the game copies its place from the arm
            pieces.put(a[0] + "wear", sleeve);
        }
    }

    private static JsonArray numbers(float[] v) {
        JsonArray a = new JsonArray();
        for (float f : v) a.add(new JsonPrimitive(f));
        return a;
    }

    /** @param turn rotates the mesh against a skew, or null */
    private void mesh(JsonObject o, List<float[][]> quads, double[] turn, Piece p, WorldTextures atlas, List<Picture> order,
                      DrawRecorder recorder) throws IOException {
        int n = quads.size();
        float[] xyz = new float[n * 12], uv = new float[n * 8], glint = new float[n * 8];
        JsonArray rgb = new JsonArray(), textures = new JsonArray();
        double[] back = turn == null ? null : Affine.inverse(turn);
        boolean flip = turn != null && Affine.det(turn) < 0; // a mirrored mesh still shows its outside
        for (int q = 0; q < n; q++) {
            float[][] in = quads.get(q);
            Picture m = picture(p, in[1], atlas, recorder);
            for (int i = 0; i < 4; i++) {
                int from = flip ? 3 - i : i;
                double[] v = {in[0][from * 3], in[0][from * 3 + 1], in[0][from * 3 + 2]};
                if (back != null) v = Affine.apply(back, v[0], v[1], v[2]);
                for (int k = 0; k < 3; k++) xyz[q * 12 + i * 3 + k] = (float) v[k];
                for (int k = 0; k < 2; k++) {
                    float t = glint[q * 8 + i * 2 + k] = in[1][from * 2 + k];
                    if (m.sprite != null) t = k == 0 ? (t - m.sprite.getMinU()) / (m.sprite.getMaxU() - m.sprite.getMinU())
                            : (t - m.sprite.getMinV()) / (m.sprite.getMaxV() - m.sprite.getMinV());
                    uv[q * 8 + i * 2 + k] = t;
                }
                rgb.add(new JsonPrimitive((int) in[2][from]));
            }
            if (!order.contains(m)) order.add(m);
            textures.add(new JsonPrimitive(order.indexOf(m)));
        }
        o.add("xyz", numbers(xyz));
        o.add("uv", numbers(uv));
        o.add("rgb", rgb);
        o.add("texture", textures);
        if (p.first.surface.has(Draw.Surface.GLINT)) o.add("glintUv", numbers(glint));
    }

    /** The lamps' view of each quad, if any differs from its shape. */
    private static void normals(JsonObject o, List<float[][]> quads, float[] noted, double[] turn) {
        JsonArray out = new JsonArray();
        boolean needed = false;
        for (int q = 0; q < quads.size(); q++) {
            double[] n = {noted[q * 3], noted[q * 3 + 1], noted[q * 3 + 2]}, shape = EntityWriter.normal(quads.get(q)[0]);
            double length = Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]), size = Math.sqrt(shape[0] * shape[0] + shape[1] * shape[1] + shape[2] * shape[2]);
            if (length < 1e-6) return; // nothing noted
            if (size > 1e-9) needed |= n[0] * shape[0] + n[1] * shape[1] + n[2] * shape[2] < 0.999 * length * size;
            double[] v = turn == null ? n : new double[]{turn[0] * n[0] + turn[4] * n[1] + turn[8] * n[2], // the transposed turn is its inverse
                    turn[1] * n[0] + turn[5] * n[1] + turn[9] * n[2], turn[2] * n[0] + turn[6] * n[1] + turn[10] * n[2]};
            for (int k = 0; k < 3; k++) out.add(new JsonPrimitive((float) (v[k] / length)));
        }
        if (needed) o.add("normal", out);
    }

    /** The picture on a quad: one sprite of the block atlas, or a whole texture. */
    private Picture picture(Piece p, float[] uv, WorldTextures atlas, DrawRecorder recorder) throws IOException {
        boolean blend = p.first.surface.has(Draw.Surface.BLEND);
        String texture = p.first.surface.texture;
        TextureAtlasSprite s = texture.equals(Draw.ATLAS) ? atlas.spriteOf(uv) : null;
        String name = s != null ? s.getIconName() : texture;
        Picture m = picture(name);
        if (m.file != null) return m;
        m.sprite = s;
        if (s != null) {
            m.width = s.getIconWidth();
            m.height = s.getIconHeight();
            m.frames.addAll(atlas.frames(s));
        } else if (texture.equals(Draw.ATLAS)) {
            m.width = atlas.width;
            m.height = atlas.height;
            m.frames.add(atlas.atlas.clone());
        } else if (m.frames.isEmpty()) {
            m.frames.add(read(m, recorder.location(texture)));
        }
        if (!blend) for (int[] argb : m.frames) opaque(argb);
        m.file = "first_person/" + (texture.startsWith("minecraft:skins/") ? "skin"
                : name.replaceAll("^minecraft:", "").replaceAll("^textures/", "").replaceAll("\\.png$", "").replaceAll("[^A-Za-z0-9_-]", "_")) + ".png";
        return m;
    }

    /** Without blending the game draws a pixel fully or not at all. */
    private static void opaque(int[] argb) {
        for (int i = 0; i < argb.length; i++) argb[i] = argb[i] >>> 24 > 25 ? argb[i] | 0xFF000000 : argb[i] & 0xFFFFFF;
    }

    /** Arms come in both widths, so that another skin can be put on them in Blender. @return the width in use */
    private String arm(JsonObject o, Piece p, DrawRecorder recorder, List<Picture> order, WorldTextures atlas)
            throws IOException, IllegalAccessException {
        Map<String, RenderPlayer> renderers = Minecraft.getMinecraft().getRenderManager().getSkinMap();
        String model = null;
        JsonObject models = new JsonObject();
        for (String kind : new String[]{"default", "slim"}) {
            ModelRenderer part = part(renderers.get(kind).getMainModel(), p), own = p.first.part;
            if (part == own) model = kind;
            // The two models put the shoulder at slightly different heights
            double[] q = com.replayexport189.format.Quat.zyx(own.rotateAngleZ, own.rotateAngleY, own.rotateAngleX);
            double[] shift = com.replayexport189.format.Quat.rotate(new double[]{q[0], -q[1], -q[2], -q[3]},
                    (part.rotationPointX - own.rotationPointX) / 16, (part.rotationPointY - own.rotationPointY) / 16,
                    (part.rotationPointZ - own.rotationPointZ) / 16);
            EntityCapture.Piece shape = new EntityCapture.Piece();
            shape.first = new Draw();
            shape.first.part = part;
            shape.first.surface = p.first.surface;
            List<float[][]> quads = EntityWriter.quads(shape, new double[3]);
            for (float[][] f : quads) for (int i = 0; i < 12; i++) f[0][i] += shift[i % 3];
            JsonObject m = new JsonObject();
            mesh(m, quads, null, p, atlas, order, recorder);
            models.add(kind, m);
        }
        if (model == null) throw new IOException("The game drew an unknown arm model");
        o.add("models", models);
        return model;
    }

    private static ModelRenderer part(ModelPlayer m, Piece p) {
        boolean right = p.side.equals("right");
        return p.kind.equals("arm") ? right ? m.bipedRightArm : m.bipedLeftArm : right ? m.bipedRightArmwear : m.bipedLeftArmwear;
    }
}
