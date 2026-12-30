package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.atlas.SpriteDeduplication;
import net.minecraft.client.renderer.texture.SpriteLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Travel with the preparations, including through concurrent reloads and asynchronous compression. */
@Mixin(SpriteLoader.Preparations.class)
public abstract class SpriteLayoutMixin implements SpriteDeduplication.Carrier {
    @Unique
    private SpriteDeduplication tessera$deduplication;

    @Override
    public void tessera$setLayout(SpriteDeduplication layout) {
        tessera$deduplication = layout;
    }

    @Override
    public SpriteDeduplication tessera$layout() {
        return tessera$deduplication;
    }
}
