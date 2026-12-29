package com.replayexport189.core;

import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

import java.util.Map;

/** Loaded by Forge before the game's classes. Registers {@link ParticleHooks}, nothing else. */
@IFMLLoadingPlugin.Name("Replay Export 1.8.9")
@IFMLLoadingPlugin.MCVersion("1.8.9")
@IFMLLoadingPlugin.TransformerExclusions("com.replayexport189.core.")
@IFMLLoadingPlugin.SortingIndex(1001) // after Forge has given the classes their run-time names
public final class CorePlugin implements IFMLLoadingPlugin {
    @Override
    public String[] getASMTransformerClass() {
        return new String[]{"com.replayexport189.core.ParticleHooks"};
    }

    @Override
    public String getModContainerClass() {
        return null;
    }

    @Override
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> data) {
    }

    @Override
    public String getAccessTransformerClass() {
        return null;
    }
}
