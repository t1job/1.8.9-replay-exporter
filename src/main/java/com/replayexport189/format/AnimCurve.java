package com.replayexport189.format;

import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/** One contiguous run of samples for a model part. Format 2.2, section "Curve". */
public final class AnimCurve {
    /** Channel count per curve format byte: NO_DATA, POS, POS_ROT, POS_ROT_SCALE. */
    static final int[] CHANNELS = {0, 3, 7, 10};

    /** Shorter pauses are not worth a curve of their own. */
    private static final int STILL = 6;

    final int format;
    final int start;
    final List<float[]> samples = new ArrayList<float[]>();
    /** Samples next to a movement that is too short to show in them. They must stay, or it would spread over a pause. */
    final BitSet needed = new BitSet();

    AnimCurve(int format, int start) {
        this.format = format;
        this.start = start;
    }

    int end() {
        return start + samples.size();
    }

    /**
     * Splits the run so that stretches without any movement keep only their first and last sample. A NO_DATA curve covers
     * the time in between: the part stays visible, and Blender holds the pose between two equal keyframes.
     */
    List<AnimCurve> compact() {
        List<AnimCurve> out = new ArrayList<AnimCurve>();
        AnimCurve data = null;
        for (int i = 0; i < samples.size(); ) {
            if (data == null) out.add(data = new AnimCurve(format, start + i));
            data.samples.add(samples.get(i));
            int j = i;
            while (j + 1 < samples.size() && (j == i || !needed.get(j)) && same(samples.get(i), samples.get(j + 1))) j++;
            if (j - i < STILL) {
                i++;
                continue;
            }
            AnimCurve still = new AnimCurve(0, start + i + 1);
            for (int k = i + 1; k < j; k++) still.samples.add(samples.get(k));
            out.add(still);
            data = null;
            i = j;
        }
        return out;
    }

    private static boolean same(float[] a, float[] b) {
        for (int i = 0; i < a.length; i++) if (Math.abs(a[i] - b[i]) > 1e-6F) return false;
        return true;
    }

    void write(DataOutputStream out) throws IOException {
        out.writeByte(format);
        out.writeInt(start);
        out.writeInt(samples.size());
        for (int c = 0; c < CHANNELS[format]; c++) {
            for (float[] s : samples) out.writeFloat(s[c]);
        }
    }
}
