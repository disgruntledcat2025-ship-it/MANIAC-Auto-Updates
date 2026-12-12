package com.maniacgamemod.client;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.gui.screens.Screen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Opens the existing three-source import dialog when an empty catalog slot is clicked. */
@Mod.EventBusSubscriber(modid = "maniacgamemod", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SkinEmptySlotUploadHooks {
    private static final String SCREEN = "com.maniacgamemod.client.ManiacSkinCatalogScreen";
    private static int preferredOrderIndex = -1;

    private SkinEmptySlotUploadHooks() {}

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onMousePressed(ScreenEvent.MouseButtonPressed.Pre event) {
        Screen screen = event.getScreen();
        if (screen == null || !SCREEN.equals(screen.getClass().getName())) return;

        try {
            boolean importOpen = readBoolean(screen, "importDialogOpen");
            double logicalX = invokeDouble(screen, "logicalX", event.getMouseX());
            double logicalY = invokeDouble(screen, "logicalY", event.getMouseY());

            if (importOpen) {
                if (event.getButton() == 0 && invokeBoolean(screen, "importCloseHit", logicalX, logicalY)) {
                    clearPreferredSlot();
                }
                return;
            }

            if (event.getButton() != 0) {
                clearPreferredSlot();
                return;
            }

            int slot = invokeInt(screen, "skinSlotAt", logicalX, logicalY);
            if (slot <= 0) {
                clearPreferredSlot();
                return;
            }

            Object rawEntries = readField(screen, "entries");
            if (!(rawEntries instanceof List<?> entries)
                    || (slot < entries.size() && entries.get(slot) != null)) {
                clearPreferredSlot();
                return;
            }

            // The catalog includes the equipped-profile entry at index 0, so
            // convert its displayed 1-based slot to the 0-based saved-order index.
            synchronized (SkinEmptySlotUploadHooks.class) {
                preferredOrderIndex = slot - 1;
            }

            writeInt(screen, "selectedIndex", slot);
            writeString(screen, "importStatus", "Выбери способ загрузки скина");
            invokeVoid(screen, "setImportDialogOpen", new Class<?>[]{boolean.class}, true);
            event.setCanceled(true);
        } catch (Throwable failure) {
            clearPreferredSlot();
        }
    }

    /** Called by the patched saveAndApplySkin method instead of List.indexOf("-"). */
    public static synchronized int chooseOrderIndex(List<?> order, Object emptyMarker) {
        int preferred = preferredOrderIndex;
        preferredOrderIndex = -1;

        if (order != null && preferred >= 0 && preferred < order.size()
                && Objects.equals(order.get(preferred), emptyMarker)) {
            return preferred;
        }
        return order == null ? -1 : order.indexOf(emptyMarker);
    }

    public static synchronized void clearPreferredSlot() {
        preferredOrderIndex = -1;
    }

    private static Object readField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static boolean readBoolean(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.getBoolean(target);
    }

    private static void writeInt(Object target, String name, int value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.setInt(target, value);
    }

    private static void writeString(Object target, String name, String value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static double invokeDouble(Object target, String name, double value) throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name, double.class);
        method.setAccessible(true);
        return ((Number) method.invoke(target, value)).doubleValue();
    }

    private static int invokeInt(Object target, String name, double x, double y) throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name, double.class, double.class);
        method.setAccessible(true);
        return ((Number) method.invoke(target, x, y)).intValue();
    }

    private static boolean invokeBoolean(Object target, String name, double x, double y) throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name, double.class, double.class);
        method.setAccessible(true);
        return Boolean.TRUE.equals(method.invoke(target, x, y));
    }

    private static void invokeVoid(Object target, String name, Class<?>[] signature, Object... args)
            throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name, signature);
        method.setAccessible(true);
        method.invoke(target, args);
    }
}
