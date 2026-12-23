package net.bichal.mods.tessera.client;

import net.bichal.mods.tessera.compat.TesseraCompat;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlainTextButton;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** A legal text, whose links can be clicked. */
final class NoticeScreen extends ScrollScreen {

    /** One more than a line of text: the shadow of an underline is there. */
    private static final int ROW = 10;
    private static final int TOP = 26;

    private final Screen parent;
    private final String text;
    private final URI link;
    private final Map<Pattern, String> names;
    private List<LinkedText.Row> lines = List.of();
    private int left;

    /**
     * @param link  where it is from, or null
     * @param names what leads somewhere besides addresses, see {@link LinkedText}
     */
    NoticeScreen(Screen parent, String title, String text, URI link, Map<Pattern, String> names) {
        super(Component.literal(title), 3);
        this.parent = parent;
        this.text = text;
        this.link = link;
        this.names = names;
    }

    @Override
    protected void init() {
        int wide = Math.min(430, this.width - 20), half = (wide - 10) / 2, y = this.height - 28;
        left = (this.width - wide) / 2;
        lines = LinkedText.lay(text.stripTrailing(), wide - BAR - 6, this.font::width, names);
        addRenderableWidget(new StringWidget(left, 10, wide, 9, this.title, this.font));
        if (link != null) {
            addRenderableWidget(Button.builder(Component.translatable("tessera.configuration.about.website"), button -> ConfirmLinkScreen.confirmLinkNow(this, link))
                    .bounds(left, y, half, 20)
                    .tooltip(Tooltip.create(Component.literal(link.toString())))
                    .build());
        }
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, button -> onClose())
                .bounds(left + half + 10, y, half, 20)
                .build());
        int room = Math.max(1, (y - 8 - TOP) / ROW);
        rows(lines.size(), room, left + wide - BAR, TOP, room * ROW);
    }

    @Override
    void row(int index, int place) {
        LinkedText.Row row = lines.get(index);
        int y = TOP + place * ROW, from = 0;
        for (LinkedText.Link link : row.links()) {
            plain(row.text(), from, link.start(), y);
            String word = row.text().substring(link.start(), link.end());
            // A button: how a text says that it was clicked is another in every version.
            PlainTextButton button = new PlainTextButton(left + this.font.width(row.text().substring(0, link.start())), y, this.font.width(word), 9,
                    Component.literal(word).withStyle(ChatFormatting.AQUA, ChatFormatting.UNDERLINE), pressed -> follow(link.target()), this.font);
            if (!word.equals(link.target())) {
                button.setTooltip(Tooltip.create(link.target().startsWith(LinkedText.FILE)
                        ? Component.translatable("tessera.configuration.about.read", word) : Component.literal(link.target())));
            }
            inRow(button);
            from = link.end();
        }
        plain(row.text(), from, row.text().length(), y);
    }

    /** Part of a row, where it is in it. */
    private void plain(String row, int from, int to, int y) {
        String part = row.substring(from, to);
        if (!part.isBlank()) {
            inRow(new StringWidget(left + this.font.width(row.substring(0, from)), y, this.font.width(part), 9, Component.literal(part), this.font));
        }
    }

    private void follow(String target) {
        if (target.startsWith(LinkedText.FILE)) {
            String file = target.substring(LinkedText.FILE.length());
            TesseraCompat.setScreen(new NoticeScreen(this, file, Notices.read(file), Links.file(file), Map.of()));
        } else {
            ConfirmLinkScreen.confirmLinkNow(this, URI.create(target));
        }
    }

    @Override
    public void onClose() {
        TesseraCompat.setScreen(parent);
    }
}
