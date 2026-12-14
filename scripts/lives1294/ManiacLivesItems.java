package com.nikita.maniaclives.item;

import com.maniacgamemod.block.GeneratorBlock;
import com.maniacgamemod.item.ModItems;
import com.nikita.maniaclives.block.ManiacLivesBlocks;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Compatibility facade: generator blocks and batteries are aliases of MANIAC
 * registry objects. Only the taser charger item is registered by Lives.
 */
public final class ManiacLivesItems {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, "maniaclives");

    public static final RegistryObject<Item> GENERATOR = ModItems.GENERATOR;
    public static final RegistryObject<Item> GENERATOR_BASEMENT = ModItems.GENERATOR_BASEMENT;
    public static final RegistryObject<Item> GENERATOR_ROOF = ModItems.GENERATOR_ROOF;
    public static final RegistryObject<Item> GENERATOR_FIRST_FLOOR = ModItems.GENERATOR_FIRST_FLOOR;
    public static final RegistryObject<Item> GENERATOR_CAVE = ModItems.GENERATOR_CAVE;
    public static final RegistryObject<Item> GENERATOR_CEMETERY = ModItems.GENERATOR_CEMETERY;
    public static final RegistryObject<Item> GENERATOR_MILL = ModItems.GENERATOR_MILL;

    public static final RegistryObject<Item> BATTERY_FIRST_FLOOR = ModItems.BATTERY_FIRST_FLOOR;
    public static final RegistryObject<Item> BATTERY_BASEMENT = ModItems.BATTERY_BASEMENT;
    public static final RegistryObject<Item> BATTERY_ROOF = ModItems.BATTERY_ROOF;
    public static final RegistryObject<Item> BATTERY_CAVE = ModItems.BATTERY_CAVE;
    public static final RegistryObject<Item> BATTERY_CEMETERY = ModItems.BATTERY_CEMETERY;
    public static final RegistryObject<Item> BATTERY_MILL = ModItems.BATTERY_MILL;

    public static final RegistryObject<Item> CHARGING_STATION = ITEMS.register(
            "taser_charging_station",
            () -> new BlockItem(ManiacLivesBlocks.CHARGING_STATION.get(), new Item.Properties().stacksTo(1))
    );

    private ManiacLivesItems() {
    }

    public static Item getGeneratorBattery(GeneratorBlock.Location location) {
        return ModItems.getGeneratorBattery(location);
    }

    public static Item getGeneratorBattery(int index) {
        return ModItems.getGeneratorBattery(index);
    }

    public static int getGeneratorBatteryIndex(ItemStack stack) {
        return ModItems.getGeneratorBatteryIndex(stack);
    }

    public static int foreignBatteryIndex(ItemStack stack) {
        return ModItems.getGeneratorBatteryIndex(stack);
    }

    public static boolean isGeneratorBattery(ItemStack stack) {
        return ModItems.isGeneratorBattery(stack);
    }

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
    }
}
