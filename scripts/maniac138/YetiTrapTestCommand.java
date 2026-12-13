package com.maniacgamemod;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Host-only utility command for testing the real MANIAC icicle falling block
 * against a nearby mob without starting a round or affecting player lives.
 */
@Mod.EventBusSubscriber(modid = "maniacgamemod", bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class YetiTrapTestCommand {
    private static final String TEST_TAG = "ManiacYetiTrapTest";
    private static final String TARGET_TAG = "ManiacYetiTrapTestTarget";
    private static final double SEARCH_RADIUS = 12.0D;
    private static final double DROP_HEIGHT = 4.0D;

    private YetiTrapTestCommand() {}

    @SubscribeEvent
    public static void registerTestTrapCommand(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("test")
                        .requires(YetiTrapTestCommand::canUseTestCommand)
                        .then(Commands.literal("trap")
                                .executes(context -> launchTestIcicle(context.getSource())))
        );
    }

    private static boolean canUseTestCommand(CommandSourceStack source) {
        Entity entity = source.getEntity();
        if (!(entity instanceof ServerPlayer player)) return false;

        // Mirror the existing /test permission: host only and lobby only.
        try {
            Class<?> core = Class.forName("com.maniacgamemod.ManiacGameMod");
            Method isHost = core.getDeclaredMethod("isHost", ServerPlayer.class);
            isHost.setAccessible(true);
            if (!Boolean.TRUE.equals(isHost.invoke(null, player))) return false;

            Field active = core.getDeclaredField("gameActive");
            active.setAccessible(true);
            return !active.getBoolean(null);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Fail closed if the existing command state cannot be verified.
            return false;
        }
    }

    private static int launchTestIcicle(CommandSourceStack source) {
        Entity entity = source.getEntity();
        if (!(entity instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("Эту команду может использовать только игрок."));
            return 0;
        }

        ServerLevel level = player.serverLevel();
        AABB searchArea = player.getBoundingBox().inflate(SEARCH_RADIUS, 8.0D, SEARCH_RADIUS);
        List<Mob> nearby = level.getEntitiesOfClass(
                Mob.class,
                searchArea,
                mob -> mob.isAlive() && !mob.isRemoved()
                        && mob.distanceToSqr(player) <= SEARCH_RADIUS * SEARCH_RADIUS
        );

        Mob target = nearby.stream()
                .min(Comparator.comparingDouble(player::distanceToSqr))
                .orElse(null);

        if (target == null) {
            source.sendFailure(Component.literal("Рядом нет мобов. Подведи моба на расстояние до 12 блоков и повтори /test trap."));
            return 0;
        }

        Block icicleBlock = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("maniacgamemod", "icicle_trap_block"));
        if (icicleBlock == null) {
            source.sendFailure(Component.literal("Не удалось найти блок сосульки MANIAC."));
            return 0;
        }

        Vec3 targetPos = target.position();
        double spawnX = targetPos.x;
        double spawnY = target.getBoundingBox().maxY + DROP_HEIGHT;
        double spawnZ = targetPos.z;

        var state = icicleBlock.defaultBlockState()
                .setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN);

        BlockPos spawnPos = BlockPos.containing(spawnX, spawnY, spawnZ);
        FallingBlockEntity falling = FallingBlockEntity.fall(level, spawnPos, state);
        if (falling == null) {
            source.sendFailure(Component.literal("Не удалось создать тестовую сосульку."));
            return 0;
        }
        falling.setHurtsEntities(4.0F, 4);
        falling.getPersistentData().putBoolean(TEST_TAG, true);
        falling.getPersistentData().putUUID(TARGET_TAG, target.getUUID());
        falling.setDeltaMovement(0.0D, -0.12D, 0.0D);
        falling.hasImpulse = true;

        if (!level.addFreshEntity(falling)) {
            source.sendFailure(Component.literal("Не удалось создать тестовую сосульку."));
            return 0;
        }

        source.sendSuccess(() -> Component.literal(
                "Тестовая сосулька падает на моба: " + target.getName().getString()
        ), true);
        return 1;
    }

    /**
     * The normal icicle handler deliberately ignores non-survivor entities.
     * For this tagged test entity only, undo that cancellation for the one
     * selected Mob. Player damage and survivor life handling remain untouched.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void allowTestIcicleToHitSelectedMob(LivingHurtEvent event) {
        Entity direct = event.getSource().getDirectEntity();
        if (!(direct instanceof FallingBlockEntity falling)) return;

        var data = falling.getPersistentData();
        if (!data.getBoolean(TEST_TAG) || !data.hasUUID(TARGET_TAG)) return;

        if (!(event.getEntity() instanceof Mob mob)
                || !data.getUUID(TARGET_TAG).equals(mob.getUUID())) {
            return;
        }

        event.setAmount(Math.max(event.getAmount(), 4.0F));
        mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 0, false, true, true));
        event.setCanceled(false);
    }
}
