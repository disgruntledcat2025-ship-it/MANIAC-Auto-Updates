package com.maniacgamemod.client;

public final class ManiacThemeHooks {
    private ManiacThemeHooks() {}

    /** Old saved LIQUID GLASS id (5) now falls back to the normal dark theme. */
    public static int normalizeTheme(int theme) {
        return theme == 5 ? 0 : theme;
    }

    /** Dropdown position 5 is NEW YEAR, whose stable stored id remains 6. */
    public static int dropdownThemeId(int index) {
        return index == 5 ? 6 : index;
    }

    public static int dropdownIndexForTheme(int theme) {
        if (theme == 6) return 5;
        if (theme == 5) return 0;
        return theme;
    }

    public static int accentForTheme(int original, int theme) {
        return theme == 6 ? 0xFF8FC8F2 : original;
    }
}
