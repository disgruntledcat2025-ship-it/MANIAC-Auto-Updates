package com.nikita.maniaclives;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistries;

/** Server-side movement lock and five-second flashlight thaw for the Yeti freeze marker. */
@Mod.EventBusSubscriber(modid="maniaclives", bus=Mod.EventBusSubscriber.Bus.FORGE)
public final class YetiFreezeHooks {
    public static final int FREEZE_AMPLIFIER = 255;
    public static final int MELT_TICKS = 100;

    private YetiFreezeHooks() {}

    public static boolean isFrozen(LivingEntity entity) {
        if (entity == null) return false;
        MobEffectInstance effect = entity.getEffect(MobEffects.MOVEMENT_SLOWDOWN);
        return effect != null && effect.getAmplifier() == FREEZE_AMPLIFIER && effect.getDuration() > 0;
    }

    @SubscribeEvent
    public static void lockFrozenPlayers(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Player player = event.player;
        if (player.level().isClientSide || !isFrozen(player)) return;

        // The status effect supplies the synchronized freeze marker; this removes
        // horizontal player input/knockback while preserving gravity and falling.
        Vec3 motion = player.getDeltaMovement();
        if (Math.abs(motion.x) > 0.0001D || Math.abs(motion.z) > 0.0001D) {
            player.setDeltaMovement(0.0D, motion.y, 0.0D);
        }
    }

    @SubscribeEvent
    public static void slowFrozenJump(LivingEvent.LivingJumpEvent event) {
        LivingEntity entity = event.getEntity();
        if (!(entity instanceof Player) || entity.level().isClientSide || !isFrozen(entity)) return;
        Vec3 motion = entity.getDeltaMovement();
        double slowHop = Math.max(0.035D, Math.min(0.075D, motion.y * 0.16D));
        entity.setDeltaMovement(0.0D, slowHop, 0.0D);
    }

    @SubscribeEvent
    public static void meltFrozenPlayer(PlayerInteractEvent.EntityInteract event) {
        tryMelt(event.getEntity(), event.getTarget(), event.getItemStack(), event);
    }

    @SubscribeEvent
    public static void meltFrozenPlayerSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        tryMelt(event.getEntity(), event.getTarget(), event.getItemStack(), event);
    }

    private static void tryMelt(Player user, Entity target, ItemStack held, PlayerInteractEvent event) {
        if (user == null || target == null || held == null || held.isEmpty() ||
            user.level().isClientSide || !user.isShiftKeyDown() || !(target instanceof ServerPlayer)) return;

        ResourceLocation itemId = ForgeRegistries.ITEMS.getKey(held.getItem());
        if (itemId == null || !"maniaclives".equals(itemId.getNamespace()) || !"flashlight".equals(itemId.getPath())) return;

        ServerPlayer frozen = (ServerPlayer)target;
        MobEffectInstance effect = frozen.getEffect(MobEffects.MOVEMENT_SLOWDOWN);
        if (effect == null || effect.getAmplifier() != FREEZE_AMPLIFIER || effect.getDuration() <= 0) return;

        // Replacing the synchronized duration starts a visible five-second melt.
        frozen.addEffect(new MobEffectInstance(
            MobEffects.MOVEMENT_SLOWDOWN, MELT_TICKS, FREEZE_AMPLIFIER, false, false, true
        ));
        frozen.sendSystemMessage(net.minecraft.network.chat.Component.literal("Лёд начинает таять..."));
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
    }
}
