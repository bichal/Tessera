package net.bichal.mods.tessera.selftest;

import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
//? if <1.21.10
import net.minecraft.world.flag.FeatureFlagSet;
//? if <26.1
import net.minecraft.world.flag.FeatureFlags;
//? if >=1.21.11 && <26.1 {
/*import net.minecraft.world.level.gamerules.GameRules;
*///?} else <1.21.11
import net.minecraft.world.level.GameRules;

import java.util.function.Function;

/** A creative superflat world for the runs that need one. */
final class TestWorld {

    private static final String NAME = "tessera-shot";

    private TestWorld() {
    }

    /** Opens it, creating it the first time. */
    static void open(Minecraft mc) {
        var flows = mc.createWorldOpenFlows();
        if (mc.getLevelSource().levelExists(NAME)) {
            //? >=1.20.5 {
            flows.openWorld(NAME, () -> TesseraSelfTest.LOGGER.error("Tessera self-test: the world did not open"));
            //?} else >=1.20.2 {
            /*flows.checkForBackupAndLoad(NAME, () -> TesseraSelfTest.LOGGER.error("Tessera self-test: the world did not open"));
            *///?} else
            /*flows.loadLevel(mc.screen, NAME);*/
            return;
        }
        //? if >=26.1 {
        /*var settings = new LevelSettings(NAME, GameType.CREATIVE, new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false),
                true, WorldDataConfiguration.DEFAULT);
        *///?} else {
        var settings = new LevelSettings(NAME, GameType.CREATIVE, false, Difficulty.PEACEFUL, true, rules(), WorldDataConfiguration.DEFAULT);
        //?}
        flows.createFreshLevel(NAME, settings, WorldOptions.defaultWithRandomSeed(), dimensions() /*? if >=1.20.2 {*/, null/*?}*/);
    }

    /** The game hands over a RegistryAccess up to 1.21.1, and less than that from 1.21.2 on. */
    @SuppressWarnings("unchecked")
    private static <R> Function<R, WorldDimensions> dimensions() {
        Function<HolderLookup.Provider, WorldDimensions> flat = access -> access.lookupOrThrow(Registries.WORLD_PRESET)
                .getOrThrow(WorldPresets.FLAT).value().createWorldDimensions();
        return (Function<R, WorldDimensions>) (Function<?, WorldDimensions>) flat;
    }

    //? if <26.1 {
    /** The file for 1.21.1 also loads on 1.21.2 to 1.21.4, where they are asked which features the world has. */
    private static GameRules rules() {
        //? if >=1.21.10 {
        /*return new GameRules(FeatureFlags.DEFAULT_FLAGS);
        *///?} else {
        try {
            for (var constructor : GameRules.class.getConstructors()) {
                if (constructor.getParameterCount() == 1 && constructor.getParameterTypes()[0] == FeatureFlagSet.class) {
                    return (GameRules) constructor.newInstance(FeatureFlags.DEFAULT_FLAGS);
                }
            }
            return GameRules.class.getConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        //?}
    }
    //?}
}
