package net.bichal.mods.tessera.selftest;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
//? if >=1.21.10
/*import net.minecraft.world.flag.FeatureFlags;*/
//? if >=1.21.11 && <26.1 {
/*import net.minecraft.world.level.gamerules.GameRules;
*///?} else <1.21.11
import net.minecraft.world.level.GameRules;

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
        var settings = new LevelSettings(NAME, GameType.CREATIVE, false, Difficulty.PEACEFUL, true,
                new GameRules(/*? if >=1.21.10 {*//*FeatureFlags.DEFAULT_FLAGS*//*?}*/),
                WorldDataConfiguration.DEFAULT);
        //?}
        flows.createFreshLevel(NAME, settings, WorldOptions.defaultWithRandomSeed(), access -> access.lookupOrThrow(Registries.WORLD_PRESET)
                .getOrThrow(WorldPresets.FLAT).value().createWorldDimensions() /*? if >=1.20.2 {*/, null/*?}*/);
    }
}
