package com.replayexport189.capture;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.resources.model.IBakedModel;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumWorldBlockLayer;
import net.minecraftforge.client.ForgeHooksClient;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Meshes one block or fluid by letting Minecraft's own BlockRendererDispatcher draw it into a buffer. Models, variants,
 * connections, culling, fluid heights, biome tint, ambient occlusion and face shading are therefore the game's.
 */
final class BlockMesher {
    /** Gap between a face and a second layer drawn on top of it (grass sides), so that Blender does not flicker. */
    private static final float LAYER_GAP = 0.002F;

    private final WorldSnapshot world;
    private final WorldTextures textures;
    /** Null: export plain tint only, for scenes that are lit in Blender. */
    private final Lightmap light;
    private final BlockRendererDispatcher dispatcher = Minecraft.getMinecraft().getBlockRendererDispatcher();
    private final WorldRenderer buffer = new WorldRenderer(0x40000);

    BlockMesher(WorldSnapshot world, WorldTextures textures, Lightmap light) {
        this.world = world;
        this.textures = textures;
        this.light = light;
    }

    static boolean hasStaticModel(Block block) {
        return block.getRenderType() == 1 || block.getRenderType() == 3;
    }

    List<Quad> mesh(BlockPos pos) throws IOException {
        IBlockState state = world.getBlockState(pos);
        Block block = state.getBlock();
        if (block.getMaterial() == Material.air || !hasStaticModel(block)) return Collections.emptyList();
        List<Quad> out = new ArrayList<Quad>(6);
        for (EnumWorldBlockLayer layer : EnumWorldBlockLayer.values()) {
            if (!block.canRenderInLayer(layer)) continue;
            ForgeHooksClient.setRenderLayer(layer);
            buffer.begin(7, DefaultVertexFormats.BLOCK);
            buffer.setTranslation(-pos.getX(), -pos.getY(), -pos.getZ());
            try {
                dispatcher.renderBlock(state, pos, world, buffer);
            } finally {
                buffer.setTranslation(0, 0, 0);
                buffer.finishDrawing();
                ForgeHooksClient.setRenderLayer(null);
            }
            read(out, state, pos, layer);
        }
        return out;
    }

    private void read(List<Quad> out, IBlockState state, BlockPos pos, EnumWorldBlockLayer layer) throws IOException {
        int quads = buffer.getVertexCount() / 4;
        if (quads == 0) return;
        ByteBuffer data = buffer.getByteBuffer();
        int stride = DefaultVertexFormats.BLOCK.getNextOffset();
        int[] tints = light == null ? tints(state, pos, quads) : null;
        for (int i = 0; i < quads; i++) {
            float[] xyz = new float[12];
            float[] uv = new float[8];
            int[] rgb = new int[4];
            for (int k = 0; k < 4; k++) {
                int at = (i * 4 + k) * stride;
                for (int c = 0; c < 3; c++) xyz[k * 3 + c] = data.getFloat(at + c * 4);
                uv[k * 2] = data.getFloat(at + 16);
                uv[k * 2 + 1] = data.getFloat(at + 20);
                rgb[k] = light == null ? tints[i] : light.apply(data.get(at + 12) & 255, data.get(at + 13) & 255,
                        data.get(at + 14) & 255, data.getShort(at + 24), data.getShort(at + 26));
            }
            // Also drops faces the game would cull if its chunk threads had not just changed the block's shared bounds
            if (!clearNeighbour(pos, xyz)) continue;
            int layers = 0;
            int back = -1;
            for (int k = 0; k < out.size(); k++) {
                int m = samePlace(out.get(k).xyz, xyz);
                if (m > 0) layers++;
                if (m < 0) back = k;
            }
            boolean twoSided = false;
            if (back >= 0) {
                // Plants, rails, vines and water surfaces have a back face in the same place, which renders black
                // patches in Blender. One face seen from both sides replaces the pair, lit like the upper side.
                Quad other = out.get(back);
                if (sameTexture(other.sourceUv, uv)) {
                    if (normal(xyz)[1] > normal(other.xyz)[1] + 0.01F) out.remove(back);
                    else {
                        if (!other.twoSided) out.set(back, new Quad(textures.block(layer, other.sourceUv.clone(), true),
                                other.xyz, other.uv, other.rgb, other.sourceUv, true));
                        continue;
                    }
                    twoSided = true;
                } else {
                    push(xyz, LAYER_GAP); // different pictures, such as the front and back of a sunflower
                }
            }
            if (layers > 0 && light == null && state.getBlock() == Blocks.grass) {
                Quad base = out.remove(out.size() - 1);
                out.add(new Quad(textures.grass(), base.xyz, base.uv, rgb));
                continue;
            }
            float[] source = uv.clone();
            String material = textures.block(layer, uv, twoSided);
            if (layers > 0) push(xyz, LAYER_GAP * layers);
            out.add(new Quad(material, xyz, uv, rgb, source, twoSided));
        }
    }

    /**
     * Handles faces on the edge of the block that touch another block. Renderers skip a surface lying exactly behind a
     * transparent one, so such faces are moved in a little, as Minecraft does for fluids.
     *
     * @return false if an opaque block covers the face, so that it can never be seen
     */
    private boolean clearNeighbour(BlockPos pos, float[] xyz) {
        Block own = world.getBlockState(pos).getBlock();
        for (EnumFacing f : EnumFacing.values()) {
            int axis = f.getAxis().ordinal(), step = f.getAxisDirection().getOffset();
            float edge = step > 0 ? 1 : 0;
            boolean on = true;
            for (int k = 0; k < 4; k++) on &= Math.abs(xyz[k * 3 + axis] - edge) < 1e-4F;
            if (!on || normal(xyz)[axis] * step < 0.5F) continue;
            Block next = world.getBlockState(pos.offset(f)).getBlock();
            if (next.isOpaqueCube()) return false;
            if (!own.isOpaqueCube() && (next.isFullCube() || next.getMaterial().isLiquid())) for (int k = 0; k < 4; k++) xyz[k * 3 + axis] -= step * 0.001F;
        }
        return true;
    }

    /** Whether two faces show the same part of the atlas, in any orientation. */
    private static boolean sameTexture(float[] a, float[] b) {
        for (int c = 0; c < 2; c++) {
            float a0 = 1, a1 = 0, b0 = 1, b1 = 0;
            for (int k = c; k < 8; k += 2) {
                a0 = Math.min(a0, a[k]);
                a1 = Math.max(a1, a[k]);
                b0 = Math.min(b0, b[k]);
                b1 = Math.max(b1, b[k]);
            }
            if (Math.abs(a0 - b0) > 1e-4F || Math.abs(a1 - b1) > 1e-4F) return false;
        }
        return true;
    }

    /** Tint of every quad, visiting them in the order BlockModelRenderer draws them. */
    private int[] tints(IBlockState state, BlockPos pos, int quads) {
        Block block = state.getBlock();
        int[] out = new int[quads];
        if (block.getRenderType() == 1) {
            java.util.Arrays.fill(out, block.colorMultiplier(world, pos));
            return mask(out);
        }
        IBakedModel model = dispatcher.getModelFromBlockState(state, world, pos);
        block.setBlockBoundsBasedOnState(world, pos); // as the renderer does; culling of stairs depends on it
        List<BakedQuad> drawn = new ArrayList<BakedQuad>();
        for (EnumFacing face : EnumFacing.values()) {
            List<BakedQuad> q = model.getFaceQuads(face);
            if (!q.isEmpty() && block.shouldSideBeRendered(world, pos.offset(face), face)) drawn.addAll(q);
        }
        drawn.addAll(model.getGeneralQuads());
        if (drawn.size() != quads) throw new IllegalStateException("Unexpected quad count for " + state);
        for (int i = 0; i < quads; i++) {
            BakedQuad q = drawn.get(i);
            out[i] = q.hasTintIndex() ? block.colorMultiplier(world, pos, q.getTintIndex()) : 0xFFFFFF;
        }
        return mask(out);
    }

    private static int[] mask(int[] c) {
        for (int i = 0; i < c.length; i++) c[i] &= 0xFFFFFF;
        return c;
    }

    /** @return 0 if the corners differ, 1 if both quads cover the same place, -1 if they also face opposite ways */
    private static int samePlace(float[] a, float[] b) {
        for (int i = 0; i < 4; i++) {
            boolean found = false;
            for (int k = 0; k < 4 && !found; k++) {
                // Wider than LAYER_GAP so that third layers are recognised too
                found = Math.abs(a[i * 3] - b[k * 3]) + Math.abs(a[i * 3 + 1] - b[k * 3 + 1])
                        + Math.abs(a[i * 3 + 2] - b[k * 3 + 2]) < 0.005F;
            }
            if (!found) return 0;
        }
        float[] n = normal(a), m = normal(b);
        return n[0] * m[0] + n[1] * m[1] + n[2] * m[2] < 0 ? -1 : 1;
    }

    private static float[] normal(float[] v) {
        float ax = v[6] - v[0], ay = v[7] - v[1], az = v[8] - v[2];
        float bx = v[9] - v[3], by = v[10] - v[4], bz = v[11] - v[5];
        float x = ay * bz - az * by, y = az * bx - ax * bz, z = ax * by - ay * bx;
        float l = (float) Math.sqrt(x * x + y * y + z * z);
        return l == 0 ? new float[3] : new float[]{x / l, y / l, z / l};
    }

    private static void push(float[] xyz, float distance) {
        float[] n = normal(xyz);
        for (int i = 0; i < 12; i++) xyz[i] += n[i % 3] * distance;
    }
}
