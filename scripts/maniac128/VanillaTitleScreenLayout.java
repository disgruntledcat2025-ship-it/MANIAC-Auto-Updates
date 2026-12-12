package com.maniacgamemod.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Re-centres the vanilla title screen's language/options/accessibility row. */
@Mod.EventBusSubscriber(modid = "maniacgamemod", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class VanillaTitleScreenLayout {
    private VanillaTitleScreenLayout() {}

    @SubscribeEvent
    public static void onTitleScreenInit(ScreenEvent.Init.Post event) {
        Screen screen = event.getScreen();
        if (!(screen instanceof TitleScreen)) return;

        AbstractWidget language = null;
        AbstractWidget options = null;
        AbstractWidget accessibility = null;

        for (GuiEventListener listener : screen.children()) {
            if (!(listener instanceof AbstractWidget widget)) continue;
            String label = widget.getMessage().getString().toLowerCase(Locale.ROOT);

            if (label.contains("язык") || label.contains("language")) {
                language = widget;
            } else if (label.contains("настрой") || label.contains("options")) {
                options = widget;
            } else if (label.contains("специаль") || label.contains("доступ")
                    || label.contains("accessib")) {
                accessibility = widget;
            }
        }

        List<AbstractWidget> row = new ArrayList<>();
        if (language != null) row.add(language);
        if (options != null) row.add(options);
        if (accessibility != null) row.add(accessibility);
        if (row.size() != 3) return;

        // Keep Minecraft's native button dimensions. The old fixed widths
        // (54/198/252) stretched the row to over 500 px and made the controls
        // look detached from the vanilla title-screen layout.
        int gap = 4;
        int total = row.stream().mapToInt(AbstractWidget::getWidth).sum()
                + gap * (row.size() - 1);
        int x = Math.max(4, (screen.width - total) / 2);
        int y = row.stream().mapToInt(AbstractWidget::getY).min().orElse(screen.height - 28);

        for (AbstractWidget widget : row) {
            int width = widget.getWidth();
            int height = widget.getHeight();
            widget.setPosition(x, y);
            // Do not resize native language/options/accessibility controls.
            if (widget.getWidth() != width || widget.getHeight() != height) {
                widget.setWidth(width);
                widget.setHeight(height);
            }
            x += width + gap;
        }
    }
}
