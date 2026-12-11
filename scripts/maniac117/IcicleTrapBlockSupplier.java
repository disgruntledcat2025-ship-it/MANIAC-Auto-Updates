package com.maniacgamemod.block;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;

import java.util.function.Supplier;

/** Brighter ice material; changes appearance only. */
public final class IcicleTrapBlockSupplier implements Supplier<Block> {
    @Override
    public Block get() {
        return new IcicleTrapBlock(
                BlockBehaviour.Properties.of()
                        .strength(1.0F, 2.0F)
                        .sound(SoundType.GLASS)
                        .lightLevel(state -> 9)
                        .noOcclusion()
        );
    }
}
