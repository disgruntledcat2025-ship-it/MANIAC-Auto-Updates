package com.nikita.maniaclives;

import java.lang.reflect.Method;
import java.util.Set;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Inventory;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraft.resources.ResourceLocation;

/**
 * Automatic pickup for the survivor's non-combat utility loot.
 * Uses Forge's collision pickup event (walking into the dropped stack),
 * not only a right-click interaction with the ItemEntity.
 */
@Mod.EventBusSubscriber(modid = "maniaclives", bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class CustomItemPickupHooks {
    private static final Set<String> UTILITY_ITEM_PATHS = Set.of(
            "medkit",
            "medikit",
            "medical_kit",
            "first_aid_kit",
            "battery",
            "small_battery",
            "battery_basement",
            "battery_roof",
            "battery_first_floor",
            "battery_cave",
            "battery_cemetery",
            "battery_mill"
    );

    private CustomItemPickupHooks() {}

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void pickUpCustomUtilityItem(EntityItemPickupEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ItemEntity item = event.getItem();
        if (item == null || item.isRemoved() || player.level().isClientSide) return;

        ItemStack stack = item.getItem();
        if (stack.isEmpty() || !isSupportedUtilityItem(stack)) return;
        if (!isActiveSurvivor(player)) return;

        // We insert the stack ourselves, so vanilla cannot put overflow into
        // slots that are still locked by Maniac Lives.
        event.setCanceled(true);
        transferIntoUnlockedSlots(player, item);
    }

    /** Retain the old interaction route as a harmless fallback for utility loot. */
    @SubscribeEvent
    public static void pickUpCustomItemByInteraction(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getEntity() instanceof ServerPlayer player)
                || !(event.getTarget() instanceof ItemEntity item)
                || player.level().isClientSide
                || !isActiveSurvivor(player)
                || !isSupportedUtilityItem(item.getItem())) {
            return;
        }
        event.setCancellationResult(transferIntoUnlockedSlots(player, item)
                ? InteractionResult.SUCCESS : InteractionResult.FAIL);
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void pickUpCustomItemBySpecificInteraction(PlayerInteractEvent.EntityInteractSpecific event) {
        if (!(event.getEntity() instanceof ServerPlayer player)
                || !(event.getTarget() instanceof ItemEntity item)
                || player.level().isClientSide
                || !isActiveSurvivor(player)
                || !isSupportedUtilityItem(item.getItem())) {
            return;
        }
        event.setCancellationResult(transferIntoUnlockedSlots(player, item)
                ? InteractionResult.SUCCESS : InteractionResult.FAIL);
        event.setCanceled(true);
    }

    private static boolean isSupportedUtilityItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id == null) return false;
        if (!"maniaclives".equals(id.getNamespace())
                && !"maniacgamemod".equals(id.getNamespace())) {
            return false;
        }
        return UTILITY_ITEM_PATHS.contains(id.getPath());
    }

    private static boolean transferIntoUnlockedSlots(ServerPlayer player, ItemEntity item) {
        if (player == null || item == null || item.isRemoved()) return false;
        ItemStack source = item.getItem();
        if (source.isEmpty()) return false;

        ItemStack remaining = insertIntoUnlockedSlots(player, source.copy());
        boolean moved = remaining.getCount() < source.getCount();

        if (moved) {
            item.setItem(remaining);
            if (remaining.isEmpty()) item.discard();
            player.getInventory().setChanged();
            AbstractContainerMenu menu = player.containerMenu;
            if (menu != null) menu.broadcastChanges();
        }

        return moved;
    }

    private static boolean isActiveSurvivor(ServerPlayer player) {
        try {
            MinecraftServer server = player.getServer();
            if (server == null) return false;

            Class<?> core = Class.forName("com.maniacgamemod.ManiacGameMod");
            Method active = core.getMethod("isRoundActiveForChat");
            if (!Boolean.TRUE.equals(active.invoke(null))) return false;

            Class<?> serverEvents = Class.forName("com.maniacgamemod.ManiacGameMod$ServerEvents");
            Method survivor = serverEvents.getDeclaredMethod(
                    "scoreboardHasSurvivor", MinecraftServer.class, ServerPlayer.class);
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
            unlocked = livesData.contains("unlocked_inventory_slots")
                    ? livesData.getInt("unlocked_inventory_slots") : 5;
            unlocked = Math.max(5, Math.min(36, unlocked));
        }

        // Merge into matching stacks first.
        for (int slot = 0; slot < unlocked && !remaining.isEmpty(); slot++) {
            ItemStack current = inventory.getItem(slot);
            if (current.isEmpty() || !ItemStack.isSameItemSameTags(current, remaining)) continue;

            int max = Math.min(current.getMaxStackSize(), inventory.getMaxStackSize());
            int moved = Math.min(Math.max(0, max - current.getCount()), remaining.getCount());
            if (moved <= 0) continue;

            current.grow(moved);
            remaining.shrink(moved);
        }

        // Then use the first unlocked empty slots.
        for (int slot = 0; slot < unlocked && !remaining.isEmpty(); slot++) {
            if (!inventory.getItem(slot).isEmpty()) continue;

            int moved = Math.min(remaining.getCount(),
                    Math.min(remaining.getMaxStackSize(), inventory.getMaxStackSize()));
            if (moved <= 0) break;
            inventory.setItem(slot, remaining.split(moved));
        }

        inventory.setChanged();
        return remaining;
    }
}
