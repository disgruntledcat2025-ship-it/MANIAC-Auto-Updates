package com.nikita.maniaclives.client;

import com.nikita.maniaclives.ManiacLivesClientHud;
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
    private SurvivorHotbarWraparound() {}

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null || minecraft.screen != null) return;
        if (!ManiacLivesClientHud.shouldRestrictInventory()) return;

        Team team = minecraft.player.getTeam();
        if (team == null || !"survivors".equalsIgnoreCase(team.getName())) return;

        int slotCount = ManiacLivesClientHud.inventoryHudSlotCount();
        if (slotCount < 2 || slotCount >= 9) return;

        double delta = event.getScrollDelta();
        if (delta == 0.0) return;

        Inventory inventory = minecraft.player.getInventory();
        int step = delta > 0.0 ? -1 : 1;
        inventory.selected = Math.floorMod(inventory.selected + step, slotCount);

        // Prevent vanilla's 9-slot handler from immediately overwriting the wrapped selection.
        event.setCanceled(true);
    }
}
