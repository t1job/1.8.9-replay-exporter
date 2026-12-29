package com.replayexport189.capture;

import com.google.gson.JsonObject;
import com.replayexport189.format.ReplayArchive;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.util.EnumWorldBlockLayer;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Materials and images of the world. Pixels are read from the textures the game has loaded, so resource packs work.
 * Still textures share the block atlas; every animated texture becomes its own sprite sheet.
 */
final class WorldTextures {
    static final String MTL = "world.mtl";
    static final String GRASS = "grass_block";
    /** Ends the name of materials that show from both sides; the game draws all other block faces from the front only. */
    static final String TWO_SIDED = "_2s";
    private static final String ATLAS = "world.png";
    private static final int MAX_SHEET_HEIGHT = 16384;

    private static final class Sheet {
        byte[] png;
        int frames;
        int frameTime;
        boolean interpolate;
    }

    private final Minecraft mc = Minecraft.getMinecraft();
    final int width;
    final int height;
    final int[] atlas;
    private final List<TextureAtlasSprite> sprites;
    private final Map<Long, TextureAtlasSprite> byUv = new HashMap<Long, TextureAtlasSprite>();
    private final Map<TextureAtlasSprite, Boolean> transparent = new HashMap<TextureAtlasSprite, Boolean>();
    private final Map<TextureAtlasSprite, Sheet> sheets = new HashMap<TextureAtlasSprite, Sheet>();
    private final Map<String, ReplayArchive.Material> materials = new TreeMap<String, ReplayArchive.Material>();
    private final Map<String, byte[]> files = new LinkedHashMap<String, byte[]>();
    private final Map<ResourceLocation, String> special = new HashMap<ResourceLocation, String>();

    private boolean usedByEntities;

    WorldTextures() {
        mc.getTextureManager().bindTexture(TextureMap.locationBlocksTexture);
        int[] size = new int[2];
        atlas = GlState.boundTexture(size);
        width = size[0];
        height = size[1];
        Map<String, TextureAtlasSprite> map = ReflectionHelper.getPrivateValue(TextureMap.class, mc.getTextureMapBlocks(),
                "mapUploadedSprites", "field_94252_e");
        sprites = new ArrayList<TextureAtlasSprite>(map.values());
        // Animated sprites show whatever frame was current; store frame 0 so exports do not depend on timing
        for (TextureAtlasSprite s : sprites) {
            if (!s.hasAnimationMetadata() || s.getFrameCount() == 0) continue;
            int[] frame = s.getFrameTextureData(0)[0];
            for (int y = 0; y < s.getIconHeight(); y++)
                System.arraycopy(frame, y * s.getIconWidth(), atlas, (s.getOriginY() + y) * width + s.getOriginX(), s.getIconWidth());
        }
    }

    private TextureAtlasSprite spriteAt(float u, float v) {
        long key = (long) Float.floatToIntBits(u) << 32 | Float.floatToIntBits(v) & 0xFFFFFFFFL;
        TextureAtlasSprite s = byUv.get(key);
        if (s != null) return s;
        for (TextureAtlasSprite t : sprites) {
            if (u >= t.getMinU() && u <= t.getMaxU() && v >= t.getMinV() && v <= t.getMaxV()) {
                byUv.put(key, t);
                return t;
            }
        }
        return null;
    }

    private boolean isTransparent(TextureAtlasSprite s) {
        Boolean b = transparent.get(s);
        if (b == null) {
            b = false;
            for (int y = 0; y < s.getIconHeight() && !b; y++) {
                for (int x = 0; x < s.getIconWidth(); x++) {
                    if (atlas[(s.getOriginY() + y) * width + s.getOriginX() + x] >>> 24 != 255) {
                        b = true;
                        break;
                    }
                }
            }
            transparent.put(s, b);
        }
        return b;
    }

    /** Picks the material for a block quad. Coordinates of animated textures are changed in place to fit their sheet. */
    String block(EnumWorldBlockLayer layer, float[] uv, boolean twoSided) throws IOException {
        TextureAtlasSprite s = spriteOf(uv);
        boolean alpha = layer != EnumWorldBlockLayer.SOLID && (s == null || isTransparent(s) || s.hasAnimationMetadata());
        boolean blended = layer == EnumWorldBlockLayer.TRANSLUCENT && alpha;
        if (s == null || !s.hasAnimationMetadata() || s.getFrameCount() < 2) {
            String name = (blended ? "world_trans" : alpha ? "world_dithered" : "world") + (twoSided ? TWO_SIDED : "");
            add(name, ATLAS, alpha, blended, null);
            return name;
        }
        String id = id(s);
        String name = "anim_" + id + (blended ? "_trans" : alpha ? "_dithered" : "") + (twoSided ? TWO_SIDED : "");
        add(name, "textures/" + id + ".png", alpha, blended, toSheet(s, uv));
        return name;
    }

    /** All pictures of a sprite, or its only one. */
    List<int[]> frames(TextureAtlasSprite s) {
        List<int[]> out = new ArrayList<int[]>();
        int w = s.getIconWidth(), h = s.getIconHeight();
        if (s.hasAnimationMetadata() && s.getFrameCount() > 1) {
            for (int i = 0; i < s.getFrameCount(); i++) out.add(s.getFrameTextureData(i)[0].clone());
        } else {
            int[] argb = new int[w * h];
            for (int y = 0; y < h; y++) System.arraycopy(atlas, (s.getOriginY() + y) * width + s.getOriginX(), argb, y * w, w);
            out.add(argb);
        }
        return out;
    }

    TextureAtlasSprite spriteOf(float[] uv) {
        return spriteAt((uv[0] + uv[2] + uv[4] + uv[6]) / 4, (uv[1] + uv[3] + uv[5] + uv[7]) / 4);
    }

    private static String id(TextureAtlasSprite s) {
        return s.getIconName().replaceAll("^minecraft:(blocks|items)/", "").replaceAll("[^A-Za-z0-9_-]", "_");
    }

    /** Name of the picture on the first quad. */
    String spriteName(float[] uv) {
        TextureAtlasSprite s = spriteOf(uv);
        return s == null ? "item" : id(s);
    }

    /** Moves the coordinates of an animated texture from the atlas to its own sheet. */
    private Sheet toSheet(TextureAtlasSprite s, float[] uv) throws IOException {
        Sheet sheet = sheets.get(s);
        if (sheet == null) {
            sheets.put(s, sheet = sheet(s));
            files.put("textures/" + id(s) + ".png", sheet.png);
        }
        for (int i = 0; i < 4; i++) {
            uv[i * 2] = (uv[i * 2] - s.getMinU()) / (s.getMaxU() - s.getMinU());
            uv[i * 2 + 1] = (uv[i * 2 + 1] - s.getMinV()) / (s.getMaxV() - s.getMinV()) / sheet.frames;
        }
        return sheet;
    }

    /** Like {@link #block} for items and blocks that entities wear, hold or are; these materials light differently. */
    String entity(float[] uv, int tint, String suffix, JsonObject flags, Map<String, ReplayArchive.Material> into) throws IOException {
        TextureAtlasSprite s = spriteOf(uv);
        usedByEntities = true;
        String colored = EntityWriter.tintName(tint);
        boolean alpha = s == null || isTransparent(s) || s.hasAnimationMetadata();
        String name, file;
        boolean still = s == null || !s.hasAnimationMetadata() || s.getFrameCount() < 2;
        if (s != null && !colored.isEmpty()) { // a tinted copy of this one picture
            name = "ent_" + id(s) + colored + suffix;
            file = "entities/" + id(s) + colored + ".png";
            if (!files.containsKey(file)) {
                int w = s.getIconWidth(), h = s.getIconHeight();
                int[] argb = new int[w * h];
                for (int y = 0; y < h; y++) System.arraycopy(atlas, (s.getOriginY() + y) * width + s.getOriginX(), argb, y * w, w);
                EntityWriter.paint(argb, tint);
                files.put(file, GlState.png(argb, w, h));
            }
            for (int i = 0; i < 4; i++) {
                uv[i * 2] = (uv[i * 2] - s.getMinU()) / (s.getMaxU() - s.getMinU());
                uv[i * 2 + 1] = (uv[i * 2 + 1] - s.getMinV()) / (s.getMaxV() - s.getMinV());
            }
        } else if (still) {
            name = (alpha ? "ent_atlas_cut" : "ent_atlas") + suffix;
            file = ATLAS;
        } else {
            name = "ent_anim_" + id(s) + suffix;
            file = "textures/" + id(s) + ".png";
            flags.add("spritesheet", json(toSheet(s, uv)));
        }
        if (!into.containsKey(name)) into.put(name, new ReplayArchive.Material(name, file, alpha, flags));
        return name;
    }

    private static JsonObject json(Sheet sheet) {
        JsonObject o = new JsonObject();
        o.addProperty("frames", sheet.frames);
        o.addProperty("frametime", sheet.frameTime);
        o.addProperty("interpolate", sheet.interpolate);
        return o;
    }

    /** The format plays frames in order at one speed; other orders and uneven timing are written out in full. */
    private static Sheet sheet(TextureAtlasSprite s) throws IOException {
        AnimationMetadataSection meta = ReflectionHelper.getPrivateValue(TextureAtlasSprite.class, s,
                "animationMetadata", "field_110982_k");
        int count = meta.getFrameCount() == 0 ? s.getFrameCount() : meta.getFrameCount();
        int step = 0;
        for (int i = 0; i < count; i++) step = gcd(meta.getFrameTimeSingle(i), step);
        List<Integer> order = new ArrayList<Integer>();
        for (int i = 0; i < count; i++) {
            int index = meta.getFrameCount() == 0 ? i : meta.getFrameIndex(i);
            for (int k = meta.getFrameTimeSingle(i) / step; k > 0; k--) order.add(index);
        }
        int w = s.getIconWidth(), h = s.getIconHeight();
        int frames = Math.min(order.size(), Math.max(1, MAX_SHEET_HEIGHT / h));
        int[] pixels = new int[w * h * frames];
        for (int i = 0; i < frames; i++)
            System.arraycopy(s.getFrameTextureData(order.get(i))[0], 0, pixels, i * w * h, w * h);
        Sheet sheet = new Sheet();
        sheet.png = GlState.png(pixels, w, h * frames);
        sheet.frames = frames;
        sheet.frameTime = step;
        sheet.interpolate = meta.isInterpolate();
        return sheet;
    }

    private static int gcd(int a, int b) {
        return b == 0 ? Math.max(a, 1) : gcd(b, a % b);
    }

    private void add(String name, String texture, boolean alpha, boolean blended, Sheet sheet) {
        if (materials.containsKey(name)) return;
        JsonObject f = new JsonObject();
        f.addProperty("vertexTint", true);
        f.addProperty("renderMode", blended ? "blended" : "dithered");
        if (sheet != null) f.add("spritesheet", json(sheet));
        materials.put(name, new ReplayArchive.Material(name, texture, alpha, f));
    }

    /** Unshaded grass sides: base and tinted overlay are combined by the format's own grass shader. */
    String grass() {
        TextureMap map = mc.getTextureMapBlocks();
        TextureAtlasSprite side = map.getAtlasSprite("minecraft:blocks/grass_side");
        TextureAtlasSprite overlay = map.getAtlasSprite("minecraft:blocks/grass_side_overlay");
        JsonObject f = new JsonObject();
        f.addProperty("vertexTint", true);
        f.addProperty("grassOverlayU", overlay.getMinU() - side.getMinU());
        f.addProperty("grassOverlayV", overlay.getMinV() - side.getMinV());
        materials.put(GRASS, new ReplayArchive.Material(GRASS, ATLAS, false, f));
        return GRASS;
    }

    /** Material for a texture used by a special renderer (chest, sign, skull, font). Call outside feedback mode. */
    String special(ResourceLocation location) throws IOException {
        String name = special.get(location);
        if (name != null) return name;
        name = "special_" + location.getResourcePath().replaceAll("^textures/", "").replaceAll("\\.png$", "")
                .replaceAll("[^A-Za-z0-9_-]", "_");
        special.put(location, name);
        mc.getTextureManager().bindTexture(location);
        int[] size = new int[2];
        int[] pixels = GlState.boundTexture(size);
        boolean alpha = false;
        for (int p : pixels) alpha |= p >>> 24 != 255;
        String file = "textures/" + name + ".png";
        files.put(file, GlState.png(pixels, size[0], size[1]));
        add(name, file, alpha, false, null);
        return name;
    }

    void write(ReplayArchive archive) throws IOException {
        if (materials.isEmpty() && !usedByEntities) return;
        archive.putFile(ATLAS, GlState.png(atlas, width, height));
        for (Map.Entry<String, byte[]> e : files.entrySet()) archive.putFile(e.getKey(), e.getValue());
        if (!materials.isEmpty()) archive.putMaterials(MTL, materials.values());
    }

    /** Something outside the world uses the block picture too. */
    void needAtlas() {
        usedByEntities = true;
    }

    int animatedCount() {
        return sheets.size();
    }
}
