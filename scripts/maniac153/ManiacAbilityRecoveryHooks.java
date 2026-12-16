package com.maniacgamemod;

import java.util.Map;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Limited ability charges now recharge one at a time instead of remaining
 * permanently depleted for the rest of the round.
 */
public final class ManiacAbilityRecoveryHooks {
    private static final Logger LOGGER = LoggerFactory.getLogger("MANIAC/AbilityRecovery");

    private ManiacAbilityRecoveryHooks() {}

    public static void beginLimitedRecharge(ServerPlayer player) {
        if (player == null) return;
        try {
            if (ManiacGameMod.maniacAbilityMode != 1) return;
            Map<UUID, Integer> cooldowns = ManiacGameMod.MANIAC_ABILITY_COOLDOWN;
            UUID id = player.getUUID();
            if (cooldowns.getOrDefault(id, 0) > 0) return;

            int cooldown = ManiacGameMod.getAbilityCooldownForTrapCount(player);
            cooldowns.put(id, Math.max(20, cooldown));
        } catch (Throwable failure) {
            LOGGER.error("Could not start limited ability recharge for {}", player.getGameProfile().getName(), failure);
        }
    }

    /**
     * Called once per server tick by the main ability ticker. The main ticker
     * decrements MANIAC_ABILITY_COOLDOWN. When it reaches zero this hook
     * restores one charge and schedules the next charge if needed.
     */
    public static void tickLimitedRechargeAll(MinecraftServer server) {
        if (server == null) return;
        try {
            if (!ManiacGameMod.gameActive || ManiacGameMod.maniacAbilityMode != 1) return;

            Map<UUID, Integer> cooldowns = ManiacGameMod.MANIAC_ABILITY_COOLDOWN;
            Map<UUID, Integer> uses = ManiacGameMod.MANIAC_ABILITY_USES;

            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (!ManiacGameMod.scoreboardHasManiac(server, player)) continue;

                UUID id = player.getUUID();
                int current = uses.getOrDefault(id, 0);
                int max = Math.max(1, ManiacGameMod.getAbilityUsesForTrapCount(player));

                if (current >= max || cooldowns.getOrDefault(id, 0) > 0) continue;

                int restored = Math.min(max, current + 1);
                uses.put(id, restored);

                if (restored < max) {
                    int cooldown = ManiacGameMod.getAbilityCooldownForTrapCount(player);
                    cooldowns.put(id, Math.max(20, cooldown));
                } else {
                    cooldowns.put(id, 0);
                }
                LOGGER.debug("Restored limited ability charge for {} ({}/{})",
                        player.getGameProfile().getName(), restored, max);
            }
        } catch (Throwable failure) {
            LOGGER.error("Could not restore limited ability charges", failure);
        }
    }

}
