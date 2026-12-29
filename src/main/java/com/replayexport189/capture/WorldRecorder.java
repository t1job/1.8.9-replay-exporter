package com.replayexport189.capture;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockPos;
import net.minecraft.world.IWorldAccess;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Follows the world during playback. Chunks near the camera are copied when first seen and treated as present from the
 * start. Blocks that change later get a list of versions, each with the sample at which it appears.
 */
public final class WorldRecorder implements IWorldAccess {
    static final class Version {
        /** First sample showing this version; -1 = from the start. */
        final int start;
        final List<Quad> quads;

        Version(int start, List<Quad> quads) {
            this.start = start;
            this.quads = quads;
        }
    }

    private static final class Special {
        String key;
        /** Start of the first version. */
        int seen;
        int firstSample;
        final List<Version> versions = new ArrayList<Version>();
    }

    private static final int MAX_SECTION = 15;

    final WorldSnapshot world;
    final WorldTextures textures;
    final BlockMesher blocks;
    final boolean shaded;
    final Map<BlockPos, List<Version>> changed = new LinkedHashMap<BlockPos, List<Version>>();
    final Set<Long> wanted = new LinkedHashSet<Long>();
    final Set<BlockPos> cameraCells = new HashSet<BlockPos>();
    /** Blocks the first-person camera was in, and for how many samples. On its own this only decides what is warned about. */
    public final Map<BlockPos, Integer> firstPersonCells = new LinkedHashMap<BlockPos, Integer>();
    final Set<String> failed = new java.util.TreeSet<String>();
    /** Number of single block changes seen during the export. */
    public int changes;

    private final WorldClient level;
    private final int radius;
    private final TileEntityMesher specials;
    private final Map<BlockPos, Special> tracked = new LinkedHashMap<BlockPos, Special>();
    private final Set<BlockPos> dirtyBlocks = new LinkedHashSet<BlockPos>();
    private final Set<Long> dirtyChunks = new LinkedHashSet<Long>();
    /** Sections whose light the game has changed since it was last copied. */
    private final Set<BlockPos> dirtyLight = new HashSet<BlockPos>();
    private static final int LIGHT_INTERVAL = 20;
    private boolean relit;
    private final Map<Character, Boolean> hasTileEntity = new HashMap<Character, Boolean>();

    public WorldRecorder(WorldClient level, int radius, boolean shaded, float partial) throws ReflectiveOperationException {
        Lightmap light = shaded ? new Lightmap(Minecraft.getMinecraft(), partial) : null;
        this.level = level;
        this.radius = radius;
        this.shaded = shaded;
        world = new WorldSnapshot(!level.provider.getHasNoSky());
        textures = new WorldTextures();
        blocks = new BlockMesher(world, textures, light);
        specials = new TileEntityMesher(textures, light);
        level.addWorldAccess(this);
    }

    public void stop() {
        level.removeWorldAccess(this);
    }

    /**
     * Call once per sample, after the replay has been advanced.
     *
     * @param second where another camera is that needs a world around it too, or null
     */
    public void sample(int sample, Entity view, double cameraX, double cameraY, double cameraZ, BlockPos second, float partial) throws Exception {
        area(new BlockPos(cameraX, cameraY, cameraZ));
        if (second != null) area(second);
        for (long key : dirtyChunks)
            for (int y = 0; y <= MAX_SECTION; y++) dirtyLight.add(new BlockPos((int) (key >> 32), y, (int) key));
        if (sample % LIGHT_INTERVAL == 0 || !dirtyChunks.isEmpty()) copyLight(sample);
        applyChanges(sample);
        relightChanged(sample);
        sampleSpecials(sample, view, partial);
    }

    /** Copies the chunks around a camera that are not there yet. Rooms a camera has been in count as visible. */
    private void area(BlockPos cell) {
        cameraCells.add(cell);
        int cx = cell.getX() >> 4, cz = cell.getZ() >> 4;
        // One extra ring, so faces on the edge of the area are culled against their real neighbours
        for (int x = cx - radius - 1; x <= cx + radius + 1; x++) {
            for (int z = cz - radius - 1; z <= cz + radius + 1; z++) {
                long key = WorldSnapshot.key(x, z);
                if (Math.abs(x - cx) <= radius && Math.abs(z - cz) <= radius) wanted.add(key);
                if (world.columns.containsKey(key)) continue;
                Chunk chunk = level.getChunkFromChunkCoords(x, z);
                if (chunk.isEmpty()) continue;
                world.put(chunk);
                dirtyChunks.remove(key);
                track(x, z, -1);
            }
        }
    }

    /**
     * Light does not stay the same: servers send a chunk again with other light, and the game recalculates it bit by bit
     * near the player. Keeps every state; {@link #relightChanged} gives changed blocks a new version where the difference shows.
     */
    private void copyLight(int sample) {
        for (BlockPos s : dirtyLight) {
            Chunk chunk = level.getChunkFromChunkCoords(s.getX(), s.getZ());
            if (world.column(s.getX(), s.getZ()) == null || chunk.isEmpty()) continue;
            ExtendedBlockStorage storage = chunk.getBlockStorageArray()[s.getY()];
            if (storage != null) relit |= world.updateLight(s, storage, sample);
        }
        dirtyLight.clear();
    }

    /** Gives blocks that are about to change for the first time the looks they had until now, light changes included. */
    private void rememberPast(Set<BlockPos> blocks) {
        Set<BlockPos> sections = new HashSet<BlockPos>();
        List<BlockPos> fresh = new ArrayList<BlockPos>();
        for (BlockPos p : blocks) {
            if (changed.containsKey(p)) continue;
            fresh.add(p);
            for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) {
                BlockPos s = new BlockPos(p.getX() + x >> 4, p.getY() + y >> 4, p.getZ() + z >> 4);
                if (world.lightHistory.containsKey(s)) sections.add(s);
            }
        }
        java.util.TreeSet<Integer> times = new java.util.TreeSet<Integer>();
        times.add(-1);
        for (BlockPos s : sections) for (WorldSnapshot.Light l : world.lightHistory.get(s)) times.add(l.start);
        for (int t : times) {
            world.showLight(t, sections);
            for (BlockPos p : fresh) {
                List<Quad> now = meshed(p);
                List<Version> v = changed.get(p);
                if (v == null) changed.put(p, v = new ArrayList<Version>(2));
                if (v.isEmpty() || Quad.differ(now, v.get(v.size() - 1).quads)) v.add(new Version(t, now));
            }
        }
    }

    private void relightChanged(int sample) {
        if (!relit) return;
        relit = false;
        for (Map.Entry<BlockPos, List<Version>> e : changed.entrySet()) {
            List<Version> v = e.getValue();
            List<Quad> now = meshed(e.getKey());
            Version last = v.get(v.size() - 1);
            if (!Quad.differ(now, last.quads)) continue;
            if (last.start == sample) v.remove(v.size() - 1);
            v.add(new Version(sample, now));
        }
    }

    private void applyChanges(int sample) throws Exception {
        if (dirtyBlocks.isEmpty() && dirtyChunks.isEmpty()) return;
        Map<BlockPos, Character> diff = new LinkedHashMap<BlockPos, Character>();
        for (BlockPos p : dirtyBlocks) {
            if (p.getY() < 0 || p.getY() > 255 || world.column(p.getX() >> 4, p.getZ() >> 4) == null) continue;
            if (level.getChunkFromBlockCoords(p).isEmpty()) continue;
            char now = (char) Block.BLOCK_STATE_IDS.get(level.getBlockState(p));
            if (now != world.id(p.getX(), p.getY(), p.getZ())) diff.put(p, now);
        }
        for (long key : dirtyChunks) {
            int x = (int) (key >> 32), z = (int) key;
            WorldSnapshot.Column c = world.column(x, z);
            Chunk chunk = level.getChunkFromChunkCoords(x, z);
            if (c == null || chunk.isEmpty()) continue;
            ExtendedBlockStorage[] storage = chunk.getBlockStorageArray();
            for (int y = 0; y <= MAX_SECTION; y++) {
                char[] now = storage[y] == null ? null : storage[y].getData();
                char[] old = c.blocks[y];
                if (now == old || java.util.Arrays.equals(now, old)) continue;
                for (int i = 0; i < 4096; i++) {
                    char n = now == null ? 0 : now[i];
                    if (n != (old == null ? 0 : old[i]))
                        diff.put(new BlockPos((x << 4) + (i & 15), (y << 4) + (i >> 8), (z << 4) + (i >> 4 & 15)), n);
                }
            }
        }
        dirtyBlocks.clear();
        dirtyChunks.clear();
        if (diff.isEmpty()) return;
        changes += diff.size();

        // Neighbours can change shape (fences), culling, fluid height or shading
        Set<BlockPos> affected = new LinkedHashSet<BlockPos>();
        for (BlockPos p : diff.keySet()) {
            for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) affected.add(p.add(x, y, z));
        }
        rememberPast(affected);
        Set<Long> lit = new HashSet<Long>();
        for (BlockPos p : affected) {
            int y = p.getY() >> 4;
            WorldSnapshot.Column c = world.column(p.getX() >> 4, p.getZ() >> 4);
            if (c == null || p.getY() < 0 || y > MAX_SECTION || !lit.add(new BlockPos(p.getX() >> 4, y, p.getZ() >> 4).toLong())) continue;
            ExtendedBlockStorage s = level.getChunkFromBlockCoords(p).getBlockStorageArray()[y];
            if (s != null) relit |= world.updateLight(new BlockPos(p.getX() >> 4, y, p.getZ() >> 4), s, sample);
        }
        for (Map.Entry<BlockPos, Character> e : diff.entrySet()) {
            world.set(e.getKey(), e.getValue());
            track(e.getKey(), sample);
        }
        for (BlockPos p : affected) {
            List<Version> v = changed.get(p);
            List<Quad> now = meshed(p);
            if (!now.equals(v.get(v.size() - 1).quads)) v.add(new Version(sample, now));
        }
    }

    /** Never fails: a block that cannot be drawn is reported and left out. */
    List<Quad> meshed(BlockPos p) {
        try {
            return blocks.mesh(p);
        } catch (Exception e) {
            failed.add(Block.blockRegistry.getNameForObject(world.getBlockState(p).getBlock()) + ": " + e);
            return Collections.emptyList();
        }
    }

    private void track(int cx, int cz, int seen) {
        char[][] sections = world.column(cx, cz).blocks;
        for (int y = 0; y <= MAX_SECTION; y++) {
            if (sections[y] == null) continue;
            for (int i = 0; i < 4096; i++) {
                if (sections[y][i] != 0 && hasTileEntity(sections[y][i]))
                    track(new BlockPos((cx << 4) + (i & 15), (y << 4) + (i >> 8), (cz << 4) + (i >> 4 & 15)), seen);
            }
        }
    }

    private boolean hasTileEntity(char id) {
        Boolean b = hasTileEntity.get(id);
        if (b == null) {
            IBlockState s = Block.BLOCK_STATE_IDS.getByValue(id);
            hasTileEntity.put(id, b = s != null && s.getBlock().hasTileEntity(s));
        }
        return b;
    }

    private void track(BlockPos p, int seen) {
        if (tracked.containsKey(p) || !hasTileEntity(world.id(p.getX(), p.getY(), p.getZ()))) return;
        Special s = new Special();
        s.seen = seen;
        tracked.put(p, s);
    }

    private void sampleSpecials(int sample, Entity view, float partial) throws Exception {
        for (Map.Entry<BlockPos, Special> e : tracked.entrySet()) {
            BlockPos p = e.getKey();
            Special s = e.getValue();
            if (level.getChunkFromBlockCoords(p).isEmpty()) continue; // keep the last known look
            TileEntity te = level.getTileEntity(p); // creates it on first use, as the chunk renderer does
            if (te != null) world.tileEntities.put(p, te);
            String key = specials.supports(te) ? te.getClass().getName() + te.getBlockMetadata() + TileEntityMesher.key(te, partial) + light(p) : "";
            if (key.equals(s.key)) continue;
            List<Quad> quads = Collections.emptyList();
            if (!key.isEmpty()) {
                try {
                    quads = specials.mesh(te, view, partial);
                } catch (Exception ex) {
                    failed.add(te.getClass().getSimpleName() + ": " + ex);
                }
            }
            // Its data arrives right after the chunk or block, so the first look counts from that moment
            boolean settling = s.versions.size() == 1 && s.versions.get(0).start == s.seen && sample - s.firstSample <= 2;
            if (s.versions.isEmpty()) s.firstSample = sample;
            if (settling) s.versions.clear();
            if (s.versions.isEmpty() || !quads.equals(s.versions.get(s.versions.size() - 1).quads))
                s.versions.add(new Version(s.versions.isEmpty() ? s.seen : sample, quads));
            s.key = key;
        }
    }

    /** Coarse, so that small changes do not make a new version. */
    private String light(BlockPos p) {
        int l = shaded ? level.getCombinedLight(p, 0) : 0;
        return "@" + (l >> 4 & 15) / 3 + "," + (l >> 20 & 15) / 3;
    }

    boolean isSpecialSupported(BlockPos p) {
        return specials.supports(world.tileEntities.get(p));
    }

    Map<BlockPos, List<Version>> specials() {
        Map<BlockPos, List<Version>> out = new LinkedHashMap<BlockPos, List<Version>>();
        for (Map.Entry<BlockPos, Special> e : tracked.entrySet())
            if (!e.getValue().versions.isEmpty()) out.put(e.getKey(), e.getValue().versions);
        return out;
    }

    @Override
    public void markBlockForUpdate(BlockPos pos) {
        dirtyBlocks.add(new BlockPos(pos.getX(), pos.getY(), pos.getZ()));
    }

    @Override
    public void markBlockRangeForRenderUpdate(int x1, int y1, int z1, int x2, int y2, int z2) {
        if ((x2 >> 4) - (x1 >> 4) > 64 || (z2 >> 4) - (z1 >> 4) > 64) return; // whole-world refresh, not a block change
        for (int x = x1 >> 4; x <= x2 >> 4; x++) for (int z = z1 >> 4; z <= z2 >> 4; z++) dirtyChunks.add(WorldSnapshot.key(x, z));
    }

    @Override
    public void notifyLightSet(BlockPos pos) {
        if (pos.getY() >= 0 && pos.getY() < 256) dirtyLight.add(new BlockPos(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
    }

    @Override
    public void playSound(String name, double x, double y, double z, float volume, float pitch) {
    }

    @Override
    public void playSoundToNearExcept(EntityPlayer except, String name, double x, double y, double z, float volume, float pitch) {
    }

    @Override
    public void spawnParticle(int id, boolean far, double x, double y, double z, double dx, double dy, double dz, int... args) {
    }

    @Override
    public void onEntityAdded(Entity entity) {
    }

    @Override
    public void onEntityRemoved(Entity entity) {
    }

    @Override
    public void playRecord(String name, BlockPos pos) {
    }

    @Override
    public void broadcastSound(int id, BlockPos pos, int data) {
    }

    @Override
    public void playAuxSFX(EntityPlayer player, int type, BlockPos pos, int data) {
    }

    @Override
    public void sendBlockBreakProgress(int breaker, BlockPos pos, int progress) {
    }
}
