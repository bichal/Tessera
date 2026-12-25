package net.bichal.mods.tessera.world;

//? <1.21.10 {
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.RenderType;
import org.lwjgl.opengl.ARBVertexAttribBinding;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

import java.util.List;
//?}
//? >=1.20.2 && <1.21.10 {
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.CompiledSection;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
//?}
//? <1.20.2
/*import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher.CompiledChunk;*/

/**
 * Up to 1.21.4, where the game draws every layer of every section with a vertex array of its own, which is the slowest thing
 * a driver can be asked to change, and goes through all the sections in view once for each layer. Here they share one array,
 * in which only the buffer changes, and are gone through once. Render thread.
 */
public final class SectionLayers {

    private SectionLayers() {
    }

    //? <1.21.10 {
    private static final List<RenderType> LAYERS = RenderType.chunkBufferLayers();
    /** Of the game's sections, whichever class it has them in. */
    @SuppressWarnings("unchecked")
    private static final ObjectArrayList<Object>[] SECTIONS = new ObjectArrayList[LAYERS.size()];
    /** What the lists were made of: null when they have to be made again. */
    private static ObjectArrayList<?> source;
    private static int sourceSize;
    private static RenderType layer;

    private static Boolean possible;
    private static int array;
    /** A buffer with nothing to draw, for when the array has no section. */
    private static int nothing;
    private static boolean bound;
    private static int indices;

    /** The sections in view, or what they are made of, may have changed. */
    public static void changed() {
        source = null;
    }

    //? >=1.21 {
    private static final ObjectArrayList<Object> snapshot = new ObjectArrayList<>();

    /** Only full frustum tests can change the order or replace entries. Other updates append. */
    public static void frustum() {
        if (source != null && !snapshot.equals(source)) {
            changed();
        }
    }

    public static void close() {
        clear();
        if (array != 0) {
            GL30C.glDeleteVertexArrays(array);
            GL15C.glDeleteBuffers(nothing);
            array = nothing = 0;
        }
        possible = null;
    }

    public static void clear() {
        snapshot.clear();
        changed();
        for (ObjectArrayList<Object> list : SECTIONS) {
            if (list != null) {
                list.clear();
            }
        }
    }

    //?}

    public static void begin(RenderType type) {
        WorldDrawing.begin();
        layer = type;
        bound = false;
    }

    /**
     * Leaves nothing of the last section in the array: a driver may take the next buffer of the same name for it, and draw from
     * memory that is no longer there. With a buffer of its own rather than with none, which Intel's driver for Windows refuses
     * (GL_INVALID_OPERATION), keeping the section's.
     */
    public static void end() {
        if (bound) {
            ARBVertexAttribBinding.glBindVertexBuffer(0, nothing, 0L, DefaultVertexFormat.BLOCK.getVertexSize());
            GlStateManager._glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, 0);
            bound = false;
        }
    }

    /** Those of the sections in view that have something in the layer being drawn, in the same order. */
    @SuppressWarnings("unchecked")
    public static <S> ObjectArrayList<S> drawn(ObjectArrayList<S> visible) {
        int index = WorldDrawing.on() ? LAYERS.indexOf(layer) : -1;
        if (index < 0) {
            return visible;
        }
        //? >=1.21 {
        TerrainRegions.update();
        //?}
        if (source != visible || sourceSize != visible.size()) {
            list(visible);
        }
        return (ObjectArrayList<S>) SECTIONS[index];
    }

    private static void list(ObjectArrayList<?> visible) {
        for (int i = 0; i < SECTIONS.length; i++) {
            if (SECTIONS[i] == null) {
                SECTIONS[i] = new ObjectArrayList<>();
            }
            SECTIONS[i].clear();
        }
        //? >=1.21 {
        TerrainRegions view = TerrainRegions.current();
        if (view != null) {
            view.clearCommands();
            snapshot.clear();
            snapshot.addAll(visible);
        }
        //?}
        for (int i = 0; i < visible.size(); i++) {
            Object section = visible.get(i);
            //? >=1.20.2 {
            CompiledSection compiled = ((RenderSection) section).getCompiled();
            //?} else
            /*CompiledChunk compiled = ((SectionContent) section).tessera$compiled();*/
            //? >=1.21 {
            if (view != null) {
                view.include((RenderSection) section);
                if (compiled.hasNoRenderableLayers()) { // which 1.21.2 calls something else; there is no view there
                    continue;
                }
            }
            //?}
            for (int at = 0; at < SECTIONS.length; at++) {
                if (!compiled.isEmpty(LAYERS.get(at))) {
                    //? >=1.21 {
                    if (view != null && view.add((RenderSection) section, LAYERS.get(at))) {
                        continue;
                    }
                    //?}
                    SECTIONS[at].add(section);
                }
            }
        }
        source = visible;
        sourceSize = visible.size();
    }

    /** Has the next draw take this buffer. False if the game has to bind it its own way. */
    public static boolean bind(VertexBuffer buffer) {
        // Another format is another mod's, whose attributes may be set up in a way of its own.
        if (!WorldDrawing.on() || buffer.getFormat() != DefaultVertexFormat.BLOCK || !possible()) {
            end();
            return false;
        }
        SectionBuffer names = (SectionBuffer) buffer;
        if (!names.tessera$known()) {
            end();
            buffer.bind();
            names.tessera$set(GL20C.glGetVertexAttribi(0, GL15C.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING),
                    GL11C.glGetInteger(GL15C.GL_ELEMENT_ARRAY_BUFFER_BINDING));
            return true;
        }
        if (!bound) {
            BufferUploader.invalidate();
            if (array == 0) {
                array = create(DefaultVertexFormat.BLOCK);
            } else {
                GlStateManager._glBindVertexArray(array);
            }
            bound = true;
            indices = -1;
        }
        ARBVertexAttribBinding.glBindVertexBuffer(0, names.tessera$vertices(), 0L, DefaultVertexFormat.BLOCK.getVertexSize());
        if (names.tessera$indices() != indices) {
            indices = names.tessera$indices();
            GlStateManager._glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, indices);
        }
        return true;
    }

    private static boolean possible() {
        if (possible == null) {
            possible = GL.getCapabilities().GL_ARB_vertex_attrib_binding; // every driver of OpenGL 4.3, so not that of macOS
        }
        return possible;
    }

    /** As the game sets a format up, with the attributes apart from the buffer they come from. */
    private static int create(VertexFormat format) {
        nothing = GlStateManager._glGenBuffers();
        GlStateManager._glBindBuffer(GL15C.GL_ARRAY_BUFFER, nothing);
        GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, format.getVertexSize(), GL15C.GL_STATIC_DRAW);
        GlStateManager._glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
        int id = GlStateManager._glGenVertexArrays();
        GlStateManager._glBindVertexArray(id);
        List<VertexFormatElement> elements = format.getElements();
        //? <1.21
        /*int next = 0;*/
        for (int i = 0; i < elements.size(); i++) {
            VertexFormatElement element = elements.get(i);
            //? >=1.21 {
            VertexFormatElement.Usage usage = element.usage();
            int type = element.type().glType(), count = element.count(), offset = format.getOffset(element);
            //?} else {
            /*VertexFormatElement.Usage usage = element.getUsage();
            int type = element.getType().getGlType(), count = element.getCount(), offset = next;
            next += element.getByteSize();
            if (usage == VertexFormatElement.Usage.PADDING) {
                continue;
            }
            *///?}
            GL20C.glEnableVertexAttribArray(i);
            ARBVertexAttribBinding.glVertexAttribBinding(i, 0);
            if (usage == VertexFormatElement.Usage.UV && type != GL11C.GL_FLOAT) {
                ARBVertexAttribBinding.glVertexAttribIFormat(i, count, type, offset);
            } else {
                boolean normalized = usage == VertexFormatElement.Usage.NORMAL || usage == VertexFormatElement.Usage.COLOR;
                ARBVertexAttribBinding.glVertexAttribFormat(i, count, type, normalized, offset);
            }
        }
        return id;
    }
    //?}
}
