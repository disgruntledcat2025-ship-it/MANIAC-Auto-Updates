package com.maniacgamemod.client;

import java.lang.reflect.Method;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;

/** Applies the existing NEW YEAR palette to shared panels without replacing widgets. */
public final class NewYearThemeHooks {
    private NewYearThemeHooks() {}

    public static boolean isNewYear() {
        try {
            Class<?> settings = Class.forName("com.maniacgamemod.client.ManiacClientSettings");
            Method theme = settings.getDeclaredMethod("theme");
            theme.setAccessible(true);
            return ((Number) theme.invoke(null)).intValue() == 6;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static int mapGlassFill(int source) {
        if (!isNewYear()) return source;
        int alpha = source >>> 24 & 255;
        if (alpha == 0) return source;
        int r = source >>> 16 & 255, g = source >>> 8 & 255, b = source & 255;
        int luma = (r * 3 + g * 6 + b) / 10;
        int mapped = luma < 45 ? 0x07192D : luma < 95 ? 0x0D2B49
                : luma < 150 ? 0x174A70 : luma < 205 ? 0x246A96 : 0x61CFF8;
        return alpha << 24 | mapped;
    }

    private static int roleColor(String role) {
        if (role == null) return 0x102A47;
        switch (role.toLowerCase(Locale.ROOT)) {
            case "main_menu_panel": return 0x0D20C0;
            case "settings_panel": return 0x122A4B;
            case "customization_panel": return 0x102A47;
            case "profile_panel": return 0x0F2643;
            case "store_panel": return 0x0E2343;
            case "skin_catalog_panel": return 0x102A47;
            case "layout_panel": return 0x102840;
            case "sidebar": return 0x0B1E38;
            case "card": return 0x172F4F;
            default: return 0x102A47;
        }
    }

    public static void tintPanel(GuiGraphics g, int x, int y, int w, int h, float alpha, String role) {
        if (!isNewYear() || g == null || w < 3 || h < 3) return;
        int rgb = roleColor(role);
        int a = Math.max(24, Math.min(88, Math.round(76.0f * Math.max(0.25f, Math.min(1.0f, alpha)))));
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, a << 24 | rgb);
        g.fill(x + 5, y + 1, x + w - 5, y + 2, 0x5361CFF8);
        g.fill(x, y, x + w, y + 1, 0x8A4EA9DA);
        g.fill(x, y + h - 1, x + w, y + h, 0x604EA9DA);
        g.fill(x, y + 2, x + 1, y + h - 2, 0x404EA9DA);
        g.fill(x + w - 1, y + 2, x + w, y + h - 2, 0x404EA9DA);
    }
}
