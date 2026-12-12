package com.maniacgamemod.client;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Persistent NEW YEAR snow-density setting shown in MANIAC > Settings > Interface. */
@Mod.EventBusSubscriber(modid = "maniacgamemod", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class NewYearSnowSettings {
    private static final int DEFAULT_AMOUNT = 160;
    private static final int MAX_AMOUNT = 240;
    private static final String SETTINGS_SCREEN = "com.maniacgamemod.client.ManiacSettingsScreen";
    private static volatile boolean loaded;
    private static volatile int amount = DEFAULT_AMOUNT;

    private NewYearSnowSettings() {}

    public static int getAmount() {
        load();
        return amount;
    }

    public static synchronized void setAmount(int value) {
        load();
        amount = Math.max(0, Math.min(MAX_AMOUNT, Math.round(value / 5.0f) * 5));
        save();
    }

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        try {
            Path file = settingsFile();
            if (Files.isRegularFile(file)) {
                amount = Math.max(0, Math.min(MAX_AMOUNT, Integer.parseInt(Files.readString(file).trim())));
            }
        } catch (Exception ignored) {
            amount = DEFAULT_AMOUNT;
        }
    }

    private static void save() {
        try {
            Path file = settingsFile();
            Files.createDirectories(file.getParent());
            Files.writeString(file, Integer.toString(amount));
        } catch (IOException ignored) {
            // The session value still applies if the setting file cannot be written.
        }
    }

    private static Path settingsFile() {
        Minecraft minecraft = Minecraft.getInstance();
        Path gameDir = minecraft == null ? Path.of(".") : minecraft.gameDirectory.toPath();
        return gameDir.resolve("config").resolve("maniacgamemod-newyear-snow.txt");
    }

    @SubscribeEvent
    public static void renderSettingsSlider(ScreenEvent.Render.Post event) {
        Screen screen = event.getScreen();
        if (screen == null || !SETTINGS_SCREEN.equals(screen.getClass().getName()) || !isInterfaceCategory(screen)) {
            return;
        }

        try {
            int right = invokeInt(screen, "right");
            int top = invokeInt(screen, "top");
            int rowStep = invokeInt(screen, "rowStep");
            int y = top + invokeScaled(screen, 43 + 2 * rowStep);
            int scale22 = invokeScaled(screen, 22);
            int scale12 = invokeScaled(screen, 12);
            int scale326 = invokeScaled(screen, 326);
            int scale205 = invokeScaled(screen, 205);
            int scale280 = invokeScaled(screen, 280);
            int scale22x = invokeScaled(screen, 22);
            float uiScale = invokeFloat(screen, "uiScale");

            GuiGraphics g = event.getGuiGraphics();
            int x = right + scale12;
            int h = Math.max(18, scale22);
            int w = scale326;
            g.fill(x, y, x + w, y + h, 0xD20E2946);
            g.fill(x, y, x + w, y + 1, 0xB45AAFE0);
            g.fill(x, y + h - 1, x + w, y + h, 0x883F85B5);
            g.drawString(Minecraft.getInstance().font, "Снег NEW YEAR", x + invokeScaled(screen, 10),
                    y + invokeScaled(screen, 6), 0xFFEAF9FF, false);

            int sx = right + scale205;
            int ex = right + scale280;
            int trackY = y + Math.max(7, invokeScaled(screen, 11));
            g.fill(sx, trackY, ex, trackY + Math.max(1, invokeScaled(screen, 2)), 0xAA9CCBE3);
            int knobX = sx + Math.round((float)(ex - sx) * getAmount() / (float)MAX_AMOUNT);
            int knob = Math.max(4, invokeScaled(screen, 7));
            g.fill(knobX - knob / 2, trackY - knob / 2, knobX + (knob + 1) / 2, trackY + (knob + 1) / 2, 0xFFEAFBFF);
            String value = getAmount() + "%";
            g.drawString(Minecraft.getInstance().font, value, right + invokeScaled(screen, 296),
                    y + invokeScaled(screen, 6), 0xFFBCEBFF, false);
        } catch (Throwable ignored) {
            // A layout change must never break the settings screen itself.
        }
    }

    @SubscribeEvent
    public static void handleSettingsSlider(ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getButton() != 0) return;
        Screen screen = event.getScreen();
        if (screen == null || !SETTINGS_SCREEN.equals(screen.getClass().getName()) || !isInterfaceCategory(screen)) {
            return;
        }

        try {
            int right = invokeInt(screen, "right");
            int top = invokeInt(screen, "top");
            int rowStep = invokeInt(screen, "rowStep");
            int y = top + invokeScaled(screen, 43 + 2 * rowStep);
            int h = Math.max(18, invokeScaled(screen, 22));
            int sx = right + invokeScaled(screen, 205);
            int ex = right + invokeScaled(screen, 280);
            double mx = event.getMouseX();
            double my = event.getMouseY();

            if (mx < sx || mx > ex || my < y || my > y + h) return;
            float t = (float)Math.max(0.0, Math.min(1.0, (mx - sx) / Math.max(1.0, ex - sx)));
            setAmount(Math.round(t * MAX_AMOUNT / 5.0f) * 5);
            event.setCanceled(true);
        } catch (Throwable ignored) {
            // Ignore input if a future settings-screen revision changes its layout.
        }
    }

    private static boolean isInterfaceCategory(Screen screen) throws ReflectiveOperationException {
        Field selected = screen.getClass().getDeclaredField("selected");
        selected.setAccessible(true);
        return selected.getInt(screen) == 5;
    }

    private static int invokeInt(Object target, String name) throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return ((Number)method.invoke(target)).intValue();
    }

    private static int invokeScaled(Object target, int value) throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod("scaled", int.class);
        method.setAccessible(true);
        return ((Number)method.invoke(target, value)).intValue();
    }

    private static float invokeFloat(Object target, String name) throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return ((Number)method.invoke(target)).floatValue();
    }
}
