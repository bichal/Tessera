//? <1.21.10 {
package net.bichal.mods.tessera.entity;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
//? >=1.21 {
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
//?} else
/*import com.mojang.blaze3d.systems.RenderSystem;*/

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code fasterEntities}: one draw call for everything the entities of a frame have of the same render type. The game has one
 * buffer for all the types without a buffer of their own, so it draws at each change of type: a mob, its shadow, the next mob...
 *
 * <p>What is drawn later is only what cannot be told apart from drawing it in its place:
 * <ul>
 * <li>opaque types, which test the depth and write it. Two surfaces at the same depth belong to the same entity (the clothes of a
 *     villager): an entity never gets into a batch before one it has already used, everything is drawn first instead.</li>
 * <li>what is laid over opaque surfaces without writing depth, where the order does not change the sum: shadows and glowing eyes.
 *     They are drawn after the opaque ones.</li>
 * </ul>
 * Anything else, translucent layers and name tags among them, is drawn by the game as always, after what was waiting. Where a mob
 * touches the shadow of another, a pixel or two of its feet can be darker than in the game, as they are in its own shadow.
 */
public final class EntityBatches {

    public enum Order {
        /** Its place among the others matters. */
        STRICT,
        OPAQUE,
        /** Over the opaque ones, in any order. */
        OVERLAY
    }

    /** A buffer, and the type it has the vertices of. The buffer is kept for the next frame. */
    public static final class Batch {
        //? >=1.21 {
        private final ByteBufferBuilder memory = new ByteBufferBuilder(1 << 16);
        private BufferBuilder builder;
        //?} else
        /*private final BufferBuilder builder = new BufferBuilder(1 << 14);*/
        private RenderType type;
        /** Its place among the opaque ones, or -1 for an overlay. */
        private int place;

        private void open(RenderType type, int place) {
            this.type = type;
            this.place = place;
            //? >=1.21 {
            builder = new BufferBuilder(memory, type.mode(), type.format());
            //?} else
            /*builder.begin(type.mode(), type.format());*/
        }

        private void draw() {
            //? >=1.21 {
            MeshData mesh = builder.build();
            builder = null;
            if (mesh != null) {
                type.draw(mesh);
            }
            //?} else
            /*type.end(builder, RenderSystem.getVertexSorting());*/
        }
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/EntityBatches");
    private static boolean told;

    /** More types than this in one frame: what there is gets drawn and it starts again. */
    private static final int MOST = 64;

    private static final Batch[] BATCHES = new Batch[MOST];
    private static int open;
    private static int opaque;
    /** Place of the last opaque batch the current entity used. */
    private static int last;
    /** The game's buffers, those of the world. */
    private static MultiBufferSource.BufferSource world;
    /** Whether an entity is being drawn. */
    private static boolean inside;
    /** What draws the entity, or null if it may draw at once. */
    private static Class<?> renderer;
    private static boolean drawing;
    /** Renderers that have drawn by themselves, without the game's buffers: they need everything before them drawn. */
    private static final Set<Class<?>> BY_THEMSELVES = ConcurrentHashMap.newKeySet();

    private EntityBatches() {
    }

    /**
     * Before each entity of the world.
     *
     * @param outlined whether it glows: the game draws the outline at once, to another target, where it does not matter
     */
    public static void begin(MultiBufferSource.BufferSource buffers, Class<?> by, boolean outlined) {
        inside = EntityDrawing.fast && buffers.getClass() == MultiBufferSource.BufferSource.class && !BY_THEMSELVES.contains(by);
        if (!inside || world != buffers) {
            draw(world);
        }
        world = buffers;
        renderer = outlined ? null : by;
        last = -1;
    }

    /** After each entity. Its batches stay open for the next one, until the game ends any of its own. */
    public static void end() {
        inside = false;
    }

    /** What to write vertices of this type into, or null if the game has to say. */
    public static VertexConsumer buffer(MultiBufferSource.BufferSource buffers, RenderType type, Map<RenderType, ?> own) {
        // The common case first: outside the entities there is nothing to do.
        if (!inside && open == 0 || buffers != world || drawing || own.containsKey(type)) {
            return null;
        }
        if (!inside || !(type instanceof BatchedType batched) || batched.tessera$order() == Order.STRICT) {
            draw(world);
            return null;
        }
        Batch batch = batched.tessera$batch();
        if (batch != null && batch.place >= 0 && batch.place < last) {
            draw(world);
            batch = null;
        }
        if (batch == null) {
            if (open == MOST) {
                draw(world);
            }
            if (open == 0) {
                // The last strict type, which the game would draw now.
                drawing = true;
                try {
                    buffers.endLastBatch();
                } finally {
                    drawing = false;
                }
            }
            batch = BATCHES[open] == null ? BATCHES[open] = new Batch() : BATCHES[open];
            batch.open(type, batched.tessera$order() == Order.OPAQUE ? opaque++ : -1);
            batched.tessera$batch(batch);
            open++;
        }
        if (batch.place >= 0) {
            last = batch.place;
        }
        return batch.builder;
    }

    /** Draws what is waiting: the opaque types in the order they were first used, and then what goes over them. */
    public static void draw(MultiBufferSource.BufferSource buffers) {
        if (open == 0 || drawing || buffers != world) {
            return;
        }
        if (!told) {
            told = true;
            net.bichal.mods.tessera.util.TesseraLogs.detail(LOGGER, "Drawing the entities of each render type together");
        }
        drawing = true;
        int count = open;
        try {
            for (int i = 0; i < count; i++) {
                ((BatchedType) BATCHES[i].type).tessera$batch(null);
            }
            for (int i = 0; i < count; i++) {
                if (BATCHES[i].place >= 0) {
                    BATCHES[i].draw();
                }
            }
            for (int i = 0; i < count; i++) {
                if (BATCHES[i].place < 0) {
                    BATCHES[i].draw();
                }
            }
        } finally {
            open = 0;
            opaque = 0;
            last = -1;
            drawing = false;
        }
    }

    //? >=1.21 {
    /** While it is turned off: lets go of the buffers, once nothing waits in them. Before 1.21 the game has no way to free one. */
    static void release() {
        if (open > 0) {
            return;
        }
        for (int i = 0; i < MOST && BATCHES[i] != null; i++) {
            BATCHES[i].memory.close();
            BATCHES[i] = null;
        }
    }
    //?}

    /** Something is being drawn at once. If it is a renderer that goes round the game's buffers, it is not batched any more. */
    public static void drawnAtOnce() {
        if (inside && open > 0 && !drawing && renderer != null) {
            net.bichal.mods.tessera.util.TesseraLogs.detail(LOGGER, "{} draws by itself: what comes before it is drawn first from now on", renderer.getName());
            BY_THEMSELVES.add(renderer);
        }
    }
}
//?}
