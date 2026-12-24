package com.nikita.maniaclives.block.entity;

import com.nikita.maniaclives.block.ManiacLivesBlocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Only the taser charger has a block entity owned by Maniac Lives.
 */
public final class ManiacLivesBlockEntities {
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, "maniaclives");

    public static final RegistryObject<BlockEntityType<TaserChargingStationBlockEntity>> TASER_CHARGER =
            BLOCK_ENTITIES.register("taser_charging_station", () ->
                    BlockEntityType.Builder.of(
                            TaserChargingStationBlockEntity::new,
                            ManiacLivesBlocks.CHARGING_STATION.get()
                    ).build(null)
            );

    private ManiacLivesBlockEntities() {
    }

    public static void register(IEventBus bus) {
        BLOCK_ENTITIES.register(bus);
    }
}
