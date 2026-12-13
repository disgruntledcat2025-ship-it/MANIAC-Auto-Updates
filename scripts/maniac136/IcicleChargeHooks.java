package com.maniacgamemod;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import java.lang.reflect.Method;

/**
 * Three-charge Yeti icicle supply. The 30-second cooldown begins after the
 * third successful placement, not when a trap is triggered.
 */
@Mod.EventBusSubscriber(modid = "maniacgamemod", bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class IcicleChargeHooks {
    private static final String ITEM_ID = "maniacgamemod:icicle_trap";
    private static final String BLOCK_ID = "maniacgamemod:icicle_trap_block";
    private static final String USED = "maniac_yeti_icicle_used";
    private static final String READY_AT = "maniac_yeti_icicle_ready_at";
    private static final String LAST_NOTICE = "maniac_yeti_icicle_last_notice";
    private static final int MAX_CHARGES = 3;
    private static final long RECHARGE_TICKS = 30L * 20L;

    private IcicleChargeHooks() {}

    /** Clear stale state when a new Yeti loadout is created. */
    public static void resetForNewRound(ServerPlayer player) {
        if (player == null) return;
        CompoundTag data = player.getPersistentData();
        data.putInt(USED, 0);
        data.putLong(READY_AT, 0L);
        data.putLong(LAST_NOTICE, 0L);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void preventPlacementDuringRecharge(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player)
                || player.level().isClientSide
                || !isYeti(player)
                || !isIcicleItem(event.getItemStack())) {
            return;
        }

        CompoundTag data = player.getPersistentData();
        int used = data.getInt(USED);
        if (used < MAX_CHARGES) return;

        long now = now(player);
        long readyAt = data.getLong(READY_AT);
        if (readyAt > 0L && now >= readyAt) {
            refill(player);
            return;
        }

        long lastNotice = data.getLong(LAST_NOTICE);
        if (now - lastNotice >= 20L) {
            long seconds = Math.max(1L, (readyAt - now + 19L) / 20L);
            player.displayClientMessage(
                    Component.literal("Сосульки перезаряжаются: " + seconds + " сек."),
                    true
            );
            data.putLong(LAST_NOTICE, now);
        }
        event.setCancellationResult(InteractionResult.FAIL);
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void countSuccessfulPlacement(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)
                || player.level().isClientSide
                || !ManiacGameMod.isYeti(player)) {
            return;
        }

        ResourceLocation placedId = ForgeRegistries.BLOCKS.getKey(event.getPlacedBlock().getBlock());
        if (placedId == null || !BLOCK_ID.equals(placedId.toString())) return;

        CompoundTag data = player.getPersistentData();
        long now = now(player);
        if (data.getInt(USED) >= MAX_CHARGES && now < data.getLong(READY_AT)) {
            // Defensive rollback for placements made by a non-vanilla path.
            player.serverLevel().removeBlock(event.getPos(), false);
            return;
        }

        int used = Math.min(MAX_CHARGES, data.getInt(USED) + 1);
        data.putInt(USED, used);
        if (used >= MAX_CHARGES) {
            data.putLong(READY_AT, now + RECHARGE_TICKS);
            player.displayClientMessage(
                    Component.literal("Все 3 сосульки установлены. Перезарядка: 30 сек."),
                    true
            );
        } else {
            player.displayClientMessage(
                    Component.literal("Сосульки: " + (MAX_CHARGES - used) + "/3 осталось."),
                    true
            );
        }
    }

    @SubscribeEvent
    public static void tickRecharge(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END
                || !(event.player instanceof ServerPlayer player)
                || player.level().isClientSide
                || !ManiacGameMod.isYeti(player)) {
            return;
        }

        CompoundTag data = player.getPersistentData();
        if (data.getInt(USED) < MAX_CHARGES) return;
        long readyAt = data.getLong(READY_AT);
        if (readyAt > 0L && now(player) >= readyAt) {
            refill(player);
        }
    }

    private static void refill(ServerPlayer player) {
        CompoundTag data = player.getPersistentData();
        data.putInt(USED, 0);
        data.putLong(READY_AT, 0L);
        data.putLong(LAST_NOTICE, 0L);

        Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation("maniacgamemod", "icicle_trap"));
        if (item == null) {
            player.displayClientMessage(Component.literal("Не удалось восстановить сосульки: предмет не найден."), true);
            return;
        }

        // Slot 1 is the dedicated Yeti icicle slot. Remove duplicate stacks
        // before restoring the three-charge stack so the cooldown cannot be bypassed.
        for (int i = 0; i < player.getInventory().items.size(); i++) {
            if (i == 1) continue;
            ItemStack stack = player.getInventory().items.get(i);
            if (isIcicleItem(stack)) player.getInventory().items.set(i, ItemStack.EMPTY);
        }
        for (int i = 0; i < player.getInventory().offhand.size(); i++) {
            if (isIcicleItem(player.getInventory().offhand.get(i))) {
                player.getInventory().offhand.set(i, ItemStack.EMPTY);
            }
        }

        ItemStack restored = new ItemStack(item, MAX_CHARGES);
        restored.setHoverName(Component.literal("Ловушка-сосулька"));
        restored.getOrCreateTag().putInt("CustomModelData", 12498);
        player.getInventory().setItem(1, restored);
        player.inventoryMenu.broadcastChanges();
        player.displayClientMessage(Component.literal("Сосульки перезаряжены: 3/3."), true);
    }

    private static boolean isYeti(ServerPlayer player) {
        try {
            Class<?> core = Class.forName("com.maniacgamemod.ManiacGameMod");
            Method method = core.getMethod("isYeti", ServerPlayer.class);
            return Boolean.TRUE.equals(method.invoke(null, player));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isIcicleItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && ITEM_ID.equals(id.toString());
    }

    private static long now(ServerPlayer player) {
        return player.getServer() == null ? player.level().getGameTime()
                : player.getServer().overworld().getGameTime();
    }
}
