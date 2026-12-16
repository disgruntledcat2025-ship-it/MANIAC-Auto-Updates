package com.maniacgamemod;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * Compile-time mirror of the package-private MANIAC internal API used by the
 * 1.0.153 hooks. This class is compiled in a separate source set and is never
 * packaged. Runtime members are provided by the real ManiacGameMod class.
 */
public final class ManiacGameMod {
    static boolean gameActive;
    static UUID hostUuid;
    static int preRoundTicks;
    static Map<UUID, Vec3> PRE_ROUND_LOCK_POS;
    static boolean manualMode;
    static boolean rouletteActive;
    static int rouletteTicksLeft;
    static UUID rouletteHostUuid;
    static UUID rouletteWinnerUuid;
    static int configuredManiacCount;
    static int maniacAbilityMode;
    static Map<UUID, Integer> MANIAC_ABILITY_COOLDOWN;
    static Map<UUID, Integer> MANIAC_ABILITY_USES;
    static Map<UUID, Integer> ROUND_MANIAC_TYPES;
    static Set<UUID> MANUAL_MANIACS;
    static Set<UUID> MANUAL_SURVIVORS;
    static int selectedManiacType;
    static Map<UUID, Object> ROUND_SPAWN_ASSIGNMENTS;
    static Map<UUID, Object> ROUND_MANIAC_SPAWN_ASSIGNMENTS;

    static int getAbilityCooldownForTrapCount(ServerPlayer player) { return 0; }
    static int getAbilityUsesForTrapCount(ServerPlayer player) { return 0; }
    static void setLivesRouletteGuard(MinecraftServer server, boolean active) {}
    static boolean isHost(ServerPlayer player) { return false; }
    static void spawnManiacPlayer(ServerPlayer player) {}
    static void spawnPlayer(ServerPlayer player) {}
    static void forceSurvivalMode(ServerPlayer player) {}
    static boolean scoreboardHasManiac(MinecraftServer server, ServerPlayer player) { return false; }
    static void endRound(MinecraftServer server) {}
    static void beginRoleRoulette(MinecraftServer server, ServerPlayer host, int preRoundSeconds) {}
    static void tickRoleRoulette(MinecraftServer server) {}
    public static boolean isYeti(ServerPlayer player) { return false; }

    private ManiacGameMod() {}
}
