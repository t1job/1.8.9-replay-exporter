package com.replayexport189.capture;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Copy of blocks, light and biomes, so meshing does not depend on which chunks the client still has loaded. */
final class WorldSnapshot implements IBlockAccess {
    static final class Column {
        final char[][] blocks = new char[16][];
        final byte[][] blockLight = new byte[16][];
        final byte[][] skyLight = new byte[16][];
        byte[] biomes;
    }

    final Map<Long, Column> columns = new HashMap<Long, Column>();
    /** Needed for block states that depend on them, such as the plant in a flower pot. */
    final Map<BlockPos, TileEntity> tileEntities = new HashMap<BlockPos, TileEntity>();
    private final boolean hasSky;

    WorldSnapshot(boolean hasSky) {
        this.hasSky = hasSky;
    }

    static long key(int x, int z) {
        return (long) x << 32 | z & 0xFFFFFFFFL;
    }

    Column column(int x, int z) {
        return columns.get(key(x, z));
    }

    void put(Chunk chunk) {
        Column c = new Column();
        ExtendedBlockStorage[] storage = chunk.getBlockStorageArray();
        for (int y = 0; y < 16; y++) {
            if (storage[y] == null) continue;
            c.blocks[y] = storage[y].getData().clone();
            copyLight(c, y, storage[y]);
        }
        c.biomes = chunk.getBiomeArray().clone();
        columns.put(key(chunk.xPosition, chunk.zPosition), c);
    }

    /** Section -> all its light states with the sample from which they count; only sections whose light has changed. */
    final Map<BlockPos, List<Light>> lightHistory = new LinkedHashMap<BlockPos, List<Light>>();

    static final class Light {
        final int start;
        final byte[] block, sky;

        Light(int start, byte[] block, byte[] sky) {
            this.start = start;
            this.block = block;
            this.sky = sky;
        }

        /** Sum of all differences in light level. */
        int distance(Light o) {
            return this == o ? 0 : distance(block, o.block) + distance(sky, o.sky);
        }

        private static int distance(byte[] a, byte[] b) {
            if (a == null || b == null || a == b) return 0;
            int d = 0;
            for (int i = 0; i < a.length; i++)
                d += Math.abs((a[i] & 15) - (b[i] & 15)) + Math.abs((a[i] >> 4 & 15) - (b[i] >> 4 & 15));
            return d;
        }
    }

    /** @return whether it is different from before */
    boolean updateLight(BlockPos section, ExtendedBlockStorage s, int sample) {
        Column c = column(section.getX(), section.getZ());
        int y = section.getY();
        byte[] block = c.blockLight[y], sky = c.skyLight[y];
        if (block != null && Arrays.equals(block, s.getBlocklightArray().getData())
                && (sky == null || s.getSkylightArray() == null || Arrays.equals(sky, s.getSkylightArray().getData()))) return false;
        copyLight(c, y, s);
        List<Light> l = lightHistory.get(section);
        if (l == null) {
            lightHistory.put(section, l = new ArrayList<Light>());
            if (block != null) l.add(new Light(-1, block, sky));
        }
        l.add(new Light(l.isEmpty() ? -1 : sample, c.blockLight[y], c.skyLight[y]));
        return true;
    }

    static Light lightAt(List<Light> history, int sample) {
        int a = 0, b = history.size() - 1;
        while (a < b) {
            int m = a + b + 1 >> 1;
            if (history.get(m).start <= sample) a = m;
            else b = m - 1;
        }
        return history.get(a);
    }

    /** Makes the light of that moment the current one. */
    void showLight(int sample, Iterable<BlockPos> sections) {
        for (BlockPos s : sections) {
            Column c = column(s.getX(), s.getZ());
            Light l = lightAt(lightHistory.get(s), sample);
            c.blockLight[s.getY()] = l.block;
            c.skyLight[s.getY()] = l.sky;
        }
    }

    static void copyLight(Column c, int y, ExtendedBlockStorage s) {
        c.blockLight[y] = s.getBlocklightArray().getData().clone();
        c.skyLight[y] = s.getSkylightArray() == null ? null : s.getSkylightArray().getData().clone();
    }

    static int index(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | x & 15;
    }

    void set(BlockPos p, char state) {
        Column c = column(p.getX() >> 4, p.getZ() >> 4);
        int y = p.getY() >> 4;
        if (c.blocks[y] == null) c.blocks[y] = new char[4096];
        c.blocks[y][index(p.getX(), p.getY(), p.getZ())] = state;
    }

    char id(int x, int y, int z) {
        if (y < 0 || y > 255) return 0;
        Column c = column(x >> 4, z >> 4);
        char[] s = c == null ? null : c.blocks[y >> 4];
        return s == null ? 0 : s[index(x, y, z)];
    }

    @Override
    public IBlockState getBlockState(BlockPos p) {
        IBlockState s = Block.BLOCK_STATE_IDS.getByValue(id(p.getX(), p.getY(), p.getZ()));
        return s == null ? Blocks.air.getDefaultState() : s;
    }

    @Override
    public BiomeGenBase getBiomeGenForCoords(BlockPos p) {
        Column c = column(p.getX() >> 4, p.getZ() >> 4);
        BiomeGenBase b = c == null ? null
                : BiomeGenBase.getBiome(c.biomes[(p.getZ() & 15) << 4 | p.getX() & 15] & 255);
        return b == null ? BiomeGenBase.plains : b;
    }

    @Override
    public TileEntity getTileEntity(BlockPos pos) {
        return tileEntities.get(pos);
    }

    /** Same rules as ChunkCache.getCombinedLight. */
    @Override
    public int getCombinedLight(BlockPos pos, int minBlockLight) {
        return lightExt(pos, true) << 20 | Math.max(lightExt(pos, false), minBlockLight) << 4;
    }

    private int lightExt(BlockPos p, boolean sky) {
        if (sky && !hasSky) return 0;
        if (p.getY() < 0 || p.getY() > 255) return sky ? 15 : 0;
        if (!getBlockState(p).getBlock().getUseNeighborBrightness()) return light(p.getX(), p.getY(), p.getZ(), sky);
        int max = 0;
        for (EnumFacing f : EnumFacing.values())
            max = Math.max(max, light(p.getX() + f.getFrontOffsetX(), p.getY() + f.getFrontOffsetY(), p.getZ() + f.getFrontOffsetZ(), sky));
        return max;
    }

    private int light(int x, int y, int z, boolean sky) {
        if (y < 0) y = 0;
        Column c = y > 255 ? null : column(x >> 4, z >> 4);
        byte[] l = c == null ? null : (sky ? c.skyLight : c.blockLight)[y >> 4];
        if (l == null) return sky ? 15 : 0;
        int i = index(x, y, z);
        return (i & 1) == 0 ? l[i >> 1] & 15 : l[i >> 1] >> 4 & 15;
    }

    @Override
    public boolean isAirBlock(BlockPos pos) {
        return getBlockState(pos).getBlock().isAir(this, pos);
    }

    @Override
    public boolean extendedLevelsInChunkCache() {
        return false;
    }

    @Override
    public int getStrongPower(BlockPos pos, EnumFacing direction) {
        IBlockState s = getBlockState(pos);
        return s.getBlock().getStrongPower(this, pos, s, direction);
    }

    @Override
    public WorldType getWorldType() {
        return WorldType.DEFAULT;
    }

    @Override
    public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean fallback) {
        return getBlockState(pos).getBlock().isSideSolid(this, pos, side);
    }
}
