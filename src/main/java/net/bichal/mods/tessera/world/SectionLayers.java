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
    private static final RenderType[] LAYER_TYPES = LAYERS.toArray(RenderType[]::new);
    private static final int[] LAYER_SLOTS = new int[LAYER_TYPES.length];
    private static final int TRANSLUCENT_INDEX = LAYERS.indexOf(RenderType.translucent());

    static {
        for (int i = 0; i < LAYER_TYPES.length; i++) {
            LAYER_SLOTS[i] = TerrainRegions.layerIndex(LAYER_TYPES[i]);
        }
    }
    /** Of the game's sections, whichever class it has them in. */
    @SuppressWarnings("unchecked")
    private static final ObjectArrayList<Object>[] SECTIONS = new ObjectArrayList[LAYER_TYPES.length];
    private static final ObjectArrayList<Object> translucentScratch = new ObjectArrayList<>();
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
        translucentScratch.clear();
        changed();
        for (ObjectArrayList<Object> list : SECTIONS) {
            if (list != null) {
                list.clear();
            }
        }
    }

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
        TerrainRegions.update();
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
        TerrainRegions view = TerrainRegions.current();
        if (view != null) {
            listRegional(visible, view);
        } else {
            listPlain(visible);
        }
        source = visible;
        sourceSize = visible.size();
    }

    private static void listPlain(ObjectArrayList<?> visible) {
        RenderType[] types = LAYER_TYPES;
        for (int i = 0, n = visible.size(); i < n; i++) {
            Object section = visible.get(i);
            //? >=1.20.2 {
            CompiledSection compiled = ((RenderSection) section).getCompiled();
            //?} else
            /*CompiledChunk compiled = ((SectionContent) section).tessera$compiled();*/
            for (int at = 0; at < types.length; at++) {
                if (!compiled.isEmpty(types[at])) {
                    SECTIONS[at].add(section);
                }
            }
        }
    }

    private static void listRegional(ObjectArrayList<?> visible, TerrainRegions view) {
        view.clearCommands();
        snapshot.clear();
        snapshot.addAll(visible);
        translucentScratch.clear();
        RenderType[] types = LAYER_TYPES;
        int[] slots = LAYER_SLOTS;
        boolean skipEmpty = !LayerShader.RENAMED;
        for (int i = 0, n = visible.size(); i < n; i++) {
            Object section = visible.get(i);
            //? >=1.20.2 {
            CompiledSection compiled = ((RenderSection) section).getCompiled();
            RegionSection place = (RegionSection) section;
            //?} else {
            /*CompiledChunk compiled = ((SectionContent) section).tessera$compiled();
            RegionSection place = ((SectionContent) section).tessera$section();
            *///?}
            int sectionIndex = place.tessera$indexIn(view.sections);
            if (sectionIndex >= 0) {
                view.include(sectionIndex);
            }
            if (skipEmpty && compiled.hasNoRenderableLayers()) {
                continue;
            }
            for (int at = 0; at < types.length; at++) {
                if (!compiled.isEmpty(types[at])) {
                    if (at == TRANSLUCENT_INDEX) {
                        translucentScratch.add(section);
                        continue;
                    }
                    int slot = slots[at];
                    if (slot >= 0 && sectionIndex >= 0 && view.add(sectionIndex, slot)) {
                        continue;
                    }
                    SECTIONS[at].add(section);
                }
            }
        }
        if (!translucentScratch.isEmpty()) {
            // Vanilla draws translucent sections from the last entry back; add in that same order inside each region.
            for (int i = translucentScratch.size() - 1; i >= 0; i--) {
                Object section = translucentScratch.get(i);
                //? >=1.20.2 {
                RegionSection place = (RegionSection) section;
                //?} else
                /*RegionSection place = ((SectionContent) section).tessera$section();*/
                view.addTranslucent(place.tessera$indexIn(view.sections), place, section);
            }
            if (!view.hasRegionalTranslucent() && TRANSLUCENT_INDEX >= 0) {
                SECTIONS[TRANSLUCENT_INDEX].addAll(translucentScratch);
            }
            translucentScratch.clear();
        }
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
