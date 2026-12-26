//? >=26.4 {
/*package net.bichal.mods.tessera.world;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.DynamicGpuData.ChunkSectionInfo;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

// Keep only the CPU lists. The game writes the current camera transform and allocates fresh dynamic slices every frame.
public final class TerrainDraws {

    private static final AtomicLong ALLOCATIONS = new AtomicLong();
    private long seen;
    private SectionRenderDispatcher owner;
    private boolean ordered;
    private double fade;
    private RenderSection[] sections = new RenderSection[0];
    private SectionMesh[] meshes = new SectionMesh[0];
    private long[] positions = new long[0];
    private int count;
    private List<ChunkSectionInfo> infos;
    private Map<ChunkSectionLayer, List<?>> groups;
    private int maxIndices;

    public static void buffersChanged() {
        ALLOCATIONS.incrementAndGet();
    }

    public int extract(LevelRenderer renderer, SectionRenderDispatcher dispatcher, ObjectArrayList<RenderSection> visible,
                       boolean ordered, double fade, List<ChunkSectionInfo> infos, Map<ChunkSectionLayer, List<?>> groups,
                       Operation<Integer> original) {
        // The lock is reentrant. No upload may move a buffer between checking its revision and reading the groups.
        dispatcher.lock();
        try {
            long revision = ALLOCATIONS.get();
            if (owner == dispatcher && seen == revision && this.ordered == ordered && this.fade == fade && same(visible)) {
                infos.addAll(this.infos);
                groups.putAll(this.groups);
                return maxIndices;
            }

            owner = null;
            snapshot(visible);
            int largest = original.call(renderer, ordered, infos, groups);
            for (int i = 0; i < infos.size(); i++) {
                if (infos.get(i).visibility() != 1.0F) {
                    return largest;
                }
            }
            this.infos = infos;
            this.groups = groups;
            this.ordered = ordered;
            this.fade = fade;
            maxIndices = largest;
            seen = revision;
            owner = dispatcher;
            return largest;
        } finally {
            dispatcher.unlock();
        }
    }

    private boolean same(ObjectArrayList<RenderSection> visible) {
        if (count != visible.size()) {
            return false;
        }
        for (int i = 0; i < count; i++) {
            RenderSection section = visible.get(i);
            if (section != sections[i] || section.getSectionMesh() != meshes[i] || section.getSectionNode() != positions[i]) {
                return false;
            }
        }
        return true;
    }

    private void snapshot(ObjectArrayList<RenderSection> visible) {
        int size = visible.size();
        if (size > sections.length) {
            int capacity = size + size / 4;
            sections = new RenderSection[capacity];
            meshes = new SectionMesh[capacity];
            positions = new long[capacity];
        } else if (size < count) {
            Arrays.fill(sections, size, count, null);
            Arrays.fill(meshes, size, count, null);
        }
        count = size;
        for (int i = 0; i < size; i++) {
            RenderSection section = visible.get(i);
            sections[i] = section;
            meshes[i] = section.getSectionMesh();
            positions[i] = section.getSectionNode();
        }
    }
}
*///?}
