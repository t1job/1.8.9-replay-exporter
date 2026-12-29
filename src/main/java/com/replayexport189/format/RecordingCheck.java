package com.replayexport189.format;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;

/**
 * Reads through a recording's packet list (int time in ms, int length, data) without decoding it. ReplayMod skips damaged
 * packets, and starts again from the beginning after a sudden end, both without telling anyone.
 */
public final class RecordingCheck {
    /** Time of the last packet that can be read. */
    public int last;
    /** The list breaks off or makes no sense after that packet. */
    public boolean damaged;
    public long checksum;

    public static RecordingCheck read(InputStream stream) throws IOException {
        RecordingCheck r = new RecordingCheck();
        CheckedInputStream sum = new CheckedInputStream(new BufferedInputStream(stream, 1 << 16), new CRC32());
        DataInputStream in = new DataInputStream(sum);
        byte[] buf = new byte[1 << 16];
        try {
            while (true) {
                int first = in.read();
                if (first < 0) break; // the proper end
                int time = first << 24 | in.readUnsignedByte() << 16 | in.readUnsignedShort(), length = in.readInt();
                if (length <= 0 || time < r.last) {
                    r.damaged = true;
                    break;
                }
                for (int left = length; left > 0; ) {
                    int n = in.read(buf, 0, Math.min(left, buf.length));
                    if (n < 0) throw new EOFException();
                    left -= n;
                }
                r.last = time;
            }
        } catch (EOFException e) {
            r.damaged = true;
        } finally {
            in.close();
        }
        r.checksum = sum.getChecksum().getValue();
        return r;
    }
}
