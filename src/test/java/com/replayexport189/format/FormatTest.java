package com.replayexport189.format;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Collections;
import java.util.Locale;

import static org.junit.Assert.*;

public class FormatTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final float[] XYZ = {0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0};
    private static final float[] UV = {0, 0, 1, 0, 1, 1, 0, 1};

    private static ReplayArchive archive() {
        return new ReplayArchive(new int[]{16, 0, -32}, Collections.singletonMap("minecraft", "1.8.9"));
    }

    private static ReplayArchive full(String faceMaterial, String meshPart) throws IOException {
        ReplayArchive a = archive();
        a.putFile("t.png", new byte[]{1});
        a.putMaterials("m.mtl", Collections.singletonList(new ReplayArchive.Material("mat", "t.png", true, null)));
        ObjMesh w = new ObjMesh("m.mtl", "sec");
        w.quad("mat", XYZ, UV, 0x80FF00);
        a.putWorldMesh("sec", w, new int[]{0, 16, 0});
        CapturedEntity e = new CapturedEntity();
        e.sample("transform", 0, 1, 2, 3);
        e.sample("root", 0, 0, 0, 0, 1, 0, 0, 0);
        ObjMesh m = new ObjMesh("m.mtl", "e");
        m.group(meshPart);
        m.quad(faceMaterial, XYZ, UV, -1);
        e.setMesh(m);
        a.putEntity("Player", e);
        return a;
    }

    @Test
    public void animLayoutMatchesSpec() throws IOException {
        CapturedEntity e = new CapturedEntity();
        e.sample("transform", 5, 1, 2, 3);
        e.sample("transform", 6, 4, 5, 6);
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(e.animBytes()));
        assertEquals(1, in.readInt());
        assertEquals("transform", in.readUTF());
        assertEquals(1, in.readByte());
        assertEquals(5, in.readInt());
        assertEquals(2, in.readInt());
        for (float f : new float[]{1, 4, 2, 5, 3, 6}) assertEquals(f, in.readFloat(), 0);
        assertEquals(0, in.available());
    }

    @Test
    public void gapStartsNewCurve() {
        CapturedEntity e = new CapturedEntity();
        e.sample("p", 0, 0, 0, 0);
        e.sample("p", 1, 0, 0, 0);
        e.sample("p", 4, 0, 0, 0);
        assertEquals(2, e.curves.get("p").size());
        assertEquals(4, e.curves.get("p").get(1).start);
    }

    @Test
    public void stillPartsKeepTheEndsOfThePause() {
        CapturedEntity e = new CapturedEntity();
        double[] x = {0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 2, 3};
        for (int i = 0; i < x.length; i++) e.sample("p", 5 + i, x[i], 0, 0);
        java.util.List<AnimCurve> c = e.curves.get("p").get(0).compact();
        assertEquals(3, c.size());
        assertEquals(2, c.get(0).samples.size()); // 0 and the first 1
        assertEquals(0, c.get(1).format);
        assertEquals(c.get(0).end(), c.get(1).start);
        assertEquals(c.get(1).end(), c.get(2).start);
        assertEquals(1, c.get(2).samples.get(0)[0], 0); // the last 1
        assertEquals(17, c.get(2).end());
    }

    @Test
    public void posesBetweenSamplesAreKeptOnlyWhereNeeded() {
        CapturedEntity e = new CapturedEntity();
        // Steps 0 to 3 straight, 3 to 6 bent, 7 and 8 after the last sample; then away, and back at step 12
        double[] x = {0, 1, 2, 3, 5, 6, 6, 7, 8};
        for (int i = 0; i < x.length; i++) e.step("p", i, 3, x[i], 0, 0);
        e.step("p", 11, 3, 40, 0, 0); // back, but not at a sample yet
        e.step("p", 12, 3, 50, 0, 0);
        e.finishSteps(3);
        StringBuilder s = new StringBuilder();
        for (float[] row : e.between.get("p")) s.append((int) row[0]).append(':').append((int) row[1]).append(' ');
        assertEquals("4:5 5:6 7:7 8:8 ", s.toString());
        assertEquals(2, e.curves.get("p").size());
        assertEquals(3, e.curves.get("p").get(0).samples.size());
        assertEquals(4, e.curves.get("p").get(1).start);
    }

    @Test
    public void shortMovementInsideAPauseKeepsItsNeighbours() {
        CapturedEntity e = new CapturedEntity();
        for (int i = 0; i <= 60; i++) e.step("p", i, 3, i == 31 ? 5 : 0, 0, 0); // between samples 10 and 11
        boolean[] key = new boolean[21];
        for (AnimCurve c : e.curves.get("p").get(0).compact())
            if (c.format > 0) for (int i = 0; i < c.samples.size(); i++) key[c.start + i] = true;
        assertTrue(key[0] && key[10] && key[11] && key[20]);
        assertTrue(!key[5] && !key[15]);
    }

    @Test
    public void quaternionSignIsContinuous() {
        CapturedEntity e = new CapturedEntity();
        e.sample("p", 0, 0, 0, 0, 1, 0, 0, 0);
        e.sample("p", 1, 0, 0, 0, -0.99, 0.1, 0, 0);
        assertTrue(e.curves.get("p").get(0).samples.get(1)[3] > 0);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNaN() {
        new CapturedEntity().sample("p", 0, Double.NaN, 0, 0);
    }

    @Test
    public void numbersIgnoreLocaleAndExponents() {
        Locale old = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try {
            StringBuilder sb = new StringBuilder();
            for (double d : new double[]{-0.0625, 1e-9, 12345.5, 0.1, -3}) ObjMesh.num(sb.append(' '), d);
            assertEquals(" -0.0625 0 12345.5 0.1 -3", sb.toString());
        } finally {
            Locale.setDefault(old);
        }
    }

    @Test
    public void matrixQuaternionRoundTrip() {
        double[] q = Quat.zyx(0.3, -2.8, 1.1);
        double[][] m = new double[3][3];
        for (int c = 0; c < 3; c++) {
            double[] v = Quat.rotate(q, c == 0 ? 1 : 0, c == 1 ? 1 : 0, c == 2 ? 1 : 0);
            for (int r = 0; r < 3; r++) m[r][c] = v[r];
        }
        double[] p = Quat.fromMatrix(m);
        double dot = 0;
        for (int i = 0; i < 4; i++) dot += p[i] * q[i];
        assertEquals(1, Math.abs(dot), 1e-9);
    }

    @Test
    public void savesValidRepeatableFile() throws IOException {
        File a = new File(tmp.getRoot(), "a.replay"), b = new File(tmp.getRoot(), "b.replay");
        full("mat", "root").save(a);
        full("mat", "root").save(b);
        assertArrayEquals(Files.readAllBytes(a.toPath()), Files.readAllBytes(b.toPath()));
        assertEquals("no temp files left", 2, tmp.getRoot().list().length);
    }

    @Test
    public void validatorRejectsUndefinedMaterialAndUnanimatedPart() throws IOException {
        for (ReplayArchive bad : new ReplayArchive[]{full("nope", "root"), full("mat", "nope")}) {
            File f = new File(tmp.getRoot(), "bad.replay");
            try {
                bad.save(f);
                fail("accepted invalid file");
            } catch (IOException expected) {
                assertFalse(f.exists());
            }
        }
    }

    @Test
    public void clashingAndUnsafeNames() throws IOException {
        ReplayArchive a = archive();
        CapturedEntity e = new CapturedEntity();
        e.sample("transform", 0, 0, 0, 0);
        assertEquals("a_b", a.putEntity("a/b", e));
        assertEquals("a_b_1", a.putEntity("a/b", e));
    }

    private static int count(String obj, String prefix) {
        int n = 0;
        for (String l : obj.split("\n")) if (l.startsWith(prefix)) n++;
        return n;
    }

    private static String text(ObjMesh m) {
        return m.toString();
    }

    @Test
    public void meshSharesCornersButNeverWholeFaces() {
        ObjMesh m = new ObjMesh("m.mtl", "x");
        int[] white = {0xFFFFFE, 0xFFFFFE, 0xFFFFFE, 0xFFFFFE};
        m.face("mat", XYZ, 0, 0, 0, UV, white);
        m.face("mat", XYZ, 1, 0, 0, UV, white); // neighbour: shares two corners
        assertEquals(6, count(text(m), "v "));
        assertEquals(4, count(text(m), "vt "));
        m.face("mat", XYZ, 0, 0, 0, UV, white); // same place: Blender would drop it if it used the same corners
        assertEquals(10, count(text(m), "v "));
        assertEquals(3, m.quads());
    }

    @Test
    public void cornersKeepTheirOwnColour() {
        ObjMesh m = new ObjMesh("m.mtl", "x");
        m.face("mat", XYZ, 0, 0, 0, UV, new int[]{0xFF0000, 0x00FF00, 0x0000FF, 0});
        String t = text(m);
        assertTrue(t, t.contains("v 0 0 0 1 0 0\n") && t.contains("v 1 0 0 0 1 0\n") && t.contains("v 0 1 0 0 0 0\n"));
    }

    @Test
    public void timedMeshes() throws IOException {
        File f = new File(tmp.getRoot(), "t.replay");
        for (int[] range : new int[][]{{3, 9}, {4, 4}, {9, 3}}) {
            ReplayArchive a = full("mat", "root");
            ObjMesh w = new ObjMesh("m.mtl", "timed");
            w.quad("mat", XYZ, UV, 0xFFFFFF);
            a.putWorldMesh("timed", w, new int[]{0, 0, 0}, range[0], range[1]);
            try {
                a.save(f);
                assertTrue("accepted a mesh that ends before it starts", range[0] <= range[1]);
            } catch (IOException e) {
                assertTrue(e.toString(), range[0] > range[1]);
                continue;
            }
            java.util.zip.ZipFile z = new java.util.zip.ZipFile(f);
            com.google.gson.JsonObject o = new com.google.gson.JsonParser().parse(new java.io.InputStreamReader(
                    z.getInputStream(z.getEntry("world.json")))).getAsJsonObject().getAsJsonObject("timed");
            z.close();
            assertEquals(range[0], o.get("startTick").getAsInt());
            assertEquals(range[1], o.get("endTick").getAsInt());
        }
    }

    @Test
    public void largeFilesSurviveCompressionInMemory() throws IOException {
        byte[] data = new byte[300000];
        for (int i = 0; i < data.length; i++) data[i] = (byte) (i * i >> 7);
        ReplayArchive a = full("mat", "root");
        a.putFile("big.bin", data);
        File f = new File(tmp.getRoot(), "big.replay");
        a.save(f);
        java.util.zip.ZipFile z = new java.util.zip.ZipFile(f);
        byte[] back = com.google.common.io.ByteStreams.toByteArray(z.getInputStream(z.getEntry("big.bin")));
        z.close();
        assertArrayEquals(data, back);
    }
}
