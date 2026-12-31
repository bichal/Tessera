package net.bichal.mods.tessera.mixin;

//? if =1.21.1 {
import net.bichal.mods.tessera.atlas.PagedBlocks;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;
//?}
import net.bichal.mods.tessera.atlas.AtlasFormats;
import net.bichal.mods.tessera.atlas.SpriteDeduplication;
import net.bichal.mods.tessera.atlas.AtlasPolicy;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.compress.AtlasStreaming;
import net.bichal.mods.tessera.compress.CompressedAnimationUploader;
import net.bichal.mods.tessera.compress.CompressedAtlases;
import net.bichal.mods.tessera.compress.InPlaceAtlasCompressor;
import net.bichal.mods.tessera.compress.LooseTextures;
import net.bichal.mods.tessera.compress.SpriteImages;
import net.bichal.mods.tessera.compress.TextureFiltering;
import net.bichal.mods.tessera.gui.DebugOverlay;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.selftest.TesseraSelfTest;
import net.bichal.mods.tessera.util.TesseraLogs;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

//? >=1.21.10 && <26.4 {
/*import net.bichal.mods.tessera.compress.AtlasDump;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.Coerce;

import java.nio.file.Path;
import java.util.Map;
*///?}

/**
 * Compresses an atlas in place, right after vanilla's own {@code upload()}: the same atlas object,
 * every {@code BakedQuad}, UV and vertex byte untouched. {@link InPlaceAtlasCompressor}
 * re-assembles the atlas's already placed pixels, or has the GPU read them. With OpenGL the blocks go into the same
 * texture, with {@code glCompressedTexImage2D}, which gives it another storage format. With Vulkan, where an image keeps
 * its format, the atlas gets another image in place of the one the game made.
 *
 * <p>Static atlases are compressed with the smallest format their content allows (see
 * {@link AtlasFormats}). Atlases with animated sprites (the block atlas) are compressed too: every
 * animation frame is encoded once and written as compressed blocks by
 * {@link CompressedAnimationUploader}, frames up to 1.21.10 arriving through
 * {@code SpriteContents.upload} (see {@link SpriteContentsUploadMixin}), from 1.21.11 replacing
 * vanilla's GPU passes into the atlas. With Kerria installed, which writes those frames as RGBA8888,
 * they are left as vanilla uploaded them (see {@link AtlasPolicy#mayCompressAnimated}).
 */
@Mixin(TextureAtlas.class)
public abstract class TextureAtlasUploadMixin {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/InPlaceAtlasCompressor");

    @Inject(method = "<init>", at = @At("TAIL"))
    private void tessera$created(CallbackInfo ci) {
        Health.guard(Module.SHADERS, AtlasShaders::prepare);
        Health.guard(Module.VRAM, VramBudgetEngine::warmUp); // it is asked for on other threads
    }

    /** The texture is about to be recreated as RGBA: until a new chain is uploaded, it is not compressed. */
    @Inject(method = "upload", at = @At("HEAD"))
    private void tessera$beforeUpload(SpriteLoader.Preparations preparations, CallbackInfo ci) {
        TextureAtlas atlas = (TextureAtlas) (Object) this;
        CompressedAtlases.unregister(atlas);
        Health.always(Module.ANIMATIONS, () -> CompressedAnimationUploader.unregister(atlas));
        Health.always(Module.SHADERS, () -> TextureFiltering.unregister(atlas));
        if (AtlasShaders.isBlocks(atlas.location().toString())) {
            //? if =1.21.1 {
            PagedBlocks.release();
            //?}
            Health.always(Module.STREAMING, AtlasStreaming::reloading);
            //? <1.21.10 {
            // The game makes the new one in the same texture, and leaves the level a streamed one began with.
            GlTextures.bindTexture(GlTextures.glId(atlas));
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL, 0);
            //?}
        }
        DebugOverlay.resetAtlas(atlas.location().toString());
        VramBudgetEngine.recordResident(atlas.location().toString(), -1);
        // Atlases are uploaded when resources are (re)loaded, and so is every other texture.
        Health.always(Module.LOOSE_TEXTURES, LooseTextures::invalidate);
        // A chain still being encoded for the previous texture must not land on this one.
        ++tessera$generation;
    }

    //? if =1.21.1 {
    @ModifyArgs(method = "upload", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/TextureUtil;prepareImage(IIII)V"))
    private void tessera$livePage(Args args, SpriteLoader.Preparations data) {
        if (PagedBlocks.active(data)) {
            args.set(2, PagedBlocks.SIDE);
            args.set(3, PagedBlocks.SIDE - 16);
        }
    }
    //?}

    @Inject(method = "upload", at = @At("RETURN"))
    private void tessera$compressInPlace(SpriteLoader.Preparations preparations, CallbackInfo ci) {
        TextureAtlas atlas = (TextureAtlas) (Object) this;
        //? if =1.21.1 {
        if (PagedBlocks.active(preparations)) {
            PagedBlocks.upload(preparations);
            Health.guard(Module.MEMORY, () -> SpriteImages.uploaded(atlas));
            return;
        }
        //?}
        TesseraLogs.detail(LOGGER, "Atlas {} stitched with {} sprites.", atlas.location(), preparations.regions().size());
        SpriteDeduplication layout = SpriteDeduplication.of(preparations);
        if (layout != null) {
            layout.report(atlas.location().toString(), null, 0, preparations.mipLevel());
        }
        Health.guard(Module.MEMORY, () -> SpriteImages.uploaded(atlas));
        Health.guard(Module.SHADERS, () -> TextureFiltering.register(atlas, preparations.regions().values(), preparations.width(),
                preparations.height(), preparations.mipLevel()));
        // Vanilla has already uploaded the RGBA atlas at this point; any failure
        // below must leave that upload intact instead of failing the reload.
        int generation = tessera$generation;
        Health.guard(Module.COMPRESSION, () -> InPlaceAtlasCompressor.compress(atlas, preparations, () -> generation == tessera$generation));
    }

    //? >=1.21.10 && <26.4 {
    /*@Shadow
    private static void dumpSpriteNames(Path folder, String name, Map<?, ?> sprites) {
        throw new AssertionError();
    }

    /^* F3+S: the game cannot read a compressed texture. ^/
    @Inject(method = "dumpContents", at = @At("HEAD"), cancellable = true)
    private void tessera$dump(@Coerce Object location, Path folder, CallbackInfo ci) {
        TextureAtlas atlas = (TextureAtlas) (Object) this;
        String name = atlas.location().toDebugFileName();
        if (AtlasDump.write(atlas, folder, name)) {
            dumpSpriteNames(folder, name, ((TextureAtlasAccessor) atlas).tessera$texturesByName());
            ci.cancel();
        }
    }
    *///?}

    //? >=1.21.11 {
    /*// Frames of a compressed atlas: drawn by Tessera instead of vanilla's GPU passes into it.
    @Inject(method = "uploadAnimationFrames", at = @At("HEAD"), cancellable = true)
    private void tessera$drawCompressedFrames(CallbackInfo ci) {
        TextureAtlas atlas = (TextureAtlas) (Object) this;
        // Not on any more: what is in the texture stays until it is loaded again, for the game cannot draw into it.
        if (Health.guard(Module.ANIMATIONS, () -> CompressedAnimationUploader.drawFrames(atlas, false), CompressedAnimationUploader.holds(atlas))) {
            ci.cancel();
        }
    }
    *///?} else {
    /** cycleAnimationFrames ticks every animated sprite; see SpriteContentsUploadMixin. */
    @Inject(method = "cycleAnimationFrames", at = @At("HEAD"))
    private void tessera$beginAnimationCycle(CallbackInfo ci) {
        TesseraSelfTest.beginAnimationCycle();
        Health.always(Module.ANIMATIONS, () -> CompressedAnimationUploader.beginAnimationCycle((TextureAtlas) (Object) this));
    }

    @Inject(method = "cycleAnimationFrames", at = @At("RETURN"))
    private void tessera$endAnimationCycle(CallbackInfo ci) {
        if (!Health.guard(Module.ANIMATIONS, CompressedAnimationUploader::endAnimationCycle)) {
            CompressedAnimationUploader.dropAnimationCycle();
        }
        TesseraSelfTest.endAnimationCycle();
    }
    //?}

    /** Bumped on every upload, on the render thread; compared there, and in the background to spare work. */
    @Unique
    private volatile int tessera$generation;
}
