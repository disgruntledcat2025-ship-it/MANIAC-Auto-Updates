package com.maniacgamemod.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.scores.Team;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ceiling-only MANIAC icicle trap.
 *
 * The block keeps PointedDripstoneBlock's seven-part crystal model and vanilla
 * hanging orientation, but only permits placement against the underside of a
 * ceiling. When a survivor touches it, it deals a short icy hit and enters a
 * 25-second per-position cooldown.
 */
public final class IcicleTrapBlock extends PointedDripstoneBlock {
    private static final long COOLDOWN_TICKS = 25L * 20L;
    private static final float TRAP_DAMAGE = 4.0F;

    // Key includes dimension and block position so traps in different worlds
    // cannot share cooldowns accidentally.
    private static final Map<String, Long> READY_AT = new ConcurrentHashMap<>();

    public IcicleTrapBlock(Properties properties) {
        super(properties);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        // DOWN means the player clicked the underside of a block above.
        // PointedDripstoneBlock then creates the matching hanging orientation.
        if (context.getClickedFace() != Direction.DOWN) {
            return null;
        }
        return super.getStateForPlacement(context);
    }

    @Override
    public void entityInside(BlockState state, Level level, BlockPos pos, Entity entity) {
        super.entityInside(state, level, pos, entity);

        if (level.isClientSide || !(entity instanceof ServerPlayer player)) {
            return;
        }

        Team team = player.getTeam();
        if (team == null || !"survivors".equalsIgnoreCase(team.getName())) {
            return;
        }

        long now = level.getGameTime();
        String key = level.dimension().location() + ":" + pos.asLong();
        Long readyAt = READY_AT.get(key);
        if (readyAt != null && now < readyAt) {
            return;
        }

        // Start cooldown as soon as the trap activates, even if the player
        // has temporary damage immunity at that exact moment.
        READY_AT.put(key, now + COOLDOWN_TICKS);

        boolean damaged = player.hurt(level.damageSources().stalagmite(), TRAP_DAMAGE);
        if (damaged) {
            player.addEffect(new MobEffectInstance(
                MobEffects.MOVEMENT_SLOWDOWN, 30, 0, false, true, true
            ));
        }

        level.playSound(
            null, pos, SoundEvents.POINTED_DRIPSTONE_BREAK,
            SoundSource.BLOCKS, 0.9F, 0.85F + level.getRandom().nextFloat() * 0.25F
        );

        if (level instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(
                ParticleTypes.SNOWFLAKE,
                player.getX(), player.getY() + 0.5D, player.getZ(),
                12, 0.22D, 0.28D, 0.22D, 0.02D
            );
            serverLevel.sendParticles(
                ParticleTypes.CRIT,
                pos.getX() + 0.5D, pos.getY() + 0.25D, pos.getZ() + 0.5D,
                7, 0.12D, 0.08D, 0.12D, 0.015D
            );
        }

        // Bound the map during long-running sessions; expired entries are safe
        // to remove because their cooldown has elapsed.
        if (READY_AT.size() > 1024) {
            READY_AT.entrySet().removeIf(entry -> entry.getValue() <= now);
        }
    }
}
