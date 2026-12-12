package com.maniacgamemod.client;

import java.util.Locale;

/** Dark glacial-blue palette inspired by the icicle texture. */
public final class NewYearPalette {
    private NewYearPalette() {}

    public static int color(String role, int fallback) {
        if (role == null) return fallback & 0xFFFFFF;
        switch (role.toLowerCase(Locale.ROOT)) {
            case "surface": return 0x091B30;
            case "main_menu_panel": return 0x0D2340;
            case "customization_panel": return 0x102A47;
            case "profile_panel": return 0x0F2743;
            case "settings_panel": return 0x122D4B;
            case "store_panel": return 0x0E2643;
            case "skin_catalog_panel": return 0x102A47;
            case "layout_panel": return 0x102840;
            case "card": return 0x174467;
            case "sidebar": return 0x0B2038;
            case "button": return 0x174C78;
            case "button_hover": return 0x246A9C;
            case "selected": return 0x1D5B89;
            case "accent": return 0x61CFF8;
            case "border": return 0x4EA9DA;
            case "surface_border": return 0x317EAF;
            case "main_menu_panel_border":
            case "customization_panel_border":
            case "settings_panel_border": return 0x3E8FBF;
            case "text": return 0xECFAFF;
            case "heading": return 0xDDF7FF;
            case "muted": return 0x9CCBE3;
            case "main_menu_heading":
            case "settings_heading":
            case "customization_heading":
            case "skin_catalog_heading":
            case "layout_heading":
            case "store_heading":
            case "profile_heading": return 0xDDF7FF;
            case "main_menu_text":
            case "settings_text":
            case "customization_text":
            case "skin_catalog_text":
            case "layout_text":
            case "store_text":
            case "profile_text": return 0xECFAFF;
            case "main_menu_muted":
            case "settings_muted":
            case "customization_muted":
            case "skin_catalog_muted":
            case "layout_muted":
            case "store_muted":
            case "profile_muted": return 0x9CCBE3;
            case "on_accent":
            case "inverse":
            case "toggle_knob": return 0x091D31;
            case "toggle_on": return 0x4AB7E8;
            case "toggle_off": return 0x315C7D;
            default: return fallback & 0xFFFFFF;
        }
    }

    public static int accent() { return 0x61CFF8; }
    public static int gradientStart() { return 0x276B9A; }
    public static int gradientEnd() { return 0x08192D; }

    public static boolean liquidGlass(int theme, boolean fallback) { return theme == 6 ? false : fallback; }
    public static boolean light(int theme, boolean fallback) { return theme == 6 ? false : fallback; }
    public static String displayName(int theme, String fallback) { return theme == 6 ? "NEW YEAR" : fallback; }
    public static int customColor(int theme, int original) { return theme == 6 ? (original & 0xFF000000) | accent() : original; }
    public static boolean gradientEnabled(int theme, boolean original) { return original; }
    public static int gradientStart(int theme, int original) { return theme == 6 ? (original & 0xFF000000) | gradientStart() : original; }
    public static int gradientEnd(int theme, int original) { return theme == 6 ? (original & 0xFF000000) | gradientEnd() : original; }
    public static int color(int theme, String role, int original) { return theme == 6 ? (original & 0xFF000000) | color(role, original & 0xFFFFFF) : original; }
    public static int roleFill(int theme, String role, int original) { return theme == 6 ? (original & 0xFF000000) | color(role, original & 0xFFFFFF) : original; }
    public static int textColor(int theme, String role, int original) { return theme == 6 ? (original & 0xFF000000) | color(role, original & 0xFFFFFF) : original; }
}
