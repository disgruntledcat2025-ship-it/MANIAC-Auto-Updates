package com.maniacgamemod.client;

import com.maniacgamemod.ManiacClientApi;
import com.maniacgamemod.ManiacGameMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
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
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

/**
 * Player-role roster embedded in the existing M -> Settings -> Mode page.
 * The helper is local and rule-based: no player names or server state leave
 * the client. Role changes are sent through the game's existing host-only
 * /maniac and /surv commands.
 */
@Mod.EventBusSubscriber(modid = ManiacGameMod.MODID, value = Dist.CLIENT)
public final class ManualRoleSettingsOverlay {
    private static final int MODE_CATEGORY = 2;
    private static final int PANEL_BASE_WIDTH = 350;
    private static final int PANEL_BASE_HEIGHT = 448;
    private static final int MAX_VISIBLE_PLAYERS = 8;
    private static final int SEARCH_LIMIT = 28;

    private static final Map<UUID, Integer> ROLES = new HashMap<>();
    private static final Set<UUID> APPLIED_THIS_CONNECTION = new HashSet<>();

    private static String searchText = "";
    private static boolean searchFocused;
    private static int scrollOffset;
    private static String loadedServerKey = "";
    private static ClientPacketListener appliedConnection;
    private static boolean previousManualMode;

    private ManualRoleSettingsOverlay() {}

    @SubscribeEvent
    public static void onScreenRender(ScreenEvent.Render.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!(event.getScreen() instanceof ManiacSettingsScreen screen)) {
            searchFocused = false;
            return;
        }

        if (!ManiacGameMod.ClientEvents.isManualMode()) {
            previousManualMode = false;
            searchFocused = false;
            return;
        }

        ensureRoleFileLoaded(mc);
        if (ManiacGameMod.ClientEvents.isHost()) {
            applySavedRolesForNewConnection(mc);
        }

        if (readIntField(screen, "selected", -1) != MODE_CATEGORY) return;
        drawOverlay(screen, event.getGuiGraphics(), event.getMouseX(), event.getMouseY());
    }

    @SubscribeEvent
    public static void onMousePressed(ScreenEvent.MouseButtonPressed.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (!(event.getScreen() instanceof ManiacSettingsScreen screen)) return;
        if (event.getButton() != 0) return;

        ensureRoleFileLoaded(mc);
        int selected = readIntField(screen, "selected", -1);
        double mx = event.getMouseX();
        double my = event.getMouseY();

        // In manual mode the count selector is intentionally limited to 1 or 2.
        if (ManiacGameMod.ClientEvents.isManualMode() && selected == 0
                && invokeHit(screen, "hitManiacCount", mx, my)) {
            if (!ManiacGameMod.ClientEvents.isHost()) {
                message(mc, "Только хост может менять количество Маньяков.");
                event.setCanceled(true);
                return;
            }
            int current = requiredManiacCount();
            int next = current == 1 ? 2 : 1;
            if (next == 1 && countOnlineRoles(mc, 1) > 1) {
                message(mc, "Сначала снимите второго Маньяка в списке игроков.");
                event.setCanceled(true);
                return;
            }
            setIntField(screen, "maniacCount", next);
            ManiacClientApi.setManiacCountFromClient(next);
            message(mc, "Количество Маньяков: " + next);
            event.setCanceled(true);
            return;
        }

        if (!isRosterVisible(screen)) {
            if (selected != MODE_CATEGORY) searchFocused = false;
            return;
        }

        Layout l = layout(screen);
        if (contains(mx, my, l.searchX, l.searchY, l.searchW, l.searchH)) {
            searchFocused = true;
            event.setCanceled(true);
            return;
        }
        searchFocused = false;

        if (contains(mx, my, l.upX, l.listHeaderY, l.arrowW, l.arrowH)) {
            scrollOffset = Math.max(0, scrollOffset - MAX_VISIBLE_PLAYERS);
            event.setCanceled(true);
            return;
        }
        if (contains(mx, my, l.downX, l.listHeaderY, l.arrowW, l.arrowH)) {
            scrollOffset = Math.min(maxScroll(mc), scrollOffset + MAX_VISIBLE_PLAYERS);
            event.setCanceled(true);
            return;
        }

        if (ManiacGameMod.ClientEvents.isHost()) {
            List<PlayerInfo> current = getFilteredPlayers(mc);
            int start = Math.min(scrollOffset, Math.max(0, current.size() - 1));
            for (int row = 0; row < MAX_VISIBLE_PLAYERS; row++) {
                int index = start + row;
                if (index >= current.size()) break;
                PlayerInfo info = current.get(index);
                int y = l.listStartY + row * l.rowH;
                if (contains(mx, my, l.redX, y, l.buttonW, l.buttonH)) {
                    setRole(mc, info, 1);
                    event.setCanceled(true);
                    return;
                }
                if (contains(mx, my, l.greenX, y, l.buttonW, l.buttonH)) {
                    setRole(mc, info, 2);
                    event.setCanceled(true);
                    return;
                }
            }
        } else if (contains(mx, my, l.redX - 4, l.listStartY,
                l.greenX + l.buttonW - l.redX + 8, l.rowH * MAX_VISIBLE_PLAYERS)) {
            message(mc, "Назначать роли может только хост.");
            event.setCanceled(true);
            return;
        }

        if (contains(mx, my, l.saveX, l.saveY, l.actionW, l.actionH)) {
            try {
                screen.saveAllSettings();
                saveRoleFile(mc);
                message(mc, "Настройки и ручной состав сохранены.");
            } catch (Throwable ex) {
                message(mc, "Не удалось сохранить настройки: " + ex.getClass().getSimpleName());
            }
            event.setCanceled(true);
            return;
        }
        if (contains(mx, my, l.resetX, l.resetY, l.actionW, l.actionH)) {
            if (ManiacGameMod.ClientEvents.isHost()) {
                clearCurrentAssignments(mc);
                invokeNoArgs(screen, "resetCurrentCategory");
            }
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onMouseScrolled(ScreenEvent.MouseScrolled.Pre event) {
        if (!(event.getScreen() instanceof ManiacSettingsScreen screen) || !isRosterVisible(screen)) return;
        Layout l = layout(screen);
        if (contains(event.getMouseX(), event.getMouseY(), l.listX, l.listStartY,
                l.listW, l.rowH * MAX_VISIBLE_PLAYERS)) {
            double delta = event.getScrollDelta();
            scrollOffset = Math.max(0, Math.min(maxScroll(Minecraft.getInstance()),
                    scrollOffset + (delta < 0 ? 1 : -1)));
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onKeyPressed(ScreenEvent.KeyPressed.Pre event) {
        if (!(event.getScreen() instanceof ManiacSettingsScreen) || !searchFocused) return;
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
        if (!(event.getScreen() instanceof ManiacSettingsScreen) || !searchFocused) return;
        char character = event.getCodePoint();
        if (Character.isISOControl(character) || searchText.length() >= SEARCH_LIMIT) {
            event.setCanceled(true);
            return;
        }
        searchText += character;
        scrollOffset = 0;
        event.setCanceled(true);
    }

    private static boolean isRosterVisible(ManiacSettingsScreen screen) {
        return ManiacGameMod.ClientEvents.isManualMode()
                && readIntField(screen, "selected", -1) == MODE_CATEGORY;
    }

    private static void drawOverlay(ManiacSettingsScreen screen, GuiGraphics g, int mouseX, int mouseY) {
        Minecraft mc = Minecraft.getInstance();
        Layout l = layout(screen);

        // Reuse the existing glass-panel renderer. The roster remains in the
        // right-hand pane of the same settings screen.
        invokeGlassPanel(screen, g, l.right, l.top, l.panelW, l.panelH);
        drawText(g, "НАСТРОЙКИ РЕЖИМА", l.right + scaled(screen, 18),
                l.top + scaled(screen, 15), 0xFFF1F3F4, l.fontScale);
        invokeModeRow(screen, g, l.right, l.top + scaled(screen, 43), mouseX, mouseY);

        fillCard(g, l.searchX, l.searchY, l.searchW, l.searchH, 4, 0x4A11181D);
        g.fill(l.searchX, l.searchY, l.searchX + l.searchW,
                l.searchY + Math.max(1, scaled(screen, 1)), 0x326F8D9B);
        drawText(g, searchText.isEmpty() ? "ПОИСК ИГРОКОВ ПО НИКУ" : searchText,
                l.searchX + scaled(screen, 11), l.searchY + scaled(screen, 7),
                searchFocused ? 0xFFFFFFFF : 0xFFD9E1E5, l.fontScale * 0.9f);

        List<PlayerInfo> online = getOnlinePlayers(mc);
        List<PlayerInfo> shown = getFilteredPlayers(mc);
        String countText = online.size() + " НА СЕРВЕРЕ";
        drawText(g, "ИГРОКИ", l.listX, l.listHeaderY + scaled(screen, 4),
                0xFFE8ECEF, l.fontScale * 0.88f);
        int countWidth = mc.font.width(countText);
        drawText(g, countText, l.listX + l.listW - countWidth - scaled(screen, 44),
                l.listHeaderY + scaled(screen, 4), 0xFFAFBBC2, l.fontScale * 0.78f);
        drawText(g, "▲", l.upX + scaled(screen, 7), l.listHeaderY + scaled(screen, 3),
                scrollOffset > 0 ? 0xFFFFFFFF : 0xFF71818A, l.fontScale * 0.8f);
        drawText(g, "▼", l.downX + scaled(screen, 7), l.listHeaderY + scaled(screen, 3),
                scrollOffset < maxScroll(mc) ? 0xFFFFFFFF : 0xFF71818A, l.fontScale * 0.8f);

        fillCard(g, l.listX - scaled(screen, 5), l.listStartY - scaled(screen, 4),
                l.listW + scaled(screen, 10), l.rowH * MAX_VISIBLE_PLAYERS + scaled(screen, 8),
                5, 0x2510171C);

        int start = Math.min(scrollOffset, Math.max(0, shown.size() - 1));
        for (int row = 0; row < MAX_VISIBLE_PLAYERS; row++) {
            int index = start + row;
            if (index >= shown.size()) break;
            PlayerInfo info = shown.get(index);
            UUID id = info.getProfile().getId();
            String name = info.getProfile().getName();
            int role = ROLES.getOrDefault(id, 0);
            int y = l.listStartY + row * l.rowH;
            int rowColor = row % 2 == 0 ? 0x241D262B : 0x18141D22;
            g.fill(l.listX, y, l.listX + l.listW, y + l.rowH - 1, rowColor);
            drawText(g, fitName(mc, name,
                    Math.max(30, l.redX - l.listX - scaled(screen, 16)), l.fontScale * 0.82f),
                    l.listX + scaled(screen, 8), y + scaled(screen, 6),
                    0xFFE9EEF0, l.fontScale * 0.82f);
            boolean host = ManiacGameMod.ClientEvents.isHost();
            drawRoleButton(g, l.redX, y + scaled(screen, 2), l.buttonW, l.buttonH,
                    role == 1, 0xFFB93643, "М", l.fontScale, host);
            drawRoleButton(g, l.greenX, y + scaled(screen, 2), l.buttonW, l.buttonH,
                    role == 2, 0xFF279B65, "В", l.fontScale, host);
        }

        // Local, context-aware assistant: player data stays inside this client.
        int maniacCount = countRoles(online, 1);
        int assignedCount = countAssigned(online);
        int unassignedCount = Math.max(0, online.size() - assignedCount);
        int requiredManiacs = requiredManiacCount();
        String status;
        if (maniacCount > requiredManiacs) {
            status = "СЛИШКОМ МНОГО МАНЬЯКОВ: " + maniacCount + "/" + requiredManiacs;
        } else if (maniacCount < requiredManiacs) {
            status = "НАЗНАЧЬ МАНЬЯКА: " + maniacCount + "/" + requiredManiacs;
        } else if (unassignedCount > 0) {
            status = "ОСТАЛОСЬ РАСПРЕДЕЛИТЬ: " + unassignedCount;
        } else {
            status = "СОСТАВ ГОТОВ — МОЖНО ЗАПУСКАТЬ";
        }
        String advice = online.size() < 5 && requiredManiacs == 2
                ? "Совет: для двух Маньяков проверьте лимит игроков сервера."
                : unassignedCount > 0
                    ? "Совет: назначьте роль каждому игроку из списка."
                    : "Совет: проверьте выбранный тип Маньяка перед стартом.";

        fillCard(g, l.aiX, l.aiY, l.aiW, l.aiH, 6, 0x3B10232B);
        g.fill(l.aiX, l.aiY, l.aiX + scaled(screen, 2), l.aiY + l.aiH, 0xFF67CFE7);
        drawText(g, "MANIAC AI  ·  ПОМОЩНИК",
                l.aiX + scaled(screen, 10), l.aiY + scaled(screen, 7),
                0xFF9BE8F6, l.fontScale * 0.78f);
        drawText(g, status, l.aiX + scaled(screen, 10), l.aiY + scaled(screen, 21),
                maniacCount == requiredManiacs && unassignedCount == 0
                        ? 0xFF9DE2B7 : 0xFFFFD18D, l.fontScale * 0.78f);
        drawText(g, advice, l.aiX + scaled(screen, 10), l.aiY + scaled(screen, 34),
                0xFFC8D4DA, l.fontScale * 0.66f);

        if (!ManiacGameMod.ClientEvents.isHost()) {
            drawText(g, "Просмотр доступен всем; назначать роли может только хост.",
                    l.aiX + scaled(screen, 10), l.aiY + l.aiH + scaled(screen, 8),
                    0xFFFFC6C6, l.fontScale * 0.7f);
        }

        invokeActionRow(screen, "drawSaveRow", g, l.right, l.saveY, mouseX, mouseY);
        invokeActionRow(screen, "drawResetRow", g, l.right, l.resetY, mouseX, mouseY);
    }

    private static void setRole(Minecraft mc, PlayerInfo info, int requestedRole) {
        if (!ManiacGameMod.ClientEvents.isHost()) {
            message(mc, "Только хост может назначать роли.");
            return;
        }
        if (!ManiacGameMod.ClientEvents.isManualMode()) return;

        UUID id = info.getProfile().getId();
        String name = info.getProfile().getName();
        int oldRole = ROLES.getOrDefault(id, 0);
        int nextRole = oldRole == requestedRole ? 0 : requestedRole;

        if (nextRole == 1 && oldRole != 1) {
            int limit = requiredManiacCount();
            if (countRoles(getOnlinePlayers(mc), 1) >= limit) {
                message(mc, "Лимит Маньяков уже достигнут: " + limit + ".");
                return;
            }
        }

        if (nextRole == 0) {
            if (oldRole == 1) sendCommand(mc, "maniac remove " + name);
            if (oldRole == 2) sendCommand(mc, "surv remove " + name);
            ROLES.remove(id);
        } else if (nextRole == 1) {
            sendCommand(mc, "maniac add " + name);
            ROLES.put(id, 1);
        } else {
            sendCommand(mc, "surv add " + name);
            ROLES.put(id, 2);
        }
        APPLIED_THIS_CONNECTION.add(id);
        saveRoleFile(mc);
    }

    private static void clearCurrentAssignments(Minecraft mc) {
        if (!ManiacGameMod.ClientEvents.isHost()) return;
        for (PlayerInfo info : getOnlinePlayers(mc)) {
            UUID id = info.getProfile().getId();
            int role = ROLES.getOrDefault(id, 0);
            if (role == 1) sendCommand(mc, "maniac remove " + info.getProfile().getName());
            if (role == 2) sendCommand(mc, "surv remove " + info.getProfile().getName());
        }
        ROLES.clear();
        saveRoleFile(mc);
    }

    private static void applySavedRolesForNewConnection(Minecraft mc) {
        ClientPacketListener connection = mc.getConnection();
        if (connection == null) return;
        boolean manual = ManiacGameMod.ClientEvents.isManualMode();
        if (connection != appliedConnection || (manual && !previousManualMode)) {
            appliedConnection = connection;
            APPLIED_THIS_CONNECTION.clear();
        }
        previousManualMode = manual;
        if (!manual) return;

        for (PlayerInfo info : getOnlinePlayers(mc)) {
            UUID id = info.getProfile().getId();
            int role = ROLES.getOrDefault(id, 0);
            if (role <= 0 || APPLIED_THIS_CONNECTION.contains(id)) continue;
            sendCommand(mc, (role == 1 ? "maniac add " : "surv add ") + info.getProfile().getName());
            APPLIED_THIS_CONNECTION.add(id);
        }
    }

    private static void sendCommand(Minecraft mc, String command) {
        if (mc.getConnection() != null && mc.player != null) mc.getConnection().sendCommand(command);
    }

    private static List<PlayerInfo> getOnlinePlayers(Minecraft mc) {
        if (mc.getConnection() == null) return List.of();
        List<PlayerInfo> players = new ArrayList<>(mc.getConnection().getOnlinePlayers());
        players.sort(Comparator.comparing(p -> p.getProfile().getName(), String.CASE_INSENSITIVE_ORDER));
        return players;
    }

    private static List<PlayerInfo> getFilteredPlayers(Minecraft mc) {
        List<PlayerInfo> all = getOnlinePlayers(mc);
        if (searchText.isEmpty()) return all;
        String needle = searchText.toLowerCase(java.util.Locale.ROOT);
        List<PlayerInfo> result = new ArrayList<>();
        for (PlayerInfo info : all) {
            if (info.getProfile().getName().toLowerCase(java.util.Locale.ROOT).contains(needle)) result.add(info);
        }
        return result;
    }

    private static int countRoles(List<PlayerInfo> online, int role) {
        int count = 0;
        for (PlayerInfo info : online) {
            if (ROLES.getOrDefault(info.getProfile().getId(), 0) == role) count++;
        }
        return count;
    }

    private static int countAssigned(List<PlayerInfo> online) {
        int count = 0;
        for (PlayerInfo info : online) {
            if (ROLES.getOrDefault(info.getProfile().getId(), 0) != 0) count++;
        }
        return count;
    }

    private static int countOnlineRoles(Minecraft mc, int role) {
        return countRoles(getOnlinePlayers(mc), role);
    }

    private static int requiredManiacCount() {
        return Math.max(1, Math.min(2, ManiacGameMod.ClientEvents.getManiacCount()));
    }

    private static void ensureRoleFileLoaded(Minecraft mc) {
        String key = serverKey(mc);
        if (key.equals(loadedServerKey)) return;
        loadedServerKey = key;
        ROLES.clear();
        APPLIED_THIS_CONNECTION.clear();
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
                } catch (RuntimeException ignored) {}
            }
        } catch (Exception ignored) {
            // A broken local file must not prevent the M menu from opening.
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
            message(mc, "Не удалось сохранить локальный список ролей.");
        }
    }

    private static Path roleFilePath(Minecraft mc) {
        String key = serverKey(mc);
        String suffix;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 8; i++) hex.append(String.format("%02x", digest[i]));
            suffix = hex.toString();
        } catch (Exception ignored) {
            suffix = Integer.toHexString(key.hashCode());
        }
        return mc.gameDirectory.toPath().resolve("config")
                .resolve("maniacgamemod-manual-roles-" + suffix + ".properties");
    }

    private static String serverKey(Minecraft mc) {
        if (mc.getCurrentServer() != null) return "multiplayer:" + mc.getCurrentServer().ip;
        if (mc.getSingleplayerServer() != null) {
            return "singleplayer:" + mc.getSingleplayerServer().getWorldData().getLevelName();
        }
        return "unknown";
    }

    private static void drawRoleButton(GuiGraphics g, int x, int y, int w, int h,
                                       boolean active, int color, String label, float scale, boolean enabled) {
        int fill = !enabled ? 0x30394247 : active ? color : 0x49313A40;
        fillCard(g, x, y, w, h, 4, fill);
        g.fill(x + 1, y + 1, x + w - 1, y + Math.max(2, h / 5),
                enabled && active ? 0x44FFFFFF : 0x1AFFFFFF);
        drawText(g, active ? "✓" : label, x + w / 2 - Math.max(3, Math.round(4 * scale)),
                y + Math.max(2, Math.round(3 * scale)),
                enabled ? 0xFFFFFFFF : 0xFF89949A, scale * 0.82f);
    }

    private static void fillCard(GuiGraphics g, int x, int y, int w, int h, int radius, int color) {
        g.fill(x + radius, y, x + w - radius, y + h, color);
        g.fill(x, y + radius, x + w, y + h - radius, color);
        int border = 0x22FFFFFF;
        g.fill(x + radius, y, x + w - radius, y + 1, border);
        g.fill(x + radius, y + h - 1, x + w - radius, y + h, 0x16000000);
        g.fill(x, y + radius, x + 1, y + h - radius, border);
        g.fill(x + w - 1, y + radius, x + w, y + h - radius, 0x16000000);
    }

    private static void drawText(GuiGraphics g, String value, int x, int y, int color, float scale) {
        Minecraft mc = Minecraft.getInstance();
        g.pose().pushPose();
        g.pose().translate(x, y, 0.0D);
        g.pose().scale(scale, scale, 1.0F);
        g.drawString(mc.font, value, 0, 0, color, false);
        g.pose().popPose();
    }

    private static String fitName(Minecraft mc, String name, int availablePixels, float scale) {
        int maxWidth = Math.max(20, (int)(availablePixels / Math.max(0.4f, scale)));
        if (mc.font.width(name) <= maxWidth) return name;
        String shortened = name;
        while (shortened.length() > 2 && mc.font.width(shortened + "…") > maxWidth) {
            shortened = shortened.substring(0, shortened.length() - 1);
        }
        return shortened + "…";
    }

    private static void message(Minecraft mc, String value) {
        if (mc.player != null) mc.player.displayClientMessage(Component.literal(value), false);
    }

    private static Layout layout(ManiacSettingsScreen screen) {
        int x = invokeInt(screen, "right", 0);
        int y = invokeInt(screen, "top", 0);
        float scale = invokeFloat(screen, "uiScale", 1.0f);
        int panelW = invokeScaled(screen, PANEL_BASE_WIDTH);
        int panelH = invokeScaled(screen, PANEL_BASE_HEIGHT);
        int searchX = x + invokeScaled(screen, 12);
        int searchY = y + invokeScaled(screen, 83);
        int searchW = panelW - invokeScaled(screen, 24);
        int searchH = invokeScaled(screen, 25);
        int listX = x + invokeScaled(screen, 18);
        int listY = y + invokeScaled(screen, 139);
        int listW = panelW - invokeScaled(screen, 36);
        int rowH = invokeScaled(screen, 22);
        int buttonW = invokeScaled(screen, 28);
        int buttonH = invokeScaled(screen, 18);
        int greenX = x + panelW - invokeScaled(screen, 16) - buttonW;
        int redX = greenX - invokeScaled(screen, 36);
        int listHeaderY = y + invokeScaled(screen, 112);
        int upX = x + panelW - invokeScaled(screen, 80);
        int downX = x + panelW - invokeScaled(screen, 45);
        int arrowW = invokeScaled(screen, 26);
        int arrowH = invokeScaled(screen, 22);
        int aiX = x + invokeScaled(screen, 14);
        int aiY = y + invokeScaled(screen, 322);
        int aiW = panelW - invokeScaled(screen, 28);
        int aiH = invokeScaled(screen, 43);
        int saveY = y + invokeScaled(screen, 373);
        int resetY = y + invokeScaled(screen, 410);
        int actionW = panelW - invokeScaled(screen, 24);
        return new Layout(x, y, panelW, panelH, scale, searchX, searchY, searchW, searchH,
                listX, listY, listW, rowH, redX, greenX, buttonW, buttonH,
                listHeaderY, upX, downX, arrowW, arrowH, aiX, aiY, aiW, aiH,
                x + invokeScaled(screen, 12), saveY, actionW, x + invokeScaled(screen, 12), resetY);
    }

    private static boolean contains(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static int maxScroll(Minecraft mc) {
        return Math.max(0, getFilteredPlayers(mc).size() - MAX_VISIBLE_PLAYERS);
    }

    private static boolean invokeHit(Object screen, String name, double x, double y) {
        try {
            Method method = screen.getClass().getDeclaredMethod(name, double.class, double.class);
            method.setAccessible(true);
            return (boolean)method.invoke(screen, x, y);
        } catch (Exception ignored) { return false; }
    }

    private static void invokeGlassPanel(Object screen, GuiGraphics g, int x, int y, int w, int h) {
        try {
            Method method = screen.getClass().getDeclaredMethod("glassPanel",
                    GuiGraphics.class, int.class, int.class, int.class, int.class);
            method.setAccessible(true);
            method.invoke(screen, g, x, y, w, h);
        } catch (Exception ignored) {
            g.fill(x, y, x + w, y + h, 0xE011171C);
        }
    }

    private static void invokeModeRow(Object screen, GuiGraphics g, int x, int y, int mouseX, int mouseY) {
        try {
            Method method = screen.getClass().getDeclaredMethod("drawGameModeRow",
                    GuiGraphics.class, int.class, int.class, int.class, int.class, int.class);
            method.setAccessible(true);
            method.invoke(screen, g, x, y, PANEL_BASE_WIDTH, mouseX, mouseY);
        } catch (Exception ignored) {
            fillCard(g, x + 12, y, 326, 30, 5, 0x3A172026);
            drawText(g, "РЕЖИМ ИГРЫ", x + 22, y + 9, 0xFFFFFFFF, 0.9f);
            drawText(g, "РУЧНОЙ", x + 260, y + 9, 0xFF9BE8F6, 0.8f);
        }
    }

    private static void invokeActionRow(Object screen, String methodName, GuiGraphics g,
                                        int x, int y, int mouseX, int mouseY) {
        try {
            Method method = screen.getClass().getDeclaredMethod(methodName,
                    GuiGraphics.class, int.class, int.class, int.class, int.class, int.class);
            method.setAccessible(true);
            method.invoke(screen, g, x, y, PANEL_BASE_WIDTH, mouseX, mouseY);
        } catch (Exception ignored) {
            boolean save = methodName.equals("drawSaveRow");
            fillCard(g, x + 12, y, 326, 30, 5, save ? 0x3C254B3C : 0x3C4B2B2B);
            drawText(g, save ? "СОХРАНИТЬ НАСТРОЙКИ" : "СБРОСИТЬ ПО УМОЛЧАНИЮ",
                    x + 22, y + 9, 0xFFE8ECEF, 0.84f);
        }
    }

    private static void invokeNoArgs(Object instance, String name) {
        try {
            Method method = instance.getClass().getDeclaredMethod(name);
            method.setAccessible(true);
            method.invoke(instance);
        } catch (Exception ignored) {}
    }

    private static int invokeInt(Object instance, String methodName, int fallback) {
        try {
            Method method = instance.getClass().getDeclaredMethod(methodName);
            method.setAccessible(true);
            return (int)method.invoke(instance);
        } catch (Exception ignored) { return fallback; }
    }

    private static float invokeFloat(Object instance, String methodName, float fallback) {
        try {
            Method method = instance.getClass().getDeclaredMethod(methodName);
            method.setAccessible(true);
            return ((Number)method.invoke(instance)).floatValue();
        } catch (Exception ignored) { return fallback; }
    }

    private static int invokeScaled(Object instance, int value) {
        try {
            Method method = instance.getClass().getDeclaredMethod("scaled", int.class);
            method.setAccessible(true);
            return (int)method.invoke(instance, value);
        } catch (Exception ignored) {
            return Math.round(value * invokeFloat(instance, "uiScale", 1.0f));
        }
    }

    private static int readIntField(Object instance, String name, int fallback) {
        try {
            Field field = instance.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.getInt(instance);
        } catch (Exception ignored) { return fallback; }
    }

    private static void setIntField(Object instance, String name, int value) {
        try {
            Field field = instance.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.setInt(instance, value);
        } catch (Exception ignored) {}
    }

    private record Layout(int right, int top, int panelW, int panelH, float fontScale,
                          int searchX, int searchY, int searchW, int searchH,
                          int listX, int listStartY, int listW, int rowH,
                          int redX, int greenX, int buttonW, int buttonH,
                          int listHeaderY, int upX, int downX, int arrowW, int arrowH,
                          int aiX, int aiY, int aiW, int aiH,
                          int saveX, int saveY, int actionW, int resetX, int resetY) {}
}
