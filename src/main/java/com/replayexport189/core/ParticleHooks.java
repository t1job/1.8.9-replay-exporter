package com.replayexport189.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Lets {@link Dice} take part where Minecraft makes particles. Methods are found by what they do, not by name, and only
 * single instructions are replaced. If something is not found, the class stays as it is and particles cannot be exported;
 * the game itself never depends on it.
 */
public final class ParticleHooks implements IClassTransformer {
    private static final String DICE = "com/replayexport189/core/Dice", FX = "net/minecraft/client/particle/EntityFX", RANDOM = "java/util/Random";
    private static final String SPAWN = "DDDDDD[I)L" + FX + ";";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !wanted(transformedName)) return bytes;
        try {
            return change(transformedName, bytes);
        } catch (RuntimeException e) {
            org.apache.logging.log4j.LogManager.getLogger("ReplayExport189").error("Could not prepare " + transformedName + " for particles", e);
            return bytes;
        }
    }

    private static boolean wanted(String c) {
        return c.startsWith("net.minecraft.client.particle.") || c.startsWith("net.minecraft.entity.") || c.startsWith("net.minecraft.block.")
                || c.equals("net.minecraft.client.renderer.EntityRenderer") || c.equals("net.minecraft.client.renderer.RenderGlobal")
                || c.equals("net.minecraft.client.multiplayer.WorldClient");
    }

    static byte[] change(String name, byte[] bytes) {
        ClassNode c = new ClassNode();
        new ClassReader(bytes).accept(c, 0);
        int found = 0;
        boolean changed = false;
        for (MethodNode m : c.methods) {
            changed |= numbers(m);
            if (name.equals("net.minecraft.entity.Entity") && m.name.equals("<init>") && generator(m)) found |= Dice.ENTITY;
            if (name.equals("net.minecraft.client.multiplayer.WorldClient") && m.desc.equals("(III)V") && has(m, Opcodes.SIPUSH, 1000) && generator(m)) {
                before(m, Opcodes.RETURN, call("displayed", "()V"));
                found |= Dice.WORLD;
            }
            if (name.equals("net.minecraft.client.renderer.RenderGlobal") && m.desc.equals("(IZ" + SPAWN) && range(m)) found |= Dice.RANGE;
            if (name.equals("net.minecraft.client.particle.EffectRenderer")) {
                if (m.desc.equals("(I" + SPAWN)) {
                    InsnList head = new InsnList();
                    head.add(new VarInsnNode(Opcodes.ILOAD, 1));
                    for (int i = 2; i < 14; i += 2) head.add(new VarInsnNode(Opcodes.DLOAD, i));
                    head.add(new VarInsnNode(Opcodes.ALOAD, 14));
                    head.add(call("spawn", "(IDDDDDD[I)V"));
                    m.instructions.insert(head);
                    before(m, Opcodes.ARETURN, call("spawned", "()V"));
                    found |= Dice.SPAWN;
                }
                if (m.desc.equals("(L" + FX + ";)V") && !m.tryCatchBlocks.isEmpty()) { // the one that moves a particle
                    InsnList head = new InsnList();
                    head.add(new VarInsnNode(Opcodes.ALOAD, 1));
                    head.add(call("move", "(Ljava/lang/Object;)V"));
                    m.instructions.insert(head);
                    before(m, Opcodes.RETURN, call("moved", "()V"));
                    found |= Dice.MOVE;
                }
                if (m.desc.equals("(L" + FX + ";)V") && has(m, Opcodes.SIPUSH, 4000)) {
                    InsnList head = new InsnList();
                    head.add(new VarInsnNode(Opcodes.ALOAD, 1));
                    head.add(call("added", "(Ljava/lang/Object;)V"));
                    m.instructions.insert(head);
                    found |= Dice.ADD;
                }
            }
        }
        if (!changed && found == 0) return bytes;
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS); // no jumps are added, so the stack frames stay valid
        c.accept(w);
        byte[] out = w.toByteArray();
        Dice.hooks |= found;
        return out;
    }

    private static MethodInsnNode call(String name, String desc) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC, DICE, name, desc, false);
    }

    private static boolean has(MethodNode m, int op, int value) {
        for (AbstractInsnNode i = m.instructions.getFirst(); i != null; i = i.getNext())
            if (i.getOpcode() == op && ((IntInsnNode) i).operand == value) return true;
        return false;
    }

    private static void before(MethodNode m, int op, MethodInsnNode what) {
        for (AbstractInsnNode i = m.instructions.getFirst(); i != null; i = i.getNext())
            if (i.getOpcode() == op) m.instructions.insertBefore(i, what.clone(null));
    }

    /** Math.random() */
    private static boolean numbers(MethodNode m) {
        boolean any = false;
        for (AbstractInsnNode i = m.instructions.getFirst(); i != null; i = i.getNext()) {
            if (i.getOpcode() != Opcodes.INVOKESTATIC) continue;
            MethodInsnNode c = (MethodInsnNode) i;
            if (!c.owner.equals("java/lang/Math") || !c.name.equals("random")) continue;
            c.owner = DICE;
            c.name = "math";
            any = true;
        }
        return any;
    }

    /** new Random() */
    private static boolean generator(MethodNode m) {
        for (AbstractInsnNode i = m.instructions.getFirst(); i != null; i = i.getNext()) {
            if (i.getOpcode() != Opcodes.NEW || !((TypeInsnNode) i).desc.equals(RANDOM)) continue;
            AbstractInsnNode dup = i.getNext(), init = dup.getNext();
            if (dup.getOpcode() != Opcodes.DUP || init.getOpcode() != Opcodes.INVOKESPECIAL || !((MethodInsnNode) init).desc.equals("()V")) continue;
            m.instructions.remove(dup);
            m.instructions.remove(i);
            m.instructions.set(init, call("random", "()L" + RANDOM + ";"));
            return true;
        }
        return false;
    }

    /** The square of 16 blocks, compared with the distance to the camera */
    private static boolean range(MethodNode m) {
        for (AbstractInsnNode i = m.instructions.getFirst(); i != null; i = i.getNext()) {
            if (i.getOpcode() != Opcodes.LDC || !Double.valueOf(256).equals(((LdcInsnNode) i).cst)) continue;
            InsnList place = new InsnList();
            for (int k = 3; k < 9; k += 2) place.add(new VarInsnNode(Opcodes.DLOAD, k));
            place.add(call("reach", "(DDD)D"));
            m.instructions.insert(i, place);
            m.instructions.remove(i);
            return true;
        }
        return false;
    }
}
