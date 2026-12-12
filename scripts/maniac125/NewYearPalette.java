package com.maniacgamemod.client;

import java.util.Locale;

/** Deep navy theme with a more pronounced glacial-blue palette. */
public final class NewYearPalette {
    private NewYearPalette() {}

    public static int color(String role, int fallback) {
        if (role == null) return fallback & 0xFFFFFF;
        switch (role.toLowerCase(Locale.ROOT)) {
            case "surface": return 0x0C1B2D;
            case "main_menu_panel": return 0x10243A;
            case "customization_panel": return 0x122943;
            case "profile_panel": return 0x10263D;
            case "settings_panel": return 0x142D47;
            case "store_panel": return 0x102740;
            case "skin_catalog_panel": return 0x122A43;
            case "layout_panel": return 0x112840;
            case "card": return 0x1A3854;
            case "sidebar": return 0x0E2238;
            case "button": return 0x1C4567;
            case "button_hover": return 0x2A638A;
            case "selected": return 0x1D527A;
            case "accent": return 0x78CFFF;
            case "border": return 0x579BC8;
            case "surface_border": return 0x3E79A5;
            case "main_menu_panel_border": return 0x4D91BE;
            case "customization_panel_border": return 0x4A91BE;
            case "settings_panel_border": return 0x4A91BE;
            case "text": return 0xE8F7FF;
            case "heading": return 0xCDEEFF;
            case "muted": return 0x91B8D2;
            case "main_menu_heading":
            case "settings_heading":
            case "customization_heading":
            case "skin_catalog_heading":
            case "layout_heading":
            case "store_heading":
            case "profile_heading": return 0xD8F2FF;
            case "main_menu_text":
            case "settings_text":
            case "customization_text":
            case "skin_catalog_text":
            case "layout_text":
            case "store_text":
            case "profile_text": return 0xE8F7FF;
            case "main_menu_muted":
            case "settings_muted":
            case "customization_muted":
            case "skin_catalog_muted":
            case "layout_muted":
            case "store_muted":
            case "profile_muted": return 0x91B8D2;
            case "on_accent":
            case "inverse":
            case "toggle_knob": return 0x0B2034;
            case "toggle_on": return 0x55B5EA;
            case "toggle_off": return 0x345875;
            default: return fallback & 0xFFFFFF;
        }
    }

    public static int accent() { return 0x78CFFF; }
    public static int gradientStart() { return 0x1E527A; }
    public static int gradientEnd() { return 0x0B1C30; }

    public static boolean liquidGlass(int theme, boolean fallback) {
        return theme == 6 ? false : fallback;
    }

    public static boolean light(int theme, boolean fallback) {
        return theme == 6 ? false : fallback;
    }

    public static String displayName(int theme, String fallback) {
        return theme == 6 ? "NEW YEAR" : fallback;
    }

    public static int customColor(int theme, int original) {
        return theme == 6 ? (original & 0xFF000000) | accent() : original;
    }

    public static boolean gradientEnabled(int theme, boolean original) {
        return original;
    }

    public static int gradientStart(int theme, int original) {
        return theme == 6 ? (original & 0xFF000000) | gradientStart() : original;
    }

    public static int gradientEnd(int theme, int original) {
        return theme == 6 ? (original & 0xFF000000) | gradientEnd() : original;
    }

    public static int color(int theme, String role, int original) {
        return theme == 6 ? (original & 0xFF000000) | color(role, original & 0xFFFFFF) : original;
    }

    public static int roleFill(int theme, String role, int original) {
        return theme == 6 ? (original & 0xFF000000) | color(role, original & 0xFFFFFF) : original;
    }

    public static int textColor(int theme, String role, int original) {
        return theme == 6 ? (original & 0xFF000000) | color(role, original & 0xFFFFFF) : original;
    }
}
