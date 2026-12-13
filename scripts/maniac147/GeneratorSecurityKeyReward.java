package com.maniacgamemod;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Awards the round key when the repair counter crosses from four to five
 * different location-specific generators. The generic generator is excluded
 * by GeneratorRepairProgressData and therefore cannot trigger this reward.
 */
public final class GeneratorSecurityKeyReward {
    public static final int SECURITY_KEY_CUSTOM_MODEL_DATA = 12500;
    private static final int REQUIRED_UNIQUE_LOCATIONS = 5;

    private GeneratorSecurityKeyReward() {}

    public static void onUniqueLocationRepair(ServerLevel level,
                                               ServerPlayer repairer,
                                               int previousCount,
                                               int repairedCount) {
        if (level == null || repairer == null) return;
        if (previousCount >= REQUIRED_UNIQUE_LOCATIONS
                || repairedCount != REQUIRED_UNIQUE_LOCATIONS
                || repairedCount <= previousCount) {
            return;
        }

        ItemStack key = new ItemStack(Items.STICK);
        key.getOrCreateTag().putInt("CustomModelData", SECURITY_KEY_CUSTOM_MODEL_DATA);
        key.setHoverName(Component.literal("Ключ безопасности"));

        // Match /give behavior: put it in the inventory, and drop any remainder
        // beside the player if their inventory has no free space.
        if (!repairer.getInventory().add(key) && !key.isEmpty()) {
            ItemEntity dropped = new ItemEntity(
                    level,
                    repairer.getX(),
                    repairer.getY() + 0.5D,
                    repairer.getZ(),
                    key
            );
            level.addFreshEntity(dropped);
        }

        repairer.displayClientMessage(
                Component.literal("Получен ключ безопасности!"),
                true
        );
    }
}
