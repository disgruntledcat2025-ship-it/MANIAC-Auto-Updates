package com.maniacgamemod.client;

import java.lang.reflect.Method;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Dense falling snow and small decorative icicles for NEW YEAR menus. */
@Mod.EventBusSubscriber(modid = "maniacgamemod", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class NewYearSnowOverlay {
    private static final String CUSTOMIZATION_SCREEN = "com.maniacgamemod.client.ManiacCustomizationStudioScreen";

    private NewYearSnowOverlay() {}

    private static boolean isNewYearTheme() {
        try {
            Class<?> settings = Class.forName("com.maniacgamemod.client.ManiacClientSettings");
            Method theme = settings.getDeclaredMethod("theme");
            theme.setAccessible(true);
            return ((Number)theme.invoke(null)).intValue() == 6;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @SubscribeEvent
    public static void onScreenRender(ScreenEvent.Render.Post event) {
        if (!isNewYearTheme()) return;
        Screen screen = event.getScreen();
        if (screen == null || !screen.getClass().getName().startsWith("com.maniacgamemod.client.")) return;

        GuiGraphics graphics = event.getGuiGraphics();
        int width = Math.max(1, screen.width);
        int height = Math.max(1, screen.height);
        long now = Util.getMillis();
        int flakes = NewYearSnowSettings.getAmount();

        for (int i = 0; i < flakes; i++) {
            int speed = 62 + (i % 13) * 11;
            int drift = (i % 7) - 3;
            int x = Math.floorMod(i * 97 + (int)(now / (speed * 3L)) * drift, width);
            int y = Math.floorMod(i * 61 + (int)(now / (long)speed), height);
            int size = i % 17 == 0 ? 3 : (i % 4 == 0 ? 2 : 1);
            int alpha = 0x58 + (i % 6) * 7;
            int color = (alpha << 24) | 0xEAFBFF;
            graphics.fill(x, y, Math.min(width, x + size), Math.min(height, y + size), color);
            if (size == 3 && x + 3 < width && y + 3 < height) {
                graphics.fill(x + 1, y - 1 < 0 ? y : y - 1, x + 2, y + 4, color);
                graphics.fill(x - 1 < 0 ? x : x - 1, y + 1, x + 4, y + 2, color);
            }
        }

        if (CUSTOMIZATION_SCREEN.equals(screen.getClass().getName())) {
            drawNavigationIcicles(graphics, screen);
        }
    }

    private static void drawNavigationIcicles(GuiGraphics graphics, Screen screen) {
        try {
            int px = invokeInt(screen, "px");
            int py = invokeInt(screen, "py");
            int sideWidth = invokeInt(screen, "sideW");
            float scale = invokeFloat(screen, "visualScale");
            float centerX = screen.width * 0.5f;
            float centerY = screen.height * 0.5f;
            float sidebarRight = px + 8 + sideWidth;

            for (int row = 0; row < 8; row++) {
                int logicalY = py + 55 + row * 34 + 3;
                int x1 = Math.round(centerX + (sidebarRight + 2 - centerX) * scale);
                int y1 = Math.round(centerY + (logicalY - centerY) * scale);
                int x2 = Math.round(centerX + (sidebarRight + 12 - centerX) * scale);
                int length1 = Math.round((10 + row % 3 * 2) * scale);
                int length2 = Math.round((7 + row % 4 * 2) * scale);
                int w1 = Math.max(3, Math.round(5 * scale));
                int w2 = Math.max(2, Math.round(3 * scale));
                drawIcicle(graphics, x1, y1, w1, Math.max(5, length1), row % 2 == 0);
                drawIcicle(graphics, x2, y1 + Math.max(5, Math.round(9 * scale)),
                        w2, Math.max(5, length2), row % 2 != 0);
            }
        } catch (Throwable ignored) {
            // Keep snow rendering if the menu layout changes in a later revision.
        }
    }

    private static int invokeInt(Object target, String name) throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return ((Number)method.invoke(target)).intValue();
    }

    private static float invokeFloat(Object target, String name) throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return ((Number)method.invoke(target)).floatValue();
    }

    private static void drawIcicle(GuiGraphics graphics, int x, int y, int width, int length, boolean bright) {
        int body = bright ? 0xB761CFF8 : 0xA84EABD9;
        int edge = 0xD0EAFBFF;
        int shadow = 0x804279A6;
        graphics.fill(x, y, x + width, y + 2, edge);
        if (length > 4) graphics.fill(x + 1, y + 2, x + width - 1, y + length - 2, body);
        if (length > 2 && width > 2) graphics.fill(x + 1, y + length - 2, x + width - 1, y + length - 1, shadow);
        graphics.fill(x + 1, y + 2, x + 2, y + Math.max(3, length - 2), edge);
    }
}
