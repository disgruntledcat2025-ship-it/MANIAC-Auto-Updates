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
    private static final String CUSTOMIZATION_SCREEN =
            "com.maniacgamemod.client.ManiacCustomizationStudioScreen";

    private NewYearSnowOverlay() {}

    private static boolean isNewYearTheme() {
        try {
            Class<?> settings = Class.forName("com.maniacgamemod.client.ManiacClientSettings");
            Method theme = settings.getDeclaredMethod("theme");
            theme.setAccessible(true);
            return ((Number) theme.invoke(null)).intValue() == 6;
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

        // Increased from 26 to 120 flakes. Most remain 1–2 px for a fine,
        // continuous snow layer rather than large distracting particles.
        for (int i = 0; i < 120; i++) {
            int speed = 70 + (i % 11) * 13;
            int drift = (i % 5) - 2;
            int x = Math.floorMod(i * 97 + (int) (now / (speed * 3L)) * drift, width);
            int y = Math.floorMod(i * 61 + (int) (now / (long) speed), height);
            int size = i % 19 == 0 ? 3 : (i % 4 == 0 ? 2 : 1);
            int alpha = 0x50 + (i % 6) * 8;
            int color = (alpha << 24) | 0xE8F7FF;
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
            float logicalSidebarRight = px + 8 + sideWidth;

            // The gap between the sidebar and the content is 20 logical px.
            // Put two short stalactites in that gap, aligned with every row.
            for (int row = 0; row < 8; row++) {
                int logicalY = py + 55 + row * 34 + 3;
                int x1 = Math.round(centerX + (logicalSidebarRight + 2 - centerX) * scale);
                int y1 = Math.round(centerY + (logicalY - centerY) * scale);
                int x2 = Math.round(centerX + (logicalSidebarRight + 12 - centerX) * scale);
                int length1 = Math.round((9 + row % 3 * 2) * scale);
                int length2 = Math.round((6 + row % 4 * 2) * scale);
                int w1 = Math.max(3, Math.round(5 * scale));
                int w2 = Math.max(2, Math.round(3 * scale));

                drawIcicle(graphics, x1, y1, w1, Math.max(5, length1), row % 2 == 0);
                drawIcicle(graphics, x2, y1 + Math.max(5, Math.round(9 * scale)),
                        w2, Math.max(5, length2), row % 2 != 0);
            }
        } catch (Throwable ignored) {
            // Snow should still render if another screen version changes its layout API.
        }
    }

    private static int invokeInt(Object target, String name) throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return ((Number) method.invoke(target)).intValue();
    }

    private static float invokeFloat(Object target, String name) throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return ((Number) method.invoke(target)).floatValue();
    }

    private static void drawIcicle(GuiGraphics graphics, int x, int y, int width, int length, boolean bright) {
        int body = bright ? 0xB75CB4E6 : 0xA8469CCF;
        int edge = 0xC8DDFBFF;
        int shadow = 0x804279A6;
        graphics.fill(x, y, x + width, y + 2, edge);
        if (length > 4) {
            graphics.fill(x + 1, y + 2, x + width - 1, y + length - 2, body);
        }
        if (length > 2 && width > 2) {
            graphics.fill(x + 1, y + length - 2, x + width - 1, y + length - 1, shadow);
        }
        graphics.fill(x + 1, y + 2, x + 2, y + Math.max(3, length - 2), edge);
    }
}
