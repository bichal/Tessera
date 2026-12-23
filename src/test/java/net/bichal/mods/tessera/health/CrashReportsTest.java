package net.bichal.mods.tessera.health;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CrashReportsTest {

    @Test
    void aStackInTesseraSaysWhichModule() {
        assertEquals(Module.STREAMING, CrashReports.blame("""
                ---- Minecraft Crash Report ----
                Description: Rendering overlay

                java.lang.NullPointerException: x
                \tat java.base/java.util.Objects.requireNonNull(Objects.java:233)
                \tat TRANSFORMER/tessera@0.5.0/net.bichal.mods.tessera.compress.AtlasStreaming$Streamed.tick(AtlasStreaming.java:400)
                \tat TRANSFORMER/tessera@0.5.0/net.bichal.mods.tessera.Tessera.onClientTick(Tessera.java:90)
                """));
    }

    @Test
    void theCauseCountsAsWell() {
        String wrapper = "\tat net.minecraft.Whatever.run(Whatever.java:1)\n".repeat(20);
        assertEquals(Module.MIPMAPS, CrashReports.blame("\nDescription: Loading\n\nReportedException: x\n" + wrapper
                + "Caused by: java.lang.ArithmeticException\n\tat net.bichal.mods.tessera.atlas.SpriteMips.halve(SpriteMips.java:210)\n"));
    }

    @Test
    void aDriversCrashSaysWhoCalledIt() {
        assertEquals(Module.GPU, CrashReports.blame("""
                # A fatal error has been detected by the Java Runtime Environment:
                Native frames: (J=compiled Java code)
                C  [libGLX_nvidia.so.0+0xb1c2]
                C  [libGLX_nvidia.so.0+0xc1c2]

                Java frames: (J=compiled Java code, j=interpreted, Vv=VM code)
                j  org.lwjgl.opengl.GL43C.glDispatchCompute(III)V+0
                j  net.bichal.mods.tessera.compress.gpu.GpuBlocks.draw(I)V+12 tessera@0.5.0
                j  net.bichal.mods.tessera.compress.GpuAtlasTask.advance(I)Z+40 tessera@0.5.0
                """));
    }

    @Test
    void anotherModsCrashIsNotOurs() {
        String far = "\tat net.example.mod.Thing.run(Thing.java:1)\n".repeat(12);
        assertNull(CrashReports.blame("\nDescription: Ticking\n\njava.lang.RuntimeException: x\n" + far
                + "\tat net.bichal.mods.tessera.compress.LooseTextures.tick(LooseTextures.java:1)\n"));
        assertNull(CrashReports.blame("\nDescription: Ticking\n\nx\n\tat net.example.mod.Thing.run(Thing.java:1)\n\nA detailed walkthrough of the error\n"
                + "\tat net.bichal.mods.tessera.compress.LooseTextures.tick(LooseTextures.java:1)\n"));
    }

    @Test
    void aNestedClassIsItsOuterOnes() {
        assertEquals(Module.LOOSE_TEXTURES, Module.owner("LooseTextures$Job"));
        assertNull(Module.owner("TesseraCompat"));
    }
}
