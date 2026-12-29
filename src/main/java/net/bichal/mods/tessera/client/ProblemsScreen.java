package net.bichal.mods.tessera.client;

import net.bichal.mods.celeris.client.ClientGame;
import net.bichal.mods.celeris.health.Failsafe;
import net.bichal.mods.celeris.platform.Mods;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.List;

/** What has failed and is turned off, with the two ways out of it: trying it again, and reporting it. */
final class ProblemsScreen extends ScrollScreen {

    private static final int WIDTH = 310, ROW = 26, BUTTON = 74;

    private final Screen parent;
    private List<Failsafe.Failure<Module>> failures = List.of();
    private int left, top;

    ProblemsScreen(Screen parent) {
        super(text("problems.title"), 1);
        this.parent = parent;
    }

    @Override
    protected void init() {
        failures = Health.failures();
        int half = (WIDTH - 10) / 2;
        left = this.width / 2 - WIDTH / 2;
        MultiLineTextWidget how = new MultiLineTextWidget(failures.isEmpty() ? text("problems.none") : text("problems.how"), this.font).setMaxWidth(WIDTH);
        int space = this.height - 74 - how.getHeight(), room = Math.max(1, Math.min(failures.size(), space / ROW));
        int y = Math.max(8, (space - room * ROW) / 2 + 8);
        addRenderableWidget(new StringWidget(left, y, WIDTH, 9, Component.empty().append(this.title).withStyle(ChatFormatting.RED), this.font));
        how.setPosition(left, y + 14);
        addRenderableWidget(how);
        top = y + 22 + how.getHeight();
        int bottom = top + room * ROW + 4;
        addRenderableWidget(Button.builder(text("problems.logs"), button -> openLogs())
                .bounds(left, bottom, half, 20)
                .tooltip(Tooltip.create(text("problems.logs.tooltip")))
                .build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, button -> onClose())
                .bounds(left + half + 10, bottom, half, 20)
                .build());
        rows(failures.size(), room, left + WIDTH + 6, top, room * ROW - 6);
    }

    @Override
    void row(int index, int place) {
        Failsafe.Failure<Module> failure = failures.get(index);
        int y = top + place * ROW, wide = WIDTH - 2 * (BUTTON + 4);
        Component why = why(failure);
        line(y + 1, wide, module(failure).copy().withStyle(ChatFormatting.RED), why);
        String said = (failure.crashed() ? text("problems.crash") : why).getString();
        String cut = this.font.width(said) <= wide ? said : this.font.plainSubstrByWidth(said, wide - this.font.width("...")) + "...";
        line(y + 11, wide, Component.literal(cut).withStyle(ChatFormatting.GRAY), why);
        inRow(Button.builder(text("problems.retry"), button -> { Health.retry(failure.part()); rebuildWidgets(); })
                .bounds(left + wide + 4, y, BUTTON, 20)
                .tooltip(Tooltip.create(text("problems.retry.tooltip")))
                .build());
        inRow(Button.builder(text("problems.report"), button -> {
                    this.minecraft.keyboardHandler.setClipboard(Links.details(failure));
                    Links.open(this, Links.report(failure));
                })
                .bounds(left + wide + BUTTON + 8, y, BUTTON, 20)
                .tooltip(Tooltip.create(text("problems.report.tooltip")))
                .build());
    }

    /** A line of text that begins on the left, whichever way this version of the game would align it. */
    private void line(int y, int wide, Component line, Component tooltip) {
        StringWidget widget = new StringWidget(left, y, Math.min(wide, this.font.width(line)), 9, line, this.font);
        widget.setTooltip(Tooltip.create(tooltip));
        inRow(widget);
    }

    static Component module(Failsafe.Failure<Module> failure) {
        return text("module." + failure.part().key());
    }

    static Component why(Failsafe.Failure<Module> failure) {
        return failure.crashed() ? Component.translatable("tessera.configuration.problems.crashed", failure.why()) : Component.literal(failure.why());
    }

    private static void openLogs() {
        try {
            ClientGame.openFolder(Mods.gameDir().resolve("logs"));
        } catch (IOException e) {
            LoggerFactory.getLogger("Tessera").warn("The folder of the logs cannot be opened", e);
        }
    }

    private static Component text(String key) {
        return Component.translatable("tessera.configuration." + key);
    }

    @Override
    public void onClose() {
        ClientGame.setScreen(parent);
    }
}
