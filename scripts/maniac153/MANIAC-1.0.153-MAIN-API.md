# Main MANIAC source API delta for 1.0.153

Apply these visibility changes to the **top-level** `com.maniacgamemod.ManiacGameMod`
source class. Keep the members static and preserve their existing final modifiers.
Only remove `private`; do not make them public.

## Fields changed to package-private

```java
static boolean gameActive;
static UUID hostUuid;
static int preRoundTicks;
static final Map<UUID, Vec3> PRE_ROUND_LOCK_POS;
static boolean manualMode;
static boolean rouletteActive;
static int rouletteTicksLeft;
static UUID rouletteHostUuid;
static UUID rouletteWinnerUuid;
static int configuredManiacCount;
static int maniacAbilityMode;
static final Map<UUID, Integer> MANIAC_ABILITY_COOLDOWN;
static final Map<UUID, Integer> MANIAC_ABILITY_USES;
static final Map<UUID, Integer> ROUND_MANIAC_TYPES;
static final Set<UUID> MANUAL_MANIACS;
static final Set<UUID> MANUAL_SURVIVORS;
static int selectedManiacType;
static final Map<UUID, SpawnPoint> ROUND_SPAWN_ASSIGNMENTS;
static final Map<UUID, SpawnPoint> ROUND_MANIAC_SPAWN_ASSIGNMENTS;
```

## Methods changed to package-private

```java
static int getAbilityCooldownForTrapCount(ServerPlayer player);
static int getAbilityUsesForTrapCount(ServerPlayer player);
static void setLivesRouletteGuard(MinecraftServer server, boolean active);
static boolean isHost(ServerPlayer player);
static void spawnManiacPlayer(ServerPlayer player);
static void spawnPlayer(ServerPlayer player);
static void forceSurvivalMode(ServerPlayer player);
static boolean scoreboardHasManiac(MinecraftServer server, ServerPlayer player);
static void endRound(MinecraftServer server);
static void beginRoleRoulette(MinecraftServer server, ServerPlayer host, int preRoundSeconds);
static void tickRoleRoulette(MinecraftServer server);
```

`isYeti(ServerPlayer)` is already public and needs no visibility change.

The release patcher applies the same narrow set to the exact compiled 1.0.152
class, verifying every member name and descriptor before writing the JAR.
