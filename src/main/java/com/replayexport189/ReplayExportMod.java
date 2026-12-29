package com.replayexport189;

import com.replayexport189.replaymod.AutoExport;
import com.replayexport189.replaymod.ExportScreen;
import com.replaymod.core.ReplayMod;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replay.ReplayModReplay;
import net.minecraft.client.Minecraft;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.input.Keyboard;

@Mod(modid = ReplayExportMod.MODID, version = ReplayExportMod.VERSION, clientSideOnly = true, acceptedMinecraftVersions = "[1.8.9]",
        dependencies = "required-after:replaymod")
public class ReplayExportMod {
    public static final String MODID = "replayexport189";
    /** Same as mod_version in gradle.properties; the build checks it. */
    public static final String VERSION = "1.0.0";
    public static final Logger LOGGER = LogManager.getLogger("ReplayExport189");

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) throws Exception {
        ReplayMod.instance.getKeyBindingRegistry().registerKeyBinding("replayexport189.key.export", Keyboard.KEY_G,
                new Runnable() {
                    @Override
                    public void run() {
                        ReplayHandler handler = ReplayModReplay.instance.getReplayHandler();
                        if (handler != null) Minecraft.getMinecraft().displayGuiScreen(new ExportScreen(handler));
                    }
                }, true);
        String auto = System.getProperty("replayexport.auto");
        if (auto != null) MinecraftForge.EVENT_BUS.register(new AutoExport(auto));
        LOGGER.info("Loaded");
    }
}
