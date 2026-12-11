package com.maniacgamemod.block;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;

import java.util.function.Supplier;

/** Preserves the existing registry entry while supplying the ceiling trap implementation. */
public final class IcicleTrapBlockSupplier implements Supplier<Block> {
    public IcicleTrapBlockSupplier() {
    }

    @Override
    public Block get() {
        return new IcicleTrapBlock(
            BlockBehaviour.Properties.of()
                .strength(1.0F, 2.0F)
                .noOcclusion()
        );
    }
}
