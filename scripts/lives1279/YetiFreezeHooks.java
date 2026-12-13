package com.nikita.maniaclives;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Server-authoritative full freeze and five-second flashlight thaw for the Yeti freeze marker. */
@Mod.EventBusSubscriber(modid = "maniaclives", bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class YetiFreezeHooks {
    public static final int FREEZE_AMPLIFIER = 255;
    public static final int MELT_TICKS = 100;

    private static final Map<UUID, Vec3> FROZEN_POSITIONS = new ConcurrentHashMap<>();

    private YetiFreezeHooks() {}

    public static boolean isFrozen(LivingEntity entity) {
        if (entity == null) return false;
        MobEffectInstance effect = entity.getEffect(MobEffects.MOVEMENT_SLOWDOWN);
        return effect != null
                && effect.getAmplifier() == FREEZE_AMPLIFIER
                && effect.getDuration() > 0;
    }

    /**
     * The server keeps a fixed anchor for the entire marker duration.
     * Teleport correction rejects ordinary movement packets, while zeroing all
     * motion also blocks jumping, knockback and sliding. The marker's normal
     * duration still controls the freeze timer.
     */
    @SubscribeEvent
    public static void lockFrozenPlayers(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;

        UUID id = player.getUUID();
        if (!isFrozen(player)) {
            FROZEN_POSITIONS.remove(id);
            return;
        }

        Vec3 anchor = FROZEN_POSITIONS.computeIfAbsent(id, ignored -> player.position());
        if (player.position().distanceToSqr(anchor) > 1.0E-7D) {
            player.teleportTo(player.serverLevel(), anchor.x, anchor.y, anchor.z,
                    player.getYRot(), player.getXRot());
        }

        player.setDeltaMovement(Vec3.ZERO);
        player.hurtMarked = true;
        player.fallDistance = 0.0F;
        if (player.isSprinting()) player.setSprinting(false);
    }

    @SubscribeEvent
    public static void clearAnchorOnLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        FROZEN_POSITIONS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void clearAnchorOnRespawn(PlayerEvent.PlayerRespawnEvent event) {
        FROZEN_POSITIONS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void meltFrozenPlayer(PlayerInteractEvent.EntityInteract event) {
        tryMelt(event.getEntity(), event.getTarget(), event.getItemStack(), event);
    }

    @SubscribeEvent
    public static void meltFrozenPlayerSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        tryMelt(event.getEntity(), event.getTarget(), event.getItemStack(), event);
    }

    private static void tryMelt(net.minecraft.world.entity.player.Player user, Entity target,
                                ItemStack held, PlayerInteractEvent event) {
        if (user == null || target == null || held == null || held.isEmpty()
                || user.level().isClientSide || !user.isShiftKeyDown()
                || !(target instanceof ServerPlayer frozen)) {
            return;
        }

        ResourceLocation itemId = ForgeRegistries.ITEMS.getKey(held.getItem());
        if (itemId == null || !"maniaclives".equals(itemId.getNamespace())
                || !"flashlight".equals(itemId.getPath())) {
            return;
        }

        MobEffectInstance effect = frozen.getEffect(MobEffects.MOVEMENT_SLOWDOWN);
        if (effect == null || effect.getAmplifier() != FREEZE_AMPLIFIER || effect.getDuration() <= 0) return;

        frozen.addEffect(new MobEffectInstance(
                MobEffects.MOVEMENT_SLOWDOWN, MELT_TICKS, FREEZE_AMPLIFIER, false, false, true
        ));
        frozen.sendSystemMessage(net.minecraft.network.chat.Component.literal("Лёд начинает таять..."));
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
    }
}
