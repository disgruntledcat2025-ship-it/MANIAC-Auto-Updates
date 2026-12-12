package com.maniacgamemod.client;

import java.util.Locale;

/** Dark default-style palette with a restrained icy-blue tint for NEW YEAR. */
public final class NewYearPalette {
    private NewYearPalette() {}

    public static int color(String role, int fallback) {
        if (role == null) return fallback & 0xFFFFFF;
        switch (role.toLowerCase(Locale.ROOT)) {
            case "surface": return 0x1A2B3B;
            case "customization_panel": return 0x22364A;
            case "profile_panel": return 0x1D3042;
            case "settings_panel": return 0x21364B;
            case "store_panel": return 0x1A2D40;
            case "card": return 0x2A4055;
            case "button": return 0x2B4961;
            case "button_hover": return 0x385D78;
            case "accent": return 0x8FC8F2;
            case "selected": return 0x315B7A;
            case "border": return 0x64829B;
            case "surface_border": return 0x58778F;
            case "text": return 0xEAF5FF;
            case "heading": return 0xD9EDFC;
            case "muted": return 0xA5BED1;
            case "on_accent":
            case "inverse":
            case "toggle_knob": return 0x142638;
            case "toggle_on": return 0x619FCB;
            case "toggle_off": return 0x486176;
            case "sidebar": return 0x15283A;
            default: return fallback & 0xFFFFFF;
        }
    }

    public static int accent() { return 0x8FC8F2; }
    public static int gradientStart() { return 0x294A63; }
    public static int gradientEnd() { return 0x172A3D; }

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
        // NEW YEAR follows the regular dark theme's gradient preference.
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
