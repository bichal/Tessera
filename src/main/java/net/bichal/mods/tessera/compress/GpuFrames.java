package net.bichal.mods.tessera.compress;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.gpu.GpuBlocks;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The images of some animated sprites, with every frame, in one texture on the GPU: each sprite's image goes in
 * as the game has it, so sending one is a call per mip level and nothing is rearranged. Render thread.
 */
final class GpuFrames {

    private static final int WIDTH = 4096;
    /** A pack whose animations take more than this is left to the CPU's way, which can keep them in RAM. */
    private static final long MAX_BYTES = 512L << 20;

    /**
     * An animated sprite.
     *
     * @param imageX      where its image is in the texture, at level 0
     * @param columns     frames in a row of its image
     * @param frames      the ones its animation uses, in order
     * @param imageWidth  of the whole image
     * @param timeline    its sequence, or null when that is not known
     */
    record Place(TextureAtlasSprite sprite, int padding, int imageX, int imageY, int imageWidth, int imageHeight,
                 int columns, int[] frames, AnimationReader.Timeline timeline) {

        /** Whether it shows frames blended with the next one. */
        boolean blended() {
            return timeline == null || timeline.interpolated();
        }

        SpriteContents contents() {
            return sprite.contents();
        }

        /** Its size in the atlas. */
        int width() {
            return sprite.contents().width() + 2 * padding;
        }

        int height() {
            return sprite.contents().height() + 2 * padding;
        }

        /** Where a frame is in the texture, at a mip level of the game's. */
        int x(int frame, int level) {
            return (imageX >> level) + (frame % columns * sprite.contents().width() >> level);
        }

        int y(int frame, int level) {
            return (imageY >> level) + (frame / columns * sprite.contents().height() >> level);
        }
    }

    final List<Place> places;
    /** The game's mip levels it has: {@code firstLevel} is the texture's own level 0. */
    final int firstLevel, lastLevel;
    final int texture;
    private final int width, height;
    private int sent;

    private GpuFrames(List<Place> places, int width, int height, int firstLevel, int lastLevel) {
        this.places = places;
        this.width = width;
        this.height = height;
        this.firstLevel = firstLevel;
        this.lastLevel = lastLevel;
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        this.texture = GpuBlocks.rgbaTexture(width >> firstLevel, height >> firstLevel, lastLevel - firstLevel + 1);
    }

    /**
     * Room for the images of the animated ones of {@code sprites}, to be sent by {@link #send}; null when one of
     * them cannot be read, or there is not enough of it.
     *
     * @param levels    the atlas's mip levels after the first
     * @param timelines the sequence of each sprite's animation
     */
    static GpuFrames of(Collection<TextureAtlasSprite> sprites, int levels,
                        Function<SpriteContents, AnimationReader.Timeline> timelines) {
        List<Place> animated = new ArrayList<>();
        for (TextureAtlasSprite sprite : sprites) {
            SpriteContents contents = sprite.contents();
            if (!GameSprites.isAnimated(contents)) {
                continue;
            }
            NativeImage[] images = contents.byMipLevel;
            if (images.length <= levels) {
                return null;
            }
            for (int level = 0; level <= levels; level++) {
                if (GameSprites.texels(images[level]) == 0L) {
                    return null;
                }
            }
            int[] frames = Arrays.stream(GameSprites.uniqueFrames(contents)).sorted().distinct().toArray();
            int columns = Math.max(1, images[0].getWidth() / contents.width());
            if ((frames[frames.length - 1] / columns + 1) * contents.height() > images[0].getHeight()) {
                return null;
            }
            animated.add(new Place(sprite, GameSprites.padding(sprite), 0, 0, images[0].getWidth(), images[0].getHeight(),
                    columns, frames, timelines.apply(contents)));
        }
        return packed(animated, 0, levels);
    }

    /** Gives every image a place, the tallest first, side by side. */
    private static GpuFrames packed(List<Place> places, int firstLevel, int lastLevel) {
        if (places.isEmpty()) {
            return null;
        }
        List<Place> order = new ArrayList<>(places);
        order.sort(Comparator.<Place>comparingInt(place -> -place.imageHeight())
                .thenComparing(place -> place.contents().name().toString()));
        int grid = 1 << lastLevel, wide = WIDTH;
        for (Place place : order) {
            wide = Math.max(wide, align(place.imageWidth(), grid));
        }
        List<Place> placed = new ArrayList<>();
        int x = 0, y = 0, row = 0;
        for (Place place : order) {
            if (x + place.imageWidth() > wide) {
                x = 0;
                y += row;
                row = 0;
            }
            placed.add(new Place(place.sprite(), place.padding(), x, y, place.imageWidth(), place.imageHeight(),
                    place.columns(), place.frames(), place.timeline()));
            x += align(place.imageWidth(), grid);
            row = Math.max(row, align(place.imageHeight(), grid));
        }
        int high = y + row;
        if (Math.max(wide, high) >> firstLevel > GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE)
                || (long) (wide >> firstLevel) * (high >> firstLevel) * 4 > MAX_BYTES) {
            return null;
        }
        return new GpuFrames(List.copyOf(placed), wide, high, firstLevel, lastLevel);
    }

    private static int align(int value, int unit) {
        return (value + unit - 1) / unit * unit;
    }

    /** Sends some of the images, about that many texels; true once all of them are there. */
    boolean send(int texels) {
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        while (sent < places.size() && texels > 0) {
            Place place = places.get(sent++);
            NativeImage[] images = place.contents().byMipLevel;
            for (int level = firstLevel; level <= lastLevel; level++) {
                if (GameSprites.texels(images[level]) == 0L) {
                    throw new GpuPipeline.Unsuitable("The image of " + place.contents().name() + " was closed");
                }
                int w = images[level].getWidth(), h = images[level].getHeight();
                GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, level - firstLevel, place.imageX() >> level, place.imageY() >> level,
                        w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, GameSprites.texels(images[level]));
                texels -= w * h;
            }
        }
        return sent == places.size();
    }

    /** Some of the sprites and mip levels, copied on the GPU into a texture of their own; null for none. */
    GpuFrames part(Predicate<Place> which, int first, int last) {
        GpuFrames part = first > last ? null : packed(places.stream().filter(which).toList(), first, last);
        if (part == null) {
            return null;
        }
        Map<TextureAtlasSprite, Place> here = new IdentityHashMap<>();
        places.forEach(place -> here.put(place.sprite(), place));
        for (int level = first; level <= last; level++) {
            GpuBlocks.drawTo(texture, level - firstLevel, 1, 1); // to read from it
            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, part.texture);
            for (Place to : part.places) {
                Place from = here.get(to.sprite());
                GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, level - first, to.imageX() >> level, to.imageY() >> level,
                        from.imageX() >> level, from.imageY() >> level,
                        Math.max(1, to.imageWidth() >> level), Math.max(1, to.imageHeight() >> level));
            }
        }
        part.sent = part.places.size();
        return part;
    }

    int levels() {
        return lastLevel - firstLevel + 1;
    }

    long bytes() {
        long total = 0;
        for (int level = firstLevel; level <= lastLevel; level++) {
            total += 4L * (width >> level) * (height >> level);
        }
        return total;
    }

    void release() {
        GpuBlocks.detach();
        GL11.glDeleteTextures(texture);
    }
}
