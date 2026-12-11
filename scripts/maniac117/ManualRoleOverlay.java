package com.maniacgamemod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelStorageSource;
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
 * Manual player-role roster injected into the existing M -> Настройки режима page.
 *
 * It uses the server's existing /maniac and /surv commands and does not create
 * another screen. The host's selected roles are saved locally per server and
 * reapplied after a reconnect. The in-panel assistant is a local rules-based
 * helper; it sends no player names or server information to external services.
 */
@Mod.EventBusSubscriber(modid = "maniacgamemod", value = Dist.CLIENT)
public final class ManualRoleOverlay {
    private static final int MODE_CATEGORY = 2;
    private static final int MAX_MANIACS = 2;
    private static final int MAX_VISIBLE_ROWS = 7;
    private static final String SCREEN_CLASS = "com.maniacgamemod.client.ManiacSettingsScreen";
    private static final String CLIENT_EVENTS_CLASS = "com.maniacgamemod.ManiacGameMod$ClientEvents";
    private static final String CLIENT_API_CLASS = "com.maniacgamemod.ManiacClientApi";

    private static final Map<UUID, Integer> ROLES = new HashMap<>();
    private static final Set<UUID> APPLIED_ON_CONNECTION = new HashSet<>();

    private static String loadedServerKey = "";
    private static String searchText = "";
    private static boolean searchFocused;
    private static int scrollOffset;
    private static ClientPacketListener activeConnection;
    private static String rosterFingerprint = "";

    private ManualRoleOverlay() {
    }

    @SubscribeEvent
    public static void onRender(ScreenEvent.Render.Post event) {
        Object screen = event.getScreen();
        if (!isSettingsScreen(screen)) {
            searchFocused = false;
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        ensureRoleFileLoaded(mc);
        enforceManiacCountLimit(screen, mc);

        if (!isManualMode()) {
            searchFocused = false;
            return;
        }

        if (readIntField(screen, "selected", -1) != MODE_CATEGORY) {
            searchFocused = false;
            return;
        }

        if (isHost() && !isGameActive()) {
            applySavedRolesWhenRosterChanges(mc);
        }
        drawManualRoster(screen, event.getGuiGraphics(), event.getMouseX(), event.getMouseY());
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) {
            activeConnection = null;
            rosterFingerprint = "";
            APPLIED_ON_CONNECTION.clear();
            return;
        }

        ensureRoleFileLoaded(mc);
        if (!isManualMode() || !isHost() || isGameActive()) return;
        applySavedRolesWhenRosterChanges(mc);
    }

    @SubscribeEvent
    public static void onMousePressed(ScreenEvent.MouseButtonPressed.Pre event) {
        Object screen = event.getScreen();
        if (!isSettingsScreen(screen) || event.getButton() != 0) return;

        Minecraft mc = Minecraft.getInstance();
        ensureRoleFileLoaded(mc);
        int selected = readIntField(screen, "selected", -1);
        double mx = event.getMouseX();
        double my = event.getMouseY();

        // Limit the existing "Количество маньяков" setting to one or two.
        if (selected == 0 && invokeBoolean(screen, "hitManiacCount", mx, my)) {
            if (!isHost()) {
                notify(mc, "Количество Маньяков может менять только хост.");
                event.setCanceled(true);
                return;
            }
            int current = readIntField(screen, "maniacCount", currentCountOnClient());
            int next = current >= 2 ? 1 : current + 1;
            setManiacCount(screen, next);
            notify(mc, "Количество Маньяков: " + next);
            event.setCanceled(true);
            return;
        }

        if (!isManualMode() || selected != MODE_CATEGORY) {
            searchFocused = false;
            return;
        }

        Layout l = layout(screen);
        if (inside(mx, my, l.searchX, l.searchY, l.searchW, l.searchH)) {
            searchFocused = true;
            event.setCanceled(true);
            return;
        }
        searchFocused = false;

        if (inside(mx, my, l.countMinusX, l.countY, l.countButtonW, l.countButtonH)) {
            if (isHost()) setManiacCount(screen, 1);
            else notify(mc, "Изменять состав может только хост.");
            event.setCanceled(true);
            return;
        }
        if (inside(mx, my, l.countPlusX, l.countY, l.countButtonW, l.countButtonH)) {
            if (isHost()) setManiacCount(screen, 2);
            else notify(mc, "Изменять состав может только хост.");
            event.setCanceled(true);
            return;
        }

        if (inside(mx, my, l.upX, l.headerY, l.arrowW, l.arrowH)) {
            scrollOffset = Math.max(0, scrollOffset - MAX_VISIBLE_ROWS);
            event.setCanceled(true);
            return;
        }
        if (inside(mx, my, l.downX, l.headerY, l.arrowW, l.arrowH)) {
            scrollOffset = Math.min(maxScroll(mc), scrollOffset + MAX_VISIBLE_ROWS);
            event.setCanceled(true);
            return;
        }

        List<PlayerInfo> shown = filteredPlayers(mc);
        int first = Math.min(scrollOffset, Math.max(0, shown.size() - 1));
        if (isHost() && !isGameActive()) {
            for (int row = 0; row < l.visibleRows; row++) {
                int index = first + row;
                if (index >= shown.size()) break;
                PlayerInfo info = shown.get(index);
                int rowY = l.listY + row * l.rowH;
                if (inside(mx, my, l.redX, rowY + l.buttonOffsetY, l.roleW, l.roleH)) {
                    changeRole(mc, info, 1);
                    event.setCanceled(true);
                    return;
                }
                if (inside(mx, my, l.greenX, rowY + l.buttonOffsetY, l.roleW, l.roleH)) {
                    changeRole(mc, info, 2);
                    event.setCanceled(true);
                    return;
                }
            }
        } else if (inside(mx, my, l.listX, l.listY, l.listW, l.listH)) {
            notify(mc, "Назначать роли может только хост до начала игры.");
            event.setCanceled(true);
            return;
        }

        if (inside(mx, my, l.right + scale(screen, 12), l.saveY, l.actionW, l.actionH)) {
            invokeNoArgs(screen, "saveAllSettings");
            saveRoleFile(mc);
            notify(mc, "Настройки и ручной состав сохранены.");
            event.setCanceled(true);
            return;
        }
        if (inside(mx, my, l.right + scale(screen, 12), l.clearY, l.actionW, l.actionH)) {
            if (isHost() && !isGameActive()) clearRoles(mc);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onMouseScrolled(ScreenEvent.MouseScrolled.Pre event) {
        Object screen = event.getScreen();
        if (!isSettingsScreen(screen) || !isManualMode()
                || readIntField(screen, "selected", -1) != MODE_CATEGORY) return;

        Layout l = layout(screen);
        if (inside(event.getMouseX(), event.getMouseY(), l.listX, l.listY, l.listW, l.listH)) {
            scrollOffset = Math.max(0, Math.min(maxScroll(Minecraft.getInstance()),
                    scrollOffset + (event.getScrollDelta() < 0 ? 1 : -1)));
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onKeyPressed(ScreenEvent.KeyPressed.Pre event) {
        if (!searchFocused || !isSettingsScreen(event.getScreen())) return;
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
        if (!searchFocused || !isSettingsScreen(event.getScreen())) return;
        int codePoint = event.getCodePoint();
        if (Character.isISOControl(codePoint) || searchText.codePointCount(0, searchText.length()) >= 24) {
            event.setCanceled(true);
            return;
        }
        searchText += new String(Character.toChars(codePoint));
        scrollOffset = 0;
        event.setCanceled(true);
    }

    private static void drawManualRoster(Object screen, GuiGraphics g, int mouseX, int mouseY) {
        Minecraft mc = Minecraft.getInstance();
        Layout l = layout(screen);

        // The same liquid-glass panel renderer used by the original settings page.
        invokeGlassPanel(screen, g, l.right, l.top, l.panelW, l.panelH);
        drawText(mc, g, "НАСТРОЙКИ РЕЖИМА",
                l.right + scale(screen, 18), l.top + scale(screen, 15), 0xFFF1F3F4, l.uiScale);

        // Keep the original mode toggle and its original click geometry.
        invokeDrawGameModeRow(screen, g, l.right, l.top + scale(screen, 43), l.panelW, mouseX, mouseY);

        drawCountControl(mc, g, l);
        drawSearchBox(mc, g, l);
        drawRoster(mc, g, l, mouseX, mouseY);
        drawAssistant(mc, g, l);

        drawActionButton(mc, g, "СОХРАНИТЬ НАСТРОЙКИ",
                l.right + scale(screen, 12), l.saveY, l.actionW, l.actionH,
                mouseX, mouseY, 0x3B28543D);
        drawActionButton(mc, g, "СБРОСИТЬ НАЗНАЧЕНИЯ",
                l.right + scale(screen, 12), l.clearY, l.actionW, l.actionH,
                mouseX, mouseY, 0x3B59323A);
    }

    private static void drawCountControl(Minecraft mc, GuiGraphics g, Layout l) {
        drawCard(g, l.right + scale(l.screen, 12), l.countY,
                l.panelW - scale(l.screen, 24), scale(l.screen, 27), 0x30232D33);
        drawText(mc, g, "МАНЬЯКОВ В РАУНДЕ",
                l.right + scale(l.screen, 22), l.countY + scale(l.screen, 8),
                0xFFE5E9EB, l.uiScale * 0.82F);
        int count = currentCount(l.screen);
        drawCard(g, l.valueX, l.countY + scale(l.screen, 3),
                scale(l.screen, 38), scale(l.screen, 21), 0x4A172128);
        String value = Integer.toString(count);
        drawText(mc, g, value, l.valueX + scale(l.screen, 15),
                l.countY + scale(l.screen, 8), 0xFFF4F8FA, l.uiScale * 0.88F);
        drawCard(g, l.countMinusX, l.countY + scale(l.screen, 3),
                l.countButtonW, l.countButtonH, 0x4B3F4850);
        drawText(mc, g, "−", l.countMinusX + scale(l.screen, 9),
                l.countY + scale(l.screen, 6), 0xFFFFFFFF, l.uiScale);
        drawCard(g, l.countPlusX, l.countY + scale(l.screen, 3),
                l.countButtonW, l.countButtonH, 0x4B3F4850);
        drawText(mc, g, "+", l.countPlusX + scale(l.screen, 9),
                l.countY + scale(l.screen, 6), 0xFFFFFFFF, l.uiScale);
    }

    private static void drawSearchBox(Minecraft mc, GuiGraphics g, Layout l) {
        drawCard(g, l.searchX, l.searchY, l.searchW, l.searchH,
                searchFocused ? 0x641C343F : 0x42131D23);
        g.fill(l.searchX + 1, l.searchY + 1, l.searchX + l.searchW - 1,
                l.searchY + 2, 0x346D96A5);
        String value = searchText.isEmpty() ? "ПОИСК ИГРОКА ПО НИКУ" : searchText;
        drawText(mc, g, value, l.searchX + scale(l.screen, 10),
                l.searchY + scale(l.screen, 7),
                searchText.isEmpty() ? 0xFF9DAAB0 : 0xFFF1F5F7,
                l.uiScale * 0.78F);
        if (searchFocused) {
            int caretX = l.searchX + scale(l.screen, 10)
                    + Math.round(mc.font.width(searchText) * l.uiScale * 0.78F) + scale(l.screen, 2);
            g.fill(caretX, l.searchY + scale(l.screen, 6),
                    caretX + 1, l.searchY + l.searchH - scale(l.screen, 6), 0xFFD8F4FF);
        }
    }

    private static void drawRoster(Minecraft mc, GuiGraphics g, Layout l, int mouseX, int mouseY) {
        List<PlayerInfo> all = onlinePlayers(mc);
        List<PlayerInfo> shown = filteredPlayers(mc);
        String countLabel = shown.size() + " / " + all.size();
        drawText(mc, g, "ИГРОКИ СЕРВЕРА", l.listX,
                l.headerY + scale(l.screen, 4), 0xFFE4EAED, l.uiScale * 0.78F);
        drawText(mc, g, countLabel,
                (l.upX - scale(l.screen, 9)) - Math.round(mc.font.width(countLabel) * l.uiScale * 0.7F),
                l.headerY + scale(l.screen, 4), 0xFF9EABB2, l.uiScale * 0.7F);

        drawText(mc, g, "▲", l.upX + scale(l.screen, 5),
                l.headerY + scale(l.screen, 2),
                scrollOffset > 0 ? 0xFFDCEAF0 : 0xFF59666D, l.uiScale * 0.72F);
        drawText(mc, g, "▼", l.downX + scale(l.screen, 5),
                l.headerY + scale(l.screen, 2),
                scrollOffset < maxScroll(mc) ? 0xFFDCEAF0 : 0xFF59666D, l.uiScale * 0.72F);

        drawCard(g, l.listX - scale(l.screen, 4), l.listY - scale(l.screen, 3),
                l.listW + scale(l.screen, 8), l.listH + scale(l.screen, 6), 0x2510171B);

        int first = Math.min(scrollOffset, Math.max(0, shown.size() - 1));
        boolean hostCanEdit = isHost() && !isGameActive();
        for (int row = 0; row < l.visibleRows; row++) {
            int index = first + row;
            if (index >= shown.size()) break;

            PlayerInfo info = shown.get(index);
            UUID id = info.getProfile().getId();
            String name = info.getProfile().getName();
            int role = ROLES.getOrDefault(id, 0);
            int y = l.listY + row * l.rowH;

            if ((row & 1) == 0) {
                g.fill(l.listX, y, l.listX + l.listW, y + l.rowH - 1, 0x1F243039);
            } else {
                g.fill(l.listX, y, l.listX + l.listW, y + l.rowH - 1, 0x1710181D);
            }

            int availableNameWidth = Math.max(scale(l.screen, 42),
                    l.redX - l.listX - scale(l.screen, 14));
            String fittedName = fitName(mc, name, availableNameWidth,
                    l.uiScale * 0.76F);
            drawText(mc, g, fittedName, l.listX + scale(l.screen, 7),
                    y + scale(l.screen, 6), 0xFFE6ECEF, l.uiScale * 0.76F);

            drawRoleButton(mc, g, l.redX, y + l.buttonOffsetY, l.roleW, l.roleH,
                    role == 1, 0xFFB83B48, "М", l.uiScale, hostCanEdit);
            drawRoleButton(mc, g, l.greenX, y + l.buttonOffsetY, l.roleW, l.roleH,
                    role == 2, 0xFF278D5D, "В", l.uiScale, hostCanEdit);
        }

        if (all.isEmpty()) {
            drawText(mc, g, "Ожидание игроков на сервере…",
                    l.listX + scale(l.screen, 8), l.listY + scale(l.screen, 10),
                    0xFF9EABB2, l.uiScale * 0.75F);
        }
    }

    private static void drawAssistant(Minecraft mc, GuiGraphics g, Layout l) {
        List<PlayerInfo> online = onlinePlayers(mc);
        int target = currentCount(l.screen);
        int maniacs = countRoles(online, 1);
        int survivors = countRoles(online, 2);
        int unassigned = Math.max(0, online.size() - maniacs - survivors);

        String status;
        String advice;
        int statusColor = 0xFFFFD28B;

        if (!isHost()) {
            status = "ОЖИДАНИЕ ХОСТА";
            advice = "Просмотр состава доступен, менять роли может только хост.";
        } else if (online.isEmpty()) {
            status = "ИГРОКИ НЕ НАЙДЕНЫ";
            advice = "Подключитесь к серверу, чтобы увидеть список игроков.";
        } else if (maniacs > target) {
            status = "СЛИШКОМ МНОГО МАНЬЯКОВ";
            advice = "Выбрано " + maniacs + ", допустимое количество — " + target + ".";
        } else if (maniacs < target) {
            status = "НАЗНАЧЬ МАНЬЯКА";
            advice = "Нужно назначить ещё " + (target - maniacs) + ".";
        } else if (unassigned > 0) {
            status = "НЕ ВСЕ ИГРОКИ РАСПРЕДЕЛЕНЫ";
            advice = "Осталось назначить роль: " + unassigned + ".";
        } else if (target == 2 && online.size() < 5) {
            status = "СОСТАВ РАСПРЕДЕЛЁН";
            advice = "Для двух Маньяков рекомендуется минимум 5 игроков.";
            statusColor = 0xFF9BD8B0;
        } else {
            status = "СОСТАВ ГОТОВ";
            advice = "Роли распределены. Можно сохранять настройки и начинать раунд.";
            statusColor = 0xFF9DE1B5;
        }

        drawCard(g, l.aiX, l.aiY, l.aiW, l.aiH, 0x3B10242B);
        g.fill(l.aiX, l.aiY, l.aiX + scale(l.screen, 2), l.aiY + l.aiH, 0xFF62CBE4);
        drawText(mc, g, "MANIAC AI  ·  ПОМОЩНИК",
                l.aiX + scale(l.screen, 10), l.aiY + scale(l.screen, 6),
                0xFF9BE8F6, l.uiScale * 0.72F);
        drawText(mc, g, status,
                l.aiX + scale(l.screen, 10), l.aiY + scale(l.screen, 19),
                statusColor, l.uiScale * 0.72F);
        drawText(mc, g, advice,
                l.aiX + scale(l.screen, 10), l.aiY + scale(l.screen, 32),
                0xFFC5D3DA, l.uiScale * 0.64F);
    }

    private static void drawRoleButton(Minecraft mc, GuiGraphics g, int x, int y, int w, int h,
                                       boolean active, int activeColor, String roleText,
                                       float scale, boolean enabled) {
        int background = !enabled ? 0x30333C40 : active ? activeColor : 0x4A333D42;
        drawCard(g, x, y, w, h, background);
        if (active) {
            g.fill(x + 1, y + 1, x + w - 1, y + Math.max(2, h / 4), 0x40FFFFFF);
        }
        String label = active ? "✓" : roleText;
        drawText(mc, g, label, x + w / 2 - scaleX(scale, label.length() == 1 ? 3 : 5),
                y + scaleY(scale, 3), enabled ? 0xFFFFFFFF : 0xFF879198, scale * 0.8F);
    }

    private static void drawActionButton(Minecraft mc, GuiGraphics g, String text,
                                         int x, int y, int w, int h,
                                         int mouseX, int mouseY, int color) {
        boolean hover = inside(mouseX, mouseY, x, y, w, h);
        drawCard(g, x, y, w, h, hover ? color + 0x06000000 : color);
        drawText(mc, g, text, x + 10,
                y + Math.max(2, (h - 9) / 2), 0xFFE8EEF0, 0.8F);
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
            int targetCount = Math.min(MAX_MANIACS, currentCountOnClient());
            if (countRoles(onlinePlayers(mc), 1) >= targetCount) {
                notify(mc, "Лимит Маньяков уже достигнут: " + targetCount + ".");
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

        APPLIED_ON_CONNECTION.add(id);
        saveRoleFile(mc);
    }

    private static void clearRoles(Minecraft mc) {
        if (!isHost() || isGameActive()) return;
        for (PlayerInfo info : onlinePlayers(mc)) {
            UUID id = info.getProfile().getId();
            int role = ROLES.getOrDefault(id, 0);
            String name = info.getProfile().getName();
            if (role == 1) sendCommand(mc, "maniac remove " + name);
            if (role == 2) sendCommand(mc, "surv remove " + name);
        }
        ROLES.clear();
        APPLIED_ON_CONNECTION.clear();
        saveRoleFile(mc);
        notify(mc, "Назначения ролей очищены.");
    }

    private static void setManiacCount(Object screen, int count) {
        int safeCount = Math.max(1, Math.min(MAX_MANIACS, count));
        writeIntField(screen, "maniacCount", safeCount);
        invokeStatic(CLIENT_API_CLASS, "setManiacCountFromClient",
                new Class<?>[]{int.class}, safeCount);
    }

    private static void enforceManiacCountLimit(Object screen, Minecraft mc) {
        if (!isHost() || isGameActive()) return;
        int count = readIntField(screen, "maniacCount", currentCountOnClient());
        if (count > MAX_MANIACS) setManiacCount(screen, MAX_MANIACS);
    }

    private static void applySavedRolesWhenRosterChanges(Minecraft mc) {
        ClientPacketListener connection = mc.getConnection();
        if (connection == null) return;
        if (connection != activeConnection) {
            activeConnection = connection;
            APPLIED_ON_CONNECTION.clear();
            rosterFingerprint = "";
        }

        List<PlayerInfo> players = onlinePlayers(mc);
        StringBuilder fingerprint = new StringBuilder();
        for (PlayerInfo info : players) fingerprint.append(info.getProfile().getId()).append(';');
        String currentFingerprint = fingerprint.toString();
        if (!currentFingerprint.equals(rosterFingerprint)) {
            rosterFingerprint = currentFingerprint;
            APPLIED_ON_CONNECTION.clear();
        }

        for (PlayerInfo info : players) {
            UUID id = info.getProfile().getId();
            int role = ROLES.getOrDefault(id, 0);
            if (role == 0 || APPLIED_ON_CONNECTION.contains(id)) continue;
            String command = (role == 1 ? "maniac add " : "surv add ") + info.getProfile().getName();
            sendCommand(mc, command);
            APPLIED_ON_CONNECTION.add(id);
        }
    }

    private static void sendCommand(Minecraft mc, String command) {
        if (mc.getConnection() != null && mc.player != null) {
            mc.getConnection().sendCommand(command);
        }
    }

    private static boolean isManualMode() {
        return invokeStaticBoolean(CLIENT_EVENTS_CLASS, "isManualMode", false);
    }

    private static boolean isHost() {
        return invokeStaticBoolean(CLIENT_EVENTS_CLASS, "isHost", false);
    }

    private static boolean isGameActive() {
        return invokeStaticBoolean(CLIENT_EVENTS_CLASS, "isGameActiveClient", false);
    }

    private static int currentCountOnClient() {
        return invokeStaticInt(CLIENT_EVENTS_CLASS, "getManiacCount", 1);
    }

    private static int currentCount(Object screen) {
        return Math.max(1, Math.min(MAX_MANIACS,
                readIntField(screen, "maniacCount", currentCountOnClient())));
    }

    private static List<PlayerInfo> onlinePlayers(Minecraft mc) {
        if (mc.getConnection() == null) return List.of();
        List<PlayerInfo> result = new ArrayList<>(mc.getConnection().getOnlinePlayers());
        result.sort(Comparator.comparing(
                info -> info.getProfile().getName(), String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    private static List<PlayerInfo> filteredPlayers(Minecraft mc) {
        List<PlayerInfo> all = onlinePlayers(mc);
        if (searchText.isBlank()) return all;
        String query = searchText.toLowerCase(Locale.ROOT);
        List<PlayerInfo> filtered = new ArrayList<>();
        for (PlayerInfo info : all) {
            if (info.getProfile().getName().toLowerCase(Locale.ROOT).contains(query)) {
                filtered.add(info);
            }
        }
        return filtered;
    }

    private static int countRoles(List<PlayerInfo> players, int role) {
        int count = 0;
        for (PlayerInfo info : players) {
            if (ROLES.getOrDefault(info.getProfile().getId(), 0) == role) count++;
        }
        return count;
    }

    private static void ensureRoleFileLoaded(Minecraft mc) {
        String key = serverKey(mc);
        if (key.equals(loadedServerKey)) return;

        loadedServerKey = key;
        ROLES.clear();
        APPLIED_ON_CONNECTION.clear();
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
            // An unreadable local role file must not prevent the settings screen opening.
        }
    }

    private static void saveRoleFile(Minecraft mc) {
        Properties properties = new Properties();
        for (Map.Entry<UUID, Integer> entry : ROLES.entrySet()) {
            properties.setProperty("role." + entry.getKey(), Integer.toString(entry.getValue()));
        }

        Path path = roleFilePath(mc);
        try {
            Files.createDirectories(path.getParent());
            try (OutputStream output = Files.newOutputStream(path)) {
                properties.store(output, "MANIAC manual roles for " + serverKey(mc));
            }
        } catch (Exception ignored) {
            notify(mc, "Не удалось сохранить список ролей.");
        }
    }

    private static Path roleFilePath(Minecraft mc) {
        String suffix;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(serverKey(mc).getBytes(StandardCharsets.UTF_8));
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < 8; i++) text.append(String.format("%02x", hash[i]));
            suffix = text.toString();
        } catch (Exception ignored) {
            suffix = Integer.toHexString(serverKey(mc).hashCode());
        }
        return mc.gameDirectory.toPath().resolve("config")
                .resolve("maniac-manual-roles-" + suffix + ".properties");
    }

    private static String serverKey(Minecraft mc) {
        if (mc.getCurrentServer() != null) {
            return "multiplayer:" + mc.getCurrentServer().ip;
        }
        if (mc.getSingleplayerServer() != null) {
            return "singleplayer:" + mc.getSingleplayerServer().getWorldData().getLevelName();
        }
        return "unknown";
    }

    private static void notify(Minecraft mc, String value) {
        if (mc.player != null) mc.player.displayClientMessage(Component.literal(value), false);
    }

    private static void drawCard(GuiGraphics g, int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0) return;
        int radius = Math.max(2, Math.min(5, Math.min(w, h) / 3));
        g.fill(x + radius, y, x + w - radius, y + h, color);
        g.fill(x, y + radius, x + w, y + h - radius, color);
        g.fill(x + radius, y, x + w - radius, y + 1, 0x22FFFFFF);
        g.fill(x + 1, y + radius, x + w - 1, y + h - 1, color);
    }

    private static void drawText(Minecraft mc, GuiGraphics g, String text,
                                 int x, int y, int color, float scale) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0.0D);
        g.pose().scale(scale, scale, 1.0F);
        g.drawString(mc.font, text, 0, 0, color, false);
        g.pose().popPose();
    }

    private static String fitName(Minecraft mc, String name, int available, float scale) {
        int maxWidth = Math.max(16, (int)(available / Math.max(0.2F, scale)));
        if (mc.font.width(name) <= maxWidth) return name;
        String value = name;
        while (value.length() > 2 && mc.font.width(value + "…") > maxWidth) {
            value = value.substring(0, value.length() - 1);
        }
        return value + "…";
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static int maxScroll(Minecraft mc) {
        return Math.max(0, filteredPlayers(mc).size() - MAX_VISIBLE_ROWS);
    }

    private static boolean isSettingsScreen(Object screen) {
        return screen != null && SCREEN_CLASS.equals(screen.getClass().getName());
    }

    private static void invokeGlassPanel(Object screen, GuiGraphics g, int x, int y, int w, int h) {
        try {
            Method method = screen.getClass().getDeclaredMethod(
                    "glassPanel", GuiGraphics.class, int.class, int.class, int.class, int.class);
            method.setAccessible(true);
            method.invoke(screen, g, x, y, w, h);
        } catch (Exception ignored) {
            g.fill(x, y, x + w, y + h, 0xE011171C);
        }
    }

    private static void invokeDrawGameModeRow(Object screen, GuiGraphics g,
                                              int x, int y, int w, int mx, int my) {
        try {
            Method method = screen.getClass().getDeclaredMethod(
                    "drawGameModeRow", GuiGraphics.class,
                    int.class, int.class, int.class, int.class, int.class);
            method.setAccessible(true);
            method.invoke(screen, g, x, y, w, mx, my);
        } catch (Exception ignored) {
            drawCard(g, x + 10, y, w - 20, 30, 0x3B1F2A30);
        }
    }

    private static boolean invokeBoolean(Object instance, String name, double x, double y) {
        try {
            Method method = instance.getClass().getDeclaredMethod(name, double.class, double.class);
            method.setAccessible(true);
            return (boolean)method.invoke(instance, x, y);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void invokeNoArgs(Object instance, String name) {
        try {
            Method method = instance.getClass().getDeclaredMethod(name);
            method.setAccessible(true);
            method.invoke(instance);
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
        Object value = invokeStatic(className, name, new Class<?>[0]);
        return value instanceof Boolean result ? result : fallback;
    }

    private static int invokeStaticInt(String className, String name, int fallback) {
        Object value = invokeStatic(className, name, new Class<?>[0]);
        return value instanceof Number number ? number.intValue() : fallback;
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

    private static int invokeInt(Object instance, String name, int fallback) {
        try {
            Method method = instance.getClass().getDeclaredMethod(name);
            method.setAccessible(true);
            return ((Number)method.invoke(instance)).intValue();
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static float invokeFloat(Object instance, String name, float fallback) {
        try {
            Method method = instance.getClass().getDeclaredMethod(name);
            method.setAccessible(true);
            return ((Number)method.invoke(instance)).floatValue();
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static int scaled(Object screen, int value) {
        try {
            Method method = screen.getClass().getDeclaredMethod("scaled", int.class);
            method.setAccessible(true);
            return (int)method.invoke(screen, value);
        } catch (Exception ignored) {
            return value;
        }
    }

    private static int staticInt(Object screen, String name, int fallback) {
        try {
            Field field = screen.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.getInt(null);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static Layout layout(Object screen) {
        int right = invokeInt(screen, "right", 0);
        int top = invokeInt(screen, "top", 0);
        float uiScale = Math.max(0.2F, invokeFloat(screen, "uiScale", 1.0F));
        int panelWBase = staticInt(screen, "RIGHT_W", 350);
        int panelW = scaled(screen, panelWBase);

        int screenHeight = screen instanceof Screen minecraftScreen ? minecraftScreen.height : 720;
        int availableBase = (int)((screenHeight - top - scaled(screen, 12)) / uiScale);
        int panelHBase = Math.max(350, Math.min(478, availableBase));
        int panelH = scaled(screen, panelHBase);

        int countY = top + scaled(screen, 80);
        int searchY = top + scaled(screen, 114);
        int headerY = top + scaled(screen, 146);
        int listY = top + scaled(screen, 167);

        int aiYBase = Math.max(235, panelHBase - 139);
        int visibleRows = Math.max(3, Math.min(MAX_VISIBLE_ROWS, (aiYBase - 171) / 22));
        int rowH = scaled(screen, 22);
        int listH = visibleRows * rowH;

        int buttonW = scaled(screen, 27);
        int buttonH = scaled(screen, 17);
        int greenX = right + panelW - scaled(screen, 15) - buttonW;
        int redX = greenX - scaled(screen, 35);

        int searchX = right + scaled(screen, 12);
        int searchW = panelW - scaled(screen, 24);
        int listX = right + scaled(screen, 14);
        int listW = panelW - scaled(screen, 28);

        int countButtonW = scaled(screen, 24);
        int countButtonH = scaled(screen, 20);
        int countMinusX = right + panelW - scaled(screen, 65);
        int countPlusX = right + panelW - scaled(screen, 35);
        int valueX = right + panelW - scaled(screen, 102);

        int aiX = right + scaled(screen, 12);
        int aiW = panelW - scaled(screen, 24);
        int aiY = top + scaled(screen, aiYBase);
        int aiH = scaled(screen, 46);
        int saveY = top + scaled(screen, panelHBase - 86);
        int clearY = top + scaled(screen, panelHBase - 48);
        int actionW = panelW - scaled(screen, 24);
        int actionH = scaled(screen, 29);

        return new Layout(screen, right, top, panelW, panelH, uiScale,
                countY, countButtonW, countButtonH, countMinusX, countPlusX, valueX,
                searchX, searchY, searchW, scaled(screen, 25),
                headerY, redX, greenX, buttonW, buttonH, listX, listY, listW, listH,
                rowH, scaled(screen, 2), visibleRows,
                right + panelW - scaled(screen, 102), right + panelW - scaled(screen, 62),
                scaled(screen, 26), scaled(screen, 22),
                aiX, aiY, aiW, aiH, saveY, clearY, actionW, actionH);
    }

    private static int scale(Object screen, int value) {
        return scaled(screen, value);
    }

    private static int scaleX(float scale, int value) {
        return Math.max(2, Math.round(value * scale));
    }

    private static int scaleY(float scale, int value) {
        return Math.max(2, Math.round(value * scale));
    }

    private record Layout(Object screen,
                          int right, int top, int panelW, int panelH, float uiScale,
                          int countY, int countButtonW, int countButtonH,
                          int countMinusX, int countPlusX, int valueX,
                          int searchX, int searchY, int searchW, int searchH,
                          int headerY, int redX, int greenX, int roleW, int roleH,
                          int listX, int listY, int listW, int listH,
                          int rowH, int buttonOffsetY, int visibleRows,
                          int upX, int downX, int arrowW, int arrowH,
                          int aiX, int aiY, int aiW, int aiH,
                          int saveY, int clearY, int actionW, int actionH) {
    }
}
