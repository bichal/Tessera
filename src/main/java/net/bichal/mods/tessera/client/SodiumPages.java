//? if =1.21.1 || =1.21.11 || >=26.1 {
package net.bichal.mods.tessera.client;

import net.bichal.mods.tessera.Tessera;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.requiredmods.RequiredMods;
import net.bichal.mods.tessera.requiredmods.RequiredModsScreen;
import net.caffeinemc.mods.sodium.api.config.ConfigEntryPoint;
import net.caffeinemc.mods.sodium.api.config.ConfigEntryPointForge;
import net.caffeinemc.mods.sodium.api.config.ConfigState;
import net.caffeinemc.mods.sodium.api.config.StorageEventHandler;
import net.caffeinemc.mods.sodium.api.config.option.OptionFlag;
import net.caffeinemc.mods.sodium.api.config.structure.ConfigBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.OptionBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.OptionGroupBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.OptionPageBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.PageBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.StatefulOptionBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static net.bichal.mods.tessera.client.TesseraConfigScreen.text;

/**
 * Tessera's settings within Sodium's video settings: a page for each section, its options in groups, and a way to Tessera's
 * own screen for what Sodium's has no place for (presets, the cache's folder, problems and credits). Sodium 0.8 and later
 * call it, on Fabric as an entrypoint and on NeoForge by its annotation; without them this class is never loaded.
 *
 * <p>Values are Sodium's while they are edited. {@link Options} is given them before it is asked whether an option is locked.
 */
@ConfigEntryPointForge(Tessera.MOD_ID)
public final class SodiumPages implements ConfigEntryPoint {

    /** The green of the icon. */
    private static final int COLOUR = 0x4BD3A5;

    /** Why each option is locked, as of the last time that Sodium asked whether it is. */
    private final Map<Option<?>, Component> reasons = new HashMap<>();
    /** One for all the options: Sodium calls each that it is given once, however many options were changed. */
    private final StorageEventHandler storage = this::saved;
    //? if fabric
    /*private Config.Loaded before;*/

    @Override
    public void registerConfigLate(ConfigBuilder builder) {
        List<PageBuilder> pages = new ArrayList<>();
        try {
            if (RequiredMods.missing()) {
                pages.add(builder.createExternalPage().setName(Component.literal("Tessera"))
                        .setScreenConsumer(sodium -> TesseraCompat.setScreen(new RequiredModsScreen(sodium))));
            } else {
                Options options = new Options();
                options.sections.forEach(section -> pages.add(page(builder, options, section)));
                pages.add(builder.createExternalPage().setName(text("ownScreen")).setScreenConsumer(SodiumPages::openOwnScreen));
            }
        } catch (LinkageError | RuntimeException e) {
            // Sodium stops the game for what is wrong here; without these pages there is still Tessera's own screen.
            LoggerFactory.getLogger("Tessera").warn("This version of Sodium cannot show Tessera's settings", e);
            return;
        }
        var mod = builder.registerOwnModOptions().setColorTheme(builder.createColorTheme().setBaseThemeRGB(COLOUR))
                .setNonTintedIcon(TesseraCompat.id("textures/gui/icon.png"));
        pages.forEach(mod::addPage);
    }

    private OptionPageBuilder page(ConfigBuilder builder, Options options, Options.Section section) {
        OptionPageBuilder page = builder.createOptionPage().setName(text(section.key()));
        for (Options.Group group : section.groups()) {
            OptionGroupBuilder built = builder.createOptionGroup().setName(text("group." + group.key()));
            group.options().forEach(option -> built.addOption(option(builder, options, option)));
            page.addOptionGroup(built);
        }
        return page;
    }

    private OptionBuilder option(ConfigBuilder builder, Options options, Option<?> option) {
        if (option instanceof Option.Bool bool) {
            return describe(builder.createBooleanOption(id(option)), options, option, on -> option.tooltip(), bool.setting.getDefault() != bool.inverted,
                    on -> bool.setting.set(on != bool.inverted), () -> Config.stored(bool.setting) != bool.inverted);
        }
        if (option instanceof Option.Number number) {
            // Sodium's sliders go in equal steps, and these values may not: it is given their places in the list.
            return describe(builder.createIntegerOption(id(option)).setRange(0, number.values.size() - 1, 1)
                            .setValueFormatter(index -> number.shown(number.values.get(index))),
                    options, option, index -> option.tooltip(), number.index(number.setting.getDefault()),
                    index -> number.setting.set(number.values.get(index)), () -> number.index(Config.stored(number.setting)));
        }
        if (option instanceof Option.Choice<?> choice) {
            return choice(builder, options, choice);
        }
        return builder.createExternalButtonOption(id(option)).setName(option.name()).setTooltip(option.tooltip())
                .setScreenConsumer(SodiumPages::openOwnScreen);
    }

    private <E extends Enum<E>> OptionBuilder choice(ConfigBuilder builder, Options options, Option.Choice<E> choice) {
        return describe(builder.createEnumOption(id(choice), type(choice)).setElementNameProvider(choice::nameOf), options, choice,
                choice::tooltip, choice.setting.getDefault(), choice.setting::set, () -> Config.stored(choice.setting));
    }

    /** What all the kinds have, {@code V} being what Sodium keeps for the option. */
    private <V> OptionBuilder describe(StatefulOptionBuilder<V> built, Options options, Option<?> option, Function<V, Component> tooltip, V byDefault,
                                       Consumer<V> save, Supplier<V> load) {
        List<Option<?>> before = options.before(option).stream().<Option<?>>map(other -> other).filter(other -> !(other instanceof Option.Text)).toList();
        var asked = new ArrayList<>(List.of(ConfigState.UPDATE_ON_REBUILD)); // shader packs and failures come and go
        before.forEach(other -> asked.add(id(other)));
        built.setEnabledProvider(state -> {
            before.forEach(other -> take(other, state));
            reasons.put(option, option.reason());
            return reasons.get(option) == null;
        }, asked.toArray(array(ConfigState.UPDATE_ON_REBUILD)));
        if (option.restarts) {
            built.setFlags(OptionFlag.REQUIRES_GAME_RESTART);
        }
        return built.setName(option.name()).setDefaultValue(byDefault).setStorageHandler(storage)
                .setBinding(value -> {
                    //? if fabric
                    /*this.before = this.before == null ? Config.Loaded.capture() : this.before;*/
                    save.accept(value);
                }, load)
                .setTooltip(value -> {
                    Component reason = reasons.get(option);
                    return reason == null ? tooltip.apply(value) : Component.empty()
                            .append(Component.empty().append(reason).withStyle(ChatFormatting.GOLD)).append("\n\n").append(tooltip.apply(value));
                });
    }

    /** Gives an option of ours the value that Sodium's screen shows for it. */
    private static void take(Option<?> option, ConfigState state) {
        if (option instanceof Option.Bool bool) {
            bool.value = state.readBooleanOption(id(option)) != bool.inverted;
        } else if (option instanceof Option.Number number) {
            number.value = number.values.get(state.readIntOption(id(option)));
        } else if (option instanceof Option.Choice<?> choice) {
            takeChoice(choice, state);
        }
    }

    private static <E extends Enum<E>> void takeChoice(Option.Choice<E> choice, ConfigState state) {
        choice.value = state.readEnumOption(id(choice), type(choice));
    }

    private static <E extends Enum<E>> Class<E> type(Option.Choice<E> choice) {
        return choice.setting.getDefault().getDeclaringClass();
    }

    /** All that was changed has been set. On NeoForge the change of the file is what applies it. */
    private void saved() {
        Config.save();
        //? if fabric {
        /*Tessera.applySettingsChange(before, Config.Loaded.capture());
        before = null;
        *///?}
    }

    private static void openOwnScreen(Screen sodium) {
        TesseraCompat.setScreen(new TesseraConfigScreen(sodium, SodiumPages::readAgain));
    }

    /**
     * Has Sodium read the settings again after Tessera's own screen has saved some, which it only does when its screen is
     * made. Not with changes of its own still to be applied: it would drop them.
     */
    private static void readAgain() {
        try {
            Object config = Class.forName("net.caffeinemc.mods.sodium.client.config.ConfigManager").getField("CONFIG").get(null);
            if (!(boolean) config.getClass().getMethod("anyOptionChanged").invoke(config)) {
                config.getClass().getMethod("resetAllOptionsFromBindings").invoke(config);
            }
        } catch (ReflectiveOperationException e) {
            LoggerFactory.getLogger("Tessera").debug("Sodium shows the new settings once its screen is opened again", e);
        }
    }

    private static /*? if >=1.21.11 {*//*net.minecraft.resources.Identifier*//*?} else {*/net.minecraft.resources.ResourceLocation/*?}*/ id(Option<?> option) {
        return TesseraCompat.id(option.key.replaceAll("([A-Z]+)", "_$1").toLowerCase(Locale.ROOT));
    }

    @SafeVarargs
    private static <T> T[] array(T... values) {
        return values;
    }
}
//?}
