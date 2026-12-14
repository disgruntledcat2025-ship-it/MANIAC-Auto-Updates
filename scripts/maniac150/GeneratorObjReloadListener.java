package com.maniacgamemod.client;

import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Registers a client resource listener for the generator's OBJ/MTL resources.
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
        // The ASM patcher connects this callback to GeneratorBlockEntityRenderer.reloadMesh.
    }
}
