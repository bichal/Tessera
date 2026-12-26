package net.bichal.mods.tessera.world;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
//? >=1.20.2 {
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
//?} else
/*import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher.RenderChunk;*/

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * In every frame the game goes through all the sections in view twice: for those it has to build again, nearly always none, and
 * for those with block entities, which are few. Here they are looked for again only when a section has changed or the view has. The
 * game still asks each of those found, in its own order. Render thread, but for what tells of a change.
 */
public final class KnownSections {

    private static final KnownSections TO_BUILD = new KnownSections(true), WITH_BLOCK_ENTITIES = new KnownSections(false);

    private final AtomicInteger changes = new AtomicInteger();
    /** Whether those found stop being wanted without anything telling of it. */
    private final boolean passing;
    private int seen;
    /** The sections in view when they were last looked through. */
    private Object[] view = new Object[0];
    private int size;
    /** Never changed once handed to the game, which may be going through it when it asks again. */
    private ObjectArrayList<Object> found = new ObjectArrayList<>();

    KnownSections(boolean passing) {
        this.passing = passing;
    }

    /** A section has to be built again. Any thread. */
    public static void marked() {
        TO_BUILD.changed();
    }

    /** A section has been built. Any thread. */
    public static void built() {
        WITH_BLOCK_ENTITIES.changed();
    }

    void changed() {
        changes.getAndIncrement();
    }

    //? <26.4 {
    public static <S> ObjectArrayList<S> toBuild(ObjectArrayList<S> visible) {
        return !WorldDrawing.on() ? visible : TO_BUILD.in(visible, KnownSections::isMarked);
    }

    private static boolean isMarked(Object section) {
        //? >=1.20.2 {
        return ((RenderSection) section).isDirty();
        //?} else
        /*return ((RenderChunk) ((SectionContent) section).tessera$section()).isDirty();*/
    }
    //?} else {
    /*/^* @param marked asks what keeps the marks, which are no longer in the sections ^/
    public static <S> ObjectArrayList<S> toBuild(ObjectArrayList<S> visible, Predicate<S> marked) {
        return !WorldDrawing.on() ? visible : TO_BUILD.in(visible, marked);
    }
    *///?}

    public static <S> ObjectArrayList<S> withBlockEntities(ObjectArrayList<S> visible) {
        return !WorldDrawing.on() ? visible : WITH_BLOCK_ENTITIES.in(visible, KnownSections::hasBlockEntities);
    }

    private static boolean hasBlockEntities(Object section) {
        //? >=1.21.10 {
        /*return !((RenderSection) section).getSectionMesh().getRenderableBlockEntities().isEmpty();
        *///?} elif >=1.20.2 {
        return !((RenderSection) section).getCompiled().getRenderableBlockEntities().isEmpty();
        //?} else
        /*return !((SectionContent) section).tessera$compiled().getRenderableBlockEntities().isEmpty();*/
    }

    /** Keeps no section of a world that is left. */
    public static void clear() {
        for (KnownSections kept : new KnownSections[]{TO_BUILD, WITH_BLOCK_ENTITIES}) {
            kept.view = new Object[0];
            kept.size = 0;
            kept.found = new ObjectArrayList<>();
        }
    }

    @SuppressWarnings("unchecked")
    <S> ObjectArrayList<S> in(ObjectArrayList<S> visible, Predicate<S> wanted) {
        // Before looking, so that a change made meanwhile has them looked for again.
        int now = changes.get();
        // In 1.21.5 nothing tells of a section built.
        if (now == 0) {
            return visible;
        }
        if (now != seen || !same(visible)) {
            seen = now;
            size = visible.size();
            view = visible.toArray(view.length < size ? new Object[size + size / 4] : view);
            Arrays.fill(view, size, view.length, null);
            found = (ObjectArrayList<Object>) those(visible, wanted);
        } else if (passing && !found.isEmpty()) {
            // Most have been sent to be built since.
            found = (ObjectArrayList<Object>) those((ObjectArrayList<S>) found, wanted);
        }
        return (ObjectArrayList<S>) found;
    }

    private static <S> ObjectArrayList<S> those(ObjectArrayList<S> sections, Predicate<S> wanted) {
        ObjectArrayList<S> those = new ObjectArrayList<>();
        for (int i = 0, n = sections.size(); i < n; i++) {
            S section = sections.get(i);
            if (wanted.test(section)) {
                those.add(section);
            }
        }
        return those;
    }

    private boolean same(ObjectArrayList<?> visible) {
        int count = visible.size();
        if (count != size) {
            return false;
        }
        for (int i = 0; i < count; i++) {
            if (visible.get(i) != view[i]) {
                return false;
            }
        }
        return true;
    }
}
