package com.maniacgamemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

/**
 * Adds one real navigation item to the existing M menu while Manual mode is
 * active. Selecting "ИГРОКИ" replaces the right-hand page; it never paints
 * player controls over the settings-mode rows.
 */
@Mod.EventBusSubscriber(modid = "maniacgamemod", value = Dist.CLIENT)
public final class ManualRoleOverlay {
    private static final String SCREEN_CLASS = "com.maniacgamemod.client.ManiacSettingsScreen";
    private static final String EVENTS_CLASS = "com.maniacgamemod.ManiacGameMod$ClientEvents";
    private static final String API_CLASS = "com.maniacgamemod.ManiacClientApi";

    private static final int MODE_CATEGORY = 2;
    private static final int MAX_MANIACS = 2;
    private static final int MAX_ROWS = 5;
    private static final int NAV_ROW_STEP = 26;

    private static final String[] NAV_LABELS = {
            "НАСТРОЙКИ ИГРЫ",
            "НАСТРОЙКИ МАНЬЯКА",
            "НАСТРОЙКИ РЕЖИМА",
            "НАСТРОЙКИ ТАЙМЕРА",
            "ЗВУК",
            "ИНТЕРФЕЙС",
            "ИГРОКИ"
    };

    private static final Map<UUID, Integer> ROLES = new HashMap<>();
    private static final Set<UUID> APPLIED = new HashSet<>();

    private static boolean rosterPageOpen;
    private static boolean searchFocused;
    private static String searchText = "";
    private static String loadedServerKey = "";
    private static String rosterFingerprint = "";
    private static int scrollOffset;
    private static ClientPacketListener activeConnection;

    private ManualRoleOverlay() {
    }

    @SubscribeEvent
    public static void onRenderPre(ScreenEvent.Render.Pre event) {
        Object screen = event.getScreen();
        if (!isSettingsScreen(screen) || !isManualMode() || !rosterPageOpen) return;

        Minecraft mc = Minecraft.getInstance();
        ensureRolesLoaded(mc);
        if (isHost() && !isGameActive()) clampManiacCount(screen);

        // Cancel the base M screen only while the separate player page is open.
        // The liquid-glass frame, navigation and roster are then painted once.
        event.setCanceled(true);
        GuiGraphics g = event.getGuiGraphics();
        drawRosterChrome(screen, g);
        drawManualNavigation(screen, g, event.getMouseX(), event.getMouseY());
        drawRosterPage(screen, g, event.getMouseX(), event.getMouseY());
    }

    private static void drawRosterChrome(Object screen, GuiGraphics g) {
        int left = invokeInt(screen, "left", 0);
        int top = invokeInt(screen, "top", 0);
        int width = scaled(screen, 153);
        int height = scaled(screen, invokeInt(screen, "panelHeightForLayout", 282));

        // Recreate the left native glass panel and search header once, because
        // the original screen rendering is cancelled on the player page.
        invokeGlassPanel(screen, g, left, top, width, height);
        int searchX = left + scaled(screen, 10);
        int searchY = top + scaled(screen, 12);
        int searchW = width - scaled(screen, 20);
        int searchH = scaled(screen, 28);
        fillRounded(g, searchX, searchY, searchW, searchH, 0x24101920);
        g.fill(searchX + scaled(screen, 2), searchY + 1,
                searchX + searchW - scaled(screen, 2), searchY + 2, 0x2694B5C2);
        drawText(g, "⌕", searchX + scaled(screen, 12), searchY + scaled(screen, 6),
                0xFFE7ECEF, invokeFloat(screen, "uiScale", 1.0F));
        drawText(g, "ПОИСК", searchX + scaled(screen, 39), searchY + scaled(screen, 8),
                0xFFE7ECEF, invokeFloat(screen, "uiScale", 0.82F));
    }

    @SubscribeEvent
    public static void onRender(ScreenEvent.Render.Post event) {
        Object screen = event.getScreen();
        if (!isSettingsScreen(screen)) {
            searchFocused = false;
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (!isManualMode()) {
            rosterPageOpen = false;
            searchFocused = false;
            return;
        }

        ensureRolesLoaded(mc);
        clampManiacCount(screen);

        // Keep the original six M categories untouched. Only add one dedicated
        // "ИГРОКИ" entry in the free row above Back; never redraw existing labels.
        if (rosterPageOpen) {
            if (isHost() && !isGameActive()) applySavedRolesWhenRosterChanges(mc);
            return;
        }

        drawPlayersNavigationEntry(screen, event.getGuiGraphics(),
                event.getMouseX(), event.getMouseY());

        if (isHost() && !isGameActive()) {
            applySavedRolesWhenRosterChanges(mc);
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();

        if (mc.player == null || mc.getConnection() == null) {
            activeConnection = null;
            rosterFingerprint = "";
            APPLIED.clear();
            return;
        }

        if (!isManualMode()) {
            rosterFingerprint = "";
            return;
        }

        ensureRolesLoaded(mc);
        if (isHost() && !isGameActive()) {
            applySavedRolesWhenRosterChanges(mc);
        }
    }

    @SubscribeEvent
    public static void onMousePressed(ScreenEvent.MouseButtonPressed.Pre event) {
        Object screen = event.getScreen();
        if (!isSettingsScreen(screen) || event.getButton() != 0) return;

        Minecraft mc = Minecraft.getInstance();
        if (!isManualMode()) {
            rosterPageOpen = false;
            return;
        }

        ensureRolesLoaded(mc);
        double mx = event.getMouseX();
        double my = event.getMouseY();

        // The extra entry is inserted after "Настройки режима". The remaining
        // original categories are shifted down and mapped back to their old IDs.
        if (handleNavigationClick(screen, mx, my)) {
            event.setCanceled(true);
            return;
        }

        int selected = readIntField(screen, "selected", -1);

        // Keep the old Maniac-count control available, but in Manual mode it
        // cycles only between one and two.
        if (!rosterPageOpen && selected == 0 && invokeBoolean(screen, "hitManiacCount", mx, my)) {
            if (!isHost()) {
                notify(mc, "Количество Маньяков может менять только хост.");
            } else {
                int next = getManiacCount() >= 2 ? 1 : 2;
                setManiacCount(screen, next);
                notify(mc, "Количество Маньяков: " + next);
            }
            event.setCanceled(true);
            return;
        }

        if (!rosterPageOpen) return;

        RosterLayout l = rosterLayout(screen);
        if (inside(mx, my, l.searchX, l.searchY, l.searchW, l.searchH)) {
            searchFocused = true;
            event.setCanceled(true);
            return;
        }
        searchFocused = false;

        if (inside(mx, my, l.minusX, l.countY, l.countButtonW, l.countButtonH)) {
            if (isHost() && !isGameActive()) setManiacCount(screen, 1);
            else notify(mc, "Изменять состав может только хост до начала игры.");
            event.setCanceled(true);
            return;
        }
        if (inside(mx, my, l.plusX, l.countY, l.countButtonW, l.countButtonH)) {
            if (isHost() && !isGameActive()) setManiacCount(screen, 2);
            else notify(mc, "Изменять состав может только хост до начала игры.");
            event.setCanceled(true);
            return;
        }

        if (inside(mx, my, l.upX, l.headerY, l.arrowW, scaled(screen, 22))) {
            scrollOffset = Math.max(0, scrollOffset - MAX_ROWS);
            event.setCanceled(true);
            return;
        }
        if (inside(mx, my, l.downX, l.headerY, l.arrowW, scaled(screen, 22))) {
            scrollOffset = Math.min(maxScroll(mc), scrollOffset + MAX_ROWS);
            event.setCanceled(true);
            return;
        }

        if (isHost() && !isGameActive()) {
            List<PlayerInfo> shown = filteredPlayers(mc);
            int first = Math.min(scrollOffset, Math.max(0, shown.size() - 1));
            for (int row = 0; row < MAX_ROWS; row++) {
                int index = first + row;
                if (index >= shown.size()) break;
                PlayerInfo info = shown.get(index);
                int y = l.listY + row * l.rowH;
                if (inside(mx, my, l.redX, y + l.buttonOffsetY, l.roleW, l.roleH)) {
                    changeRole(mc, info, 1);
                    event.setCanceled(true);
                    return;
                }
                if (inside(mx, my, l.greenX, y + l.buttonOffsetY, l.roleW, l.roleH)) {
                    changeRole(mc, info, 2);
                    event.setCanceled(true);
                    return;
                }
            }
        } else if (inside(mx, my, l.listX, l.listY, l.listW, l.listH)) {
            notify(mc, "Назначать роли может только хост до начала игры.");
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onMouseScrolled(ScreenEvent.MouseScrolled.Pre event) {
        Object screen = event.getScreen();
        if (!isSettingsScreen(screen) || !rosterPageOpen) return;

        RosterLayout l = rosterLayout(screen);
        if (inside(event.getMouseX(), event.getMouseY(), l.listX, l.listY, l.listW, l.listH)) {
            scrollOffset = Math.max(0, Math.min(maxScroll(Minecraft.getInstance()),
                    scrollOffset + (event.getScrollDelta() < 0 ? 1 : -1)));
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onKeyPressed(ScreenEvent.KeyPressed.Pre event) {
        if (!searchFocused || !isSettingsScreen(event.getScreen()) || !rosterPageOpen) return;
        int key = event.getKeyCode();
        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            if (!searchText.isEmpty()) searchText = searchText.substring(0, searchText.length() - 1);
            scrollOffset = 0;
            event.setCanceled(true);
        } else if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER
                || key == GLFW.GLFW_KEY_KP_ENTER) {
            searchFocused = false;
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onCharacterTyped(ScreenEvent.CharacterTyped.Pre event) {
        if (!searchFocused || !rosterPageOpen || !isSettingsScreen(event.getScreen())) return;
        int cp = event.getCodePoint();
        if (Character.isISOControl(cp) || searchText.codePointCount(0, searchText.length()) >= 24) {
            event.setCanceled(true);
            return;
        }
        searchText += new String(Character.toChars(cp));
        scrollOffset = 0;
        event.setCanceled(true);
    }

    private static void drawPlayersNavigationEntry(Object screen, GuiGraphics g, int mouseX, int mouseY) {
        int left = invokeInt(screen, "left", 0);
        int top = invokeInt(screen, "top", 0);
        float scale = invokeFloat(screen, "uiScale", 1.0F);
        int panelW = scaled(screen, 153);
        int navTop = top + scaled(screen, 48);
        int rowStep = scaled(screen, NAV_ROW_STEP);
        int itemH = scaled(screen, 24);
        int backY = top + scaled(screen, invokeInt(screen, "panelHeightForLayout", 282) - 35);
        int rowY = Math.min(navTop + rowStep * 6, backY - itemH - scaled(screen, 4));
        int x = left + scaled(screen, 10);
        int w = panelW - scaled(screen, 20);
        boolean hover = inside(mouseX, mouseY, x, rowY, w, itemH);
        if (hover) fillRounded(g, x, rowY, w, itemH, 0x272B3942);
        drawPlayersIcon(g, left + scaled(screen, 20), rowY + itemH / 2, 0xFFE1E7EA, scale);
        drawText(g, "ИГРОКИ", left + scaled(screen, 39), rowY + scaled(screen, 8),
                0xFFE2E7E9, scale * 0.86F);
    }

    private static void drawManualNavigation(Object screen, GuiGraphics g, int mouseX, int mouseY) {
        int left = invokeInt(screen, "left", 0);
        int top = invokeInt(screen, "top", 0);
        float scale = invokeFloat(screen, "uiScale", 1.0F);
        int navTop = top + scaled(screen, 48);
        int rowStep = scaled(screen, NAV_ROW_STEP);
        int itemH = scaled(screen, 24);
        int panelW = scaled(screen, 153);
        int backY = top + scaled(screen, invokeInt(screen, "panelHeightForLayout", 282) - 35);
        int selected = readIntField(screen, "selected", MODE_CATEGORY);
        int selectedNav = 6;

        // The base render is cancelled on the player page, so draw the left
        // navigation once. Its six original categories keep their normal order.
        for (int i = 0; i < NAV_LABELS.length; i++) {
            int y = navTop + i * rowStep;
            if (i == 6) {
                y = Math.min(y, backY - itemH - scaled(screen, 4));
            }
            boolean hover = inside(mouseX, mouseY, left + scaled(screen, 10), y,
                    panelW - scaled(screen, 20), itemH);
            if (i == selectedNav) {
                fillRounded(g, left + scaled(screen, 10), y, panelW - scaled(screen, 20),
                        itemH, 0x3A4B555D);
                g.fill(left + scaled(screen, 10), y + scaled(screen, 4),
                        left + scaled(screen, 12), y + itemH - scaled(screen, 4), 0xCBE9F0F2);
            } else if (hover) {
                fillRounded(g, left + scaled(screen, 10), y, panelW - scaled(screen, 20),
                        itemH, 0x272B3942);
            }

            int iconX = left + scaled(screen, 20);
            int centerY = y + itemH / 2;
            if (i == 6) {
                drawPlayersIcon(g, iconX, centerY, 0xFFE1E7EA, scale);
            } else {
                invokeCategoryIcon(screen, g, iconX, centerY, i, 0xFFD9DEDF);
            }

            drawText(g, NAV_LABELS[i], left + scaled(screen, 39),
                    y + scaled(screen, 8), i == selectedNav ? 0xFFFFFFFF : 0xFFE2E7E9,
                    scale * (i == 6 ? 0.86F : 0.82F));
        }

        if (inside(mouseX, mouseY, left + scaled(screen, 10), backY,
                panelW - scaled(screen, 20), itemH)) {
            fillRounded(g, left + scaled(screen, 10), backY,
                    panelW - scaled(screen, 20), itemH, 0x272B3942);
        }
        invokeBackIcon(screen, g, left + scaled(screen, 20), backY + itemH / 2, 0xFFD9DEDF);
        drawText(g, "НАЗАД", left + scaled(screen, 39),
                backY + scaled(screen, 8), 0xFFE2E7E9, scale * 0.86F);
    }

    private static boolean handleNavigationClick(Object screen, double mx, double my) {
        if (!isManualMode()) return false;
        int left = invokeInt(screen, "left", 0);
        int top = invokeInt(screen, "top", 0);
        int panelW = scaled(screen, 153);
        int navTop = top + scaled(screen, 48);
        int rowStep = scaled(screen, NAV_ROW_STEP);
        int itemH = scaled(screen, 24);
        int x = left + scaled(screen, 10);
        int w = panelW - scaled(screen, 20);
        int backY = top + scaled(screen, invokeInt(screen, "panelHeightForLayout", 282) - 35);

        if (rosterPageOpen) {
            if (inside(mx, my, x, backY, w, itemH)) {
                searchFocused = false;
                rosterPageOpen = false;
                writeIntField(screen, "selected", MODE_CATEGORY);
                playClickSound();
                return true;
            }
            for (int i = 0; i < NAV_LABELS.length; i++) {
                int y = navTop + i * rowStep;
                if (i == 6) y = Math.min(y, backY - itemH - scaled(screen, 4));
                if (!inside(mx, my, x, y, w, itemH)) continue;
                searchFocused = false;
                searchText = "";
                scrollOffset = 0;
                if (i == 6) {
                    return true;
                }
                rosterPageOpen = false;
                writeIntField(screen, "selected", i);
                playClickSound();
                return true;
            }
            return false;
        }

        // On normal settings pages intercept only the extra player entry.
        // All original navigation clicks are left to ManiacSettingsScreen.
        int playersY = Math.min(navTop + rowStep * 6,
                backY - itemH - scaled(screen, 4));
        if (inside(mx, my, x, playersY, w, itemH)) {
            searchFocused = false;
            searchText = "";
            scrollOffset = 0;
            rosterPageOpen = true;
            writeIntField(screen, "selected", MODE_CATEGORY);
            playClickSound();
            return true;
        }
        return false;
    }

    private static void drawRosterPage(Object screen, GuiGraphics g, int mouseX, int mouseY) {
        Minecraft mc = Minecraft.getInstance();
        RosterLayout l = rosterLayout(screen);

        // Reuse the native M glass renderer. A low-alpha navy tint keeps
        // text readable without turning the panel into an opaque rectangle.
        invokeGlassPanel(screen, g, l.right, l.top, l.panelW, l.panelH);
        fillRounded(g, l.right + 2, l.top + 2, l.panelW - 4, l.panelH - 4, 0x1A101B23);
        g.fill(l.right + scaled(screen, 12), l.top + scaled(screen, 39),
                l.right + l.panelW - scaled(screen, 12), l.top + scaled(screen, 40), 0x246C8792);

        drawText(g, "ИГРОКИ СЕРВЕРА", l.right + scaled(screen, 18),
                l.top + scaled(screen, 14), 0xFFF2F5F6, l.uiScale);
        drawText(g, "РУЧНОЕ НАЗНАЧЕНИЕ РОЛЕЙ",
                l.right + scaled(screen, 18), l.top + scaled(screen, 29),
                0xFF9FAEB7, l.uiScale * 0.66F);

        drawCountRow(g, l, mouseX, mouseY);
        drawSearch(g, l);
        drawPlayerList(mc, g, l);
        drawAssistant(mc, g, l);
    }

    private static void drawCountRow(GuiGraphics g, RosterLayout l, int mouseX, int mouseY) {
        int y = l.countY;
        fillRounded(g, l.right + scaled(l.screen, 12), y,
                l.panelW - scaled(l.screen, 24), scaled(l.screen, 25), 0x3A202B33);
        drawText(g, "МАНЬЯКОВ В РАУНДЕ", l.right + scaled(l.screen, 21),
                y + scaled(l.screen, 8), 0xFFE1E7EA, l.uiScale * 0.75F);

        int count = Math.max(1, Math.min(2, getManiacCount()));
        fillRounded(g, l.valueX, y + scaled(l.screen, 3),
                scaled(l.screen, 36), scaled(l.screen, 19), 0x4A25343D);
        drawText(g, count + " / 2", l.valueX + scaled(l.screen, 4),
                y + scaled(l.screen, 8), 0xFFF4F7F8, l.uiScale * 0.72F);

        drawSmallButton(g, l.minusX, y + scaled(l.screen, 3),
                l.countButtonW, l.countButtonH, "−", mouseX, mouseY, 0x4A3D474E);
        drawSmallButton(g, l.plusX, y + scaled(l.screen, 3),
                l.countButtonW, l.countButtonH, "+", mouseX, mouseY, 0x4A3D474E);
        drawText(g, "−", l.minusX + scaled(l.screen, 8), y + scaled(l.screen, 6),
                0xFFF1F4F5, l.uiScale * 0.82F);
        drawText(g, "+", l.plusX + scaled(l.screen, 8), y + scaled(l.screen, 6),
                0xFFF1F4F5, l.uiScale * 0.82F);
    }

    private static void drawSearch(GuiGraphics g, RosterLayout l) {
        fillRounded(g, l.searchX, l.searchY, l.searchW, l.searchH,
                searchFocused ? 0x6A1E3440 : 0x4A111B22);
        g.fill(l.searchX + 1, l.searchY + 1, l.searchX + l.searchW - 1,
                l.searchY + scaled(l.screen, 2), 0x3C91BAC8);
        String value = searchText.isEmpty() ? "ПОИСК ПО НИКУ" : searchText;
        drawText(g, value, l.searchX + scaled(l.screen, 10),
                l.searchY + scaled(l.screen, 7),
                searchText.isEmpty() ? 0xFF9EADB5 : 0xFFF1F5F7, l.uiScale * 0.78F);
    }

    private static void drawPlayerList(Minecraft mc, GuiGraphics g, RosterLayout l) {
        List<PlayerInfo> online = onlinePlayers(mc);
        List<PlayerInfo> shown = filteredPlayers(mc);
        String count = shown.size() + " / " + online.size();
        drawText(g, "ИГРОКИ", l.listX, l.headerY + scaled(l.screen, 3),
                0xFFE7ECEF, l.uiScale * 0.75F);
        drawText(g, count, l.counterX, l.headerY + scaled(l.screen, 3),
                0xFF9AAAB2, l.uiScale * 0.68F);

        drawText(g, "▲", l.upX + scaled(l.screen, 5), l.headerY + scaled(l.screen, 1),
                scrollOffset > 0 ? 0xFFE3EBEF : 0xFF65747B, l.uiScale * 0.7F);
        drawText(g, "▼", l.downX + scaled(l.screen, 5), l.headerY + scaled(l.screen, 1),
                scrollOffset < maxScroll(mc) ? 0xFFE3EBEF : 0xFF65747B, l.uiScale * 0.7F);

        fillRounded(g, l.listX - scaled(l.screen, 4), l.listY - scaled(l.screen, 3),
                l.listW + scaled(l.screen, 8), l.listH + scaled(l.screen, 6), 0x25212C33);

        int first = Math.min(scrollOffset, Math.max(0, shown.size() - 1));
        boolean editable = isHost() && !isGameActive();
        for (int row = 0; row < MAX_ROWS; row++) {
            int index = first + row;
            if (index >= shown.size()) break;
            PlayerInfo info = shown.get(index);
            UUID id = info.getProfile().getId();
            String name = info.getProfile().getName();
            int role = ROLES.getOrDefault(id, 0);
            int y = l.listY + row * l.rowH;

            if ((row & 1) == 0) {
                g.fill(l.listX, y, l.listX + l.listW, y + l.rowH - 1, 0x242A363E);
            } else {
                g.fill(l.listX, y, l.listX + l.listW, y + l.rowH - 1, 0x17202A31);
            }

            drawText(g, fitName(mc, name, l.redX - l.listX - scaled(l.screen, 12), l.uiScale * 0.78F),
                    l.listX + scaled(l.screen, 8), y + scaled(l.screen, 6),
                    0xFFE8EEF0, l.uiScale * 0.78F);
            drawRoleButton(g, l.redX, y + l.buttonOffsetY, l.roleW, l.roleH,
                    role == 1, "М", 0xFFB73A48, l.uiScale, editable);
            drawRoleButton(g, l.greenX, y + l.buttonOffsetY, l.roleW, l.roleH,
                    role == 2, "В", 0xFF258D5B, l.uiScale, editable);
        }

        if (online.isEmpty()) {
            drawText(g, "Ожидание игроков на сервере…", l.listX + scaled(l.screen, 8),
                    l.listY + scaled(l.screen, 9), 0xFF9FAEB5, l.uiScale * 0.76F);
        }
    }

    private static void drawAssistant(Minecraft mc, GuiGraphics g, RosterLayout l) {
        List<PlayerInfo> online = onlinePlayers(mc);
        int wanted = Math.max(1, Math.min(2, getManiacCount()));
        int maniacs = countRoles(online, 1);
        int unassigned = Math.max(0, online.size() - countAssigned(online));

        String status;
        String hint;
        int statusColor;
        if (!isHost()) {
            status = "ОЖИДАНИЕ ХОСТА";
            hint = "Назначать роли может только хост.";
            statusColor = 0xFFFFD08B;
        } else if (maniacs < wanted) {
            status = "НУЖНО НАЗНАЧИТЬ МАНЬЯКА";
            hint = "Осталось: " + (wanted - maniacs) + ".";
            statusColor = 0xFFFFD08B;
        } else if (maniacs > wanted) {
            status = "ПРОВЕРЬТЕ КОЛИЧЕСТВО МАНЬЯКОВ";
            hint = "Назначено больше выбранного лимита.";
            statusColor = 0xFFFFB1B1;
        } else if (unassigned > 0) {
            status = "ЕСТЬ ИГРОКИ БЕЗ РОЛИ";
            hint = "Осталось распределить: " + unassigned + ".";
            statusColor = 0xFFFFD08B;
        } else {
            status = "СОСТАВ ГОТОВ";
            hint = "Роли назначены. Изменения сохранены автоматически.";
            statusColor = 0xFF9DE0B4;
        }

        fillRounded(g, l.aiX, l.aiY, l.aiW, l.aiH, 0x3B142831);
        g.fill(l.aiX, l.aiY + scaled(l.screen, 4),
                l.aiX + scaled(l.screen, 2), l.aiY + l.aiH - scaled(l.screen, 4), 0xFF65CDE5);
        drawText(g, "MANIAC AI", l.aiX + scaled(l.screen, 10),
                l.aiY + scaled(l.screen, 5), 0xFF9BE7F5, l.uiScale * 0.7F);
        drawText(g, status, l.aiX + scaled(l.screen, 82),
                l.aiY + scaled(l.screen, 5), statusColor, l.uiScale * 0.68F);
        drawText(g, hint, l.aiX + scaled(l.screen, 10),
                l.aiY + scaled(l.screen, 19), 0xFFCBD7DC, l.uiScale * 0.64F);
    }

    private static void changeRole(Minecraft mc, PlayerInfo info, int requestedRole) {
        if (!isHost() || isGameActive() || !isManualMode()) {
            notify(mc, "Назначать роли может только хост до начала игры.");
            return;
        }

        UUID id = info.getProfile().getId();
        String name = info.getProfile().getName();
        int oldRole = ROLES.getOrDefault(id, 0);
        int nextRole = oldRole == requestedRole ? 0 : requestedRole;

        if (nextRole == 1 && oldRole != 1) {
            int max = Math.max(1, Math.min(MAX_MANIACS, getManiacCount()));
            if (countRoles(onlinePlayers(mc), 1) >= max) {
                notify(mc, "Лимит Маньяков уже достигнут: " + max + ".");
                return;
            }
        }

        if (oldRole == 1) sendCommand(mc, "maniac remove " + name);
        if (oldRole == 2) sendCommand(mc, "surv remove " + name);

        if (nextRole == 1) {
            sendCommand(mc, "maniac add " + name);
            ROLES.put(id, 1);
        } else if (nextRole == 2) {
            sendCommand(mc, "surv add " + name);
            ROLES.put(id, 2);
        } else {
            ROLES.remove(id);
        }

        APPLIED.add(id);
        saveRoles(mc);
    }

    private static void applySavedRolesWhenRosterChanges(Minecraft mc) {
        ClientPacketListener connection = mc.getConnection();
        if (connection == null) return;
        if (connection != activeConnection) {
            activeConnection = connection;
            APPLIED.clear();
            rosterFingerprint = "";
        }

        List<PlayerInfo> players = onlinePlayers(mc);
        StringBuilder fingerprint = new StringBuilder();
        for (PlayerInfo player : players) fingerprint.append(player.getProfile().getId()).append(';');
        String current = fingerprint.toString();
        if (!current.equals(rosterFingerprint)) {
            rosterFingerprint = current;
            APPLIED.clear();
        }

        for (PlayerInfo player : players) {
            UUID id = player.getProfile().getId();
            int role = ROLES.getOrDefault(id, 0);
            if (role == 0 || APPLIED.contains(id)) continue;
            String command = (role == 1 ? "maniac add " : "surv add ") + player.getProfile().getName();
            sendCommand(mc, command);
            APPLIED.add(id);
        }
    }

    private static void clearRoles(Minecraft mc) {
        if (!isHost() || isGameActive()) return;
        for (PlayerInfo player : onlinePlayers(mc)) {
            int role = ROLES.getOrDefault(player.getProfile().getId(), 0);
            if (role == 1) sendCommand(mc, "maniac remove " + player.getProfile().getName());
            if (role == 2) sendCommand(mc, "surv remove " + player.getProfile().getName());
        }
        ROLES.clear();
        APPLIED.clear();
        saveRoles(mc);
    }

    private static void sendCommand(Minecraft mc, String command) {
        if (mc.getConnection() != null && mc.player != null) {
            mc.getConnection().sendCommand(command);
        }
    }

    private static void setManiacCount(Object screen, int count) {
        int safe = Math.max(1, Math.min(MAX_MANIACS, count));
        writeIntField(screen, "maniacCount", safe);
        invokeStatic(API_CLASS, "setManiacCountFromClient", new Class<?>[]{int.class}, safe);
    }

    private static void clampManiacCount(Object screen) {
        int count = readIntField(screen, "maniacCount", getManiacCount());
        if (count > MAX_MANIACS) setManiacCount(screen, MAX_MANIACS);
    }

    private static void ensureRolesLoaded(Minecraft mc) {
        String key = serverKey(mc);
        if (key.equals(loadedServerKey)) return;
        loadedServerKey = key;
        ROLES.clear();
        APPLIED.clear();
        scrollOffset = 0;
        searchText = "";
        searchFocused = false;

        Path path = roleFilePath(mc);
        if (!Files.isRegularFile(path)) return;
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(path)) {
            properties.load(input);
            for (String property : properties.stringPropertyNames()) {
                if (!property.startsWith("role.")) continue;
                try {
                    UUID id = UUID.fromString(property.substring(5));
                    int role = Integer.parseInt(properties.getProperty(property, "0"));
                    if (role == 1 || role == 2) ROLES.put(id, role);
                } catch (RuntimeException ignored) {
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static void saveRoles(Minecraft mc) {
        Properties properties = new Properties();
        for (Map.Entry<UUID, Integer> entry : ROLES.entrySet()) {
            properties.setProperty("role." + entry.getKey(), Integer.toString(entry.getValue()));
        }
        Path path = roleFilePath(mc);
        try {
            Files.createDirectories(path.getParent());
            try (OutputStream output = Files.newOutputStream(path)) {
                properties.store(output, "MANIAC manual role roster: " + serverKey(mc));
            }
        } catch (Exception ignored) {
            notify(mc, "Не удалось сохранить ручной состав.");
        }
    }

    private static Path roleFilePath(Minecraft mc) {
        String suffix;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(serverKey(mc).getBytes(StandardCharsets.UTF_8));
            StringBuilder value = new StringBuilder();
            for (int i = 0; i < 8; i++) value.append(String.format("%02x", hash[i]));
            suffix = value.toString();
        } catch (Exception ignored) {
            suffix = Integer.toHexString(serverKey(mc).hashCode());
        }
        return mc.gameDirectory.toPath().resolve("config")
                .resolve("maniac-manual-roles-" + suffix + ".properties");
    }

    private static String serverKey(Minecraft mc) {
        if (mc.getCurrentServer() != null) return "mp:" + mc.getCurrentServer().ip;
        if (mc.getSingleplayerServer() != null) {
            return "sp:" + mc.getSingleplayerServer().getWorldData().getLevelName();
        }
        return "unknown";
    }

    private static List<PlayerInfo> onlinePlayers(Minecraft mc) {
        if (mc.getConnection() == null) return List.of();
        List<PlayerInfo> players = new ArrayList<>(mc.getConnection().getOnlinePlayers());
        players.sort(Comparator.comparing(
                p -> p.getProfile().getName(), String.CASE_INSENSITIVE_ORDER));
        return players;
    }

    private static List<PlayerInfo> filteredPlayers(Minecraft mc) {
        List<PlayerInfo> all = onlinePlayers(mc);
        if (searchText.isBlank()) return all;
        String q = searchText.toLowerCase(Locale.ROOT);
        List<PlayerInfo> result = new ArrayList<>();
        for (PlayerInfo p : all) {
            if (p.getProfile().getName().toLowerCase(Locale.ROOT).contains(q)) result.add(p);
        }
        return result;
    }

    private static int countRoles(List<PlayerInfo> players, int role) {
        int count = 0;
        for (PlayerInfo p : players) if (ROLES.getOrDefault(p.getProfile().getId(), 0) == role) count++;
        return count;
    }

    private static int countAssigned(List<PlayerInfo> players) {
        int count = 0;
        for (PlayerInfo p : players) if (ROLES.getOrDefault(p.getProfile().getId(), 0) != 0) count++;
        return count;
    }

    private static int maxScroll(Minecraft mc) {
        return Math.max(0, filteredPlayers(mc).size() - MAX_ROWS);
    }

    private static int getManiacCount() {
        return Math.max(1, Math.min(MAX_MANIACS,
                invokeStaticInt(EVENTS_CLASS, "getManiacCount", 1)));
    }

    private static boolean isManualMode() {
        return invokeStaticBoolean(EVENTS_CLASS, "isManualMode", false);
    }

    private static boolean isHost() {
        return invokeStaticBoolean(EVENTS_CLASS, "isHost", false);
    }

    private static boolean isGameActive() {
        try {
            Class<?> type = Class.forName(EVENTS_CLASS);
            Field field = type.getDeclaredField("gameActive");
            field.setAccessible(true);
            return field.getBoolean(null);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean isSettingsScreen(Object screen) {
        return screen != null && SCREEN_CLASS.equals(screen.getClass().getName());
    }

    private static void drawSmallButton(GuiGraphics g, int x, int y, int w, int h,
                                        String label, int mx, int my, int color) {
        boolean hover = inside(mx, my, x, y, w, h);
        fillRounded(g, x, y, w, h, hover ? color + 0x08000000 : color);
        // Caller draws text in a separate layer for consistent scaling.
        g.fill(x + 1, y + 1, x + w - 1, y + 2, 0x27FFFFFF);
    }

    private static void drawRoleButton(GuiGraphics g, int x, int y, int w, int h,
                                       boolean active, String label, int color,
                                       float scale, boolean enabled) {
        int base = enabled ? (active ? color : 0x49364149) : 0x30323B40;
        fillRounded(g, x, y, w, h, base);
        if (active) g.fill(x + 1, y + 1, x + w - 1, y + 3, 0x55FFFFFF);
        drawText(g, active ? "✓" : label, x + w / 2 - scaledStatic(scale, 4),
                y + scaledStatic(scale, 3), enabled ? 0xFFFFFFFF : 0xFF818E95, scale * 0.82F);
    }

    private static void drawPlayersIcon(GuiGraphics g, int x, int cy, int color, float scale) {
        int unit = Math.max(1, Math.round(scale * 2.0F));
        int head = Math.max(3, Math.round(scale * 4.0F));
        g.fill(x + unit * 3, cy - head, x + unit * 3 + head, cy - head + head, color);
        g.fill(x + unit, cy + unit, x + unit * 3 + head, cy + unit * 4, color);
        g.fill(x + unit * 6, cy - head / 2, x + unit * 6 + head / 2, cy, 0xFF9DB0B8);
        g.fill(x + unit * 5, cy + unit * 2, x + unit * 7 + head / 2, cy + unit * 4, 0xFF9DB0B8);
    }

    private static void fillRounded(GuiGraphics g, int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0) return;
        int r = Math.max(1, Math.min(Math.min(w, h) / 4, 5));
        g.fill(x + r, y, x + w - r, y + h, color);
        g.fill(x, y + r, x + w, y + h - r, color);
    }

    private static void drawText(GuiGraphics g, String text, int x, int y, int color, float scale) {
        Minecraft mc = Minecraft.getInstance();
        g.pose().pushPose();
        g.pose().translate(x, y, 0.0D);
        g.pose().scale(scale, scale, 1.0F);
        g.drawString(mc.font, text, 0, 0, color, false);
        g.pose().popPose();
    }

    private static String fitName(Minecraft mc, String name, int available, float scale) {
        int maxWidth = Math.max(16, (int)(available / Math.max(0.2F, scale)));
        if (mc.font.width(name) <= maxWidth) return name;
        String result = name;
        while (result.length() > 2 && mc.font.width(result + "…") > maxWidth) {
            result = result.substring(0, result.length() - 1);
        }
        return result + "…";
    }

    private static void notify(Minecraft mc, String text) {
        if (mc.player != null) mc.player.displayClientMessage(Component.literal(text), false);
    }

    private static void playClickSound() {
        try {
            Class<?> type = Class.forName("com.maniacgamemod.client.UISounds");
            Method method = type.getDeclaredMethod("click");
            method.setAccessible(true);
            method.invoke(null);
        } catch (Exception ignored) {
        }
    }

    private static void invokeCategoryIcon(Object screen, GuiGraphics g, int x, int cy, int index, int color) {
        invoke(screen, "drawFixedCategoryIcon",
                new Class<?>[]{GuiGraphics.class, int.class, int.class, int.class, int.class},
                g, x, cy, index, color);
    }

    private static void invokeBackIcon(Object screen, GuiGraphics g, int x, int cy, int color) {
        invoke(screen, "drawFixedBackIcon",
                new Class<?>[]{GuiGraphics.class, int.class, int.class, int.class},
                g, x, cy, color);
    }

    private static void invokeGlassPanel(Object screen, GuiGraphics g, int x, int y, int w, int h) {
        invoke(screen, "glassPanel",
                new Class<?>[]{GuiGraphics.class, int.class, int.class, int.class, int.class},
                g, x, y, w, h);
    }

    private static void invoke(Object instance, String name, Class<?>[] types, Object... args) {
        try {
            Method method = instance.getClass().getDeclaredMethod(name, types);
            method.setAccessible(true);
            method.invoke(instance, args);
        } catch (Exception ignored) {
        }
    }

    private static Object invokeStatic(String className, String name, Class<?>[] types, Object... args) {
        try {
            Class<?> type = Class.forName(className);
            Method method = type.getDeclaredMethod(name, types);
            method.setAccessible(true);
            return method.invoke(null, args);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean invokeStaticBoolean(String className, String name, boolean fallback) {
        Object result = invokeStatic(className, name, new Class<?>[0]);
        return result instanceof Boolean value ? value : fallback;
    }

    private static int invokeStaticInt(String className, String name, int fallback) {
        Object result = invokeStatic(className, name, new Class<?>[0]);
        return result instanceof Number value ? value.intValue() : fallback;
    }

    private static boolean invokeBoolean(Object instance, String name, double x, double y) {
        try {
            Method method = instance.getClass().getDeclaredMethod(name, double.class, double.class);
            method.setAccessible(true);
            return (boolean) method.invoke(instance, x, y);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static int invokeInt(Object instance, String name, int fallback) {
        try {
            Method method = instance.getClass().getDeclaredMethod(name);
            method.setAccessible(true);
            return ((Number) method.invoke(instance)).intValue();
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static float invokeFloat(Object instance, String name, float fallback) {
        try {
            Method method = instance.getClass().getDeclaredMethod(name);
            method.setAccessible(true);
            return ((Number) method.invoke(instance)).floatValue();
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static int scaled(Object screen, int value) {
        try {
            Method method = screen.getClass().getDeclaredMethod("scaled", int.class);
            method.setAccessible(true);
            return ((Number) method.invoke(screen, value)).intValue();
        } catch (Exception ignored) {
            return value;
        }
    }

    private static int readIntField(Object instance, String name, int fallback) {
        try {
            Field field = instance.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.getInt(instance);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static void writeIntField(Object instance, String name, int value) {
        try {
            Field field = instance.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.setInt(instance, value);
        } catch (Exception ignored) {
        }
    }

    private static boolean inside(double x, double y, int rx, int ry, int rw, int rh) {
        return x >= rx && x < rx + rw && y >= ry && y < ry + rh;
    }

    private static int scaledStatic(float scale, int value) {
        return Math.max(1, Math.round(scale * value));
    }

    private static RosterLayout rosterLayout(Object screen) {
        int right = invokeInt(screen, "right", 0);
        int top = invokeInt(screen, "top", 0);
        float s = Math.max(0.2F, invokeFloat(screen, "uiScale", 1.0F));
        int panelW = scaled(screen, 350);
        int panelH = scaled(screen, 282);

        int countY = top + scaled(screen, 47);
        int countButtonW = scaled(screen, 24);
        int countButtonH = scaled(screen, 19);
        int minusX = right + panelW - scaled(screen, 65);
        int plusX = right + panelW - scaled(screen, 35);
        int valueX = right + panelW - scaled(screen, 104);

        int searchX = right + scaled(screen, 12);
        int searchY = top + scaled(screen, 80);
        int searchW = panelW - scaled(screen, 24);
        int searchH = scaled(screen, 25);

        int headerY = top + scaled(screen, 113);
        int listX = right + scaled(screen, 14);
        int listY = top + scaled(screen, 132);
        int listW = panelW - scaled(screen, 28);
        int rowH = scaled(screen, 21);
        int listH = rowH * MAX_ROWS;

        int buttonW = scaled(screen, 26);
        int buttonH = scaled(screen, 17);
        int greenX = right + panelW - scaled(screen, 14) - buttonW;
        int redX = greenX - scaled(screen, 33);

        int aiX = right + scaled(screen, 12);
        int aiY = top + scaled(screen, 244);
        int aiW = panelW - scaled(screen, 24);
        int aiH = scaled(screen, 33);

        int upX = right + panelW - scaled(screen, 78);
        int downX = right + panelW - scaled(screen, 44);
        int counterX = right + panelW - scaled(screen, 123);

        return new RosterLayout(screen, right, top, panelW, panelH, s,
                countY, countButtonW, countButtonH, minusX, plusX, valueX,
                searchX, searchY, searchW, searchH, headerY,
                listX, listY, listW, listH, rowH, scaled(screen, 2),
                redX, greenX, buttonW, buttonH,
                aiX, aiY, aiW, aiH, upX, downX, scaled(screen, 25),
                counterX);
    }

    private static final class RosterLayout {
        final Object screen;
        final int right, top, panelW, panelH;
        final float uiScale;
        final int countY, countButtonW, countButtonH, minusX, plusX, valueX;
        final int searchX, searchY, searchW, searchH;
        final int headerY, listX, listY, listW, listH, rowH, buttonOffsetY;
        final int redX, greenX, roleW, roleH;
        final int aiX, aiY, aiW, aiH, upX, downX, arrowW, counterX;

        RosterLayout(Object screen, int right, int top, int panelW, int panelH, float uiScale,
                     int countY, int countButtonW, int countButtonH, int minusX, int plusX, int valueX,
                     int searchX, int searchY, int searchW, int searchH,
                     int headerY, int listX, int listY, int listW, int listH, int rowH, int buttonOffsetY,
                     int redX, int greenX, int roleW, int roleH,
                     int aiX, int aiY, int aiW, int aiH, int upX, int downX, int arrowW, int counterX) {
            this.screen = screen;
            this.right = right; this.top = top; this.panelW = panelW; this.panelH = panelH;
            this.uiScale = uiScale;
            this.countY = countY; this.countButtonW = countButtonW; this.countButtonH = countButtonH;
            this.minusX = minusX; this.plusX = plusX; this.valueX = valueX;
            this.searchX = searchX; this.searchY = searchY; this.searchW = searchW; this.searchH = searchH;
            this.headerY = headerY; this.listX = listX; this.listY = listY; this.listW = listW;
            this.listH = listH; this.rowH = rowH; this.buttonOffsetY = buttonOffsetY;
            this.redX = redX; this.greenX = greenX; this.roleW = roleW; this.roleH = roleH;
            this.aiX = aiX; this.aiY = aiY; this.aiW = aiW; this.aiH = aiH;
            this.upX = upX; this.downX = downX; this.arrowW = arrowW; this.counterX = counterX;
        }
    }
}
