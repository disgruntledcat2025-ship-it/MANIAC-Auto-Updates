package com.maniacgamemod.api;

/**
 * Stable, reflection-free integration boundary between MANIAC and the Lives addon.
 * The core mod owns this API; the Lives addon registers an implementation at startup.
 */
public final class ManiacIntegration {
    public enum Operation {
        GET_MANIAC_TRAP_COUNT,
        GET_MANIAC_ABILITY_COOLDOWN_BONUS_TICKS,
        GET_MANIAC_ABILITY_COOLDOWN_MULTIPLIER,
        GET_MANIAC_ABILITY_DURATION_MULTIPLIER,
        GET_MANIAC_ABILITY_USES_BONUS,
        GET_MANIAC_TRAP_COUNT_AT_LEVEL,
        GET_MANIAC_ABILITY_USES_BONUS_AT_LEVEL,
        BEGIN_QUEST_ROUND,
        RECORD_MANIAC_ABILITY,
        AWARD_SURVIVOR_VICTORY,
        AWARD_TOP_GENERATOR_REPAIR,
        RECORD_MANIAC_TRAP,
        RECORD_MANIAC_KILL,
        IS_MANAGED,
        IS_ACTIVE,
        IS_DOWNED,
        LIFE_UNITS,
        MAX_LIFE_UNITS,
        PLAYER_DATA,
        SAVE_PLAYER_DATA,
        ENTER_DOWNED,
        SYNC_PLAYER
    }

    /**
     * Methods deliberately use Object at the binary boundary so the API can be
     * compiled independently of Minecraft/Forge mappings. Implementations cast
     * to the corresponding Minecraft types inside the addon.
     */
    public interface LivesApi {
        default int getManiacTrapCount(Object player, int baseCount) { return baseCount; }
        default int getManiacAbilityCooldownBonusTicks(Object player) { return 0; }
        default float getManiacAbilityCooldownMultiplier(Object player) { return 1.0f; }
        default float getManiacAbilityDurationMultiplier(Object player) { return 1.0f; }
        default int getManiacAbilityUsesBonus(Object player) { return 0; }
        default int getManiacTrapCountAtLevel(Object player, int baseCount, int level) { return baseCount; }
        default int getManiacAbilityUsesBonusAtLevel(Object player, int level) { return 0; }
        default void beginQuestRound(Object player) {}
        default void recordManiacAbility(Object player) {}
        default void awardSurvivorVictory(Object server) {}
        default void awardTopGeneratorRepair(Object server) {}
        default void recordManiacTrap(Object player, Object blockPos) {}
        default void recordManiacKill(Object player) {}

        default boolean isManaged(Object player) { return false; }
        default boolean isActive(Object player) { return false; }
        default boolean isDowned(Object player) { return false; }
        default int lifeUnits(Object player) { return 0; }
        default int maxLifeUnits(Object player) { return 1; }
        default Object playerData(Object player) { return null; }
        default void savePlayerData(Object player, Object data) {}
        default void enterDowned(Object player) {}
        default void syncPlayer(Object player) {}
        default double getGeneratorChargeMultiplier(Object player) { return 1.0; }
        default void recordGeneratorRepair(Object player, Object blockPos) {}
    }

    private static final class EmptyLivesApi implements LivesApi {}

    private static volatile LivesApi livesApi = new EmptyLivesApi();

    private ManiacIntegration() {}

    public static void registerLivesApi(LivesApi provider) {
        if (provider == null) {
            throw new IllegalArgumentException("Lives API provider must not be null");
        }
        livesApi = provider;
    }

    public static LivesApi livesApi() {
        return livesApi;
    }

    /**
     * Compatibility-shaped typed dispatcher used by a legacy call site while
     * its argument array is retained. The Class parameters are intentionally
     * ignored; no reflection or method-name lookup is performed.
     */
    public static Object callObject(Class<?> ignoredType, Operation operation,
                                    Class<?>[] ignoredSignature, Object[] args) {
        LivesApi api = livesApi;
        if (operation == Operation.IS_MANAGED) {
            return Boolean.valueOf(api.isManaged(args[0]));
        } else if (operation == Operation.IS_ACTIVE) {
            return Boolean.valueOf(api.isActive(args[0]));
        } else if (operation == Operation.IS_DOWNED) {
            return Boolean.valueOf(api.isDowned(args[0]));
        } else if (operation == Operation.LIFE_UNITS) {
            return Integer.valueOf(api.lifeUnits(args[0]));
        } else if (operation == Operation.MAX_LIFE_UNITS) {
            return Integer.valueOf(api.maxLifeUnits(args[0]));
        } else if (operation == Operation.PLAYER_DATA) {
            return api.playerData(args[0]);
        } else if (operation == Operation.SAVE_PLAYER_DATA) {
            api.savePlayerData(args[0], args[1]);
            return null;
        } else if (operation == Operation.ENTER_DOWNED) {
            api.enterDowned(args[0]);
            return null;
        } else if (operation == Operation.SYNC_PLAYER) {
            api.syncPlayer(args[0]);
            return null;
        }
        throw new IllegalArgumentException("Operation is not an object-returning Lives operation: " + operation);
    }

    public static void callVoid(Operation operation, Object[] args) {
        LivesApi api = livesApi;
        if (operation == Operation.BEGIN_QUEST_ROUND) {
            api.beginQuestRound(args[0]);
        } else if (operation == Operation.RECORD_MANIAC_ABILITY) {
            api.recordManiacAbility(args[0]);
        } else if (operation == Operation.AWARD_SURVIVOR_VICTORY) {
            api.awardSurvivorVictory(args[0]);
        } else if (operation == Operation.AWARD_TOP_GENERATOR_REPAIR) {
            api.awardTopGeneratorRepair(args[0]);
        } else if (operation == Operation.RECORD_MANIAC_TRAP) {
            api.recordManiacTrap(args[0], args[1]);
        } else if (operation == Operation.RECORD_MANIAC_KILL) {
            api.recordManiacKill(args[0]);
        } else {
            throw new IllegalArgumentException("Operation is not void: " + operation);
        }
    }

    public static int callInt(Operation operation, int fallback, Object[] args) {
        LivesApi api = livesApi;
        if (operation == Operation.GET_MANIAC_TRAP_COUNT) {
            return api.getManiacTrapCount(args[0], ((Number) args[1]).intValue());
        } else if (operation == Operation.GET_MANIAC_ABILITY_COOLDOWN_BONUS_TICKS) {
            return api.getManiacAbilityCooldownBonusTicks(args[0]);
        } else if (operation == Operation.GET_MANIAC_ABILITY_USES_BONUS) {
            return api.getManiacAbilityUsesBonus(args[0]);
        } else if (operation == Operation.GET_MANIAC_TRAP_COUNT_AT_LEVEL) {
            return api.getManiacTrapCountAtLevel(args[0], ((Number) args[1]).intValue(),
                    ((Number) args[2]).intValue());
        } else if (operation == Operation.GET_MANIAC_ABILITY_USES_BONUS_AT_LEVEL) {
            return api.getManiacAbilityUsesBonusAtLevel(args[0], ((Number) args[1]).intValue());
        }
        throw new IllegalArgumentException("Operation is not int: " + operation);
    }

    public static float callFloat(Operation operation, float fallback, Object[] args) {
        LivesApi api = livesApi;
        if (operation == Operation.GET_MANIAC_ABILITY_COOLDOWN_MULTIPLIER) {
            return api.getManiacAbilityCooldownMultiplier(args[0]);
        } else if (operation == Operation.GET_MANIAC_ABILITY_DURATION_MULTIPLIER) {
            return api.getManiacAbilityDurationMultiplier(args[0]);
        }
        throw new IllegalArgumentException("Operation is not float: " + operation);
    }
}
