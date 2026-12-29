package com.replayexport189.format;

import com.google.gson.JsonParser;
import org.junit.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

public class HandFileTest {
    private static final String QUAD = "\"xyz\":[0,0,0,1,0,0,1,1,0,0,1,0],\"uv\":[0,0,1,0,1,1,0,1],\"rgb\":[1,2,3,4],\"texture\":[0]";
    private static final String INFO = "{\"samplesPerSecond\":20,\"betweenSteps\":3,\"poses\":3,\"model\":\"slim\",\"textures\":[{\"file\":\"a.png\",\"frames\":2,"
            + "\"changes\":[[1,1]]}],\"pieces\":[{\"name\":\"right_arm\",\"rows\":2,\"models\":{\"slim\":{" + QUAD + "}}},{\"name\":\"tnt\",\"rows\":0," + QUAD + "}]}";
    private static final Set<String> FILES = new HashSet<String>(Collections.singletonList("a.png"));

    private static byte[] data(double sign) throws IOException {
        HandFile f = new HandFile(Arrays.asList(null, new double[]{70, 1, 0.5, 0.25, 12345}, new double[]{70, 1, 1, 1, 12361}));
        f.piece(new HandFile.Steps() {
            @Override
            public int step(int i) {
                return i + 1;
            }
        }, Arrays.asList(new double[]{1, 2, 3, 0.6, 0.8, 0, 0, 1, 1, 1}, new double[]{1, 2, 3, sign * 0.6, sign * 0.8, 0, 0, 1, 1, 1}));
        return f.bytes();
    }

    private static String problem(String info, byte[] data) {
        try {
            return HandFile.problem(new JsonParser().parse(info).getAsJsonObject(), data, FILES);
        } catch (RuntimeException e) { // the validator turns these into the same kind of message
            return e.toString();
        }
    }

    @Test
    public void rowsThenPieces() throws IOException {
        ByteBuffer b = ByteBuffer.wrap(data(-1));
        assertEquals(3 * 40 + 2 * 44, b.remaining());
        assertTrue(Double.isNaN(b.getDouble(0)));
        assertEquals(12345, b.getDouble(40 + 32), 0);
        assertEquals(1, b.getInt(120));
        assertEquals("one side of the rotation", 0.6F, b.getFloat(164 + 4 + 12), 0);
        assertNull(problem(INFO, data(1)));
    }

    @Test
    public void problemsAreFound() throws IOException {
        for (String[] bad : new String[][]{{"\"poses\":3", "\"poses\":2"}, {"\"rows\":0", "\"rows\":1"}, {"\"texture\":[0]", "\"texture\":[1]"}, {"a.png", "b.png"},
                {"[[1,1]]", "[[1,2]]"}, {"\"model\":\"slim\"", "\"model\":\"wide\""}, {"[1,2,3,4]", "[1,2,3]"}, {"\"pieces\"", "\"others\""}, {"\"poses\":3,", ""}}) {
            assertTrue(INFO.contains(bad[0]));
            assertNotNull(bad[1], problem(INFO.replace(bad[0], bad[1]), data(1)));
        }
        for (int[] bad : new int[][]{{120, 0}, {120, 3}, {164, 1}, {124, 0x7FC00000}, {136, 0}, {44, 0x7FF80000}}) { // step without hand, too late, twice; NaN; no rotation; half a row
            byte[] d = data(1);
            if (bad[0] == 44) ByteBuffer.wrap(d).putDouble(40, Double.NaN);
            else ByteBuffer.wrap(d).putInt(bad[0], bad[1]);
            assertNotNull("byte " + bad[0], problem(INFO, d));
        }
        assertNotNull(problem(INFO, new byte[0]));
    }

    @Test
    public void movingBlocksInTheHandFollowTheTimeOfTheScene() {
        int[] times = {2, 1, 3}, pictures = {0, 2, 1}, shown = {0, 0, 2, 1, 1, 1, 0, 0, 2};
        for (int tick = 0; tick < shown.length; tick++) assertEquals("tick " + tick, shown[tick], HandFile.frame(tick, times, pictures));
        assertEquals(1, HandFile.frame(600005, times, pictures));
        assertEquals(0, HandFile.frame(7, new int[]{0}, new int[]{0}));
    }
}
