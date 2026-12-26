package net.bichal.mods.tessera.mixin;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.bichal.mods.tessera.mesh.BiomeBlender;
import net.bichal.mods.tessera.mesh.FastTintCache;
import net.bichal.mods.tessera.mesh.TintChunkData;
import net.minecraft.client.color.block.BlockTintCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ColorResolver;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * {@code fasterWorld}: caches the last Y layer per thread (avoiding the read-write lock on every tinted block)
 * and fills missing 16x16 layers at once with {@link BiomeBlender}, while keeping vanilla's chunk cache and
 * invalidation untouched.
 */
@Mixin(BlockTintCache.class)
public abstract class BlockTintCacheMixin implements FastTintCache {

    @Shadow
    @Final
    private Long2ObjectLinkedOpenHashMap<?> cache;

    @Shadow
    @Final
    private ReentrantReadWriteLock lock;

    @Shadow
    public abstract int getColor(BlockPos pos);

    @Unique
    private final ThreadLocal<BiomeBlender.LayerCursor> tessera$cursor = ThreadLocal.withInitial(BiomeBlender.LayerCursor::new);

    @Unique
    private TintChunkData tessera$peekChunk(int chunkX, int chunkZ) {
        //? >=26.1 {
        /*long key = ChunkPos.pack(chunkX, chunkZ);*/
        //?} else {
        long key = ChunkPos.asLong(chunkX, chunkZ);
        //?}
        this.lock.readLock().lock();
        try {
            return (TintChunkData) this.cache.get(key);
        } finally {
            this.lock.readLock().unlock();
        }
    }

    @Override
    public int tessera$getColor(BlockPos pos, ClientLevel level, ColorResolver resolver) {
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        int cx = x >> 4;
        int cz = z >> 4;
        BiomeBlender.LayerCursor cursor = this.tessera$cursor.get();
        TintChunkData data = cursor.data;
        if (data == null || cursor.chunkX != cx || cursor.chunkZ != cz || data.tessera$isInvalidated()) {
            data = tessera$peekChunk(cx, cz);
            if (data == null || data.tessera$isInvalidated()) {
                // Let the game create and evict chunks. The next miss can fill the rest of this layer.
                return this.getColor(pos);
            }
            cursor.chunkX = cx;
            cursor.chunkZ = cz;
            cursor.data = data;
            cursor.layer = data.tessera$getLayer(y);
            cursor.y = y;
        } else if (cursor.y != y) {
            cursor.layer = data.tessera$getLayer(y);
            cursor.y = y;
        }

        int[] layer = cursor.layer;
        int index = (z & 15) << 4 | (x & 15);
        int cached = BiomeBlender.cached(layer, index);
        if (cached != -1) {
            return cached;
        }
        // The cursor belongs to this thread, but other workers can miss in the same layer.
        int color = BiomeBlender.fillAndGet(level, resolver, pos, layer);
        return data.tessera$isInvalidated() ? getColor(pos) : color;
    }
}
