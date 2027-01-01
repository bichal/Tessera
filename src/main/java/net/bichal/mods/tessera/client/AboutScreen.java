package net.bichal.mods.tessera.client;

import net.bichal.mods.celeris.client.ClientGame;
import net.bichal.mods.celeris.platform.Mods;
import net.bichal.mods.tessera.compat.GameVersions;
import net.bichal.mods.tessera.compat.Platform;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.util.List;

/** Links to Tessera's pages, and credits: whose software is in it, with their notices. */
final class AboutScreen extends Screen {

    private static final int WIDTH = 310, ROW = 22;

    /** Who wrote Tessera, and who has contributed code to it; the mod's metadata names them too. */
    static final String AUTHOR = "Bichal";
    static final List<String> CONTRIBUTORS = List.of("scatterlogical");

    private final Screen parent;
    private final List<Notices.Work> works = Notices.works();

    AboutScreen(Screen parent) {
        super(text("about"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int x = this.width / 2 - WIDTH / 2, half = (WIDTH - 10) / 2;
        int y = Math.max(8, (this.height - 172 - (works.size() + 1) / 2 * ROW) / 2);
        addRenderableWidget(new StringWidget(x, y, WIDTH, 9, this.title, this.font));
        addRenderableWidget(new StringWidget(x, y + 12, WIDTH, 9, Component.literal("Tessera " + Platform.version() + " · Minecraft "
                + GameVersions.running() + " · " + Mods.loader()).withStyle(ChatFormatting.GRAY), this.font));
        addRenderableWidget(new StringWidget(x, y + 24, WIDTH, 9, Component.translatable("tessera.configuration.about.author", AUTHOR), this.font));
        addRenderableWidget(new StringWidget(x, y + 36, WIDTH, 9,
                Component.translatable("tessera.configuration.about.contributors", String.join(", ", CONTRIBUTORS)), this.font));
        y += 52;
        link("source", Links.SOURCE, 0, y);
        link("issues", Links.ISSUES, 1, y);
        link("wiki", Links.WIKI, 2, y);
        y += ROW;
        link("changelog", Links.CHANGELOG, 0, y);
        link("modrinth", Links.MODRINTH, 1, y);
        link("curseforge", Links.CURSEFORGE, 2, y);
        y += ROW + 6;
        addRenderableWidget(new StringWidget(x, y, WIDTH, 9, text("about.credits"), this.font));
        y += 14;
        for (int i = 0; i < works.size(); i++) {
            Notices.Work work = works.get(i);
            addRenderableWidget(Button.builder(Component.literal(work.name().replaceAll(" \\(.*", "")), button -> ClientGame.setScreen(
                            new NoticeScreen(this, work.name(), work.copyright() + "\n" + work.license() + "\n\n" + work.text(),
                                    work.url().isEmpty() ? null : URI.create(work.url()), Notices.names(work))))
                    .bounds(x + i % 2 * (half + 10), y + i / 2 * ROW, half, 20)
                    .tooltip(Tooltip.create(Component.literal(work.name() + "\n" + work.copyright() + "\n" + work.license() + "\n" + work.url())))
                    .build());
        }
        y += (works.size() + 1) / 2 * ROW + 6;
        Button license = Button.builder(text("about.license"), button -> ClientGame.setScreen(
                        new NoticeScreen(this, "Tessera", Notices.license(), Links.file("LICENSE"), Notices.OWN_NAMES)))
                .bounds(x, y, half, 20)
                .tooltip(Tooltip.create(text("about.license.tooltip")))
                .build();
        license.active = !works.isEmpty(); // else the jar's files cannot be read
        addRenderableWidget(license);
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, button -> onClose())
                .bounds(x + half + 10, y, half, 20)
                .build());
    }

    private void link(String key, URI to, int column, int y) {
        int third = (WIDTH - 10) / 3;
        addRenderableWidget(Button.builder(text("about." + key), button -> Links.open(this, to))
                .bounds(this.width / 2 - WIDTH / 2 + column * (third + 5), y, third, 20)
                .tooltip(Tooltip.create(Component.literal(to.toString())))
                .build());
    }

    private static Component text(String key) {
        return Component.translatable("tessera.configuration." + key);
    }

    @Override
    public void onClose() {
        ClientGame.setScreen(parent);
    }
}
