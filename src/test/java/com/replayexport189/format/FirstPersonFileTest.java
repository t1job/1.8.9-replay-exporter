package com.replayexport189.format;

import com.google.gson.JsonParser;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.zip.ZipFile;

import static org.junit.Assert.*;

public class FirstPersonFileTest {
    @Rule
    public TemporaryFolder dir = new TemporaryFolder();

    private static double[] pose(double x, double sign) {
        return new double[]{x, 64.1, -3, sign * 0.8, 0, sign * 0.6, 0, 70};
    }

    @Test
    public void rowsKeepFullPrecisionAndOneSideOfTheRotation() {
        FirstPersonFile f = new FirstPersonFile();
        f.add(null);
        f.add(pose(12345.123456789012, 1));
        f.add(null);
        double[] turned = pose(2, -1);
        f.add(turned);
        assertEquals(-0.8, turned[3], 0); // the caller's array stays as it was
        ByteBuffer b = ByteBuffer.wrap(f.bytes());
        assertEquals(4 * 64, b.remaining());
        assertTrue(Double.isNaN(b.getDouble(0)) && Double.isNaN(b.getDouble(2 * 64 + 56)));
        assertEquals(12345.123456789012, b.getDouble(64), 0);
        assertEquals(0.8, b.getDouble(3 * 64 + 24), 0);
        assertEquals(0.6, b.getDouble(3 * 64 + 40), 0);
        assertEquals(4, f.count);
        assertEquals(2, f.missing);
        assertNull(FirstPersonFile.problem(f.bytes(), 4));
    }

    @Test
    public void problemsAreFound() {
        FirstPersonFile f = new FirstPersonFile();
        assertNotNull(FirstPersonFile.problem(f.bytes(), 0));
        f.add(null);
        assertNotNull("nobody there", FirstPersonFile.problem(f.bytes(), 1));
        f.add(pose(1, 1));
        assertNull(FirstPersonFile.problem(f.bytes(), 2));
        assertNotNull("length", FirstPersonFile.problem(f.bytes(), 3));
        for (double[] bad : new double[][]{{0, Double.NaN}, {1, Double.POSITIVE_INFINITY}, {3, 0}, {7, 0}, {7, 180}}) {
            byte[] b = f.bytes();
            ByteBuffer.wrap(b).putDouble(64 + 8 * (int) bad[0], bad[1]);
            assertNotNull("column " + (int) bad[0], FirstPersonFile.problem(b, 2));
        }
    }

    @Test
    public void whatLooksDifferentFromThere() {
        java.util.Set<String> names = new java.util.HashSet<String>(java.util.Arrays.asList("A", "A_shadow", "Snowball_1"));
        String shadows = "'shadows':{'A_shadow':[[0,0.5],[3,0]]}", turning = "'turning':{'Snowball_1':{'snowball':1,'fire_layer_0':2}}", views = "'views':[[0,1,2,3,-4],[1,1,2,3,-4]]";
        for (String good : new String[]{"", shadows, turning + "," + views, shadows + "," + turning + "," + views})
            assertNull(good, FirstPersonFile.seenProblem(new JsonParser().parse("{" + good + "}").getAsJsonObject(), names));
        for (String bad : new String[]{turning, views, "'shadows':{'B_shadow':[[0,1]]}", "'shadows':{'A_shadow':[]}", "'shadows':{'A_shadow':[[0,-1]]}",
                "'shadows':{'A_shadow':[[1,1],[1,0]]}", "'shadows':{'A_shadow':[[0,1,1]]}", "'turning':{'C':{'x':1}}," + views, "'turning':{'A':{'x':3}}," + views,
                turning + ",'views':[]", turning + ",'views':[[0,1,2,3]]", turning + ",'views':[[0,1,2,3,NaN]]"})
            assertNotNull(bad, FirstPersonFile.seenProblem(new JsonParser().parse("{" + bad + "}").getAsJsonObject(), names));
    }

    private File save(String info, byte[] data) throws IOException {
        ReplayArchive a = new ReplayArchive(new int[]{0, 0, 0}, Collections.<String, String>emptyMap());
        CapturedEntity camera = new CapturedEntity();
        camera.step(CapturedEntity.ROOT, 0, 1, 0, 0, 0, 1, 0, 0, 0);
        camera.finishSteps(1);
        a.putEntity("Camera", camera);
        if (info != null) {
            a.putExtra("firstPerson", 1);
            a.putJson(FirstPersonFile.JSON, new JsonParser().parse(info));
        }
        if (data != null) a.putFile(FirstPersonFile.DATA, data);
        return a.save(new File(dir.getRoot(), "a.replay"));
    }

    @Test
    public void optionalFilesInTheArchive() throws IOException {
        FirstPersonFile f = new FirstPersonFile();
        f.add(pose(1, 1));
        String info = "{\"player\":\"A\",\"samplesPerSecond\":20,\"betweenSteps\":3,\"poses\":1,\"hide\":[%s]}";
        ZipFile z = new ZipFile(save(null, null));
        assertNull("nothing is added when the option is off", z.getEntry("extras.json"));
        z.close();
        z = new ZipFile(save(String.format(info, "\"Camera\""), f.bytes()));
        assertNotNull(z.getEntry("extras.json"));
        z.close();
        for (Object[] bad : new Object[][]{{String.format(info, "\"Nobody\""), f.bytes()}, {String.format(info, ""), new byte[63]},
                {String.format(info, ""), null}, {"{}", f.bytes()}}) {
            try {
                save((String) bad[0], (byte[]) bad[1]);
            } catch (IOException e) {
                continue;
            }
            fail("accepted " + bad[0]);
        }
    }
}
