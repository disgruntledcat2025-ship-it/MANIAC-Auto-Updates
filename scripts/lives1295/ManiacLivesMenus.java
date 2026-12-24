package com.nikita.maniaclives.menu;

import net.minecraft.world.inventory.MenuType;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Lives keeps a menu for its unique taser charging station only.
 */
public final class ManiacLivesMenus {
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(ForgeRegistries.MENU_TYPES, "maniaclives");

    public static final RegistryObject<MenuType<ChargingStationMenu>> CHARGING_STATION =
            MENUS.register("taser_charging_station", () ->
                    IForgeMenuType.create((windowId, inventory, data) ->
                            new ChargingStationMenu(windowId, inventory, data.readBlockPos())
                    )
            );

    private ManiacLivesMenus() {
    }

    public static void register(IEventBus bus) {
        MENUS.register(bus);
    }
}
