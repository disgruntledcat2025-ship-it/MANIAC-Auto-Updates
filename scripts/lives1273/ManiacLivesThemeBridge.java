package com.nikita.maniaclives.client;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Reads MANIAC's NEW YEAR theme and gives Maniac Lives the same dark icy-blue palette. */
public final class ManiacLivesThemeBridge {
    private static volatile long lastThemeCheck;
    private static volatile boolean newYear;

    private ManiacLivesThemeBridge() {}

    public static boolean isNewYear() {
        long now = System.currentTimeMillis();
        if (now - lastThemeCheck > 250L) {
            lastThemeCheck = now;
            boolean enabled = false;
            try {
                Class<?> settings = Class.forName("com.maniacgamemod.client.ManiacClientSettings");
                Method method = settings.getDeclaredMethod("theme");
                method.setAccessible(true);
                Object theme = method.invoke(null);
                enabled = theme instanceof Number number && number.intValue() == 6;
            } catch (Throwable ignored) {
                enabled = false;
            }
            newYear = enabled;
        }
        return newYear;
    }

    /** Replaces the per-role red/green skill accents with the theme's ice-blue accent. */
    public static void apply(Object screen) {
        if (screen == null || !isNewYear()) return;
        setInt(screen, "accent", 0xFF61CFF8);
        setInt(screen, "lineAccent", 0xB74EA9DA);
    }

    /**
     * Maps skill-tree and quest colors to the reference palette while keeping
     * the source alpha. Dark surfaces stay navy; midtones become deep blue;
     * accents and text become bright cyan and icy white.
     */
    public static int mapColor(int source) {
        if (!isNewYear()) return source;

        int alpha = (source >>> 24) & 0xFF;
        if (alpha == 0) return source;

        int r = (source >>> 16) & 0xFF;
        int g = (source >>> 8) & 0xFF;
        int b = source & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        int lightness = (max + min) / 2;

        // Keep different visual roles distinct using source brightness.
        final int mapped;
        if (lightness < 42) {
            mapped = 0x091B30;        // deep background
        } else if (lightness < 88) {
            mapped = 0x102A47;        // dark panel
        } else if (lightness < 132) {
            mapped = 0x174467;        // card / secondary surface
        } else if (lightness < 178) {
            mapped = 0x246A9C;        // selected / connector blue
        } else if (lightness < 222) {
            mapped = 0x61CFF8;        // ice accent
        } else {
            mapped = 0xDDF7FF;        // readable pale text
        }

        // Very transparent overlays should remain subtle rather than glowing.
        return (alpha << 24) | mapped;
    }

    private static void setInt(Object target, String name, int value) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.setInt(target, value);
        } catch (Throwable ignored) {
            // Theme bridge is optional: the Lives screen remains usable without MANIAC.
        }
    }
}
