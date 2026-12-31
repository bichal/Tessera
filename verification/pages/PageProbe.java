package verification.pages;

import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@Mod(value = "tessera_page_probe", dist = Dist.CLIENT)
@EventBusSubscriber(modid = "tessera_page_probe", value = Dist.CLIENT)
public final class PageProbe {
    private static int ticks;
    private static String world;

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) throws IOException {
        if (!Boolean.getBoolean("tessera.testWorld")) return;
        var game = Minecraft.getInstance();
        if (game.getOverlay() != null) return;
        if (world == null && game.screen instanceof TitleScreen) {
            world = "PageTest-" + System.currentTimeMillis();
            var settings = new LevelSettings(world, GameType.CREATIVE, false, Difficulty.PEACEFUL,
                    true, new GameRules(), WorldDataConfiguration.DEFAULT);
            game.createWorldOpenFlows().createFreshLevel(world, settings,
                    new WorldOptions(134, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT)
                            .createWorldDimensions(), game.screen);
            return;
        }
        var server = game.getSingleplayerServer();
        if (world == null || server == null || game.player == null || game.screen != null
                || !world.equals(server.getWorldData().getLevelName())) return;
        if (++ticks == 10) {
            var origin = game.player.blockPosition();
            game.player.setYRot(0);
            game.player.setXRot(0);
            server.execute(() -> {
                var blocks = java.util.List.of(Blocks.BRICKS, Blocks.GOLD_BLOCK, Blocks.DIAMOND_BLOCK,
                        Blocks.OAK_PLANKS, Blocks.COBBLESTONE, Blocks.REDSTONE_BLOCK, Blocks.BOOKSHELF,
                        Blocks.EMERALD_BLOCK, Blocks.CRAFTING_TABLE, Blocks.GLASS, Blocks.MAGMA_BLOCK,
                        Blocks.FURNACE, Blocks.MELON, Blocks.IRON_BLOCK, Blocks.OBSIDIAN);
                var cog = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                        net.minecraft.resources.ResourceLocation.parse("create:andesite_encased_cogwheel"));
                if (cog != Blocks.AIR) {
                    server.overworld().setBlockAndUpdate(origin.offset(0, 1, 3), cog.defaultBlockState());
                }
                for (int i = 0; i < blocks.size(); i++) {
                    server.overworld().setBlockAndUpdate(origin.offset(2 - i % 5, 2 - i / 5, 4),
                            blocks.get(i).defaultBlockState());
                }
            });
        }
        if (ticks == 100 || ticks == 200) {
            try (var shot = Screenshot.takeScreenshot(game.getMainRenderTarget())) {
                shot.writeToFile(Path.of("pages-" + ticks + ".png"));
            }
            if (ticks == 100) game.reloadResourcePacks();
            else game.stop();
        }
    }
}
