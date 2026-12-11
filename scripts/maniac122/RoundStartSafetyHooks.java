package com.maniacgamemod;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.util.Set;
import java.util.UUID;

/**
 * Small server-side safeguards for the round-start player roster.
 * This class deliberately leaves role selection and spawn selection to the
 * existing MANIAC implementation.
 */
public final class RoundStartSafetyHooks {
    private static final Logger LOGGER = LoggerFactory.getLogger("MANIAC/RoundStartSafety");
    private static final String MOD_CLASS = "com.maniacgamemod.ManiacGameMod";

    private RoundStartSafetyHooks() {
    }

    /**
     * In manual mode, any online player not explicitly listed in either
     * manual role set is made a Survivor before startRound validates the
     * roster. If an id is present in both sets, Survivor takes precedence,
     * matching the existing startRound branch order.
     */
    public static void completeManualRoster(MinecraftServer server, ServerPlayer host) {
        if (server == null || !readBoolean("manualMode")) {
            return;
        }

        Set<UUID> maniacs = readUuidSet("MANUAL_MANIACS");
        Set<UUID> survivors = readUuidSet("MANUAL_SURVIVORS");
        if (maniacs == null || survivors == null) {
            LOGGER.error("Manual role sets are unavailable; cannot complete the online roster.");
            return;
        }

        int assignedAsSurvivor = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            boolean isManiac = maniacs.contains(id);
            boolean isSurvivor = survivors.contains(id);

            if (isManiac && isSurvivor) {
                maniacs.remove(id);
                continue;
            }

            if (!isManiac && !isSurvivor) {
                survivors.add(id);
                assignedAsSurvivor++;
            }
        }

        if (assignedAsSurvivor > 0) {
            LOGGER.info("Manual round roster completed: {} unassigned online player(s) defaulted to Survivor.",
                    assignedAsSurvivor);
            if (host != null) {
                host.sendSystemMessage(Component.literal(
                        "Игроки без выбранной роли автоматически назначены Выжившими: "
                                + assignedAsSurvivor
                ));
            }
        }
    }

    private static boolean readBoolean(String fieldName) {
        Object value = readStatic(fieldName);
        return value instanceof Boolean flag && flag;
    }

    @SuppressWarnings("unchecked")
    private static Set<UUID> readUuidSet(String fieldName) {
        Object value = readStatic(fieldName);
        if (value instanceof Set<?>) {
            return (Set<UUID>) value;
        }
        return null;
    }

    private static Object readStatic(String fieldName) {
        try {
            Field field = Class.forName(MOD_CLASS).getDeclaredField(fieldName);
            field.setAccessible(true);
            return field.get(null);
        } catch (ReflectiveOperationException failure) {
            LOGGER.error("Could not read MANIAC field {}", fieldName, failure);
            return null;
        }
    }
}
