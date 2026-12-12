package com.nikita.maniaclives.client;

import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.scores.Team;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Wrap the restricted Survivor hotbar when the mouse wheel passes its last unlocked slot. */
@Mod.EventBusSubscriber(modid = "maniaclives", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SurvivorHotbarWraparound {
    private static final String HUD_CLASS = "com.nikita.maniaclives.ManiacLivesClientHud";

    private SurvivorHotbarWraparound() {}

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null || minecraft.screen != null) return;
        if (!shouldRestrictInventory()) return;

        Team team = minecraft.player.getTeam();
        if (team == null || !"survivors".equalsIgnoreCase(team.getName())) return;

        int slotCount = inventoryHudSlotCount();
        if (slotCount < 2 || slotCount >= 9) return;

        double delta = event.getScrollDelta();
        if (delta == 0.0) return;

        Inventory inventory = minecraft.player.getInventory();
        // Preserve the full wheel delta: fast wheel movement can report more
        // than one notch in a single event. floorMod makes both directions
        // wrap cleanly between the first and last unlocked Survivor slots.
        int steps = Math.max(1, Math.abs((int) Math.round(delta)));
        int direction = delta > 0.0 ? -1 : 1;
        inventory.selected = Math.floorMod(inventory.selected + direction * steps, slotCount);

        // Prevent vanilla's 9-slot handler from overwriting the wrapped selection.
        event.setCanceled(true);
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
            return result instanceof Number number ? number.intValue() : 9;
        } catch (Throwable ignored) {
            return 9;
        }
    }
}
