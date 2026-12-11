package com.maniacgamemod.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.scores.Team;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MANIAC hanging icicle trap.
 *
 * Placement is limited to the underside of a ceiling. When a survivor passes
 * through the hanging crystal, the block detaches as a FallingBlockEntity.
 * The original ceiling position re-arms after 25 seconds.
 */
@Mod.EventBusSubscriber(modid = "maniacgamemod")
public final class IcicleTrapBlock extends PointedDripstoneBlock {
    private static final long COOLDOWN_TICKS = 25L * 20L;
    private static final float FALL_DAMAGE_PER_BLOCK = 4.0F;
    private static final int FALL_DAMAGE_CAP = 4;

    private static final Map<GlobalPos, Long> READY_AT = new ConcurrentHashMap<>();
    private static final Map<GlobalPos, BlockState> ORIGINAL_STATES = new ConcurrentHashMap<>();

    public IcicleTrapBlock(Properties properties) {
        super(properties);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        // Only clicking the underside of a ceiling is accepted.
        if (context.getClickedFace() != Direction.DOWN) {
            return null;
        }
        return super.getStateForPlacement(context);
    }

    @Override
    public void entityInside(BlockState state, Level level, BlockPos pos, Entity entity) {
        if (level.isClientSide || !(entity instanceof ServerPlayer player) || !isSurvivor(player)) {
            return;
        }

        GlobalPos key = GlobalPos.of(level.dimension(), pos.immutable());
        if (READY_AT.containsKey(key)) {
            return;
        }

        // Lock this ceiling position before spawning the falling entity. The
        // same trap cannot activate again until it has been re-armed.
        READY_AT.put(key, level.getGameTime() + COOLDOWN_TICKS);
        ORIGINAL_STATES.put(key, state);

        FallingBlockEntity falling = FallingBlockEntity.fall(level, pos, state);
        falling.setHurtsEntities(FALL_DAMAGE_PER_BLOCK, FALL_DAMAGE_CAP);
        falling.disableDrop();

        level.playSound(
            null, pos, SoundEvents.POINTED_DRIPSTONE_BREAK,
            SoundSource.BLOCKS, 0.95F, 0.78F + level.getRandom().nextFloat() * 0.18F
        );

        if (level instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(
                ParticleTypes.SNOWFLAKE,
                pos.getX() + 0.5D, pos.getY() + 0.35D, pos.getZ() + 0.5D,
                18, 0.20D, 0.22D, 0.20D, 0.025D
            );
            serverLevel.sendParticles(
                ParticleTypes.CRIT,
                pos.getX() + 0.5D, pos.getY() + 0.10D, pos.getZ() + 0.5D,
                7, 0.10D, 0.06D, 0.10D, 0.012D
            );
        }
    }

    @SubscribeEvent
    public static void onFallingIcicleHit(LivingHurtEvent event) {
        if (!(event.getSource().getEntity() instanceof FallingBlockEntity falling)) {
            return;
        }
        if (!(falling.getBlockState().getBlock() instanceof IcicleTrapBlock)) {
            return;
        }

        if (!(event.getEntity() instanceof ServerPlayer player) || !isSurvivor(player)) {
            event.setCanceled(true);
            return;
        }

        // Preserve the established 2-heart hit, but only for survivors.
        event.setAmount(Math.max(event.getAmount(), 4.0F));
        player.addEffect(new MobEffectInstance(
            MobEffects.MOVEMENT_SLOWDOWN, 30, 0, false, true, true
        ));
    }

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)) {
            return;
        }

        long now = level.getGameTime();
        for (Map.Entry<GlobalPos, Long> entry : READY_AT.entrySet()) {
            GlobalPos key = entry.getKey();
            if (!key.dimension().equals(level.dimension()) || now < entry.getValue()) {
                continue;
            }

            BlockPos trapPos = key.pos();
            if (!level.hasChunkAt(trapPos)) {
                continue;
            }

            BlockPos ceilingPos = trapPos.above();
            boolean ceilingStillValid = level.getBlockState(ceilingPos)
                .isFaceSturdy(level, ceilingPos, Direction.DOWN);
            if (!ceilingStillValid) {
                READY_AT.remove(key);
                ORIGINAL_STATES.remove(key);
                continue;
            }

            // If another block occupies the old location, keep the timer entry
            // and retry on later ticks rather than overwriting that block.
            if (!level.isEmptyBlock(trapPos)) {
                continue;
            }

            BlockState original = ORIGINAL_STATES.get(key);
            if (original != null && level.setBlock(trapPos, original, 3)) {
                level.playSound(
                    null, trapPos, SoundEvents.POINTED_DRIPSTONE_BREAK,
                    SoundSource.BLOCKS, 0.35F, 1.35F
                );
                level.sendParticles(
                    ParticleTypes.SNOWFLAKE,
                    trapPos.getX() + 0.5D, trapPos.getY() + 0.7D, trapPos.getZ() + 0.5D,
                    8, 0.12D, 0.12D, 0.12D, 0.01D
                );
                READY_AT.remove(key);
                ORIGINAL_STATES.remove(key);
            }
        }

        // Defensive cleanup for removed dimensions/positions.
        if (READY_AT.size() > 2048) {
            READY_AT.entrySet().removeIf(entry -> {
                GlobalPos key = entry.getKey();
                if (!key.dimension().equals(level.dimension())) {
                    return false;
                }
                if (!level.hasChunkAt(key.pos())) {
                    return false;
                }
                boolean gone = level.getBlockState(key.pos().above())
                    .isFaceSturdy(level, key.pos().above(), Direction.DOWN) == false;
                if (gone) {
                    ORIGINAL_STATES.remove(key);
                }
                return gone;
            });
        }
    }

    private static boolean isSurvivor(ServerPlayer player) {
        Team team = player.getTeam();
        return team != null && "survivors".equalsIgnoreCase(team.getName());
    }
}
