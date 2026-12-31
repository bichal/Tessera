//? if =1.21.1 {
package net.bichal.mods.tessera.atlas;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Page zero is writable. Static pages have identical dimensions and occupy successive array layers. */
public record PageLayout(int side, int columns, int rows, int layers, List<Place> places) {
    public record Image(String name, int width, int height, boolean live) {}
    public record Place(Image image, int page, int x, int y) {}

    public static PageLayout pack(List<Image> images, int side, int mip) {
        int mask = (1 << mip) - 1;
        var sorted = new ArrayList<>(images);
        sorted.sort(Comparator.comparing(Image::live).reversed()
                .thenComparing(Comparator.comparingInt(Image::height).reversed())
                .thenComparing(Comparator.comparingInt(Image::width).reversed()).thenComparing(Image::name));
        int page = 0, x = 0, y = 0, shelf = 0;
        var places = new ArrayList<Place>(images.size());
        for (Image image : sorted) {
            int width = (image.width + mask) & ~mask;
            int height = (image.height + mask) & ~mask;
            if (width > side || height > side) {
                throw new IllegalArgumentException("Sprite exceeds page size: " + image.name);
            }
            if (x + width > side) {
                x = 0;
                y += shelf;
                shelf = 0;
            }
            if (image.live && y + height > side - 16) {
                throw new IllegalStateException("Writable atlas page exhausted at " + image.name);
            }
            if (!image.live && (page == 0 || y + height > side)) {
                page++;
                x = y = shelf = 0;
            }
            places.add(new Place(image, page, x, y));
            shelf = Math.max(shelf, height);
            x += width;
        }
        int columns = (int) Math.ceil(Math.sqrt(page + 1));
        return new PageLayout(side, columns, page / columns + 1, page, List.copyOf(places));
    }
}
//?}
