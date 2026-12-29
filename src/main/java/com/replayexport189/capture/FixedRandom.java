package com.replayexport189.capture;

import com.google.common.collect.MapMaker;
import net.minecraft.client.renderer.entity.RenderEnderman;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.effect.EntityLightningBolt;
import net.minecraft.entity.item.EntityEnderCrystal;
import net.minecraft.entity.item.EntityFireworkRocket;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.monster.EntityEnderman;
import net.minecraft.entity.monster.EntityGuardian;
import net.minecraft.entity.passive.EntitySquid;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Minecraft picks a few looks at random each time an entity appears, such as the angle of a dropped item or the shape of
 * a lightning bolt; recordings do not contain them. This makes the same picks with a generator that starts from the
 * entity's id, so every export of a recording shows the same thing. The ranges are those of the game's constructors.
 */
public final class FixedRandom {
    private static final Field RAND = ReflectionHelper.findField(Entity.class, "rand", "field_70146_Z");
    private static final Field HOVER = ReflectionHelper.findField(EntityItem.class, "hoverStart", "field_70290_d");
    private static final Field BOLT_TIME = ReflectionHelper.findField(EntityLightningBolt.class, "boltLivingTime", "field_70263_c");
    private static final Field SQUID = ReflectionHelper.findField(EntitySquid.class, "rotationVelocity", "field_70864_bA");
    private static final Field[] GUARDIAN = {ReflectionHelper.findField(EntityGuardian.class, "field_175482_b"),
            ReflectionHelper.findField(EntityGuardian.class, "field_175484_c")};
    private static final Field ENDERMAN = ReflectionHelper.findField(RenderEnderman.class, "rnd", "field_77077_b");

    /** By identity: an entity that comes back is a new object with the old id, and the game picks again. */
    private final Set<Entity> seen = Collections.newSetFromMap(new MapMaker().weakKeys().<Entity, Boolean>makeMap());
    private World world;

    /** Call after packets were handled and before the game runs a tick. */
    public void newEntities(World world) throws IllegalAccessException {
        if (this.world != world) {
            this.world = world;
            world.rand.setSeed(1); // the client checks the light of random blocks around the camera
        }
        List<Entity> all = new ArrayList<Entity>(world.loadedEntityList);
        all.addAll(world.weatherEffects);
        for (Entity e : all) {
            if (!seen.add(e)) continue;
            Random r = (Random) RAND.get(e);
            r.setSeed(e.getEntityId() * 0x5DEECE66DL + 11);
            if (e instanceof EntityItem) {
                HOVER.setFloat(e, (float) (r.nextDouble() * Math.PI * 2));
            } else if (e instanceof EntityLightningBolt) {
                ((EntityLightningBolt) e).boltVertex = r.nextLong();
                BOLT_TIME.setInt(e, r.nextInt(3) + 1);
            } else if (e instanceof EntityEnderCrystal) {
                ((EntityEnderCrystal) e).innerRotation = r.nextInt(100000);
            } else if (e instanceof EntitySquid) {
                SQUID.setFloat(e, 1 / (r.nextFloat() + 1) * 0.2F);
            } else if (e instanceof EntityTNTPrimed && e.motionY > 0.19 && e.motionY < 0.21) { // not set by the server
                double a = r.nextDouble() * Math.PI * 2;
                e.motionX = -Math.sin(a) * 0.02;
                e.motionZ = -Math.cos(a) * 0.02;
            } else if (e instanceof EntityXPOrb) {
                e.motionX = (float) (r.nextDouble() * 0.2 - 0.1) * 2;
                e.motionY = (float) (r.nextDouble() * 0.2) * 2;
                e.motionZ = (float) (r.nextDouble() * 0.2 - 0.1) * 2;
            } else if (e instanceof EntityGuardian) {
                float swim = r.nextFloat();
                for (Field f : GUARDIAN) f.setFloat(e, swim);
            } else if (e instanceof EntityFireworkRocket) {
                e.motionX = r.nextGaussian() * 0.001;
                e.motionZ = r.nextGaussian() * 0.001;
            }
            if (e instanceof EntityLivingBase) {
                // The head starts at 0 to 6 degrees and turns to its real direction within a tick. Packets only send
                // multiples of 360/256 degrees, so anything else is still the random start.
                EntityLivingBase living = (EntityLivingBase) e;
                float head = living.rotationYawHead;
                if (head > 0 && head < Math.PI * 2 && head % (360 / 256F) != 0)
                    living.rotationYawHead = (float) (new Random(e.getEntityId()).nextDouble() * Math.PI * 2);
            }
        }
    }

    /** An angry enderman trembles at random in every frame. */
    static void frame(RenderManager manager, Entity e, int tick) throws IllegalAccessException {
        if (!(e instanceof EntityEnderman)) return;
        Object render = manager.getEntityRenderObject(e);
        if (render instanceof RenderEnderman) ((Random) ENDERMAN.get(render)).setSeed(e.getEntityId() * 31L + tick);
    }
}
