package com.replayexport189.capture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.replayexport189.core.Dice;
import com.replayexport189.format.ParticleFile;
import com.replayexport189.format.ReplayArchive;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.particle.EffectRenderer;
import net.minecraft.client.particle.EntityDiggingFX;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.client.particle.EntityFirework;
import net.minecraft.client.particle.EntityFootStepFX;
import net.minecraft.client.particle.EntityLargeExplodeFX;
import net.minecraft.client.particle.EntityPickupFX;
import net.minecraft.client.particle.EntitySpellParticleFX;
import net.minecraft.client.particle.MobAppearance;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.MathHelper;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Captures Minecraft's particles. The game creates, moves and removes them as always; at every step each one draws itself
 * into a buffer of ours, and that is what is kept. {@link Dice} makes the random part the same in every export.
 */
public final class ParticleCapture implements Dice.Listener {
    /** Blocks around the camera in which the game shows most particles, and the wider choice for cinematic cameras. */
    public static final int NEAR = 16, WIDE = 64;
    /** Ticks before the start in which particles far away are made too. Hardly any lives longer. */
    public static final int LEAD = 400;
    private static final int CAP = 4000;
    static final int PARTICLES = 0, EXPLOSION = 1, FOOTPRINT = 2, BLOCKS = 3;
    private static final String[] FILES = {"particles/particles.png", "particles/explosion.png", "particles/footprint.png", "world.png"};
    static final String[] TEXTURES = {"textures/particle/particles.png", "textures/entity/explosion.png", "textures/particle/footprint.png"};

    private static final Field LAYERS = ReflectionHelper.findField(EffectRenderer.class, "fxLayers", "field_78876_b");
    private static final Field LIFE = ReflectionHelper.findField(EntityFX.class, "particleMaxAge", "field_70547_e");
    private static final Field BLAST_AGE = ReflectionHelper.findField(EntityLargeExplodeFX.class, "field_70581_a");
    private static final Field BLAST_LIFE = ReflectionHelper.findField(EntityLargeExplodeFX.class, "field_70584_aq");
    private static final Field BLAST_SIZE = ReflectionHelper.findField(EntityLargeExplodeFX.class, "field_70582_as");
    private static final Field STEP_AGE = ReflectionHelper.findField(EntityFootStepFX.class, "footstepAge", "field_70576_a");
    private static final Field STEP_LIFE = ReflectionHelper.findField(EntityFootStepFX.class, "footstepMaxAge", "field_70578_aq");
    private static final Field PACKETS = ReflectionHelper.findField(NetHandlerPlayClient.class, "avRandomizer", "field_147306_l");
    private static final Field EFFECTS = ReflectionHelper.findField(EffectRenderer.class, "rand", "field_78875_d");
    private static final Field SPELLS = ReflectionHelper.findField(EntitySpellParticleFX.class, "RANDOM", "field_174848_a");
    private static final Field ITEMS = ReflectionHelper.findField(net.minecraft.item.Item.class, "itemRand", "field_77697_d");
    private static final Field WORLD = ReflectionHelper.findField(World.class, "rand", "field_73012_v");
    private static final Field FRAMES = ReflectionHelper.findField(EntityRenderer.class, "rendererUpdateCount", "field_78529_t");
    private static final Field VIEW = ReflectionHelper.findField(Minecraft.class, "renderViewEntity", "field_175622_Z");
    private static final Method RAIN = ReflectionHelper.findMethod(EntityRenderer.class, null, new String[]{"addRainParticles", "func_78484_h"});

    /** One particle and its {@link ParticleFile#ROW} values at every step from the first. */
    static final class Particle {
        final int type;
        final int time;
        final int life;
        final int near;
        final float[] velocity;
        /** For its own random numbers while it moves. */
        final long seed;
        int first = -1;
        int rows;
        int[] data = new int[8 * ParticleFile.ROW];

        Particle(int type, int time, int life, int near, float[] velocity, long seed) {
            this.type = type;
            this.time = time;
            this.life = life;
            this.near = near;
            this.velocity = velocity;
            this.seed = seed;
        }

        void add(int step, int[] row) {
            int visible = row[3];
            if (first < 0) {
                if (visible == 0) return;
                first = step;
            }
            for (int missing = step - first - rows; missing >= 0; missing--) {
                if ((rows + 1) * row.length > data.length) data = Arrays.copyOf(data, data.length * 2);
                System.arraycopy(row, 0, data, rows * row.length, row.length);
                if (missing > 0) data[rows * row.length + 3] = 0; // never happens in the game, but the steps must fit
                rows++;
            }
        }

        /** Rows without the invisible ones at the end. */
        int visible() {
            int n = rows;
            while (n > 0 && data[(n - 1) * ParticleFile.ROW + 3] == 0) n--;
            return n;
        }
    }

    private final Minecraft mc = Minecraft.getMinecraft();
    private final int distance;
    private final FirstPersonCapture eyes;
    private final int frames;
    private final WorldRenderer buffer = new WorldRenderer(4096);
    private final Map<EntityFX, Particle> alive = new IdentityHashMap<EntityFX, Particle>();
    private final List<Particle> all = new ArrayList<Particle>();
    private final Map<String, Integer> types = new LinkedHashMap<String, Integer>();
    final Map<IntBuffer, Integer> sprites = new LinkedHashMap<IntBuffer, Integer>();
    /** Rows of the latest step, in the order the game draws them. Only a test draws them again. */
    final List<int[]> latest = new ArrayList<int[]>();
    final List<Boolean> latestFlat = new ArrayList<Boolean>();
    public final Set<String> unsupported = new TreeSet<String>();
    public long nanos;
    /** Replay time of the tick that runs next. */
    private int time;
    /** Whether to look for particles further away yet. */
    public boolean lead;
    private int type = -1, near = 3;
    private double[] asked;
    private boolean extra, capped;
    /** While it rains around the second camera: its player, and the entity of the normal camera. */
    private Entity rain, rainView;
    private int peak;
    private final java.util.Deque<Random> lent = new java.util.ArrayDeque<Random>();

    /**
     * @param distance {@link #NEAR} or {@link #WIDE}
     * @param eyes     the second camera, around which particles appear as well, or null
     */
    public ParticleCapture(int distance, FirstPersonCapture eyes) throws IllegalAccessException {
        this.distance = distance;
        this.eyes = eyes;
        frames = FRAMES.getInt(mc.entityRenderer);
    }

    /** Call when the recording has been set back to its beginning: anything from before must not count. */
    public void start() {
        Dice.start(this);
    }

    public void stop() throws IllegalAccessException {
        Dice.stop();
        FRAMES.setInt(mc.entityRenderer, frames);
    }

    /**
     * Call after every game tick, and once before the first: the packets that follow belong to the next one.
     * The world's own random numbers are left alone. {@link FixedRandom} starts them, and the light depends on them too.
     */
    public void tick(int number, int time) throws IllegalAccessException {
        this.time = time;
        Dice.tick(number);
        if (mc.getNetHandler() != null) ((Random) PACKETS.get(mc.getNetHandler())).setSeed(Dice.nextLong());
        ((Random) EFFECTS.get(mc.effectRenderer)).setSeed(Dice.nextLong());
        ((Random) SPELLS.get(null)).setSeed(Dice.nextLong());
        ((Random) ITEMS.get(null)).setSeed(Dice.nextLong()); // bone meal
        FRAMES.setInt(mc.entityRenderer, number); // the rain takes its numbers from this
    }

    @SuppressWarnings("unchecked")
    static List<EntityFX>[][] layers(Minecraft mc) throws IllegalAccessException {
        return (List<EntityFX>[][]) LAYERS.get(mc.effectRenderer);
    }

    // What the game reports while it creates particles

    private static double square(Entity e, double x, double y, double z) {
        return (e.posX - x) * (e.posX - x) + (e.posY - y) * (e.posY - y) + (e.posZ - z) * (e.posZ - z);
    }

    @Override
    public double reach(double x, double y, double z) {
        Entity view = rainView != null ? rainView : mc.getRenderViewEntity(), player = eyes == null ? null : eyes.player(mc);
        double main = square(view, x, y, z), second = player == null ? 1e9 : square(player, x, y, z);
        near = (main <= NEAR * NEAR ? 1 : 0) | (second <= NEAR * NEAR ? 2 : 0);
        asked = new double[]{x, y, z};
        if (rain != null) { // the second round of rain only fills up what the first one left out
            double have = rate(x, view, true, 10) * rate(z, view, false, 10), want = rate(x, rain, true, 10) * rate(z, rain, false, 10);
            if (!chance(have, want)) return -1;
        }
        double far = lead ? distance * distance : NEAR * NEAR;
        return second <= far ? Double.POSITIVE_INFINITY : far;
    }

    @Override
    public void spawning(int type, double x, double y, double z) {
        this.type = type;
        if (type < 0 || asked == null || asked[0] != x || asked[1] != y || asked[2] != z) near = 3; // those the game shows at any distance
        asked = null;
        if (type < 0) {
            giveBack();
            return;
        }
        borrow((near & 1) == 0 ? Dice.random() : null);
        try {
            ((Random) SPELLS.get(null)).setSeed(Dice.nextLong());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public long moving(Object particle) {
        Particle p = alive.get(particle);
        borrow(p != null && (p.near & 1) == 0 ? new Random(p.seed ^ time) : null); // one that the game would not have: the rest must not notice
        return p == null ? 3 : p.seed;
    }

    @Override
    public void moved() {
        giveBack();
    }

    /** Until {@link #giveBack}, the world uses other random numbers than its own, or the same if null. */
    private void borrow(Random other) {
        try {
            Random before = (Random) WORLD.get(mc.theWorld);
            lent.push(before);
            if (other != null) WORLD.set(mc.theWorld, other);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private void giveBack() {
        try {
            WORLD.set(mc.theWorld, lent.pop());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void added(Object particle) {
        EntityFX fx = (EntityFX) particle;
        try {
            if (layers(mc)[fx.getFXLayer()][fx.getAlpha() == 1 ? 1 : 0].size() >= CAP) capped = true;
            Particle p = describe(fx);
            if (p == null) return;
            alive.put(fx, p);
            all.add(p);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /** @return null for those that are no particles themselves */
    private Particle describe(EntityFX fx) throws IllegalAccessException {
        if (fx instanceof EntityPickupFX || fx instanceof EntityFirework.StarterFX) return null; // see EntityCapture; makes others
        if (fx instanceof MobAppearance) {
            unsupported.add("the elder guardian that appears in front of the view");
            return null;
        }
        EnumParticleTypes known = type >= 0 ? EnumParticleTypes.getParticleFromId(type) : fx instanceof EntityDiggingFX ? EnumParticleTypes.BLOCK_CRACK
                : fx instanceof EntityFirework.SparkFX ? EnumParticleTypes.FIREWORKS_SPARK : null;
        String name = known != null ? known.getParticleName().replaceAll("_$", "") : fx instanceof EntityFirework.OverlayFX ? "fireworksFlash"
                : fx.getClass().getSimpleName();
        if (!types.containsKey(name)) types.put(name, types.size());
        int life = (fx instanceof EntityLargeExplodeFX ? BLAST_LIFE : fx instanceof EntityFootStepFX ? STEP_LIFE : LIFE).getInt(fx);
        int shown = type < 0 ? 3 : near; // the game itself adds those that come without a type at any distance
        return new Particle(types.get(name), time, life, extra ? shown & 2 : shown, new float[]{(float) fx.motionX, (float) fx.motionY, (float) fx.motionZ},
                Double.doubleToLongBits(fx.posX) * 31 + Double.doubleToLongBits(fx.posY) * 17 + Double.doubleToLongBits(fx.posZ) + Double.doubleToLongBits(fx.motionX));
    }

    // More random blocks and rain than the game looks at: around the second camera, and further away

    /** How often the game picks a coordinate this far from the middle, compared with the middle. */
    private static double rate(double at, Entity middle, boolean x, int radius) {
        return Math.max(0, 1 - Math.abs(Math.floor(at) - Math.floor(x ? middle.posX : middle.posZ)) / radius);
    }

    private static double rate(int dx, int dy, int dz, int radius) {
        return Math.max(0, 1 - Math.abs(dx) / (double) radius) * Math.max(0, 1 - Math.abs(dy) / (double) radius) * Math.max(0, 1 - Math.abs(dz) / (double) radius);
    }

    private static boolean chance(double have, double want) {
        return want > have && (Dice.nextLong() >>> 11) * 0x1p-53 < (want - have) / want;
    }

    @Override
    public void displayed() {
        World world = mc.theWorld;
        Entity player = eyes == null ? null : eyes.player(mc);
        boolean far = distance > NEAR && lead;
        if (world == null || mc.thePlayer == null || player == null && !far) return;
        long started = System.nanoTime();
        List<int[]> rounds = new ArrayList<int[]>();
        rounds.add(round(mc.thePlayer, NEAR)); // the one the game has just done
        if (far) rounds.add(round(mc.thePlayer, distance));
        if (player != null) rounds.add(round(player, far ? distance : NEAR));
        Dice.enter(1);
        borrow(Dice.random());
        try {
            extra = true;
            for (int i = 1; i < rounds.size(); i++) pick(world, rounds, i);
            if (player != null && world.getRainStrength(1) > 0) rain(player);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            extra = false;
            rain = null;
            giveBack();
            Dice.leave();
        }
        nanos += System.nanoTime() - started;
    }

    private static int[] round(Entity middle, int radius) {
        return new int[]{MathHelper.floor_double(middle.posX), MathHelper.floor_double(middle.posY), MathHelper.floor_double(middle.posZ), radius};
    }

    /**
     * As WorldClient.doVoidFogParticles, just as dense, but only what the rounds before have not covered. The wide choice
     * looks at 64,000 blocks per tick, so this takes all six numbers from one (radius is a power of 2) and skips empty air.
     */
    private static void pick(World world, List<int[]> rounds, int number) {
        int[] c = rounds.get(number);
        int radius = c[3], mask = radius - 1, west = c[0] - mask >> 4, north = c[2] - mask >> 4, wide = (c[0] + mask >> 4) - west + 1;
        ExtendedBlockStorage[][] chunks = new ExtendedBlockStorage[wide * ((c[2] + mask >> 4) - north + 1)][];
        for (int i = 0; i < chunks.length; i++) chunks[i] = world.getChunkFromChunkCoords(west + i % wide, north + i / wide).getBlockStorageArray();
        Random random = Dice.random();
        long state = Dice.nextLong();
        for (int n = (int) (1000L * radius * radius * radius / (NEAR * NEAR * NEAR)); n > 0; n--) {
            long r = Dice.mix(state++);
            int y = c[1] + (int) (r & mask) - (int) (r >> 10 & mask);
            if (y < 0 || y > 255) continue;
            int x = c[0] + (int) (r >> 20 & mask) - (int) (r >> 30 & mask), z = c[2] + (int) (r >> 40 & mask) - (int) (r >> 50 & mask);
            ExtendedBlockStorage part = chunks[((z >> 4) - north) * wide + (x >> 4) - west][y >> 4];
            if (part == null) continue;
            IBlockState block = part.get(x & 15, y & 15, z & 15);
            if (block.getBlock().getMaterial() == Material.air) continue;
            double have = 0;
            for (int[] o : rounds.subList(0, number)) have = Math.max(have, rate(x - o[0], y - o[1], z - o[2], o[3]));
            if (have > 0 && !chance(have, rate(x - c[0], y - c[1], z - c[2], radius))) continue;
            block.getBlock().randomDisplayTick(world, new BlockPos(x, y, z), block, random);
        }
    }

    private void rain(Entity player) throws Exception {
        Object view = VIEW.get(mc);
        int count = FRAMES.getInt(mc.entityRenderer);
        rain = player;
        try {
            VIEW.set(mc, player);
            FRAMES.setInt(mc.entityRenderer, count + 1000003);
            rainView = (Entity) view;
            RAIN.invoke(mc.entityRenderer);
        } finally {
            rainView = null;
            VIEW.set(mc, view);
            FRAMES.setInt(mc.entityRenderer, count);
        }
    }

    // Every step

    public void sample(int[] origin, int step, float partial, Lightmap lightmap) throws IllegalAccessException {
        long started = System.nanoTime();
        double x = EntityFX.interpPosX, y = EntityFX.interpPosY, z = EntityFX.interpPosZ;
        latest.clear();
        latestFlat.clear();
        int seen = 0;
        try {
            for (List<EntityFX>[] layer : layers(mc)) for (List<EntityFX> list : layer) for (EntityFX fx : list) {
                Particle p = alive.get(fx);
                if (p == null) continue;
                int[] row = fx.getFXLayer() == 3 ? special(fx, origin, partial, lightmap) : draw(fx, origin, partial, lightmap);
                p.add(step, row);
                if (row[3] == 0) continue;
                seen++;
                latest.add(row);
                latestFlat.add(fx instanceof EntityFootStepFX);
            }
        } finally {
            EntityFX.interpPosX = x;
            EntityFX.interpPosY = y;
            EntityFX.interpPosZ = z;
        }
        peak = Math.max(peak, seen);
        if (step % 60 == 0) for (java.util.Iterator<EntityFX> i = alive.keySet().iterator(); i.hasNext(); ) if (i.next().isDead) i.remove();
        nanos += System.nanoTime() - started;
    }

    private int sprite(int texture, float left, float top, float right, float bottom) {
        // Some particles step out of the picture in their last tick, and the graphics card starts over at the other side
        double u = Math.floor(left), v = Math.floor(top);
        IntBuffer key = IntBuffer.wrap(new int[]{texture, bits(left - u), bits(top - v), bits(right - u), bits(bottom - v)});
        Integer n = sprites.get(key);
        if (n == null) sprites.put(key, n = sprites.size());
        return n;
    }

    private static int bits(double v) {
        return Float.floatToIntBits((float) v);
    }

    /**
     * Dripping lava asks for more light than there is (257 of 240). The graphics card then mixes in the light table's empty
     * border, which makes the drops darker and half transparent.
     *
     * @return how much of the light table is left
     */
    static double inside(int light) {
        return Math.min(1, 1 - (Math.min(light / 16.0 + 0.5, 16) - 15.5));
    }

    /**
     * The particle draws itself as seen by a camera without rotation, so its corners give the middle and the size.
     * Coordinates near 0 keep the full precision of a float.
     */
    private int[] draw(EntityFX fx, int[] origin, float partial, Lightmap lightmap) {
        double bx = EntityFX.interpPosX = Math.floor(fx.posX), by = EntityFX.interpPosY = Math.floor(fx.posY), bz = EntityFX.interpPosZ = Math.floor(fx.posZ);
        int[] nothing = new int[ParticleFile.ROW];
        buffer.begin(7, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
        try {
            fx.renderParticle(buffer, mc.getRenderViewEntity(), partial, 1, 1, 0, 0, 0);
            int n = buffer.getVertexCount(), stride = DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP.getNextOffset();
            if (n == 0) return nothing; // some fireworks twinkle
            ByteBuffer b = buffer.getByteBuffer();
            float[][] v = new float[4][5]; // x y z u v
            for (int i = 0; i < 4 && n == 4; i++) for (int k = 0; k < 5; k++) v[i][k] = b.getFloat(i * stride + k * 4);
            // Lava shrinks below nothing at its very end: the same as growing again upside down
            boolean turned = v[2][0] < v[0][0];
            if (turned) v = new float[][]{v[2], v[3], v[0], v[1]};
            float size = (v[2][0] - v[0][0]) / 2;
            // Seen from this side, x runs to the left: corners are bottom right, top right, top left, bottom left
            boolean square = n == 4 && Math.abs((v[2][1] - v[0][1]) / 2 - size) < 1e-5 + size * 1e-4 && v[1][0] == v[0][0] && v[1][1] == v[2][1]
                    && v[3][0] == v[2][0] && v[3][1] == v[0][1] && v[1][3] == v[0][3] && v[1][4] == v[2][4] && v[3][3] == v[2][3] && v[3][4] == v[0][4];
            if (!square) {
                unsupported.add("particles of an unusual shape (" + fx.getClass().getSimpleName() + ")");
                return nothing;
            }
            int bright = b.getShort(24) & 0xFFFF, sky = b.getShort(26) & 0xFFFF;
            double inside = inside(bright) * inside(sky);
            int color = (b.get(20) & 255) << 24 | (b.get(21) & 255) << 16 | (b.get(22) & 255) << 8 | (int) Math.round((b.get(23) & 255) * inside);
            int light = lightmap.apply((int) Math.round(255 * inside), (int) Math.round(255 * inside), (int) Math.round(255 * inside), bright, sky) & 0xFFFFFF;
            return new int[]{bits(bx - origin[0] + (v[0][0] + (double) v[2][0]) / 2), bits(by - origin[1] + (v[0][1] + (double) v[2][1]) / 2),
                    bits(bz - origin[2] + v[0][2]), bits(size), color, light,
                    sprite(fx.getFXLayer() == 1 ? BLOCKS : PARTICLES, v[2][3], v[2][4], v[0][3], v[0][4])};
        } finally {
            buffer.finishDrawing();
            buffer.reset();
        }
    }

    /** Large explosions and footprints draw themselves on the screen at once, so their formulas are repeated here. */
    private int[] special(EntityFX fx, int[] origin, float partial, Lightmap lightmap) throws IllegalAccessException {
        int[] row = new int[ParticleFile.ROW];
        double[] at = {fx.posX, fx.posY, fx.posZ};
        if (fx instanceof EntityLargeExplodeFX) {
            int picture = (int) ((BLAST_AGE.getInt(fx) + partial) * 15 / BLAST_LIFE.getInt(fx));
            if (picture > 15) return row;
            at = new double[]{fx.prevPosX + (fx.posX - fx.prevPosX) * partial, fx.prevPosY + (fx.posY - fx.prevPosY) * partial, fx.prevPosZ + (fx.posZ - fx.prevPosZ) * partial};
            row[3] = bits(2 * BLAST_SIZE.getFloat(fx));
            row[4] = channel(fx.getRedColorF()) << 24 | channel(fx.getGreenColorF()) << 16 | channel(fx.getBlueColorF()) << 8 | 255;
            row[5] = lightmap.apply(255, 255, 255, 240, 0) & 0xFFFFFF;
            float u = picture % 4 / 4F, v = picture / 4 / 4F;
            row[6] = sprite(EXPLOSION, u, v, u + 0.24975F, v + 0.24975F);
        } else if (fx instanceof EntityFootStepFX) {
            float f = (STEP_AGE.getInt(fx) + partial) / STEP_LIFE.getInt(fx), alpha = Math.min(1, 2 - f * f * 2) * 0.2F;
            int grey = channel(fx.worldObj.getLightBrightness(new BlockPos(fx)));
            row[3] = bits(0.125);
            row[4] = grey << 24 | grey << 16 | grey << 8 | channel(alpha);
            row[5] = 0xFFFFFF;
            row[6] = sprite(FOOTPRINT, 0, 0, 1, 1);
        } else {
            unsupported.add("particles that draw themselves (" + fx.getClass().getSimpleName() + ")");
            return row;
        }
        for (int i = 0; i < 3; i++) row[i] = bits(at[i] - origin[i]);
        return row;
    }

    /** As WorldRenderer.color does it. */
    private static int channel(float v) {
        return (int) (v * 255) & 255;
    }

    // Writing

    /** Call before the world is written: broken blocks use the world's picture. */
    public void finish(WorldRecorder world) {
        for (IntBuffer s : sprites.keySet()) if (s.get(0) == BLOCKS) world.textures.needAtlas();
    }

    /** @return a line for the log, or null if there were none */
    public String write(ReplayArchive archive, int samplesPerSecond, int steps, int poses, List<String> notes) throws IOException {
        if (capped) notes.add("At some moments there were more than " + CAP + " particles of one kind. The game then drops the oldest, and so does this export.");
        if (mc.gameSettings.particleSetting > 0) notes.add("Minecraft's video setting \"Particles\" is not \"All\", so the export has fewer particles too.");
        List<Particle> list = new ArrayList<Particle>();
        int rows = 0;
        int[] counts = new int[types.size()];
        for (Particle p : all) {
            if (p.first < 0) continue;
            list.add(p);
            counts[p.type]++;
            rows += p.visible();
        }
        if (list.isEmpty()) return null;
        JsonObject o = new JsonObject();
        o.addProperty("samplesPerSecond", samplesPerSecond);
        o.addProperty("betweenSteps", steps);
        o.addProperty("poses", poses);
        o.addProperty("distance", distance);
        o.addProperty("sprites", sprites.size());
        o.addProperty("particles", list.size());
        o.addProperty("rows", rows);
        JsonArray names = new JsonArray();
        Map<String, Integer> found = new TreeMap<String, Integer>();
        for (Map.Entry<String, Integer> t : types.entrySet()) {
            JsonObject n = new JsonObject();
            n.addProperty("name", t.getKey());
            n.addProperty("count", counts[t.getValue()]);
            n.addProperty("flat", t.getKey().equals(EnumParticleTypes.FOOTSTEP.getParticleName())); // lies on the ground; all others face the camera
            names.add(n);
            if (counts[t.getValue()] > 0) found.put(t.getKey(), counts[t.getValue()]);
        }
        o.add("types", names);
        Map<Integer, Integer> pictures = new HashMap<Integer, Integer>();
        JsonArray files = new JsonArray();
        int[][] table = new int[ParticleFile.SPRITE][sprites.size()];
        for (Map.Entry<IntBuffer, Integer> s : sprites.entrySet()) {
            int texture = s.getKey().get(0);
            if (!pictures.containsKey(texture)) {
                pictures.put(texture, pictures.size());
                files.add(new JsonPrimitive(FILES[texture]));
                if (texture != BLOCKS) {
                    mc.getTextureManager().bindTexture(new ResourceLocation(TEXTURES[texture]));
                    archive.putFile(FILES[texture], GlState.boundTexturePng());
                }
            }
            table[0][s.getValue()] = pictures.get(texture);
            for (int i = 1; i < table.length; i++) table[i][s.getValue()] = s.getKey().get(i);
        }
        o.add("textures", files);
        archive.putExtra("particles", 1);
        archive.putJson(ParticleFile.JSON, o);
        OutputStream out = archive.open(ParticleFile.DATA);
        for (int[] column : table) ParticleFile.column(out, column);
        for (int c = 0; c < ParticleFile.PARTICLE; c++) {
            int[] column = new int[list.size()];
            for (int i = 0; i < column.length; i++) {
                Particle p = list.get(i);
                int[] values = {p.type, p.first, p.visible(), p.time, p.life, p.near, bits(p.velocity[0]), bits(p.velocity[1]), bits(p.velocity[2])};
                column[i] = values[c];
            }
            ParticleFile.column(out, column);
        }
        int[] column = new int[rows];
        for (int c = 0; c < ParticleFile.ROW; c++) {
            int at = 0;
            for (Particle p : list) for (int i = 0, n = p.visible(); i < n; i++) column[at++] = p.data[i * ParticleFile.ROW + c];
            ParticleFile.column(out, column);
        }
        out.close();
        return "particles: " + list.size() + " " + found + ", at most " + peak + " at once, " + rows + " poses, within " + distance
                + " blocks, captured in " + nanos / 1000000 + " ms";
    }
}
