package com.replayexport189.capture;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.lang.reflect.Method;

/** Minecraft's light colours (sun, torches, brightness setting) at the start of the export, without torch flicker. */
public final class Lightmap {
    private final int[] colors;

    Lightmap(Minecraft mc, float partial) throws ReflectiveOperationException {
        EntityRenderer r = mc.entityRenderer;
        Method update = ReflectionHelper.findMethod(EntityRenderer.class, null,
                new String[]{"updateLightmap", "func_78472_g"}, float.class);
        String[] flicker = {"torchFlickerX", "field_78514_e"};
        float old = ReflectionHelper.<Float, EntityRenderer>getPrivateValue(EntityRenderer.class, r, flicker);
        ReflectionHelper.setPrivateValue(EntityRenderer.class, r, 0F, flicker);
        ReflectionHelper.setPrivateValue(EntityRenderer.class, r, true, "lightmapUpdateNeeded", "field_78536_aa");
        update.invoke(r, partial);
        colors = ReflectionHelper.<int[], EntityRenderer>getPrivateValue(EntityRenderer.class, r,
                "lightmapColors", "field_78504_Q").clone();
        ReflectionHelper.setPrivateValue(EntityRenderer.class, r, old, flicker);
    }

    /** @param block and sky are light levels times 16, as in vertex data; smooth lighting gives values in between */
    int apply(int r, int g, int b, int block, int sky) {
        float x = Math.min(block / 16F, 15), y = Math.min(sky / 16F, 15);
        int x0 = (int) x, y0 = (int) y, x1 = Math.min(x0 + 1, 15), y1 = Math.min(y0 + 1, 15);
        int c00 = colors[y0 * 16 + x0], c10 = colors[y0 * 16 + x1], c01 = colors[y1 * 16 + x0], c11 = colors[y1 * 16 + x1];
        int out = 0;
        int[] in = {r, g, b};
        for (int i = 0; i < 3; i++) {
            int s = 16 - 8 * i;
            float top = (c00 >> s & 255) + ((c10 >> s & 255) - (c00 >> s & 255)) * (x - x0);
            float bottom = (c01 >> s & 255) + ((c11 >> s & 255) - (c01 >> s & 255)) * (x - x0);
            out |= Math.round(in[i] * (top + (bottom - top) * (y - y0)) / 255F) << s;
        }
        return out;
    }
}
