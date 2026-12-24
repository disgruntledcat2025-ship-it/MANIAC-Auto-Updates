package com.nikita.maniaclives;

import com.maniacgamemod.block.ModBlocks;
import com.maniacgamemod.block.entity.ModBlockEntities;
import com.maniacgamemod.item.ModItems;
import com.maniacgamemod.menu.ModMenus;
import com.nikita.maniaclives.block.ManiacLivesBlocks;
import com.nikita.maniaclives.block.entity.ManiacLivesBlockEntities;
import com.nikita.maniaclives.item.ManiacLivesItems;
import com.nikita.maniaclives.menu.ManiacLivesMenus;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.inventory.MenuType;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.MissingMappingsEvent;

/**
 * Redirect old Lives registry IDs in saved worlds to the canonical MANIAC
 * entries, while preserving the former taser charger as a uniquely named
 * Lives-only block/item/menu/BE.
 */
@Mod.EventBusSubscriber(modid = "maniaclives", bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ManiacLivesLegacyMappings {
    private ManiacLivesLegacyMappings() {
    }

    @SubscribeEvent
    public static void onMissingMappings(MissingMappingsEvent event) {
        for (MissingMappingsEvent.Mapping<Block> mapping : event.getMappings(ForgeRegistries.Keys.BLOCKS, "maniaclives")) {
            String path = mapping.getKey().getPath();
            Block target = switch (path) {
                case "generator" -> ModBlocks.GENERATOR.get();
                case "generator_basement" -> ModBlocks.GENERATOR_BASEMENT.get();
                case "generator_roof" -> ModBlocks.GENERATOR_ROOF.get();
                case "generator_first_floor" -> ModBlocks.GENERATOR_FIRST_FLOOR.get();
                case "generator_cave" -> ModBlocks.GENERATOR_CAVE.get();
                case "generator_cemetery" -> ModBlocks.GENERATOR_CEMETERY.get();
                case "generator_mill" -> ModBlocks.GENERATOR_MILL.get();
                case "generator_extension" -> ModBlocks.GENERATOR_EXTENSION.get();
                case "charging_station" -> ManiacLivesBlocks.CHARGING_STATION.get();
                default -> null;
            };
            if (target != null) {
                mapping.remap(target);
            }
        }

        for (MissingMappingsEvent.Mapping<Item> mapping : event.getMappings(ForgeRegistries.Keys.ITEMS, "maniaclives")) {
            String path = mapping.getKey().getPath();
            Item target = switch (path) {
                case "generator", "new_generator" -> ModItems.GENERATOR.get();
                case "generator_basement" -> ModItems.GENERATOR_BASEMENT.get();
                case "generator_roof" -> ModItems.GENERATOR_ROOF.get();
                case "generator_first_floor" -> ModItems.GENERATOR_FIRST_FLOOR.get();
                case "generator_cave" -> ModItems.GENERATOR_CAVE.get();
                case "generator_cemetery" -> ModItems.GENERATOR_CEMETERY.get();
                case "generator_mill" -> ModItems.GENERATOR_MILL.get();
                case "battery_first_floor" -> ModItems.BATTERY_FIRST_FLOOR.get();
                case "battery_basement" -> ModItems.BATTERY_BASEMENT.get();
                case "battery_roof" -> ModItems.BATTERY_ROOF.get();
                case "battery_cave" -> ModItems.BATTERY_CAVE.get();
                case "battery_cemetery" -> ModItems.BATTERY_CEMETERY.get();
                case "battery_mill" -> ModItems.BATTERY_MILL.get();
                case "medkit" -> ModItems.MEDKIT.get();
                case "charging_station" -> ManiacLivesItems.CHARGING_STATION.get();
                default -> null;
            };
            if (target != null) {
                mapping.remap(target);
            }
        }

        for (MissingMappingsEvent.Mapping<BlockEntityType<?>> mapping :
                event.getMappings(ForgeRegistries.Keys.BLOCK_ENTITY_TYPES, "maniaclives")) {
            String path = mapping.getKey().getPath();
            BlockEntityType<?> target = switch (path) {
                case "generator" -> ModBlockEntities.GENERATOR.get();
                case "charging_station" -> ManiacLivesBlockEntities.TASER_CHARGER.get();
                default -> null;
            };
            if (target != null) {
                mapping.remap(target);
            }
        }

        for (MissingMappingsEvent.Mapping<MenuType<?>> mapping : event.getMappings(ForgeRegistries.Keys.MENU_TYPES, "maniaclives")) {
            String path = mapping.getKey().getPath();
            MenuType<?> target = switch (path) {
                case "generator" -> ModMenus.GENERATOR.get();
                case "charging_station" -> ManiacLivesMenus.CHARGING_STATION.get();
                default -> null;
            };
            if (target != null) {
                mapping.remap(target);
            }
        }
    }
}
