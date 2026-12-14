package com.nikita.maniaclives.block;

import com.nikita.maniaclives.block.entity.ManiacLivesBlockEntities;
import com.nikita.maniaclives.block.TaserChargingStationBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Lives-owned blocks only. The shared generator system is owned by MANIAC.
 */
public final class ManiacLivesBlocks {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, "maniaclives");

    public static final RegistryObject<Block> CHARGING_STATION = BLOCKS.register(
            "taser_charging_station",
            () -> new TaserChargingStationBlock(
                    BlockBehaviour.Properties.of()
                            .strength(2.0f, 6.0f)
                            .sound(SoundType.METAL)
                            .noLootTable()
            )
    );

    private ManiacLivesBlocks() {
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ManiacLivesBlockEntities.register(bus);
    }
}
