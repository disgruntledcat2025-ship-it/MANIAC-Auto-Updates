package com.nikita.maniaclives.client;

import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Keeps the restricted survivor hotbar cyclic even when other client listeners consume wheel input. */
@Mod.EventBusSubscriber(modid="maniaclives", value={Dist.CLIENT}, bus=Mod.EventBusSubscriber.Bus.FORGE)
public final class SurvivorHotbarWraparound {
    private static final String HUD_CLASS = "com.nikita.maniaclives.ManiacLivesClientHud";

    private SurvivorHotbarWraparound() {}

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.m_91087_();
        if (minecraft == null || minecraft.f_91074_ == null || minecraft.f_91080_ != null) return;
        if (!shouldRestrictInventory()) return;

        int slotCount = inventoryHudSlotCount();
        if (slotCount < 2 || slotCount > 9) return;

        double delta = event.getScrollDelta();
        if (delta == 0.0) return;

        // Cancel at LOWEST so this is the final handler for restricted hotbar scrolling.
        event.setCanceled(true);
        Inventory inventory = minecraft.f_91074_.m_150109_();
        int selected = Math.floorMod(inventory.f_35977_, slotCount);
        int steps = Math.max(1, (int)Math.round(Math.abs(delta)));

        for (int i = 0; i < steps; i++) {
            if (delta > 0.0) {
                selected = selected == 0 ? slotCount - 1 : selected - 1;
            } else {
                selected = selected == slotCount - 1 ? 0 : selected + 1;
            }
        }
        inventory.f_35977_ = selected;
    }

    private static boolean shouldRestrictInventory() {
        try {
            Class<?> hud = Class.forName(HUD_CLASS);
            Method method = hud.getDeclaredMethod("shouldRestrictInventory");
            method.setAccessible(true);
            return Boolean.TRUE.equals(method.invoke(null));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int inventoryHudSlotCount() {
        try {
            Class<?> hud = Class.forName(HUD_CLASS);
            Method method = hud.getDeclaredMethod("inventoryHudSlotCount");
            method.setAccessible(true);
            Object result = method.invoke(null);
            return result instanceof Number ? ((Number) result).intValue() : 9;
        } catch (Throwable ignored) {
            return 9;
        }
    }
}
