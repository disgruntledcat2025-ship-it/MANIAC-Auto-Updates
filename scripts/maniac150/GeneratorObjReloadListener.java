package com.maniacgamemod.client;

import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Reloads the generator's OBJ/MTL mesh whenever client resources are reloaded.
 * This class is client-only and is discovered by Forge through EventBusSubscriber.
 */
@Mod.EventBusSubscriber(
        modid = "maniacgamemod",
        bus = Mod.EventBusSubscriber.Bus.MOD,
        value = Dist.CLIENT
)
public final class GeneratorObjReloadListener implements ResourceManagerReloadListener {
    private static final GeneratorObjReloadListener INSTANCE = new GeneratorObjReloadListener();

    private GeneratorObjReloadListener() {
    }

    @SubscribeEvent
    public static void registerClientReloadListener(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(INSTANCE);
    }

    @Override
    public void onResourceManagerReload(ResourceManager resourceManager) {
        GeneratorBlockEntityRenderer.reloadMesh(resourceManager);
    }
}
