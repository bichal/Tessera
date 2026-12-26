package net.bichal.mods.tessera.mesh;

//? >=1.21 && <1.21.10 {
import net.bichal.mods.tessera.compat.MeshCompatibility;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.LiquidBlockRenderer;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.client.resources.model.WeightedBakedModel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.LoggerFactory;
//?}
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;

/**
 * {@code fasterWorld}, building sections: the colours of biomes and the vertices, on the worker threads.
 * Stands aside whenever a mod that replaces world rendering is installed, when the setting is off,
 * or if {@link Module#WORLD} has failed.
 */
public final class MeshBuilding {

    private static final boolean AVAILABLE = ModCompat.worldMod() == null;

    /** Single static read in hot paths; refreshed per section build and on cache resets. */
    public static volatile boolean fast;

    private MeshBuilding() {
    }

    //? >=1.21 && <1.21.10 {
    public static boolean canCompile() {
        return active() && Compiler.available;
    }

    private static final class Compiler {
        static final boolean available = check();

        private static boolean check() {
            try {
                // Some loaders keep the config plugin in a separate class loader. Check the loaded classes too.
                String conflict = MeshCompatibility.check(SectionCompiler.class, BlockRenderDispatcher.class,
                        LiquidBlockRenderer.class, ModelBlockRenderer.class, RenderChunkRegion.class, BlockState.class,
                        BlockBehaviour.BlockStateBase.class, Block.class, SimpleBakedModel.class, WeightedBakedModel.class);
                if (conflict == null) {
                    conflict = MeshCompatibility.check(ModelBlockRenderer.class.getDeclaredClasses());
                }
                if (conflict == null) {
                    return true;
                }
                LoggerFactory.getLogger("Tessera/Mesh").info("Keeping the game's section compiler for {}", conflict);
            } catch (LinkageError | RuntimeException e) {
                LoggerFactory.getLogger("Tessera/Mesh").warn("Could not check the game's section compiler", e);
            }
            return false;
        }
    }
    //?}

    /** Refreshes {@link #fast} from the current setting and module health. Any thread. */
    public static boolean refresh() {
        boolean on = AVAILABLE && Config.get(Config.FASTER_WORLD) && Health.ok(Module.WORLD);
        fast = on;
        return on;
    }

    /** Whether the fast path should run on this thread. */
    public static boolean active() {
        return fast;
    }
}
