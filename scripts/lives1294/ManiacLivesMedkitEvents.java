package com.nikita.maniaclives;

import com.maniacgamemod.ManiacGameMod;
import com.maniacgamemod.item.ModItems;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Keep Lives' downed-state medkit behavior while using the single MANIAC medkit item.
 */
@Mod.EventBusSubscriber(modid = "maniaclives")
public final class ManiacLivesMedkitEvents {
    private ManiacLivesMedkitEvents() {
    }

    @SubscribeEvent
    public static void onMedkitUse(PlayerInteractEvent.RightClickItem event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }

        ItemStack stack = event.getItemStack();
        if (stack.isEmpty() || !stack.is(ModItems.MEDKIT.get())) {
            return;
        }

        if (!LivesHandler.isManaged(player) || !LivesHandler.active(player)) {
            return;
        }

        event.setCanceled(true);
        boolean used = LivesHandler.useMedkit(player);
        if (!used) {
            event.setCancellationResult(InteractionResult.FAIL);
            return;
        }

        player.serverLevel().playSound(
                null,
                player.blockPosition(),
                ManiacGameMod.MEDKIT_HEAL.get(),
                SoundSource.PLAYERS,
                0.88f,
                1.0f
        );

        if (!player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        player.getCooldowns().addCooldown(ModItems.MEDKIT.get(), 20);
        event.setCancellationResult(InteractionResult.SUCCESS);
    }
}
