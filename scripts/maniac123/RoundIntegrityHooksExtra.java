package com.maniacgamemod;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;

import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Additional server-side fixes layered onto MANIAC 1.0.122. */
public final class RoundIntegrityHooksExtra {
    private static final Logger LOGGER = LoggerFactory.getLogger("MANIAC/RoundIntegrityExtra");
    private static final String MOD_CLASS = "com.maniacgamemod.ManiacGameMod";
    private static final Map<String, Long> ICICLE_HITS = new java.util.concurrent.ConcurrentHashMap<>();

    private RoundIntegrityHooksExtra() {}

    /**
     * Adds a ready UUID without toggling it off when duplicate packets arrive.
     * The boolean return type matches Set.add so the caller's original IFNE
     * branch and StackMapTable remain unchanged.
     */
    public static boolean addReadyIdempotently(java.util.Set<Object> readyIds, Object playerId) {
        if (readyIds == null || playerId == null) return false;
        readyIds.add(playerId);
        return true;
    }

    public static int getAssignedManiacType(ServerPlayer player) {
        if (player == null) return 0;
        try {
            Object raw = readStatic("ROUND_MANIAC_TYPES");
            if (raw instanceof Map<?, ?> types) {
                Object value = types.get(player.getUUID());
                if (value instanceof Number number) {
                    return Math.max(0, Math.min(2, number.intValue()));
                }
            }
            Object fallback = readStatic("selectedManiacType");
            return fallback instanceof Number number
                    ? Math.max(0, Math.min(2, number.intValue())) : 0;
        } catch (Throwable failure) {
            LOGGER.warn("Could not resolve the assigned role type for {}", player.getGameProfile().getName(), failure);
            return 0;
        }
    }

    /**
     * Re-applies each participant's already selected spawn point once after
     * the roster reconciliation. Core spawn methods reuse saved map entries.
     */
    public static void reapplySavedRoundSpawns(MinecraftServer server) {
        if (server == null || !readBoolean("gameActive")) return;
        try {
            Scoreboard scoreboard = server.overworld().getScoreboard();
            PlayerTeam maniac = scoreboard.getPlayerTeam("maniac");
            PlayerTeam survivors = scoreboard.getPlayerTeam("survivors");
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player.isSpectator()) continue;
                PlayerTeam team = scoreboard.getPlayersTeam(player.getScoreboardName());
                if (team == maniac) {
                    invokeCore("spawnManiacPlayer", new Class<?>[]{ServerPlayer.class}, player);
                } else if (team == survivors) {
                    invokeCore("spawnPlayer", new Class<?>[]{ServerPlayer.class}, player);
                }
            }
        } catch (Throwable failure) {
            LOGGER.error("Could not re-apply saved spawn positions for the complete round roster", failure);
        }
    }

    /**
     * Removes exactly one full Lives life (two half-life units) per falling
     * icicle entity and Survivor. Damage and Lives accounting remain separate.
     */
    public static void consumeIcicleLife(ServerPlayer player, UUID fallingEntityId) {
        if (player == null || fallingEntityId == null) return;
        long now = player.serverLevel().getGameTime();
        String key = fallingEntityId + ":" + player.getUUID();
        Long previous = ICICLE_HITS.putIfAbsent(key, now);
        if (previous != null) return;

        if (ICICLE_HITS.size() > 512) {
            ICICLE_HITS.entrySet().removeIf(entry -> now - entry.getValue() > 1200L);
        }

        try {
            Class<?> lives = Class.forName("com.nikita.maniaclives.LivesHandler");
            boolean managed = (Boolean) invokeLives(lives, "isManaged", new Class<?>[]{Player.class}, player);
            boolean active = (Boolean) invokeLives(lives, "active", new Class<?>[]{Player.class}, player);
            boolean downed = (Boolean) invokeLives(lives, "downed", new Class<?>[]{Player.class}, player);
            if (!managed || !active || downed) {
                ICICLE_HITS.remove(key);
                return;
            }

            int currentUnits = ((Number) invokeLives(lives, "lifeUnits", new Class<?>[]{Player.class}, player)).intValue();
            int maxUnits = Math.max(1, ((Number) invokeLives(lives, "maxLifeUnits", new Class<?>[]{Player.class}, player)).intValue());
            if (currentUnits <= 0) return;

            CompoundTag data = (CompoundTag) invokeLives(lives, "data", new Class<?>[]{Player.class}, player);
            int remaining = Math.max(0, currentUnits - 2);
            data.putInt("lives", remaining);
            invokeLives(lives, "save", new Class<?>[]{Player.class, CompoundTag.class}, player, data);

            if (remaining == 0) {
                invokeLives(lives, "enterDowned", new Class<?>[]{ServerPlayer.class}, player);
                player.displayClientMessage(Component.literal("Сосулька сняла последнюю жизнь.").withStyle(ChatFormatting.RED), true);
            } else {
                player.setHealth(Math.max(1.0F, player.getMaxHealth() * (float) remaining / (float) maxUnits));
                player.displayClientMessage(Component.literal("Сосулька сняла одну игровую жизнь.").withStyle(ChatFormatting.RED), true);
                invokeLives(lives, "sync", new Class<?>[]{ServerPlayer.class}, player);
            }
            LOGGER.info("Icicle consumed one full life from {}", player.getGameProfile().getName());
        } catch (Throwable failure) {
            ICICLE_HITS.remove(key);
            LOGGER.error("Could not apply the icicle Lives penalty to {}", player.getGameProfile().getName(), failure);
        }
    }

    private static Object invokeLives(Class<?> type, String name, Class<?>[] signature, Object... args)
            throws ReflectiveOperationException {
        Method method = type.getDeclaredMethod(name, signature);
        method.setAccessible(true);
        return method.invoke(null, args);
    }

    private static Object invokeCore(String name, Class<?>[] signature, Object... args)
            throws ReflectiveOperationException {
        Class<?> type = Class.forName(MOD_CLASS);
        Method method = type.getDeclaredMethod(name, signature);
        method.setAccessible(true);
        return method.invoke(null, args);
    }

    private static Object readStatic(String name) throws ReflectiveOperationException {
        Field field = Class.forName(MOD_CLASS).getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }

    private static boolean readBoolean(String name) {
        try {
            return Boolean.TRUE.equals(readStatic(name));
        } catch (ReflectiveOperationException ignored) {
            return false;
        }
    }
}
