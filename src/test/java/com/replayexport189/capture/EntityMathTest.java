package com.replayexport189.capture;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class EntityMathTest {
    private static final double[] POSE = {1.5, -2, 0.25, 0.5, 0.5, -0.5, 0.5, 2, 1, 0.75};

    @Test
    public void decomposeUndoesCompose() {
        double[] m = Affine.compose(POSE);
        assertTrue(Affine.det(m) > 0);
        assertEquals(0, Affine.maxDifference(m, Affine.compose(Affine.decompose(m))), 1e-9);
    }

    @Test
    public void inverseGivesIdentity() {
        double[] m = Affine.compose(POSE);
        assertEquals(0, Affine.maxDifference(Affine.IDENTITY, Affine.mul(m, Affine.inverse(m))), 1e-9);
        assertNull(Affine.inverse(new double[12]));
    }

    @Test
    public void flattenedPartKeepsFiniteRotation() {
        double[] m = Affine.compose(new double[]{0, 0, 0, 1, 0, 0, 0, 0, 0, 0});
        for (double v : Affine.decompose(m)) assertTrue(!Double.isNaN(v));
    }

    private static float[][] quad(float x, float z) {
        return new float[][]{{x, 0, z, x + 1, 0, z, x + 1, 1, z, x, 1, z}, new float[8], new float[4]};
    }

    @Test
    public void onlyOverlappingLayersAreLifted() {
        List<float[][]> quads = new ArrayList<float[][]>();
        quads.add(quad(0, 0));
        quads.add(quad(0, 0));    // same place: one step out
        quads.add(quad(0.99F, 0)); // a neighbour
        quads.add(quad(0, 0.5F)); // another plane
        EntityWriter.separate(quads);
        assertEquals(0, quads.get(0)[0][2], 0);
        assertEquals(0.001, quads.get(1)[0][2], 1e-6);
        assertEquals(0, quads.get(2)[0][2], 0);
        assertEquals(0.5, quads.get(3)[0][2], 0);
    }

    @Test
    public void tintsArePaintedIntoColoursOnly() {
        int[] argb = {0x80FFFFFF, 0xFF102030};
        EntityWriter.paint(argb, 0xFF0000);
        assertArrayEquals(new int[]{0x80FF0000, 0xFF100000}, argb);
        assertEquals("", EntityWriter.tintName(0xFFFFFF));
        assertEquals("_ff0000", EntityWriter.tintName(0xFF0000));
    }
}
