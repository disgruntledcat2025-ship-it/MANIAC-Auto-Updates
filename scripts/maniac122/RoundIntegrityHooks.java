package com.maniacgamemod;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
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
 * Server-authoritative safeguards for roulette, the ready-to-start flow,
 * participant roles, and teleports.
 */
@Mod.EventBusSubscriber(modid = "maniacgamemod")
public final class RoundIntegrityHooks {
    private static final Logger LOGGER = LoggerFactory.getLogger("MANIAC/RoundIntegrity");
    private static final String MOD_CLASS = "com.maniacgamemod.ManiacGameMod";
    private static final String MANIAC_TEAM = "maniac";
    private static final String SURVIVOR_TEAM = "survivors";
    private static final String SURVIVOR_TAG = "maniac_lives_survivor";
    private static final String NEW_ROUND_TAG = "maniac_lives_new_round";

    private static volatile Method hoverNameSetter;
    private static volatile boolean hoverNameLookupDone;

    private RoundIntegrityHooks() {
    }

    /**
     * Manual mode must have a role for every currently connected participant.
     * A player not explicitly selected as Maniac or Survivor defaults to
     * Survivor. Survivor wins if a UUID accidentally exists in both sets.
     */
    @SuppressWarnings("unchecked")
    public static void prepareManualRound(MinecraftServer server, ServerPlayer host) {
        if (server == null || !readBoolean("manualMode", false)) return;

        Object maniacsRaw = readStatic("MANUAL_MANIACS");
        Object survivorsRaw = readStatic("MANUAL_SURVIVORS");
        if (!(maniacsRaw instanceof Set<?>) || !(survivorsRaw instanceof Set<?>)) {
            LOGGER.error("Manual role sets are unavailable; round start was not modified.");
            return;
        }

        Set<UUID> maniacIds = (Set<UUID>) maniacsRaw;
        Set<UUID> survivorIds = (Set<UUID>) survivorsRaw;
        List<ServerPlayer> assignedOnline = new ArrayList<>();
        int defaultedSurvivors = 0;

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            boolean isManiac = maniacIds.contains(id);
            boolean isSurvivor = survivorIds.contains(id);

            if (isManiac && isSurvivor) {
                // Match startRound's existing precedence: Survivor wins ties.
                maniacIds.remove(id);
                isManiac = false;
            }

            if (!isManiac && !isSurvivor) {
                survivorIds.add(id);
                defaultedSurvivors++;
                isSurvivor = true;
            }

            if (isManiac) assignedOnline.add(player);
        }

        if (assignedOnline.size() > 2) {
            for (int i = 2; i < assignedOnline.size(); i++) {
                UUID id = assignedOnline.get(i).getUUID();
                maniacIds.remove(id);
                survivorIds.add(id);
            }
            assignedOnline = assignedOnline.subList(0, 2);
            if (host != null) {
                host.sendSystemMessage(Component.literal(
                        "В ручном режиме максимум два Маньяка. Лишние назначения переведены в Выживших."
                ).withStyle(ChatFormatting.YELLOW));
            }
        }

        if (defaultedSurvivors > 0 && host != null) {
            host.sendSystemMessage(Component.literal(
                    "Игроки без выбранной роли назначены Выжившими: " + defaultedSurvivors
            ).withStyle(ChatFormatting.YELLOW));
        }

        if (!assignedOnline.isEmpty()) {
            writeStatic("configuredManiacCount", assignedOnline.size());
        }
    }

    /**
     * Called immediately before every normal return from startRound and again
     * as a low-priority server-tick fallback. Reconciles every connected player
     * against the authoritative round state and fills any missing spawn entry.
     */
    public static void reconcileRoundParticipants(MinecraftServer server) {
        if (server == null || !readBoolean("gameActive", false)) return;
        reconcilePlayers(server, true);
    }

    private static void reconcilePlayers(MinecraftServer server, boolean forceSurvival) {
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

            Object roundTypesRaw = readStatic("ROUND_MANIAC_TYPES");
            Map<?, ?> roundTypes = roundTypesRaw instanceof Map<?, ?> map ? map : Map.of();

            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player.isSpectator()) continue;

                PlayerTeam current = scoreboard.getPlayersTeam(player.getScoreboardName());
                boolean isManiac = current == maniacTeam || roundTypes.containsKey(player.getUUID());

                if (isManiac) {
                    if (current != maniacTeam) {
                        if (current != null) scoreboard.removePlayerFromTeam(player.getScoreboardName(), current);
                        scoreboard.addPlayerToTeam(player.getScoreboardName(), maniacTeam);
                    }
                    player.removeTag(SURVIVOR_TAG);
                    player.removeTag(NEW_ROUND_TAG);
                    ensureSpawn(player, true);
                } else {
                    if (current != survivorTeam) {
                        if (current != null) scoreboard.removePlayerFromTeam(player.getScoreboardName(), current);
                        scoreboard.addPlayerToTeam(player.getScoreboardName(), survivorTeam);
                    }
                    player.addTag(SURVIVOR_TAG);
                    boolean livesActive = player.getPersistentData()
                            .getCompound("ManiacLivesData").getBoolean("active");
                    if (!livesActive) player.addTag(NEW_ROUND_TAG);
                    ensureSpawn(player, false);
                }

                if (forceSurvival) {
                    try {
                        invokeCore("forceSurvivalMode", new Class<?>[]{ServerPlayer.class}, player);
                    } catch (Throwable failure) {
                        LOGGER.error("Could not set Survival mode for {}", player.getGameProfile().getName(), failure);
                    }
                }
            }
        } catch (Throwable failure) {
            LOGGER.error("Could not reconcile the round participant roster", failure);
        }
    }

    private static void ensureSpawn(ServerPlayer player, boolean maniac) {
        String mapName = maniac ? "ROUND_MANIAC_SPAWN_ASSIGNMENTS" : "ROUND_SPAWN_ASSIGNMENTS";
        String methodName = maniac ? "spawnManiacPlayer" : "spawnPlayer";
        Object raw = readStatic(mapName);
        boolean alreadyAssigned = raw instanceof Map<?, ?> map && map.containsKey(player.getUUID());
        if (alreadyAssigned) return;

        try {
            invokeCore(methodName, new Class<?>[]{ServerPlayer.class}, player);
            LOGGER.info("Recovered missing {} spawn assignment for {}",
                    maniac ? "Maniac" : "Survivor", player.getGameProfile().getName());
        } catch (Throwable failure) {
            LOGGER.error("Could not assign a {} spawn for {}",
                    maniac ? "Maniac" : "Survivor", player.getGameProfile().getName(), failure);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void ensureRoundRoles(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        if (server == null || !readBoolean("gameActive", false)) return;
        reconcilePlayers(server, false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void maintainManiacCountdown(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        if (!readBoolean("gameActive", false)) return;

        int ticksLeft = readInt("preRoundTicks", 0);
        if (ticksLeft <= 0 || !isManiac(player)) return;

        MobEffectInstance blindness = player.getEffect(MobEffects.BLINDNESS);
        if (blindness == null || blindness.getDuration() < 2) {
            player.addEffect(new MobEffectInstance(
                    MobEffects.BLINDNESS, Math.max(2, ticksLeft + 2),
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
        PlayerTeam team = player.serverLevel().getScoreboard()
                .getPlayersTeam(player.getScoreboardName());
        return team != null && MANIAC_TEAM.equals(team.getName());
    }

    /**
     * The hanging trap only activates for grounded Survivors, preventing
     * jump/fall contact from triggering it in mid-air.
     */
    public static boolean isGroundedSurvivor(ServerPlayer player) {
        if (player == null || player.getServer() == null) return false;
        PlayerTeam team = player.getServer().overworld().getScoreboard()
                .getPlayersTeam(player.getScoreboardName());
        if (team == null || !SURVIVOR_TEAM.equals(team.getName())) return false;
        return player.onGround() && Math.abs(player.getDeltaMovement().y) <= 0.04D;
    }

    /**
     * Replacement for the direct SRG ItemStack name setter. Some 47.4.x
     * runtime combinations do not expose the exact m_41714_ symbol used by
     * older mod bytecode. Reflection makes the optional display name safe:
     * the item is still given even when no compatible setter exists.
     */
    public static void safeSetHoverName(ItemStack stack, Component name) {
        if (stack == null || stack.isEmpty() || name == null) return;

        Method setter = getHoverNameSetter();
        if (setter == null) {
            LOGGER.warn("This runtime does not expose a compatible ItemStack hover-name setter; keeping the registered item name.");
            return;
        }

        try {
            setter.invoke(stack, name);
        } catch (Throwable failure) {
            Throwable cause = failure instanceof InvocationTargetException invocation && invocation.getCause() != null
                    ? invocation.getCause() : failure;
            LOGGER.warn("Could not set an optional Yeti item display name; continuing without it.", cause);
        }
    }

    private static Method getHoverNameSetter() {
        if (hoverNameLookupDone) return hoverNameSetter;
        synchronized (RoundIntegrityHooks.class) {
            if (hoverNameLookupDone) return hoverNameSetter;

            try {
                hoverNameSetter = ItemStack.class.getMethod("setHoverName", Component.class);
            } catch (NoSuchMethodException ignored) {
                try {
                    hoverNameSetter = ItemStack.class.getDeclaredMethod("m_41714_", Component.class);
                    hoverNameSetter.setAccessible(true);
                } catch (NoSuchMethodException ignoredAgain) {
                    for (Method method : ItemStack.class.getMethods()) {
                        if (method.getParameterCount() == 1
                                && method.getParameterTypes()[0] == Component.class
                                && (method.getName().toLowerCase().contains("hover")
                                    || method.getName().equals("m_41714_"))) {
                            hoverNameSetter = method;
                            break;
                        }
                    }
                }
            } catch (Throwable failure) {
                LOGGER.warn("Could not inspect ItemStack name methods.", failure);
            }

            hoverNameLookupDone = true;
            return hoverNameSetter;
        }
    }

    @SuppressWarnings("unchecked")
    private static Vec3 getLockedPosition(UUID id, Vec3 current) {
        Object value = readStatic("PRE_ROUND_LOCK_POS");
        if (!(value instanceof Map<?, ?> map)) return current;
        Map<UUID, Vec3> positions = (Map<UUID, Vec3>) map;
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
        if (fallback instanceof UUID uuid) return server.getPlayerList().getPlayer(uuid);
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

    private static boolean readBoolean(String name) {
        return readBoolean(name, false);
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
