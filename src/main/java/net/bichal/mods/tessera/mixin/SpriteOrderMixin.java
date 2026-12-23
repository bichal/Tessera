package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.atlas.SpriteOrder;
import net.bichal.mods.tessera.config.Config;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.Stitcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code arrangeAtlases}: hands the places the stitcher found to the sprites in another order ({@link SpriteOrder}).
 * Only here, where they are read: {@code stitch} is the game's or another mod's. Applied before other mixins, one of
 * which (ModernFix's) answers with places of its own.
 */
@Mixin(value = Stitcher.class, priority = 500)
public abstract class SpriteOrderMixin<T extends Stitcher.Entry> {

    @Shadow
    @Final
    private int mipLevel;

    @Shadow
    public abstract void gatherSprites(Stitcher.SpriteLoader<T> loader);

    @Unique
    private boolean tessera$gathering;
    /** Worked out once: the places are asked for more than once. */
    @Unique
    private int[] tessera$order;

    @Inject(method = "gatherSprites", at = @At("HEAD"), cancellable = true)
    private void tessera$arrange(Stitcher.SpriteLoader<T> loader, CallbackInfo ci) {
        // Once arranged it stays so: the places are asked for more than once.
        if (tessera$gathering || tessera$order == null && (mipLevel < 1 || !Config.get(Config.ARRANGE_ATLASES)
                || Config.get(Config.DISABLE_NATIVE_COMPRESSION))) {
            return;
        }
        List<T> sprites = new ArrayList<>();
        List<int[]> places = new ArrayList<>();
        tessera$gathering = true;
        try {
            //? >=1.21.11 {
            /*gatherSprites((sprite, x, y, padding) -> {
                sprites.add(sprite);
                places.add(new int[]{x, y, padding});
            });
            *///?} else {
            gatherSprites((sprite, x, y) -> {
                sprites.add(sprite);
                places.add(new int[]{x, y, 0});
            });
            //?}
        } finally {
            tessera$gathering = false;
        }
        if (tessera$order == null || tessera$order.length != sprites.size()) {
            List<SpriteOrder.Placed> placed = new ArrayList<>(sprites.size());
            for (int i = 0; i < sprites.size(); i++) {
                if (!(sprites.get(i) instanceof SpriteContents contents)) {
                    return;
                }
                placed.add(new SpriteOrder.Placed(contents, places.get(i)[0], places.get(i)[1], places.get(i)[2]));
            }
            tessera$order = Health.<int[]>guard(Module.LAYOUT, () -> SpriteOrder.checked(placed), null);
            if (tessera$order == null) {
                return;
            }
        }
        for (int i = 0; i < sprites.size(); i++) {
            int[] place = places.get(tessera$order[i]);
            //? >=1.21.11 {
            /*loader.load(sprites.get(i), place[0], place[1], place[2]);
            *///?} else
            loader.load(sprites.get(i), place[0], place[1]);
        }
        ci.cancel();
    }
}
