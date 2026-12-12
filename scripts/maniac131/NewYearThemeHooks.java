package com.maniacgamemod.client;

import net.minecraft.client.gui.GuiGraphics;

/** Applies the NEW YEAR glacial-blue palette to shared MANIAC surfaces. */
public final class NewYearThemeHooks {
    private NewYearThemeHooks() {}

    public static boolean isNewYear() {
        return ManiacClientSettings.theme() == 6;
    }

    /** Maps neutral/dark glass fills into distinct navy, blue and ice roles. */
    public static int mapGlassFill(int source) {
        if (!isNewYear()) return source;
        int alpha = source >>> 24 & 0xFF;
        if (alpha == 0) return source;
        int r = source >>> 16 & 0xFF;
        int g = source >>> 8 & 0xFF;
        int b = source & 0xFF;
        int light = (Math.max(r, Math.max(g, b)) + Math.min(r, Math.min(g, b))) / 2;
        int mapped = light < 38 ? 0x091B30
                : light < 88 ? 0x102A47
                : light < 142 ? 0x174467
                : light < 196 ? 0x246A9C
                : 0x61CFF8;
        return alpha << 24 | mapped;
    }

    /** Adds a restrained role-aware blue glass tint to every shared menu panel. */
    public static void tintPanel(GuiGraphics g, int x, int y, int w, int h,
                                 float alpha, String role) {
        if (!isNewYear() || g == null || w < 4 || h < 4) return;
        int rgb = NewYearPalette.color(6, role, 0x102A47) & 0xFFFFFF;
        int opacity = Math.max(20, Math.min(92, Math.round(alpha * 118.0f)));
        int fill = opacity << 24 | rgb;
        int border = Math.max(18, Math.min(78, Math.round(alpha * 86.0f))) << 24 | 0x4EA9DA;
        int radius = Math.min(10, Math.max(3, Math.min(w, h) / 12));
        ManiacGuiUtils.roundedFill(g, x + 1, y + 1, w - 2, h - 2, radius, fill);
        ManiacGuiUtils.roundedOutline(g, x, y, w, h, radius, border);
    }

    /** Draws a coherent ice-blue glass button; returns false for other themes. */
    public static boolean drawButton(GuiGraphics g, int x, int y, int w, int h, boolean hovered) {
        if (!isNewYear()) return false;
        int top = hovered ? 0xD52B78A8 : 0xB51A527D;
        int bottom = hovered ? 0xD0174B73 : 0xA00A2038;
        ManiacGuiUtils.roundedFill(g, x + 1, y + 2, w - 2, h - 1, 5, 0x35000000);
        ManiacGuiUtils.roundedGradientFill(g, x, y, w, h, 5, top, bottom);
        ManiacGuiUtils.roundedOutline(g, x, y, w, h, 5, hovered ? 0xA861CFF8 : 0x704EA9DA);
        ManiacGuiUtils.roundedFill(g, x + 7, y + 1, Math.max(1, w - 14), 1, 1,
                hovered ? 0x88DDF7FF : 0x55DDF7FF);
        return true;
    }

    /** Replaces the generic charcoal fullscreen wash when NEW YEAR is active. */
    public static boolean drawFullscreenBackdrop(GuiGraphics g, int width, int height) {
        if (!isNewYear()) return false;
        g.fillGradient(0, 0, width, height, 0xF00C2744, 0xF0061427);
        g.fill(0, 0, width, 2, 0x8061CFF8);
        g.fill(0, Math.max(0, height / 3), width, Math.max(1, height / 3 + 1), 0x123F9DCA);
        g.fill(0, Math.max(0, height - 1), width, height, 0x60317EAF);
        return true;
    }
}
