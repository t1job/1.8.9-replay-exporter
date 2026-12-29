package com.replayexport189.capture;

import com.replayexport189.format.ObjMesh;
import com.replayexport189.format.ReplayArchive;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.util.BlockPos;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Writes what a {@link WorldRecorder} saw: one mesh per region for still blocks, one per time span for changes. */
public final class WorldMesher {
    /** Edge of a region in blocks. Bigger regions mean fewer Blender objects, which import faster. */
    private static final int REGION_BITS = 5;

    private final WorldRecorder rec;
    private final WorldSnapshot world;
    /** Blocks present in the area but not exported, by registry name. */
    /** Chunks in the chosen area, and how many of them the recording does not contain. */
    public int chunks, missing;
    /** Barrier blocks: nobody sees them in the game either. */
    public int barriers;
    public final Map<String, Integer> skipped = new TreeMap<String, Integer>();
    public int quads;
    public int regions;
    public int timedMeshes;
    /** Meshes for blocks whose light changes during the recording. */
    public int lightMeshes;
    public int sealedBlocks;
    public int specialBlocks;
    /** Samples in which the first-person camera is outside the chosen area, or in a closed space that was left out. */
    public int firstPersonOutside, firstPersonClosed, firstPersonUnrecorded;

    public WorldMesher(WorldRecorder rec) {
        this.rec = rec;
        this.world = rec.world;
    }

    public Iterable<String> failures() {
        return rec.failed;
    }

    public int animatedTextures() {
        return rec.textures.animatedCount();
    }

    public void write(ReplayArchive archive, int[] origin) throws IOException {
        Map<BlockPos, List<WorldRecorder.Version>> specials = rec.specials();
        Reach reach = new Reach();
        for (Map.Entry<BlockPos, Integer> e : rec.firstPersonCells.entrySet()) {
            if (!isWanted(e.getKey())) firstPersonOutside += e.getValue();
            else if (!world.columns.containsKey(WorldSnapshot.key(e.getKey().getX() >> 4, e.getKey().getZ() >> 4))) firstPersonUnrecorded += e.getValue();
            else if (reach.closed(e.getKey())) firstPersonClosed += e.getValue();
        }
        // region -> its columns, and still special blocks per region
        Map<BlockPos, List<BlockPos>> regionSpecials = new HashMap<BlockPos, List<BlockPos>>();
        Map<Long, TimeSpan> spans = new TreeMap<Long, TimeSpan>();
        for (Map.Entry<BlockPos, List<WorldRecorder.Version>> e : specials.entrySet()) {
            BlockPos p = e.getKey();
            if (!isWanted(p)) continue;
            specialBlocks++;
            List<WorldRecorder.Version> v = e.getValue();
            if (v.size() == 1 && v.get(0).start < 0) {
                BlockPos r = region(p);
                List<BlockPos> l = regionSpecials.get(r);
                if (l == null) regionSpecials.put(r, l = new ArrayList<BlockPos>());
                l.add(p);
            } else {
                addSpans(spans, p, v);
            }
        }
        for (Map.Entry<BlockPos, List<WorldRecorder.Version>> e : rec.changed.entrySet()) {
            if (isWanted(e.getKey())) addSpans(spans, e.getKey(), e.getValue());
        }

        TreeMap<Long, Boolean> done = new TreeMap<Long, Boolean>();
        for (long key : rec.wanted) {
            chunks++;
            if (!world.columns.containsKey(key)) missing++;
            int rx = (int) (key >> 32) >> REGION_BITS - 4, rz = (int) key >> REGION_BITS - 4;
            done.put(WorldSnapshot.key(rx, rz), true);
        }
        for (long key : done.keySet()) {
            for (int ry = 0; ry < 256 >> REGION_BITS; ry++) {
                BlockPos r = new BlockPos((int) (key >> 32), ry, (int) key);
                ObjMesh mesh = mesh(name(r));
                BlockPos base = new BlockPos(r.getX() << REGION_BITS, ry << REGION_BITS, r.getZ() << REGION_BITS);
                TreeMap<Long, ObjMesh> lit = region(mesh, r, base, reach);
                List<BlockPos> list = regionSpecials.get(r);
                if (list != null) for (BlockPos p : list) add(mesh, specials.get(p).get(0).quads, p, base);
                for (Map.Entry<Long, ObjMesh> e : lit.entrySet()) {
                    int start = (int) (e.getKey() >> 32) - 1, end = (int) (long) e.getKey() - 1;
                    archive.putWorldMesh(litName(r, start, end), e.getValue(), offset(base, origin), start < 0 ? null : start, end < 0 ? null : end);
                    quads += e.getValue().quads();
                    lightMeshes++;
                }
                if (mesh.quads() == 0) continue;
                archive.putWorldMesh(name(r), mesh, offset(base, origin), null, null);
                quads += mesh.quads();
                regions++;
            }
        }
        for (TimeSpan s : spans.values()) {
            String name = "timed_" + Math.max(s.start, 0) + "_" + (s.end < 0 ? "end" : "" + s.end);
            ObjMesh mesh = mesh(name);
            for (Object[] part : s.parts) {
                @SuppressWarnings("unchecked") List<Quad> q = (List<Quad>) part[1];
                add(mesh, q, (BlockPos) part[0], s.base);
            }
            archive.putWorldMesh(name, mesh, offset(s.base, origin), s.start < 0 ? null : s.start, s.end < 0 ? null : s.end);
            quads += mesh.quads();
            timedMeshes++;
        }
        rec.textures.write(archive);
    }

    private static ObjMesh mesh(String name) {
        return new ObjMesh(WorldTextures.MTL, name);
    }

    private static String name(BlockPos r) {
        return "section_" + r.getX() + "_" + r.getY() + "_" + r.getZ();
    }

    private static BlockPos region(BlockPos p) {
        return new BlockPos(p.getX() >> REGION_BITS, p.getY() >> REGION_BITS, p.getZ() >> REGION_BITS);
    }

    private static int[] offset(BlockPos base, int[] origin) {
        return new int[]{base.getX() - origin[0], base.getY() - origin[1], base.getZ() - origin[2]};
    }

    private boolean isWanted(BlockPos p) {
        return rec.wanted.contains(WorldSnapshot.key(p.getX() >> 4, p.getZ() >> 4));
    }

    private static final class TimeSpan {
        int start;
        int end;
        BlockPos base;
        final List<Object[]> parts = new ArrayList<Object[]>();
    }

    /** Blocks that appear and disappear together share a mesh. */
    private static void addSpans(Map<Long, TimeSpan> spans, BlockPos p, List<WorldRecorder.Version> versions) {
        for (int i = 0; i < versions.size(); i++) {
            WorldRecorder.Version v = versions.get(i);
            if (v.quads.isEmpty()) continue;
            int end = i + 1 < versions.size() ? versions.get(i + 1).start - 1 : -1;
            if (end >= 0 && end < v.start || end < 0 && i + 1 < versions.size()) continue; // never visible in any sample
            long key = (long) (v.start + 1) << 32 | end + 1;
            TimeSpan s = spans.get(key);
            if (s == null) {
                spans.put(key, s = new TimeSpan());
                s.start = v.start;
                s.end = end;
                s.base = p;
            }
            s.parts.add(new Object[]{p, v.quads});
        }
    }

    private static final int MAX_LIGHTS = 12;

    /** The samples at which the light in or next to a region becomes clearly different; the first is -1. */
    private List<Integer> lights(BlockPos base) {
        int size = 1 << REGION_BITS - 4, x0 = base.getX() >> 4, y0 = base.getY() >> 4, z0 = base.getZ() >> 4;
        List<List<WorldSnapshot.Light>> near = new ArrayList<List<WorldSnapshot.Light>>();
        java.util.TreeSet<Integer> times = new java.util.TreeSet<Integer>();
        for (Map.Entry<BlockPos, List<WorldSnapshot.Light>> e : world.lightHistory.entrySet()) {
            BlockPos s = e.getKey();
            if (s.getX() < x0 - 1 || s.getX() > x0 + size || s.getY() < y0 - 1 || s.getY() > y0 + size
                    || s.getZ() < z0 - 1 || s.getZ() > z0 + size) continue;
            near.add(e.getValue());
            for (WorldSnapshot.Light l : e.getValue()) if (l.start >= 0) times.add(l.start);
        }
        for (int limit = 100; ; limit *= 2) {
            List<Integer> out = new ArrayList<Integer>();
            out.add(-1);
            WorldSnapshot.Light[] shown = new WorldSnapshot.Light[near.size()];
            for (int i = 0; i < shown.length; i++) shown[i] = near.get(i).get(0);
            for (int t : times) {
                boolean far = false;
                WorldSnapshot.Light[] now = new WorldSnapshot.Light[shown.length];
                for (int i = 0; i < shown.length; i++) {
                    now[i] = WorldSnapshot.lightAt(near.get(i), t);
                    far |= now[i].distance(shown[i]) > limit;
                }
                if (!far) continue;
                out.add(t);
                shown = now;
            }
            if (out.size() <= MAX_LIGHTS) return out;
        }
    }

    /**
     * Fills the mesh with the region's still blocks.
     *
     * @return meshes for blocks whose light changes; the key is start + 1 and end + 1 in the upper and lower half
     */
    private TreeMap<Long, ObjMesh> region(ObjMesh mesh, BlockPos r, BlockPos base, Reach reach) {
        TreeMap<Long, ObjMesh> lit = new TreeMap<Long, ObjMesh>();
        List<Integer> times = lights(base);
        Map<BlockPos, List<Quad>> shown = new java.util.LinkedHashMap<BlockPos, List<Quad>>();
        Map<BlockPos, Integer> since = new HashMap<BlockPos, Integer>();
        world.showLight(-1, world.lightHistory.keySet());
        for (BlockPos p : blocks(base, reach)) {
            List<Quad> q = rec.meshed(p);
            if (times.size() == 1) add(mesh, q, p, base);
            else if (!q.isEmpty()) shown.put(p, q);
        }
        for (int i = 1; i < times.size(); i++) {
            world.showLight(times.get(i), world.lightHistory.keySet());
            for (Map.Entry<BlockPos, List<Quad>> e : shown.entrySet()) {
                BlockPos p = e.getKey();
                List<Quad> now = rec.meshed(p);
                if (!Quad.differ(e.getValue(), now)) continue;
                Integer from = since.put(p, times.get(i));
                add(lit(lit, r, from == null ? -1 : from, times.get(i) - 1), e.getValue(), p, base);
                e.setValue(now);
            }
        }
        for (Map.Entry<BlockPos, List<Quad>> e : shown.entrySet()) {
            Integer from = since.get(e.getKey());
            add(from == null ? mesh : lit(lit, r, from, -1), e.getValue(), e.getKey(), base);
        }
        return lit;
    }

    private static ObjMesh lit(Map<Long, ObjMesh> lit, BlockPos r, int start, int end) {
        long key = (long) (start + 1) << 32 | end + 1;
        ObjMesh m = lit.get(key);
        if (m == null) lit.put(key, m = mesh(litName(r, start, end)));
        return m;
    }

    private static String litName(BlockPos r, int start, int end) {
        return name(r) + "_light_" + Math.max(start, 0) + "_" + (end < 0 ? "end" : "" + end);
    }

    private List<BlockPos> blocks(BlockPos base, Reach reach) {
        List<BlockPos> out = new ArrayList<BlockPos>();
        int size = 1 << REGION_BITS;
        for (int cx = base.getX() >> 4; cx < base.getX() + size >> 4; cx++) {
            for (int cz = base.getZ() >> 4; cz < base.getZ() + size >> 4; cz++) {
                WorldSnapshot.Column c = world.column(cx, cz);
                if (c == null || !rec.wanted.contains(WorldSnapshot.key(cx, cz))) continue;
                for (int cy = base.getY() >> 4; cy < base.getY() + size >> 4; cy++) {
                    char[] s = c.blocks[cy];
                    if (s == null) continue;
                    for (int i = 0; i < 4096; i++) {
                        if (s[i] == 0) continue;
                        int x = (cx << 4) + (i & 15), y = (cy << 4) + (i >> 8), z = (cz << 4) + (i >> 4 & 15);
                        if (!reach.visible(x, y, z)) {
                            sealedBlocks++;
                            continue;
                        }
                        BlockPos p = new BlockPos(x, y, z);
                        if (rec.changed.containsKey(p)) continue;
                        note(p);
                        out.add(p);
                    }
                }
            }
        }
        return out;
    }

    private void note(BlockPos p) {
        Block b = world.getBlockState(p).getBlock();
        if (b.getMaterial() == Material.air || BlockMesher.hasStaticModel(b)) return;
        if (world.tileEntities.containsKey(p) && rec.isSpecialSupported(p)) return;
        if (b == net.minecraft.init.Blocks.barrier) {
            barriers++;
            return;
        }
        String key = Block.blockRegistry.getNameForObject(b) + (b.getRenderType() == -1 ? " (drawn as an effect or not at all)" : " (drawn by a renderer this version does not know)");
        Integer n = skipped.get(key);
        skipped.put(key, n == null ? 1 : n + 1);
    }

    private static void add(ObjMesh mesh, List<Quad> quads, BlockPos p, BlockPos base) {
        int dx = p.getX() - base.getX(), dy = p.getY() - base.getY(), dz = p.getZ() - base.getZ();
        for (Quad q : quads) mesh.face(q.material, q.xyz, dx, dy, dz, q.uv, q.rgb);
    }

    /**
     * Which cells can be seen from anywhere open: from the sky, from the sides of the area or from the camera path.
     * Blocks around sealed caves are left out, which also drops the underside of the world.
     */
    private final class Reach {
        private int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        private int w, d, h;
        private final BitSet open;
        private int[] queue = new int[1 << 16];
        private int head, tail;

        Reach() {
            int top = 0;
            for (Map.Entry<Long, WorldSnapshot.Column> e : world.columns.entrySet()) {
                int x = (int) (e.getKey() >> 32) << 4, z = (int) (long) e.getKey() << 4;
                x0 = Math.min(x0, x);
                z0 = Math.min(z0, z);
                x1 = Math.max(x1, x + 16);
                z1 = Math.max(z1, z + 16);
                for (int y = 0; y < 16; y++) if (e.getValue().blocks[y] != null) top = Math.max(top, y);
            }
            w = Math.max(0, x1 - x0);
            d = Math.max(0, z1 - z0);
            h = Math.min(256, (top + 1 << 4) + 1);
            open = new BitSet();
            if ((long) w * d * h > Integer.MAX_VALUE) return; // too large to analyse: everything counts as visible
            BitSet free = new BitSet(w * d * h);
            boolean[] opaque = new boolean[1 << 16];
            for (int i = 0; i < opaque.length; i++) {
                net.minecraft.block.state.IBlockState s = Block.BLOCK_STATE_IDS.getByValue(i);
                opaque[i] = s != null && s.getBlock().isOpaqueCube();
            }
            for (int cz = z0 >> 4; cz < z1 >> 4; cz++) {
                for (int cx = x0 >> 4; cx < x1 >> 4; cx++) {
                    WorldSnapshot.Column c = world.column(cx, cz);
                    for (int y = 0; y < h; y++) {
                        char[] s = c == null || y > 255 ? null : c.blocks[y >> 4];
                        for (int z = 0; z < 16; z++) {
                            int row = index((cx << 4) - x0, y, (cz << 4) + z - z0);
                            if (s == null) free.set(row, row + 16);
                            else for (int x = 0; x < 16; x++) if (!opaque[s[(y & 15) << 8 | z << 4 | x]]) free.set(row + x);
                        }
                    }
                }
            }
            for (BlockPos p : rec.changed.keySet()) if (inside(p.getX(), p.getY(), p.getZ())) free.set(index(p.getX() - x0, p.getY(), p.getZ() - z0));
            for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
                push(free, x, h - 1, z);
                if (x == 0 || z == 0 || x == w - 1 || z == d - 1) for (int y = 0; y < h; y++) push(free, x, y, z);
            }
            for (BlockPos p : rec.cameraCells) if (inside(p.getX(), p.getY(), p.getZ())) push(free, p.getX() - x0, p.getY(), p.getZ() - z0);
            while (head != tail) {
                int i = queue[head];
                head = head + 1 & queue.length - 1;
                int x = i % w, z = i / w % d, y = i / w / d;
                push(free, x - 1, y, z);
                push(free, x + 1, y, z);
                push(free, x, y - 1, z);
                push(free, x, y + 1, z);
                push(free, x, y, z - 1);
                push(free, x, y, z + 1);
            }
            queue = null;
        }

        private int index(int x, int y, int z) {
            return (y * d + z) * w + x;
        }

        private boolean inside(int x, int y, int z) {
            return x >= x0 && x < x1 && z >= z0 && z < z1 && y >= 0 && y < h;
        }

        private void push(BitSet free, int x, int y, int z) {
            if (x < 0 || y < 0 || z < 0 || x >= w || y >= h || z >= d) return;
            int i = index(x, y, z);
            if (!free.get(i) || open.get(i)) return;
            open.set(i);
            queue[tail] = i;
            tail = tail + 1 & queue.length - 1;
            if (tail != head) return;
            int[] bigger = new int[queue.length * 2];
            System.arraycopy(queue, head, bigger, 0, queue.length - head);
            System.arraycopy(queue, 0, bigger, queue.length - head, head);
            head = 0;
            tail = queue.length;
            queue = bigger;
        }

        private boolean isOpen(int x, int y, int z) {
            return y >= h || y >= 0 && (!inside(x, y, z) || open.get(index(x - x0, y, z - z0)));
        }

        /** A space that nothing open leads to. The inside of a solid block does not count. */
        boolean closed(BlockPos p) {
            return queue == null && !isOpen(p.getX(), p.getY(), p.getZ()) && !world.getBlockState(p).getBlock().isOpaqueCube();
        }

        boolean visible(int x, int y, int z) {
            return queue != null || isOpen(x, y, z) || isOpen(x - 1, y, z) || isOpen(x + 1, y, z) || isOpen(x, y - 1, z)
                    || isOpen(x, y + 1, z) || isOpen(x, y, z - 1) || isOpen(x, y, z + 1);
        }
    }
}
