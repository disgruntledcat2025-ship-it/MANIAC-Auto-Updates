package com.maniacgamemod.client;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Mouse-wheel zoom for the existing killer preview in ManiacSettingsScreen.
 * This helper is deliberately isolated from gameplay and server state.
 */
public final class ManiacPreviewZoomHooks {
    private static final float MIN_ZOOM = 0.78f;
    private static final float MAX_ZOOM = 1.72f;
    private static final float ZOOM_STEP = 0.09f;

    private ManiacPreviewZoomHooks() {}

    public static boolean onMouseScrolled(Object screen, double mouseX, double mouseY, double delta) {
        if (screen == null || delta == 0.0d) return false;
        try {
            Field selected = findField(screen.getClass(), "selected");
            Field zoom = findField(screen.getClass(), "maniacPreviewZoom");
            Method previewHit = findMethod(screen.getClass(), "hitManiacPreview", double.class, double.class);
            if (selected == null || zoom == null || previewHit == null) return false;

            selected.setAccessible(true);
            zoom.setAccessible(true);
            previewHit.setAccessible(true);

            if (selected.getInt(screen) != 1) return false;
            Object hit = previewHit.invoke(screen, mouseX, mouseY);
            if (!(hit instanceof Boolean) || !((Boolean) hit)) return false;

            float current = zoom.getFloat(screen);
            float next = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, current + (float) delta * ZOOM_STEP));
            zoom.setFloat(screen, next);
            return true;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return false;
        }
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // Continue searching the superclass.
            }
        }
        return null;
    }

    private static Method findMethod(Class<?> type, String name, Class<?>... parameters) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredMethod(name, parameters);
            } catch (NoSuchMethodException ignored) {
                // Continue searching the superclass.
            }
        }
        return null;
    }
}
