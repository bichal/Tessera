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
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.CompiledSection;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import org.lwjgl.opengl.ARBVertexAttribBinding;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;

import java.util.List;
//?}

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
    @SuppressWarnings("unchecked")
    private static final ObjectArrayList<RenderSection>[] SECTIONS = new ObjectArrayList[LAYERS.size()];
    /** What the lists were made of: null when they have to be made again. */
    private static ObjectArrayList<RenderSection> source;
    private static int sourceSize;
    private static RenderType layer;

    private static Boolean possible;
    private static int array;
    private static boolean bound;
    private static int indices;

    /** The sections in view, or what they are made of, may have changed. */
    public static void changed() {
        source = null;
    }

    public static void begin(RenderType type) {
        WorldDrawing.begin();
        layer = type;
        bound = false;
    }

    /** Leaves nothing of the last section in the array: a driver may take the next buffer of the same name for it. */
    public static void end() {
        if (bound) {
            ARBVertexAttribBinding.glBindVertexBuffer(0, 0, 0L, 0);
            bound = false;
        }
    }

    /** Those of the sections in view that have something in the layer being drawn, in the same order. */
    public static ObjectArrayList<RenderSection> drawn(ObjectArrayList<RenderSection> visible) {
        int index = WorldDrawing.on() ? LAYERS.indexOf(layer) : -1;
        if (index < 0) {
            return visible;
        }
        if (source != visible || sourceSize != visible.size()) {
            list(visible);
        }
        return SECTIONS[index];
    }

    private static void list(ObjectArrayList<RenderSection> visible) {
        for (int i = 0; i < SECTIONS.length; i++) {
            if (SECTIONS[i] == null) {
                SECTIONS[i] = new ObjectArrayList<>();
            }
            SECTIONS[i].clear();
        }
        for (int i = 0; i < visible.size(); i++) {
            RenderSection section = visible.get(i);
            CompiledSection compiled = section.getCompiled();
            for (int at = 0; at < SECTIONS.length; at++) {
                if (!compiled.isEmpty(LAYERS.get(at))) {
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
            bound = false;
            return false;
        }
        SectionBuffer names = (SectionBuffer) buffer;
        if (!names.tessera$known()) {
            buffer.bind();
            bound = false;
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
        int id = GlStateManager._glGenVertexArrays();
        GlStateManager._glBindVertexArray(id);
        List<VertexFormatElement> elements = format.getElements();
        for (int i = 0; i < elements.size(); i++) {
            VertexFormatElement element = elements.get(i);
            VertexFormatElement.Usage usage = element.usage();
            int type = element.type().glType(), offset = format.getOffset(element);
            GL20C.glEnableVertexAttribArray(i);
            ARBVertexAttribBinding.glVertexAttribBinding(i, 0);
            if (usage == VertexFormatElement.Usage.UV && element.type() != VertexFormatElement.Type.FLOAT) {
                ARBVertexAttribBinding.glVertexAttribIFormat(i, element.count(), type, offset);
            } else {
                boolean normalized = usage == VertexFormatElement.Usage.NORMAL || usage == VertexFormatElement.Usage.COLOR;
                ARBVertexAttribBinding.glVertexAttribFormat(i, element.count(), type, normalized, offset);
            }
        }
        return id;
    }
    //?}
}
