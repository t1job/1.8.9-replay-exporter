package com.replayexport189.replaymod;

import com.replayexport189.ReplayExportMod;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replay.camera.CameraEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;

/** Where the user was in the replay, to bring them back there after an export. */
final class PlaybackState {
    private final Minecraft mc = Minecraft.getMinecraft();
    private final ReplayHandler handler;
    private final int time;
    private final double speed;
    private final boolean quick;
    private final int spectated;
    private double x, y, z;
    private float yaw, pitch, roll;

    PlaybackState(ReplayHandler handler) {
        this.handler = handler;
        time = handler.getReplaySender().currentTimeStamp();
        speed = handler.getReplaySender().getReplaySpeed();
        quick = handler.isQuickMode();
        spectated = handler.isCameraView() || mc.getRenderViewEntity() == null ? -1 : mc.getRenderViewEntity().getEntityId();
        CameraEntity c = handler.getCameraEntity();
        if (c == null) return;
        x = c.posX;
        y = c.posY;
        z = c.posZ;
        yaw = c.rotationYaw;
        pitch = c.rotationPitch;
        roll = c.roll;
    }

    /** Failing here must not hide the result of the export, so problems only go to the log. */
    void restore() {
        try {
            place();
            handler.doJump(time, true);
            place();
            Entity e = spectated < 0 || mc.theWorld == null ? null : mc.theWorld.getEntityByID(spectated);
            if (e != null) handler.spectateEntity(e);
            if (quick) handler.setQuickMode(true);
            handler.getReplaySender().setReplaySpeed(speed);
        } catch (Exception e) {
            ReplayExportMod.LOGGER.warn("Could not go back to " + time + " ms", e);
        }
    }

    private void place() {
        handler.spectateCamera();
        CameraEntity c = handler.getCameraEntity();
        if (c == null) return;
        c.setCameraPosition(x, y, z);
        c.setCameraRotation(yaw, pitch, roll);
    }
}
