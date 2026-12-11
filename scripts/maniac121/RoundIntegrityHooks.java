package com.maniacgamemod;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Server-side integrity hooks for MANIAC 1.0.121.
 * All role assignment remains authoritative on the Minecraft server.
 */
@Mod.EventBusSubscriber(modid = "maniacgamemod")
public final class RoundIntegrityHooks {
    private static final Logger LOGGER = LoggerFactory.getLogger("MANIAC/RoundIntegrity");
    private static final String MOD_CLASS = "com.maniacgamemod.ManiacGameMod";
    private static final String MANIAC_TEAM = "maniac";
    private static final String SURVIVOR_TEAM = "survivors";
    private static final String SURVIVOR_TAG = "maniac_lives_survivor";
    private static final String NEW_ROUND_TAG = "maniac_lives_new_round";

    private RoundIntegrityHooks() {
    }

    /**
     * Called at the entry to the core startRound method.
     * Manual mode uses the number of actually assigned online Maniacs, not
     * the previously selected automatic-mode count. A single assigned Maniac
     * is valid; two remain valid with the existing server minimum-player rule.
     */
    public static void prepareManualRound(MinecraftServer server, ServerPlayer host) {
        if (server == null || !readBoolean("manualMode", false)) return;

        Object value = readStatic("MANUAL_MANIACS");
        if (!(value instanceof Set<?> assignedIds)) return;

        List<ServerPlayer> assignedOnline = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (assignedIds.contains(player.getUUID())) assignedOnline.add(player);
        }

        if (assignedOnline.size() > 2) {
            Object survivorIdsRaw = readStatic("MANUAL_SURVIVORS");
            @SuppressWarnings("unchecked")
            Set<UUID> maniacIds = (Set<UUID>)assignedIds;
            @SuppressWarnings("unchecked")
            Set<UUID> survivorIds = survivorIdsRaw instanceof Set<?> s ? (Set<UUID>)s : null;

            if (survivorIds != null) {
                for (int i = 2; i < assignedOnline.size(); i++) {
                    UUID id = assignedOnline.get(i).getUUID();
                    maniacIds.remove(id);
                    survivorIds.add(id);
                }
            }

            if (host != null) {
                host.sendSystemMessage(Component.literal(
                        "В ручном режиме максимум два Маньяка. Лишние назначения переведены в Выживших."
                ).withStyle(ChatFormatting.YELLOW));
            }
            assignedOnline = assignedOnline.subList(0, 2);
        }

        if (assignedOnline.size() == 1 || assignedOnline.size() == 2) {
            writeStatic("configuredManiacCount", assignedOnline.size());
        }
    }

    /**
     * Repair a missing survivor scoreboard/tag assignment after the main
     * round-start code has finished. A single-player world naturally has no
     * second player to assign as a Survivor.
     */
    /**
     * Final authoritative role/teleport pass after ManiacGameMod has chosen
     * all roles. This prevents a partial player loop from leaving connected
     * participants in the lobby or without their scoreboard team.
     */
    public static void reconcileRoundParticipants(MinecraftServer server) {
        if (server == null) return;

        try {
            Scoreboard scoreboard = server.overworld().getScoreboard();
            PlayerTeam maniacTeam = scoreboard.getPlayerTeam(MANIAC_TEAM);
            PlayerTeam survivorTeam = scoreboard.getPlayerTeam(SURVIVOR_TEAM);

            if (maniacTeam == null) {
                maniacTeam = scoreboard.addPlayerTeam(MANIAC_TEAM);
                maniacTeam.setDisplayName(Component.literal("Маньяк"));
                maniacTeam.setColor(ChatFormatting.RED);
            }
            if (survivorTeam == null) {
                survivorTeam = scoreboard.addPlayerTeam(SURVIVOR_TEAM);
                survivorTeam.setDisplayName(Component.literal("Выжившие"));
                survivorTeam.setColor(ChatFormatting.GREEN);
            }

            Object value = readStatic("ROUND_MANIAC_TYPES");
            Map<?, ?> roundTypes = value instanceof Map<?, ?> map ? map : Map.of();
            int maniacCount = 0;
            int survivorCount = 0;

            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player.isSpectator()) continue;

                PlayerTeam current = scoreboard.getPlayersTeam(player.getScoreboardName());
                boolean maniac = current == maniacTeam || roundTypes.containsKey(player.getUUID());

                if (maniac) {
                    if (current != maniacTeam) {
                        if (current != null) scoreboard.removePlayerFromTeam(player.getScoreboardName(), current);
                        scoreboard.addPlayerToTeam(player.getScoreboardName(), maniacTeam);
                    }
                    player.removeTag(SURVIVOR_TAG);
                    player.removeTag(NEW_ROUND_TAG);
                    safeSpawnManiacPlayer(player);
                    maniacCount++;
                } else {
                    if (current != survivorTeam) {
                        if (current != null) scoreboard.removePlayerFromTeam(player.getScoreboardName(), current);
                        scoreboard.addPlayerToTeam(player.getScoreboardName(), survivorTeam);
                    }
                    player.addTag(SURVIVOR_TAG);
                    boolean livesActive = player.getPersistentData()
                            .getCompound("ManiacLivesData").getBoolean("active");
                    if (!livesActive) player.addTag(NEW_ROUND_TAG);
                    safeSpawnSurvivor(player);
                    survivorCount++;
                }

                try {
                    invokeCore("forceSurvivalMode", new Class<?>[]{ServerPlayer.class}, player);
                } catch (Throwable failure) {
                    LOGGER.error("Could not set Survival mode for {}", player.getGameProfile().getName(), failure);
                }
            }

            LOGGER.info("Round participants synchronized: {} Maniac(s), {} Survivor(s)",
                    maniacCount, survivorCount);
        } catch (Throwable failure) {
            LOGGER.error("Could not finish round role and teleport synchronization", failure);
        }
    }

    public static void safeSpawnManiacPlayer(ServerPlayer player) {
        safeSpawn(player, "spawnManiacPlayer");
    }

    public static void safeSpawnSurvivor(ServerPlayer player) {
        safeSpawn(player, "spawnPlayer");
    }

    private static void safeSpawn(ServerPlayer player, String methodName) {
        if (player == null) return;
        try {
            invokeCore(methodName, new Class<?>[]{ServerPlayer.class}, player);
        } catch (Throwable failure) {
            LOGGER.error("Could not teleport {} using {}", player.getGameProfile().getName(), methodName, failure);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void ensureRoundRoles(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        MinecraftServer server = event.getServer();
        if (server == null || !readBoolean("gameActive", false)) return;

        try {
            Scoreboard scoreboard = server.overworld().getScoreboard();
            PlayerTeam maniacTeam = scoreboard.getPlayerTeam(MANIAC_TEAM);
            PlayerTeam survivorTeam = scoreboard.getPlayerTeam(SURVIVOR_TEAM);

            if (survivorTeam == null) {
                survivorTeam = scoreboard.addPlayerTeam(SURVIVOR_TEAM);
                survivorTeam.setDisplayName(Component.literal("Выжившие"));
                survivorTeam.setColor(ChatFormatting.GREEN);
            }

            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player.isSpectator()) continue;
                PlayerTeam current = scoreboard.getPlayersTeam(player.getScoreboardName());
                if (maniacTeam != null && current == maniacTeam) {
                    player.removeTag(SURVIVOR_TAG);
                    player.removeTag(NEW_ROUND_TAG);
                    continue;
                }

                if (current != survivorTeam) {
                    if (current != null) {
                        scoreboard.removePlayerFromTeam(player.getScoreboardName(), current);
                    }
                    scoreboard.addPlayerToTeam(player.getScoreboardName(), survivorTeam);
                }

                player.addTag(SURVIVOR_TAG);
                boolean livesActive = player.getPersistentData()
                        .getCompound("ManiacLivesData").getBoolean("active");
                if (!livesActive) {
                    player.addTag(NEW_ROUND_TAG);
                }
            }
        } catch (Throwable failure) {
            LOGGER.error("Could not reconcile MANIAC round roles", failure);
        }
    }

    /**
     * Maniac Lives clears BLINDNESS when it stops the former Survivor role.
     * Reapply the countdown effect after the add-on's player tick and maintain
     * the same frozen position for all Maniac types, including Yeti.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void maintainManiacCountdown(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        if (!readBoolean("gameActive", false)) return;

        int ticksLeft = readInt("preRoundTicks", 0);
        if (ticksLeft <= 0 || !isManiac(player)) return;

        MobEffectInstance blindness = player.getEffect(MobEffects.BLINDNESS);
        if (blindness == null || blindness.getDuration() < 2) {
            player.addEffect(new MobEffectInstance(
                    MobEffects.BLINDNESS,
                    Math.max(2, ticksLeft + 2),
                    0, false, false, false
            ));
        }

        Vec3 locked = getLockedPosition(player.getUUID(), player.position());
        if (player.position().distanceToSqr(locked) > 1.0E-4) {
            player.teleportTo(player.serverLevel(), locked.x, locked.y, locked.z,
                    player.getYRot(), player.getXRot());
        }
        if (player.getDeltaMovement().lengthSqr() > 1.0E-6) {
            player.setDeltaMovement(Vec3.ZERO);
            player.hurtMarked = true;
        }
        if (player.isSprinting()) player.setSprinting(false);
    }

    private static boolean isManiac(ServerPlayer player) {
        Scoreboard scoreboard = player.serverLevel().getScoreboard();
        PlayerTeam team = scoreboard.getPlayersTeam(player.getScoreboardName());
        return team != null && MANIAC_TEAM.equals(team.getName());
    }

    /**
     * Used only by the icicle block's collision callback. A survivor activates
     * the hanging icicle while grounded/walking; airborne contact from a jump
     * or fall is deliberately ignored.
     */
    public static boolean isGroundedSurvivor(ServerPlayer player) {
        if (player == null || player.getServer() == null) return false;
        PlayerTeam team = player.getServer().overworld().getScoreboard()
                .getPlayersTeam(player.getScoreboardName());
        if (team == null || !SURVIVOR_TEAM.equals(team.getName())) return false;
        return player.onGround() && Math.abs(player.getDeltaMovement().y) <= 0.04D;
    }

    @SuppressWarnings("unchecked")
    private static Vec3 getLockedPosition(UUID id, Vec3 current) {
        Object value = readStatic("PRE_ROUND_LOCK_POS");
        if (!(value instanceof Map<?, ?> map)) return current;
        Map<UUID, Vec3> positions = (Map<UUID, Vec3>)map;
        Vec3 locked = positions.get(id);
        if (locked == null) {
            positions.put(id, current);
            return current;
        }
        return locked;
    }

    public static void safeBeginRoleRoulette(MinecraftServer server, ServerPlayer host, int seconds) {
        try {
            invokeCore("beginRoleRoulette",
                    new Class<?>[]{MinecraftServer.class, ServerPlayer.class, int.class},
                    server, host, seconds);
        } catch (Throwable failure) {
            recoverRoulette(server, host, failure);
        }
    }

    public static void safeTickRoleRoulette(MinecraftServer server) {
        try {
            invokeCore("tickRoleRoulette", new Class<?>[]{MinecraftServer.class}, server);
        } catch (Throwable failure) {
            ServerPlayer host = findRouletteHost(server);
            recoverRoulette(server, host, failure);
        }
    }

    private static void recoverRoulette(MinecraftServer server, ServerPlayer host, Throwable failure) {
        Throwable cause = failure;
        if (failure instanceof InvocationTargetException invocation && invocation.getCause() != null) {
            cause = invocation.getCause();
        }

        LOGGER.error("Role roulette failed; clearing its state instead of taking down the server", cause);
        writeStatic("rouletteActive", false);
        writeStatic("rouletteTicksLeft", 0);
        writeStatic("rouletteWinnerUuid", null);
        writeStatic("rouletteHostUuid", null);

        if (server != null) {
            try {
                invokeCore("setLivesRouletteGuard",
                        new Class<?>[]{MinecraftServer.class, boolean.class},
                        server, false);
            } catch (Throwable cleanupFailure) {
                LOGGER.warn("Could not clear the Lives roulette guard", cleanupFailure);
            }
            if (readBoolean("gameActive", false)) {
                try {
                    invokeCore("endRound", new Class<?>[]{MinecraftServer.class}, server);
                } catch (Throwable cleanupFailure) {
                    LOGGER.warn("Could not roll back a partially started roulette round", cleanupFailure);
                }
            }
        }

        if (host != null) {
            host.sendSystemMessage(Component.literal(
                    "Рулетка отменена из-за внутренней ошибки. Сервер продолжает работу; подробности записаны в лог."
            ).withStyle(ChatFormatting.RED));
        }
    }

    private static ServerPlayer findRouletteHost(MinecraftServer server) {
        if (server == null) return null;
        Object id = readStatic("rouletteHostUuid");
        if (id instanceof UUID uuid) {
            ServerPlayer host = server.getPlayerList().getPlayer(uuid);
            if (host != null) return host;
        }
        Object fallback = readStatic("hostUuid");
        if (fallback instanceof UUID uuid) {
            return server.getPlayerList().getPlayer(uuid);
        }
        return server.getPlayerList().getPlayers().isEmpty()
                ? null : server.getPlayerList().getPlayers().get(0);
    }

    private static Object invokeCore(String methodName, Class<?>[] parameterTypes, Object... args)
            throws ReflectiveOperationException {
        Method method = Class.forName(MOD_CLASS).getDeclaredMethod(methodName, parameterTypes);
        method.setAccessible(true);
        try {
            return method.invoke(null, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            if (cause instanceof Error error) throw error;
            throw e;
        }
    }

    private static Object readStatic(String name) {
        try {
            Field field = Class.forName(MOD_CLASS).getDeclaredField(name);
            field.setAccessible(true);
            return field.get(null);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    private static boolean readBoolean(String name, boolean fallback) {
        Object value = readStatic(name);
        return value instanceof Boolean b ? b : fallback;
    }

    private static int readInt(String name, int fallback) {
        Object value = readStatic(name);
        return value instanceof Number n ? n.intValue() : fallback;
    }

    private static void writeStatic(String name, Object value) {
        try {
            Field field = Class.forName(MOD_CLASS).getDeclaredField(name);
            field.setAccessible(true);
            field.set(null, value);
        } catch (ReflectiveOperationException e) {
            LOGGER.warn("Could not update MANIAC state field {}", name, e);
        }
    }
}
