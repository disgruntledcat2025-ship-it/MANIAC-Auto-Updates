package com.maniacgamemod.client;

import net.minecraft.client.gui.GuiGraphics;

/** Shared pixel-perfect plus icon used by empty skin catalog cards. */
public final class SkinCatalogVisualHooks {
    private SkinCatalogVisualHooks() {}

    public static void drawCenteredPlus(GuiGraphics graphics, int x1, int y1, int x2, int y2, int color) {
        if (graphics == null) return;
        int width = Math.abs(x2 - x1);
        int height = Math.abs(y2 - y1);

        // The original code emits one horizontal and one vertical rectangle.
        // Draw the full symmetric cross only for the horizontal call.
        if (width < height) return;

        int centerX = (x1 + x2) >> 1;
        int centerY = (y1 + y2) >> 1;
        int halfLength = 9;
        int halfThickness = 1;
        graphics.fill(centerX - halfLength, centerY - halfThickness,
                centerX + halfLength + 1, centerY + halfThickness + 2, color);
        graphics.fill(centerX - halfThickness, centerY - halfLength,
                centerX + halfThickness + 1, centerY + halfLength + 1, color);
    }
}
