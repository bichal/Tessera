package net.bichal.mods.tessera.client;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * A screen with more rows than there is room for, and a scroll bar beside them: the wheel moves them, and the bar can be dragged.
 * The game's own lists are other classes in every few versions, and one jar runs on several; so the bar is a button in front of
 * one that is off, and everything here has been the same since 1.21.
 */
abstract class ScrollScreen extends Screen {

    static final int BAR = 8;
    private static final int SHORTEST = 16;

    private final List<AbstractWidget> shown = new ArrayList<>();
    private final int step;
    private int first, rows, room;
    private int top, extent, length;
    private Button bar;
    private boolean dragged;
    private double mouse, from;
    private int barFrom;

    /** @param step rows for each notch of the wheel */
    ScrollScreen(Component title, int step) {
        super(title);
        this.step = step;
    }

    /** Adds what a row shows with {@link #inRow}. @param place 0 for the first row that is in sight */
    abstract void row(int index, int place);

    final void inRow(AbstractWidget widget) {
        shown.add(addRenderableWidget(widget));
    }

    /**
     * Shows the rows, and the bar if they are too many. At the end of {@code init}.
     *
     * @param rows   there are
     * @param room   for how many
     * @param height of the bar
     */
    final void rows(int rows, int room, int x, int y, int height) {
        this.rows = rows;
        this.room = room;
        this.top = y;
        extent = height;
        shown.clear();
        bar = null;
        dragged = false;
        if (rows > room) {
            length = Math.min(height, Math.max(SHORTEST, height * room / rows));
            Button track = Button.builder(Component.empty(), button -> { }).bounds(x, y, BAR, height).build();
            track.active = false;
            addRenderableWidget(track);
            bar = Button.builder(Component.empty(), button -> {
                dragged = true;
                from = mouse;
                barFrom = button.getY();
            }).bounds(x, y, BAR, length).build();
            addRenderableWidget(bar);
        }
        show(first);
    }

    private void show(int from) {
        first = Math.max(0, Math.min(rows - room, from));
        shown.forEach(this::removeWidget);
        shown.clear();
        for (int i = 0; i < room && first + i < rows; i++) {
            row(first + i, i);
        }
        if (bar != null) {
            bar.setY(top + Math.round((float) (extent - length) * first / (rows - room)));
        }
    }

    //? >=1.20.2 {
    @Override
    public boolean mouseScrolled(double x, double y, double across, double down) {
        if (bar == null || down == 0) {
            return super.mouseScrolled(x, y, across, down);
        }
    //?} else {
    /*@Override
    public boolean mouseScrolled(double x, double y, double down) {
        if (bar == null || down == 0) {
            return super.mouseScrolled(x, y, down);
        }
    *///?}
        show(first - (int) Math.signum(down) * step);
        return true;
    }

    @Override
    public void mouseMoved(double x, double y) {
        super.mouseMoved(x, y);
        mouse = y;
        dragged &= isDragging(); // until the button is let go
        if (dragged && bar != null) {
            int to = (int) Math.round((barFrom + y - from - top) * (rows - room) / Math.max(1, extent - length));
            if (to != first) {
                show(to);
            }
        }
    }
}
