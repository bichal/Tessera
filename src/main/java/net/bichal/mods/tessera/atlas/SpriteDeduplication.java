package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Locale;
import java.util.Set;

/** One reload's physical layout. The game keeps its complete map of logical sprites. */
public record SpriteDeduplication(int originalWidth, int originalHeight, int width, int height, Set<String> aliases) {
    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/Deduplication");

    public interface Carrier {
        void tessera$setLayout(SpriteDeduplication layout);
        SpriteDeduplication tessera$layout();
    }

    public static SpriteDeduplication of(SpriteLoader.Preparations preparations) {
        return (Object) preparations instanceof Carrier carrier ? carrier.tessera$layout() : null;
    }

    /** Only one writer per region, including for parallel assembly, native encoding and streaming. */
    public Collection<TextureAtlasSprite> physical(Collection<TextureAtlasSprite> sprites) {
        return sprites.stream().filter(sprite -> !aliases.contains(sprite.contents().name().toString())).toList();
    }

    long saved(Target format, int first, int last) {
        long bytes = 0;
        for (int level = first; level <= last; level++) {
            bytes += bytes(format, originalWidth, originalHeight, level) - bytes(format, width, height, level);
        }
        return bytes;
    }

    private static long bytes(Target format, int width, int height, int level) {
        int w = Math.max(1, width >> level);
        int h = Math.max(1, height >> level);
        return format == null ? 4L * w * h : format.levelBytes(w, h);
    }

    public void report(String atlas, Target format, int first, int last) {
        long bytes = saved(format, first, last);
        LOGGER.info("{}: {} aliases, {}x{} -> {}x{}, {} levels {}..{}, dedupe saved {} bytes ({} MiB).",
                atlas, aliases.size(), originalWidth, originalHeight, width, height,
                format == null ? "initial RGBA8" : format, first, last, bytes,
                String.format(Locale.ROOT, "%.2f", bytes / 1048576.0));
    }
}
