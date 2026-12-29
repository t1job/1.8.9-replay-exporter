package com.replayexport189.format;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.Collections;

import static org.junit.Assert.*;

public class ParticleFileTest {
    private static int f(double v) {
        return Float.floatToIntBits((float) v);
    }

    /** One sprite; two particles with 2 and 1 rows. Columns as in the file. */
    private static int[][] good() {
        return new int[][]{{0}, {f(0)}, {f(0.25)}, {f(0.5)}, {f(1)},
                {0, 1}, {0, 3}, {2, 1}, {-50, 100}, {4, 1}, {3, 0}, {f(0.1), f(0)}, {f(0), f(0)}, {f(0), f(-2)},
                {f(1), f(2), f(3)}, {f(64), f(64), f(-700)}, {f(1), f(1), f(1)}, {f(0.1), f(0), f(2)}, {-1, 0, 0x7F102080}, {0xFFFFFF, 0, 5}, {0, 0, 0}};
    }

    private static String problem(int[][] columns, String json, int cut, int more) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int[] c : columns) ParticleFile.column(out, c);
        for (int i = 0; i < more; i++) out.write(0);
        byte[] b = out.toByteArray();
        JsonObject o = new JsonParser().parse(json == null ? "{poses:4,samplesPerSecond:20,betweenSteps:3,sprites:1,particles:2,rows:3,"
                + "types:[{name:'smoke',count:1,flat:false},{name:'footstep',count:1,flat:true}],textures:['a.png']}" : json).getAsJsonObject();
        return ParticleFile.problem(o, new ByteArrayInputStream(b, 0, b.length - cut), Collections.singleton("a.png"));
    }

    @Test
    public void columnsAreStoredByteByByte() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ParticleFile.column(out, new int[]{0x01020304, 0xF1F2F3F4});
        assertArrayEquals(new byte[]{1, (byte) 0xF1, 2, (byte) 0xF2, 3, (byte) 0xF3, 4, (byte) 0xF4}, out.toByteArray());
        assertArrayEquals(new int[]{0x01020304, 0xF1F2F3F4}, ParticleFile.column(new java.io.DataInputStream(new ByteArrayInputStream(out.toByteArray())), 2));
    }

    @Test
    public void problemsAreFound() throws IOException {
        assertNull(problem(good(), null, 0, 0));
        assertEquals("wrong length", problem(good(), null, 0, 1));
        try {
            problem(good(), null, 1, 0);
            fail("too short");
        } catch (EOFException expected) {
        }
        int[][] bad = {{0, 0, 1}, {2, 0, f(1.5)}, {3, 0, f(Double.NaN)}, {5, 1, 2}, {5, 0, -1}, {6, 1, 4}, {6, 0, -1}, {7, 0, 1}, {7, 1, 0}, {10, 0, 4}, {11, 0, f(Double.NaN)},
                {14, 2, f(Double.POSITIVE_INFINITY)}, {15, 0, f(Double.NaN)}, {17, 1, f(-1)}, {19, 1, 1 << 24}, {20, 2, 1}};
        for (int[] b : bad) {
            int[][] c = good();
            c[b[0]][b[1]] = b[2];
            assertNotNull("column " + b[0], problem(c, null, 0, 0));
        }
        String start = "{poses:4,samplesPerSecond:20,betweenSteps:3,sprites:1,particles:2,rows:3,";
        assertNotNull("a picture that is not there", problem(good(), start + "types:[{name:'a',flat:false},{name:'b',flat:false}],textures:['b.png']}", 0, 0));
        assertNotNull("a type without a name", problem(good(), start + "types:[{name:'a',flat:false},{name:'',flat:false}],textures:['a.png']}", 0, 0));
        assertNotNull("no particles", problem(good(), "{poses:4,samplesPerSecond:20,betweenSteps:3,sprites:1,particles:0,rows:0,types:[],textures:[]}", 0, 0));
    }
}
