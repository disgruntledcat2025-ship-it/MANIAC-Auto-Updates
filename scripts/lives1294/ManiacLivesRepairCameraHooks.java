package com.nikita.maniaclives;

import com.maniacgamemod.client.GeneratorRepairAnimation;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Preserve the Lives repair-camera preference without maintaining a second
 * generator animation state or a second renderer.
 */
@Mod.EventBusSubscriber(modid = "maniaclives", value = Dist.CLIENT)
public final class ManiacLivesRepairCameraHooks {
    private static CameraType previousCameraType;
    private static boolean cameraForced;

    private ManiacLivesRepairCameraHooks() {
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.options == null) {
            restore(minecraft);
            return;
        }

        boolean repairing = GeneratorRepairAnimation.isRepairing(minecraft.player.getUUID());
        if (repairing && !cameraForced) {
            previousCameraType = minecraft.options.getCameraType();
            cameraForced = true;
            minecraft.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        } else if (!repairing && cameraForced) {
            restore(minecraft);
        }
    }

    private static void restore(Minecraft minecraft) {
        if (!cameraForced) {
            return;
        }
        if (minecraft.options != null) {
            minecraft.options.setCameraType(
                    previousCameraType == null ? CameraType.FIRST_PERSON : previousCameraType
            );
        }
        previousCameraType = null;
        cameraForced = false;
    }
}
