package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? <1.21.10 {
import net.bichal.mods.tessera.frame.FrameSpeed;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
//? >=1.21 {
import net.bichal.mods.tessera.frame.DebugLinesCache;
//?}
//?}

/**
 * {@code fasterFrames}: caches measured widths and baked text vertices per F3 row so unchanged lines are replayed in
 * bulk instead of re-measured twice and re-decomposed every frame.
 */
//? <1.21.10 {
@Mixin(DebugScreenOverlay.class)
//?} else {
/*
@Pseudo
@Mixin(targets = "net.minecraft.client.gui.components.DebugScreenOverlay")
*///?}
public abstract class DebugLinesMixin {

    //? >=1.21 && <1.21.10 {
    @Shadow @Final private Font font;
    @Unique private DebugLinesCache tessera$linesCache;

    @Inject(method = "renderLines", at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$renderCachedLines(GuiGraphics guiGraphics, List<String> lines, boolean leftSide, CallbackInfo ci) {
        if (!FrameSpeed.debug || !FrameSpeed.gui) {
            if (tessera$linesCache != null) {
                tessera$linesCache.clear();
            }
            return;
        }
        DebugLinesCache cache = tessera$linesCache;
        if (cache == null) {
            cache = tessera$linesCache = new DebugLinesCache();
        }
        if (cache.renderLines(guiGraphics, ((GuiGraphicsAccessor) guiGraphics).tessera$managed(), font, lines, leftSide)) {
            ci.cancel();
        }
    }

    @Inject(method = "reset", at = @At("HEAD"), require = 0)
    private void tessera$clearLinesCache(CallbackInfo ci) {
        if (tessera$linesCache != null) {
            tessera$linesCache.clear();
        }
    }
    //?} else if <1.21 {
    /*@Shadow @Final private Font font;
    @Unique private int[] tessera$widths = new int[64];

    @Inject(method = "renderLines", at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$singleWidthPass(GuiGraphics guiGraphics, List<String> lines, boolean leftSide, CallbackInfo ci) {
        if (!FrameSpeed.debug) {
            return;
        }
        int count = lines.size();
        if (tessera$widths.length < count) {
            tessera$widths = new int[Math.max(count, tessera$widths.length * 2)];
        }
        int guiWidth = guiGraphics.guiWidth();
        for (int j = 0; j < count; j++) {
            String s = lines.get(j);
            if (s != null && !s.isEmpty()) {
                int w = font.width(s);
                tessera$widths[j] = w;
                int x = leftSide ? 2 : guiWidth - 2 - w;
                int y = 2 + 9 * j;
                guiGraphics.fill(x - 1, y - 1, x + w + 1, y + 8, -1873784752);
            } else {
                tessera$widths[j] = -1;
            }
        }
        for (int j = 0; j < count; j++) {
            int w = tessera$widths[j];
            if (w >= 0) {
                int x = leftSide ? 2 : guiWidth - 2 - w;
                int y = 2 + 9 * j;
                guiGraphics.drawString(font, lines.get(j), x, y, 14737632, false);
            }
        }
        ci.cancel();
    }
    *///?}
}
