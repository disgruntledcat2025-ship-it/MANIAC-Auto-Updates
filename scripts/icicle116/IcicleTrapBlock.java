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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.scores.Team;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Mod.EventBusSubscriber(modid = "maniacgamemod")
public final class IcicleTrapBlock extends PointedDripstoneBlock {
    private static final long COOLDOWN_TICKS = 25L * 20L;
    private static final float TRAP_DAMAGE = 4.0F;
    private static final Map<GlobalPos, TrapCycle> COOLDOWNS = new ConcurrentHashMap<>();

    public IcicleTrapBlock(Properties properties) {
        super(properties);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        if (context.getClickedFace() != Direction.DOWN) {
            return null;
        }
        BlockState state = super.getStateForPlacement(context);
        return state == null ? null : state.setValue(VERTICAL_DIRECTION, Direction.DOWN);
    }

    @Override
    public void entityInside(BlockState state, Level level, BlockPos pos, Entity entity) {
        if (level.isClientSide || !(entity instanceof ServerPlayer player)) {
            return;
        }

        Team team = player.getTeam();
        if (team == null || !"survivors".equalsIgnoreCase(team.getName())) {
            return;
        }

        GlobalPos key = GlobalPos.of(level.dimension(), pos.immutable());
        if (COOLDOWNS.containsKey(key)) {
            return;
        }

        // Spawn the same hanging crystal state as a falling block entity.
        // The original ceiling block is temporarily removed and re-armed later.
        FallingBlockEntity falling = new FallingBlockEntity(
            level, pos.getX() + 0.5D, pos.getY() + 0.05D, pos.getZ() + 0.5D, state
        );
        falling.disableDrop();
        level.addFreshEntity(falling);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);

        COOLDOWNS.put(key, new TrapCycle(state, level.getGameTime() + COOLDOWN_TICKS));

        // One hit per activation; the falling entity is visual and cannot
        // create a second damage event.
        player.hurt(level.damageSources().stalagmite(), TRAP_DAMAGE);
        player.addEffect(new MobEffectInstance(
            MobEffects.MOVEMENT_SLOWDOWN, 30, 0, false, true, true
        ));

        level.playSound(
            null, pos, SoundEvents.POINTED_DRIPSTONE_BREAK,
            SoundSource.BLOCKS, 0.95F, 0.78F + level.getRandom().nextFloat() * 0.18F
        );

        if (level instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(
                ParticleTypes.SNOWFLAKE,
                pos.getX() + 0.5D, pos.getY() + 0.45D, pos.getZ() + 0.5D,
                18, 0.22D, 0.3D, 0.22D, 0.025D
            );
            serverLevel.sendParticles(
                ParticleTypes.CRIT,
                pos.getX() + 0.5D, pos.getY() + 0.15D, pos.getZ() + 0.5D,
                8, 0.12D, 0.08D, 0.12D, 0.015D
            );
        }
    }

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)) {
            return;
        }

        long now = level.getGameTime();
        for (Map.Entry<GlobalPos, TrapCycle> entry : COOLDOWNS.entrySet()) {
            GlobalPos key = entry.getKey();
            TrapCycle cycle = entry.getValue();
            if (!key.dimension().equals(level.dimension()) || now < cycle.readyAt()) {
                continue;
            }

            BlockPos trapPos = key.pos();
            if (!level.hasChunkAt(trapPos)) {
                continue;
            }

            BlockPos ceilingPos = trapPos.above();
            boolean ceilingStillValid = level.getBlockState(ceilingPos)
                .isFaceSturdy(level, ceilingPos, Direction.DOWN);
            boolean spaceAvailable = level.getBlockState(trapPos).isAir();

            if (ceilingStillValid && spaceAvailable) {
                level.setBlock(trapPos, cycle.state(), 3);
                level.playSound(
                    null, trapPos, SoundEvents.POINTED_DRIPSTONE_BREAK,
                    SoundSource.BLOCKS, 0.35F, 1.4F
                );
                level.sendParticles(
                    ParticleTypes.SNOWFLAKE,
                    trapPos.getX() + 0.5D, trapPos.getY() + 0.7D, trapPos.getZ() + 0.5D,
                    8, 0.12D, 0.12D, 0.12D, 0.01D
                );
            }

            COOLDOWNS.remove(key, cycle);
        }
    }

    private record TrapCycle(BlockState state, long readyAt) {
    }
}
