package com.nikita.maniaclives;

import java.lang.reflect.Method;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraft.resources.ResourceLocation;

/** Right-click pickup for custom dropped loot, respecting the survivor unlocked-slot count. */
@Mod.EventBusSubscriber(modid="maniaclives", bus=Mod.EventBusSubscriber.Bus.FORGE)
public final class CustomItemPickupHooks {
    private CustomItemPickupHooks() {}

    @SubscribeEvent
    public static void pickUpCustomItem(PlayerInteractEvent.EntityInteract event) {
        tryPickup(event.getEntity() instanceof ServerPlayer ? (ServerPlayer)event.getEntity() : null,
                  event.getTarget() instanceof ItemEntity ? (ItemEntity)event.getTarget() : null, event);
    }

    @SubscribeEvent
    public static void pickUpCustomItemSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        tryPickup(event.getEntity() instanceof ServerPlayer ? (ServerPlayer)event.getEntity() : null,
                  event.getTarget() instanceof ItemEntity ? (ItemEntity)event.getTarget() : null, event);
    }

    private static void tryPickup(ServerPlayer player, ItemEntity item, PlayerInteractEvent event) {
        if (player == null || item == null || item.isRemoved() || player.level().isClientSide) return;
        ItemStack source = item.getItem();
        if (source.isEmpty()) return;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(source.getItem());
        if (id == null || "minecraft".equals(id.getNamespace())) return;
        if (!isActiveSurvivor(player)) return;

        ItemStack remaining = insertIntoUnlockedSlots(player, source.copy());
        if (ItemStack.isSameItemSameTags(source, remaining) && source.getCount()==remaining.getCount()) {
            // Do not let vanilla pickup fall through into a locked inventory slot.
            event.setCancellationResult(InteractionResult.FAIL);
            event.setCanceled(true);
            return;
        }

        item.setItem(remaining);
        if (remaining.isEmpty()) item.discard();
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
    }

    private static boolean isActiveSurvivor(ServerPlayer player) {
        try {
            MinecraftServer server = player.getServer();
            if (server == null) return false;
            Class<?> core = Class.forName("com.maniacgamemod.ManiacGameMod");
            Method active = core.getMethod("isRoundActiveForChat");
            if (!Boolean.TRUE.equals(active.invoke(null))) return false;
            Class<?> serverEvents = Class.forName("com.maniacgamemod.ManiacGameMod$ServerEvents");
            Method survivor = serverEvents.getDeclaredMethod("scoreboardHasSurvivor", MinecraftServer.class, ServerPlayer.class);
            survivor.setAccessible(true);
            return Boolean.TRUE.equals(survivor.invoke(null, server, player));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static ItemStack insertIntoUnlockedSlots(ServerPlayer player, ItemStack remaining) {
        if (remaining.isEmpty()) return ItemStack.EMPTY;
        Inventory inventory = player.getInventory();
        int unlocked = 36;
        CompoundTag livesData = player.getPersistentData().getCompound("ManiacLivesData");
        if (player.getTags().contains("maniac_lives_survivor") && livesData.getBoolean("active")) {
            unlocked = livesData.contains("unlocked_inventory_slots") ? livesData.getInt("unlocked_inventory_slots") : 5;
            unlocked = Math.max(5, Math.min(36, unlocked));
        }

        for (int slot=0;slot<unlocked && !remaining.isEmpty();slot++) {
            ItemStack current = inventory.getItem(slot);
            if (current.isEmpty() || !ItemStack.isSameItemSameTags(current, remaining)) continue;
            int room = Math.max(0, Math.min(current.getMaxStackSize(), inventory.getMaxStackSize()) - current.getCount());
            int moved = Math.min(room, remaining.getCount());
            if (moved <= 0) continue;
            current.grow(moved);
            remaining.shrink(moved);
        }

        for (int slot=0;slot<unlocked && !remaining.isEmpty();slot++) {
            if (!inventory.getItem(slot).isEmpty()) continue;
            int moved = Math.min(remaining.getCount(), Math.min(remaining.getMaxStackSize(), inventory.getMaxStackSize()));
            if (moved <= 0) break;
            inventory.setItem(slot, remaining.split(moved));
        }
        inventory.setChanged();
        return remaining;
    }
}
