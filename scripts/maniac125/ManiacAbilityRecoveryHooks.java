package com.maniacgamemod;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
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
    private static final String CORE = "com.maniacgamemod.ManiacGameMod";

    private ManiacAbilityRecoveryHooks() {}

    public static void beginLimitedRecharge(ServerPlayer player) {
        if (player == null) return;
        try {
            if (readInt("maniacAbilityMode") != 1) return;
            Map<UUID, Integer> cooldowns = intMap("MANIAC_ABILITY_COOLDOWN");
            UUID id = player.getUUID();
            if (cooldowns.getOrDefault(id, 0) > 0) return;

            int cooldown = invokeInt("getAbilityCooldownForTrapCount",
                    new Class<?>[]{ServerPlayer.class}, player);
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
            if (!readBoolean("gameActive") || readInt("maniacAbilityMode") != 1) return;

            Map<UUID, Integer> cooldowns = intMap("MANIAC_ABILITY_COOLDOWN");
            Map<UUID, Integer> uses = intMap("MANIAC_ABILITY_USES");

            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (!isManiac(server, player)) continue;

                UUID id = player.getUUID();
                int current = uses.getOrDefault(id, 0);
                int max = Math.max(1, invokeInt("getAbilityUsesForTrapCount",
                        new Class<?>[]{ServerPlayer.class}, player));

                if (current >= max || cooldowns.getOrDefault(id, 0) > 0) continue;

                int restored = Math.min(max, current + 1);
                uses.put(id, restored);

                if (restored < max) {
                    int cooldown = invokeInt("getAbilityCooldownForTrapCount",
                            new Class<?>[]{ServerPlayer.class}, player);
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

    @SuppressWarnings("unchecked")
    private static Map<UUID, Integer> intMap(String fieldName) throws ReflectiveOperationException {
        Object value = read(fieldName);
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalStateException("MANIAC field " + fieldName + " is not a map");
        }
        return (Map<UUID, Integer>) map;
    }

    private static boolean isManiac(MinecraftServer server, ServerPlayer player) throws ReflectiveOperationException {
        Method method = Class.forName(CORE).getDeclaredMethod(
                "scoreboardHasManiac", MinecraftServer.class, ServerPlayer.class);
        method.setAccessible(true);
        return Boolean.TRUE.equals(method.invoke(null, server, player));
    }

    private static int readInt(String fieldName) throws ReflectiveOperationException {
        Object value = read(fieldName);
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static boolean readBoolean(String fieldName) throws ReflectiveOperationException {
        return Boolean.TRUE.equals(read(fieldName));
    }

    private static Object read(String fieldName) throws ReflectiveOperationException {
        Field field = Class.forName(CORE).getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(null);
    }

    private static int invokeInt(String methodName, Class<?>[] parameterTypes, Object... args)
            throws ReflectiveOperationException {
        Method method = Class.forName(CORE).getDeclaredMethod(methodName, parameterTypes);
        method.setAccessible(true);
        Object result = method.invoke(null, args);
        return result instanceof Number number ? number.intValue() : 0;
    }
}
