package com.maniacgamemod.client;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.resources.ResourceLocation;

/** Exact local skin resources and MPM model proportions for the settings preview. */
public final class ManiacPreviewModelHooks {
    private static final Set<ResourceLocation> REGISTERED_TEXTURES = ConcurrentHashMap.newKeySet();

    private ManiacPreviewModelHooks() {}

    /** Do not route the settings preview through a launcher's current account skin. */
    public static String skinPath(int maniacType) {
        return switch (maniacType) {
            case 1 -> "textures/entity/scream_skin.png";
            case 2 -> "textures/entity/yeti_skin.png";
            default -> "textures/entity/jason_skin.png";
        };
    }

    /**
     * Register the MANIAC-owned PNG as a normal Minecraft texture before the
     * preview swaps PlayerInfo's SKIN texture. This makes the preview independent
     * from TLSkinCape/network profile skin state.
     */
    public static void prepareSkinTexture(ResourceLocation location) {
        if (location == null || !REGISTERED_TEXTURES.add(location)) return;
        try {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.getResourceManager().getResource(location).isEmpty()) {
                REGISTERED_TEXTURES.remove(location);
                return;
            }
            minecraft.getTextureManager().register(location, new SimpleTexture(location));
        } catch (Throwable ignored) {
            REGISTERED_TEXTURES.remove(location);
        }
    }

    /** Per-character MPM silhouette profiles for the maniac settings preview. */
    public static void configureModel(Object modelData, int maniacType) {
        if (modelData == null) return;
        try {
            float[] head;
            float[] body;
            float[] arms;
            float[] legs;
            if (maniacType == 1) {
                head = new float[]{1.10f, 1.10f, 1.10f};
                body = new float[]{1.20f, 1.35f, 1.20f};
                arms = new float[]{1.20f, 1.35f, 1.20f};
                legs = new float[]{1.20f, 1.35f, 1.20f};
            } else if (maniacType == 2) {
                head = new float[]{1.35f, 1.35f, 1.32f};
                body = new float[]{1.85f, 1.72f, 1.90f};
                arms = new float[]{1.95f, 1.95f, 1.85f};
                legs = new float[]{1.80f, 1.85f, 1.82f};
            } else {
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
            // The preview remains usable if another MPM build changes its fields.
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
