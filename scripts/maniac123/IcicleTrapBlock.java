package com.maniacgamemod.block;

import com.maniacgamemod.RoundIntegrityHooks;
import com.maniacgamemod.RoundIntegrityHooksExtra;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.scores.Team;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Hanging icicle: slab ceiling support, no block drops, damage and Lives penalty. */
@Mod.EventBusSubscriber(modid = "maniacgamemod")
public final class IcicleTrapBlock extends PointedDripstoneBlock {
    private static final long COOLDOWN_TICKS = 500L;
    private static final float FALL_DAMAGE_PER_BLOCK = 4.0F;
    private static final int FALL_DAMAGE_CAP = 4;
    private static final Map<GlobalPos, Long> READY_AT = new ConcurrentHashMap<>();
    private static final Map<GlobalPos, BlockState> ORIGINAL_STATES = new ConcurrentHashMap<>();

    public IcicleTrapBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        if (context.getClickedFace() != Direction.DOWN) return null;
        return super.getStateForPlacement(context);
    }

    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        BlockPos supportPos = pos.above();
        BlockState support = level.getBlockState(supportPos);
        if (support.getBlock() instanceof SlabBlock) {
            return support.isFaceSturdy(level, supportPos, Direction.DOWN);
        }
        return super.canSurvive(state, level, pos);
    }

    /** The placed block must never produce an item, even when mined normally. */
    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        return List.of();
    }

    private static boolean hasCeilingSupport(BlockGetter level, BlockPos supportPos) {
        return level.getBlockState(supportPos).isFaceSturdy(level, supportPos, Direction.DOWN);
    }

    @Override
    public void entityInside(BlockState state, Level level, BlockPos pos, Entity entity) {
        if (level.isClientSide || !(entity instanceof ServerPlayer player)
                || !RoundIntegrityHooks.isGroundedSurvivor(player)) {
            return;
        }

        GlobalPos key = GlobalPos.of(level.dimension(), pos.immutable());
        if (READY_AT.containsKey(key)) return;

        READY_AT.put(key, level.getGameTime() + COOLDOWN_TICKS);
        ORIGINAL_STATES.put(key, state);

        FallingBlockEntity falling = FallingBlockEntity.fall(level, pos, state);
        falling.setHurtsEntities(FALL_DAMAGE_PER_BLOCK, FALL_DAMAGE_CAP);
        falling.disableDrop();

        level.playSound(null, pos, SoundEvents.POINTED_DRIPSTONE_LAND, SoundSource.BLOCKS,
                0.95F, 0.78F + level.getRandom().nextFloat() * 0.18F);

        if (level instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(ParticleTypes.SNOWFLAKE,
                    pos.getX() + 0.5D, pos.getY() + 0.35D, pos.getZ() + 0.5D,
                    18, 0.2D, 0.22D, 0.2D, 0.025D);
            serverLevel.sendParticles(ParticleTypes.CRIT,
                    pos.getX() + 0.5D, pos.getY() + 0.1D, pos.getZ() + 0.5D,
                    7, 0.1D, 0.06D, 0.1D, 0.012D);
        }
    }

    @SubscribeEvent
    public static void onFallingIcicleHit(LivingHurtEvent event) {
        Entity sourceEntity = event.getSource().getEntity();
        if (!(sourceEntity instanceof FallingBlockEntity falling)
                || !(falling.getBlockState().getBlock() instanceof IcicleTrapBlock)) {
            return;
        }

        LivingEntity victim = event.getEntity();
        if (!(victim instanceof ServerPlayer player) || !isSurvivor(player)) {
            event.setCanceled(true);
            return;
        }

        event.setAmount(Math.max(event.getAmount(), 4.0F));
        player.addEffect(new MobEffectInstance(
                MobEffects.MOVEMENT_SLOWDOWN, 30, 0, false, true, true));
        RoundIntegrityHooksExtra.consumeIcicleLife(player, falling.getUUID());
    }

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)) return;

        long now = level.getGameTime();
        for (Map.Entry<GlobalPos, Long> entry : READY_AT.entrySet()) {
            GlobalPos key = entry.getKey();
            if (!key.dimension().equals(level.dimension()) || now < entry.getValue()) continue;

            BlockPos trapPos = key.pos();
            if (!level.hasChunkAt(trapPos)) continue;

            if (!hasCeilingSupport(level, trapPos.above())) {
                READY_AT.remove(key);
                ORIGINAL_STATES.remove(key);
                continue;
            }

            BlockState original = ORIGINAL_STATES.get(key);
            if (!level.isEmptyBlock(trapPos) || original == null
                    || !level.setBlock(trapPos, original, 3)) {
                continue;
            }

            level.playSound(null, trapPos, SoundEvents.POINTED_DRIPSTONE_HIT,
                    SoundSource.BLOCKS, 0.35F, 1.35F);
            level.sendParticles(ParticleTypes.SNOWFLAKE,
                    trapPos.getX() + 0.5D, trapPos.getY() + 0.7D, trapPos.getZ() + 0.5D,
                    8, 0.12D, 0.12D, 0.12D, 0.01D);
            READY_AT.remove(key);
            ORIGINAL_STATES.remove(key);
        }

        if (READY_AT.size() > 2048) {
            READY_AT.entrySet().removeIf(entry -> {
                GlobalPos key = entry.getKey();
                if (!key.dimension().equals(level.dimension()) || !level.hasChunkAt(key.pos())) {
                    return false;
                }
                boolean supportGone = !hasCeilingSupport(level, key.pos().above());
                if (supportGone) ORIGINAL_STATES.remove(key);
                return supportGone;
            });
        }
    }

    private static boolean isSurvivor(ServerPlayer player) {
        Team team = player.getTeam();
        return team != null && "survivors".equalsIgnoreCase(team.getName());
    }
}
