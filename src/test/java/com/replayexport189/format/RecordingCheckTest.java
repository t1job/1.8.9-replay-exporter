package com.replayexport189.format;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.Assert.*;

public class RecordingCheckTest {
    private static final byte[] GOOD = ByteBuffer.allocate(35).putInt(0).putInt(3).put(new byte[3])
            .putInt(50).putInt(4).put(new byte[4]).putInt(50).putInt(4).put(new byte[4]).array();

    private static RecordingCheck read(byte[] b) throws IOException {
        return RecordingCheck.read(new ByteArrayInputStream(b));
    }

    @Test
    public void complete() throws IOException {
        byte[] exact = Arrays.copyOf(GOOD, 35);
        assertEquals(35, exact.length);
        assertFalse(read(exact).damaged);
        assertEquals(50, read(exact).last);
        assertFalse(read(new byte[0]).damaged);
    }

    @Test
    public void cutAnywhere() throws IOException {
        for (int n = 1; n < 35; n++) assertEquals("length " + n, n != 11 && n != 23, read(Arrays.copyOf(GOOD, n)).damaged);
        assertEquals(0, read(Arrays.copyOf(GOOD, 20)).last);
    }

    @Test
    public void nonsense() throws IOException {
        byte[] b = GOOD.clone();
        b[15] = -1; // negative length of the second packet
        assertTrue(read(b).damaged);
        b = GOOD.clone();
        b[26] = 10; // time runs backwards
        assertTrue(read(b).damaged);
        assertEquals(50, read(b).last);
        b = GOOD.clone();
        b[20] = 1; // content only: the checksum tells
        assertFalse(read(b).damaged);
        assertNotEquals(read(GOOD).checksum, read(b).checksum);
    }
}
