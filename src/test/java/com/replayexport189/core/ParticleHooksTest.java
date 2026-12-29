package com.replayexport189.core;

import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Random;

import static org.junit.Assert.*;

/** Runs on Minecraft's real classes, which are on the test's class path. */
public class ParticleHooksTest {
    private static byte[] read(String name) throws IOException {
        InputStream in = ParticleHooksTest.class.getClassLoader().getResourceAsStream(name.replace('.', '/') + ".class");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
        in.close();
        return out.toByteArray();
    }

    private static int calls(byte[] c, String owner, String method) {
        ClassNode n = new ClassNode();
        new ClassReader(c).accept(n, 0);
        int count = 0;
        for (MethodNode m : n.methods) for (AbstractInsnNode i = m.instructions.getFirst(); i != null; i = i.getNext())
            if (i instanceof MethodInsnNode && ((MethodInsnNode) i).owner.equals(owner) && ((MethodInsnNode) i).name.equals(method)) count++;
        return count;
    }

    @Test
    public void everythingIsFoundInMinecraft() throws IOException {
        String dice = "com/replayexport189/core/Dice";
        Dice.hooks = 0;
        ParticleHooks hooks = new ParticleHooks();
        String[][] places = {{"net.minecraft.entity.Entity", "random"}, {"net.minecraft.client.multiplayer.WorldClient", "random", "displayed"},
                {"net.minecraft.client.renderer.RenderGlobal", "reach"}, {"net.minecraft.client.particle.EffectRenderer", "spawn", "spawned", "added", "move", "moved"}};
        for (String[] p : places) {
            assertFalse("not ready before " + p[0], Dice.ready());
            byte[] before = read(p[0]), after = hooks.transform(p[0], p[0], before);
            for (int i = 1; i < p.length; i++) assertEquals(p[0] + " " + p[i], p[i].equals("spawned") ? 2 : 1, calls(after, dice, p[i])); // it can end in two places
            assertEquals(0, calls(after, "java/lang/Math", "random"));
        }
        assertTrue(Dice.ready());
        byte[] smoke = read("net.minecraft.client.particle.EntitySmokeFX");
        assertEquals(calls(smoke, "java/lang/Math", "random"), calls(hooks.transform("x", "net.minecraft.client.particle.EntitySmokeFX", smoke), dice, "math"));
        byte[] other = read("net.minecraft.util.MathHelper");
        assertSame("other classes stay as they are", other, hooks.transform("x", "net.minecraft.util.MathHelper", other));
        assertNull(hooks.transform("x", "net.minecraft.entity.Missing", null));
        byte[] broken = {1, 2, 3};
        assertSame("never an error for the game", broken, hooks.transform("x", "net.minecraft.entity.Broken", broken));
    }

    private static final class Quiet implements Dice.Listener {
        public void spawning(int type, double x, double y, double z) {
        }

        public double reach(double x, double y, double z) {
            return 4;
        }

        public long moving(Object particle) {
            return (Integer) particle;
        }

        public void moved() {
        }

        public void added(Object particle) {
        }

        public void displayed() {
        }
    }

    @Test
    public void nothingChangesWithoutAnExport() throws InterruptedException {
        assertEquals(256, Dice.reach(1, 2, 3), 0);
        double a = Dice.math();
        assertNotEquals(a, Dice.math(), 0);
        final double[] other = {0};
        Dice.start(new Quiet());
        try {
            assertEquals(4, Dice.reach(1, 2, 3), 0);
            Thread t = new Thread() {
                @Override
                public void run() {
                    other[0] = Dice.reach(1, 2, 3);
                }
            };
            t.start();
            t.join();
        } finally {
            Dice.stop();
        }
        assertEquals("only the exporting thread", 256, other[0], 0);
        assertEquals(256, Dice.reach(1, 2, 3), 0);
    }

    @Test
    public void theSameEveryTimeAndIndependentOfOthers() {
        Dice.start(new Quiet());
        try {
            double[][] runs = new double[2][];
            for (int run = 0; run < 2; run++) {
                Dice.tick(77);
                Dice.spawn(3, 1, 2, 3, 0, 0, 0, new int[0]);
                double first = Dice.math();
                if (run == 1) for (int i = 0; i < 5; i++) Dice.math(); // uses more numbers than before
                Dice.spawned();
                Dice.spawn(3, 1, 2, 3, 0, 0, 0, new int[0]);
                double twin = Dice.math();
                Dice.spawned();
                if (run == 1) { // one more moves
                    Dice.move(5);
                    Dice.math();
                    Dice.moved();
                }
                Dice.move(9);
                double moving = Dice.random().nextDouble();
                Dice.moved();
                runs[run] = new double[]{first, twin, moving, Dice.math()};
                assertNotEquals("two at the same place still differ", first, twin, 0);
            }
            assertArrayEquals(runs[0], runs[1], 0);
        } finally {
            Dice.stop();
        }
    }

    /** Seeds that follow each other must not give numbers that follow each other. */
    @Test
    public void numbersAreEvenlySpread() {
        Dice.start(new Quiet());
        try {
            int n = 40000;
            int[][] boxes = new int[3][16];
            double product = 0, last = 0;
            for (int t = 0; t < n; t++) {
                Dice.tick(t);
                double a = Dice.math();
                Random r = Dice.random();
                Dice.spawn(9, t % 7, 64, 0, 0, 0, 0, new int[0]);
                double c = Dice.math();
                Dice.spawned();
                boxes[0][(int) (a * 16)]++;
                boxes[1][r.nextInt(16)]++;
                boxes[2][(int) (c * 16)]++;
                product += (a - 0.5) * (last - 0.5);
                last = a;
            }
            for (int[] b : boxes) {
                double chi = 0;
                for (int k : b) chi += (k - n / 16.0) * (k - n / 16.0) / (n / 16.0);
                assertTrue("chi squared of 15 degrees of freedom: " + chi, chi < 37.7); // 1 in 1000
            }
            assertTrue("neighbours are related: " + product / n, Math.abs(product / n) < 4.0 / 12 / Math.sqrt(n));
        } finally {
            Dice.stop();
        }
    }
}
