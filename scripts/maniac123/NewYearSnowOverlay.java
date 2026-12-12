package com.maniacgamemod.client;

import java.lang.reflect.Method;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Small, low-contrast snow overlay for the NEW YEAR menu theme only. */
@Mod.EventBusSubscriber(modid = "maniacgamemod", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class NewYearSnowOverlay {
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

        for (int i = 0; i < 26; i++) {
            int speed = 110 + (i % 6) * 24;
            int drift = 1 + (i % 3);
            int x = Math.floorMod(i * 83 + (int) (now / (speed * 4L)) * drift, width);
            int y = Math.floorMod(i * 47 + (int) (now / (long) speed), height);
            int size = i % 7 == 0 ? 2 : 1;
            int alpha = 0x48 + (i % 4) * 7;
            graphics.fill(x, y, Math.min(width, x + size), Math.min(height, y + size),
                    (alpha << 24) | 0xEAF6FF);
        }
    }
}
