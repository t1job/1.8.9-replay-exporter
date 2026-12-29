package com.replayexport189.core;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * The random numbers behind Minecraft's particles. The game calls this instead of Math.random() and new Random(), see
 * {@link ParticleHooks}. Normally it passes everything on. During an export with particles it answers from generators that
 * depend only on the moment in the recording, so that every export shows the same particles.
 */
public final class Dice {
    /** Hears about particles while an export runs. */
    public interface Listener {
        /** The game is about to create a particle of this type. -1: it is done. */
        void spawning(int type, double x, double y, double z);

        /** @return square of the distance up to which a particle at this place may appear; below 0 for never */
        double reach(double x, double y, double z);

        /** @return a number that belongs to this particle, the same in every export */
        long moving(Object particle);

        void moved();

        /** A particle was added. */
        void added(Object particle);

        /** The game has just picked its random blocks for this tick: torches, lava, portals and so on. */
        void displayed();
    }

    /** What {@link ParticleHooks} has found and changed in the game. */
    static final int ENTITY = 1, WORLD = 2, RANGE = 4, SPAWN = 8, ADD = 16, MOVE = 32, ALL = 63;
    static volatile int hooks;

    private static volatile Thread thread;
    private static Listener listener;
    private static final Random main = new Random();
    private static final Deque<Random> outer = new ArrayDeque<Random>();
    private static final Map<Long, Integer> same = new HashMap<Long, Integer>();
    private static Random now = main;
    private static long tick;

    private Dice() {
    }

    /** Whether the game's particle code is in the expected state. Another mod may have replaced it. */
    public static boolean ready() {
        return hooks == ALL;
    }

    /** From now on, for this thread only. Call {@link #tick} next. */
    public static void start(Listener l) {
        listener = l;
        thread = Thread.currentThread();
        tick(0);
    }

    public static void stop() {
        thread = null;
        listener = null;
        outer.clear();
        same.clear();
        now = main;
    }

    private static boolean mine() {
        return thread != null && thread == Thread.currentThread();
    }

    /** Starts a new tick of the recording. Everything random until the next one follows from its number. */
    public static void tick(long number) {
        tick = number;
        outer.clear();
        same.clear();
        now = main;
        main.setSeed(mix(number));
    }

    /** SplitMix64: neighbouring numbers give unrelated seeds, which java.util.Random alone does not. */
    public static long mix(long v) {
        v += 0x9E3779B97F4A7C15L;
        v = (v ^ v >>> 30) * 0xBF58476D1CE4E5B9L;
        v = (v ^ v >>> 27) * 0x94D049BB133111EBL;
        return v ^ v >>> 31;
    }

    /** Switches to a generator of its own, so that what happens inside does not change anything after it. */
    public static void enter(long seed) {
        outer.push(now);
        now = new Random(mix(mix(tick) + seed));
    }

    public static void leave() {
        if (!outer.isEmpty()) now = outer.pop();
    }

    public static long nextLong() {
        return now.nextLong();
    }

    // Called by the game

    /** For Math.random() */
    public static double math() {
        return mine() ? now.nextDouble() : Math.random();
    }

    /** For new Random() */
    public static Random random() {
        return mine() ? new Random(now.nextLong()) : new Random();
    }

    /** A particle gets the same looks however many others were left out before it, for example because of the camera. */
    public static void spawn(int type, double x, double y, double z, double vx, double vy, double vz, int[] args) {
        if (!mine()) return;
        long h = type;
        for (double d : new double[]{x, y, z, vx, vy, vz}) h = mix(h ^ Double.doubleToLongBits(d));
        h = mix(h ^ Arrays.hashCode(args));
        Integer n = same.get(h);
        same.put(h, n == null ? 1 : n + 1);
        enter(h + (n == null ? 0 : n));
        listener.spawning(type, x, y, z);
    }

    public static void spawned() {
        if (!mine()) return;
        leave();
        listener.spawning(-1, 0, 0, 0);
    }

    /** Particles that others left out must not matter for the ones that move after them. */
    public static void move(Object particle) {
        if (mine()) enter(listener.moving(particle));
    }

    public static void moved() {
        if (!mine()) return;
        listener.moved();
        leave();
    }

    public static void added(Object particle) {
        if (particle != null && mine()) listener.added(particle);
    }

    /** For the square of 16 blocks */
    public static double reach(double x, double y, double z) {
        return mine() ? listener.reach(x, y, z) : 256;
    }

    public static void displayed() {
        if (mine()) listener.displayed();
    }
}
