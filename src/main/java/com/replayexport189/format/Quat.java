package com.replayexport189.format;

/** Minimal quaternion maths, component order w, x, y, z (the order used by .anim files). */
public final class Quat {
    private Quat() {
    }

    public static double[] axis(double radians, double x, double y, double z) {
        double s = Math.sin(radians / 2);
        return new double[]{Math.cos(radians / 2), x * s, y * s, z * s};
    }

    public static double[] mul(double[] a, double[] b) {
        return new double[]{
                a[0] * b[0] - a[1] * b[1] - a[2] * b[2] - a[3] * b[3],
                a[0] * b[1] + a[1] * b[0] + a[2] * b[3] - a[3] * b[2],
                a[0] * b[2] - a[1] * b[3] + a[2] * b[0] + a[3] * b[1],
                a[0] * b[3] + a[1] * b[2] - a[2] * b[1] + a[3] * b[0]};
    }

    /** Rotation of ModelRenderer: Z, then Y, then X applied on the matrix stack. */
    public static double[] zyx(double z, double y, double x) {
        return mul(mul(axis(z, 0, 0, 1), axis(y, 0, 1, 0)), axis(x, 1, 0, 0));
    }

    public static double[] rotate(double[] q, double x, double y, double z) {
        double[] r = mul(mul(q, new double[]{0, x, y, z}), new double[]{q[0], -q[1], -q[2], -q[3]});
        return new double[]{r[1], r[2], r[3]};
    }

    /** Rotation part of a matrix given as m[row][column]; columns must already be unit length. */
    public static double[] fromMatrix(double[][] m) {
        double t = m[0][0] + m[1][1] + m[2][2];
        double[] q;
        if (t > 0) {
            double s = Math.sqrt(t + 1) * 2;
            q = new double[]{s / 4, (m[2][1] - m[1][2]) / s, (m[0][2] - m[2][0]) / s, (m[1][0] - m[0][1]) / s};
        } else if (m[0][0] > m[1][1] && m[0][0] > m[2][2]) {
            double s = Math.sqrt(1 + m[0][0] - m[1][1] - m[2][2]) * 2;
            q = new double[]{(m[2][1] - m[1][2]) / s, s / 4, (m[0][1] + m[1][0]) / s, (m[0][2] + m[2][0]) / s};
        } else if (m[1][1] > m[2][2]) {
            double s = Math.sqrt(1 + m[1][1] - m[0][0] - m[2][2]) * 2;
            q = new double[]{(m[0][2] - m[2][0]) / s, (m[0][1] + m[1][0]) / s, s / 4, (m[1][2] + m[2][1]) / s};
        } else {
            double s = Math.sqrt(1 + m[2][2] - m[0][0] - m[1][1]) * 2;
            q = new double[]{(m[1][0] - m[0][1]) / s, (m[0][2] + m[2][0]) / s, (m[1][2] + m[2][1]) / s, s / 4};
        }
        double n = Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
        for (int i = 0; i < 4; i++) q[i] /= n;
        return q;
    }
}
