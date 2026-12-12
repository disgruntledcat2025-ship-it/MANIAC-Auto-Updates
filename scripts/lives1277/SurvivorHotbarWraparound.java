package com.nikita.maniaclives.client;

import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Cyclic hotbar scrolling for every local role, not only restricted survivors. */
@Mod.EventBusSubscriber(modid="maniaclives", value={Dist.CLIENT}, bus=Mod.EventBusSubscriber.Bus.FORGE)
public final class SurvivorHotbarWraparound {
    private static final String HUD_CLASS = "com.nikita.maniaclives.ManiacLivesClientHud";

    private SurvivorHotbarWraparound() {}

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null || minecraft.screen != null) return;

        // The HUD reports five slots for maniac/lobby states and the currently
        // unlocked range for survivors. Slot locks and progression remain server-owned.
        int slotCount = inventoryHudSlotCount();
        if (slotCount < 2 || slotCount > 9) return;

        double delta = event.getScrollDelta();
        if (delta == 0.0) return;

        Inventory inventory = minecraft.player.getInventory();
        int selected = Math.floorMod(inventory.selected, slotCount);
        int steps = Math.max(1, (int)Math.round(Math.abs(delta)));

        event.setCanceled(true);
        for (int i = 0; i < steps; i++) {
            selected = delta > 0.0
                ? (selected == 0 ? slotCount - 1 : selected - 1)
                : (selected == slotCount - 1 ? 0 : selected + 1);
        }
        inventory.selected = selected;
    }

    private static int inventoryHudSlotCount() {
        try {
            Class<?> hud = Class.forName(HUD_CLASS);
            Method method = hud.getDeclaredMethod("inventoryHudSlotCount");
            method.setAccessible(true);
            Object result = method.invoke(null);
            return result instanceof Number ? ((Number)result).intValue() : 5;
        } catch (Throwable ignored) {
            return 5;
        }
    }
}
