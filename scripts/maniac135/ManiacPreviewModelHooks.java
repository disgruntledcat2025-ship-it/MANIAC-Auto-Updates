package com.maniacgamemod.client;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Per-character MPM silhouette profiles for the maniac settings preview. */
public final class ManiacPreviewModelHooks {
    private ManiacPreviewModelHooks() {}

    public static void configureModel(Object modelData, int maniacType) {
        if (modelData == null) return;
        try {
            float[] head;
            float[] body;
            float[] arms;
            float[] legs;
            if (maniacType == 1) {
                // Scream: leaner frame and a smaller head.
                head = new float[]{1.10f, 1.10f, 1.10f};
                body = new float[]{1.20f, 1.35f, 1.20f};
                arms = new float[]{1.20f, 1.35f, 1.20f};
                legs = new float[]{1.20f, 1.35f, 1.20f};
            } else if (maniacType == 2) {
                // Yeti: broad chest, heavy arms and a slightly shorter stance.
                head = new float[]{1.35f, 1.35f, 1.32f};
                body = new float[]{1.85f, 1.72f, 1.90f};
                arms = new float[]{1.95f, 1.95f, 1.85f};
                legs = new float[]{1.80f, 1.85f, 1.82f};
            } else {
                // Jason: tall, heavy and proportionally longer limbs.
                head = new float[]{1.5043478f, 1.5043478f, 1.4065218f};
                body = new float[]{1.7586956f, 1.6086956f, 1.8043479f};
                arms = new float[]{1.7521740f, 1.9086957f, 1.7065217f};
                legs = new float[]{1.7586956f, 1.9086957f, 1.7065217f};
            }
            setPartScale(modelData, "head", head);
            setPartScale(modelData, "body", body);
            setPartScale(modelData, "arm1", arms);
            setPartScale(modelData, "arm2", arms);
            setPartScale(modelData, "leg1", legs);
            setPartScale(modelData, "leg2", legs);
        } catch (Throwable ignored) {
            // Keep the preview fail-safe if a different MPM build renames a model part.
        }
    }

    private static void setPartScale(Object modelData, String name, float[] scale) throws Exception {
        Field field = findField(modelData.getClass(), name);
        if (field == null) throw new NoSuchFieldException(name);
        field.setAccessible(true);
        Object part = field.get(modelData);
        if (part == null) return;
        Method setScale;
        try {
            setScale = part.getClass().getMethod("setScale", float.class, float.class, float.class);
        } catch (NoSuchMethodException missingPublicMethod) {
            setScale = part.getClass().getDeclaredMethod("setScale", float.class, float.class, float.class);
            setScale.setAccessible(true);
        }
        setScale.invoke(part, scale[0], scale[1], scale[2]);
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try { return current.getDeclaredField(name); }
            catch (NoSuchFieldException ignored) {}
        }
        return null;
    }
}
