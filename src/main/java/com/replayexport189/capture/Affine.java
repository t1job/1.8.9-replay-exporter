package com.replayexport189.capture;

import com.replayexport189.format.Quat;

/** 3x4 affine matrices stored row by row. */
final class Affine {
    static final double[] IDENTITY = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0};

    private Affine() {
    }

    static double[] mul(double[] a, double[] b) {
        double[] r = new double[12];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 4; j++) {
                r[i * 4 + j] = a[i * 4] * b[j] + a[i * 4 + 1] * b[4 + j] + a[i * 4 + 2] * b[8 + j] + (j == 3 ? a[i * 4 + 3] : 0);
            }
        }
        return r;
    }

    static double det(double[] m) {
        return m[0] * (m[5] * m[10] - m[6] * m[9]) - m[1] * (m[4] * m[10] - m[6] * m[8]) + m[2] * (m[4] * m[9] - m[5] * m[8]);
    }

    /** @return null if the matrix flattens space */
    static double[] inverse(double[] m) {
        double d = det(m);
        if (Math.abs(d) < 1e-12) return null;
        double[] r = new double[12];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                int a = (j + 1) % 3, b = (j + 2) % 3, c = (i + 1) % 3, e = (i + 2) % 3;
                r[i * 4 + j] = (m[a * 4 + c] * m[b * 4 + e] - m[a * 4 + e] * m[b * 4 + c]) / d;
            }
        }
        for (int i = 0; i < 3; i++) r[i * 4 + 3] = -(r[i * 4] * m[3] + r[i * 4 + 1] * m[7] + r[i * 4 + 2] * m[11]);
        return r;
    }

    static double[] translation(double x, double y, double z) {
        return new double[]{1, 0, 0, x, 0, 1, 0, y, 0, 0, 1, z};
    }

    static double[] apply(double[] m, double x, double y, double z) {
        return new double[]{m[0] * x + m[1] * y + m[2] * z + m[3], m[4] * x + m[5] * y + m[6] * z + m[7],
                m[8] * x + m[9] * y + m[10] * z + m[11]};
    }

    /** px py pz qw qx qy qz sx sy sz; the determinant must be positive. */
    static double[] decompose(double[] m) {
        double[] s = new double[3];
        double[][] r = new double[3][3];
        for (int c = 0; c < 3; c++) {
            s[c] = Math.sqrt(m[c] * m[c] + m[4 + c] * m[4 + c] + m[8 + c] * m[8 + c]);
            for (int i = 0; i < 3; i++) r[i][c] = s[c] < 1e-9 ? (i == c ? 1 : 0) : m[i * 4 + c] / s[c];
        }
        double[] q = Quat.fromMatrix(r);
        return new double[]{m[3], m[7], m[11], q[0], q[1], q[2], q[3], s[0], s[1], s[2]};
    }

    static double[] compose(double[] t) {
        double w = t[3], x = t[4], y = t[5], z = t[6];
        return new double[]{
                (1 - 2 * (y * y + z * z)) * t[7], 2 * (x * y - w * z) * t[8], 2 * (x * z + w * y) * t[9], t[0],
                2 * (x * y + w * z) * t[7], (1 - 2 * (x * x + z * z)) * t[8], 2 * (y * z - w * x) * t[9], t[1],
                2 * (x * z - w * y) * t[7], 2 * (y * z + w * x) * t[8], (1 - 2 * (x * x + y * y)) * t[9], t[2]};
    }

    /**
     * Some items are stretched along a direction that is not one of their own axes, as a drawn bow is. Position, rotation
     * and scale cannot express that, unless the mesh is turned first.
     *
     * @return a rotation to put between the matrices and the mesh (a mirroring one if they mirror), or null if none is needed
     */
    static double[] straight(java.util.List<double[]> matrices) {
        double[] worst = null;
        double most = 1e-4;
        for (double[] m : matrices) {
            double[][] s = squares(m);
            double skew = Math.max(Math.abs(s[0][1]) / Math.sqrt(s[0][0] * s[1][1]), Math.max(Math.abs(s[0][2])
                    / Math.sqrt(s[0][0] * s[2][2]), Math.abs(s[1][2]) / Math.sqrt(s[1][1] * s[2][2])));
            if (skew > most) {
                most = skew;
                worst = m;
            }
        }
        boolean mirrored = !matrices.isEmpty() && det(matrices.get(0)) < 0;
        if (worst == null) return mirrored ? new double[]{-1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0} : null;
        double[][] a = squares(worst), v = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
        for (int sweep = 0; sweep < 30; sweep++) { // Jacobi: the directions the matrix stretches along
            for (int p = 0; p < 2; p++) {
                for (int q = p + 1; q < 3; q++) {
                    if (Math.abs(a[p][q]) < 1e-15) continue;
                    double angle = 0.5 * Math.atan2(2 * a[p][q], a[q][q] - a[p][p]), c = Math.cos(angle), s = Math.sin(angle);
                    for (int k = 0; k < 3; k++) {
                        double x = a[k][p], y = a[k][q];
                        a[k][p] = c * x - s * y;
                        a[k][q] = s * x + c * y;
                    }
                    for (int k = 0; k < 3; k++) {
                        double x = a[p][k], y = a[q][k];
                        a[p][k] = c * x - s * y;
                        a[q][k] = s * x + c * y;
                        x = v[k][p];
                        y = v[k][q];
                        v[k][p] = c * x - s * y;
                        v[k][q] = s * x + c * y;
                    }
                }
            }
        }
        double[] r = {v[0][0], v[0][1], v[0][2], 0, v[1][0], v[1][1], v[1][2], 0, v[2][0], v[2][1], v[2][2], 0};
        if (det(r) < 0 != mirrored) for (int i = 0; i < 3; i++) r[i * 4] = -r[i * 4];
        return r;
    }

    /** Dot products of the three columns with each other. */
    private static double[][] squares(double[] m) {
        double[][] s = new double[3][3];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) s[i][j] = m[i] * m[j] + m[4 + i] * m[4 + j] + m[8 + i] * m[8 + j];
        return s;
    }

    static double maxDifference(double[] a, double[] b) {
        double d = 0;
        for (int i = 0; i < 12; i++) d = Math.max(d, Math.abs(a[i] - b[i]));
        return d;
    }
}
