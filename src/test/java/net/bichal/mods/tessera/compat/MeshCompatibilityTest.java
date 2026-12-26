//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.compat;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MeshCompatibilityTest {
    private static AnnotationNode merged(String owner) {
        AnnotationNode annotation = new AnnotationNode("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;");
        annotation.visit("mixin", owner);
        return annotation;
    }

    @Test
    void aSecondInjectorMustStillRun() {
        var ours = merged("net.bichal.mods.tessera.mixin.SectionCompilerMixin");
        assertFalse(MeshCompatibility.foreign(List.of(ours, merged("net.fabricmc.loader.impl.LoaderMixin"))));
        assertTrue(MeshCompatibility.foreign(List.of(ours, merged("example.flywheel.RenderBlockEntities"))));
        assertTrue(MeshCompatibility.foreign(List.of(merged("net.bichal.mods.tessera.mixinother.Hook"))));
        assertFalse(MeshCompatibility.foreign(List.of(ours, merged("malte0811.ferritecore.mixin.blockstatecache.BlockStateBaseMixin"))));
    }

    @Test
    void aReplacedCallCanHaveNoMixinAnnotation() {
        MethodNode method = new MethodNode();
        method.name = "compile";
        for (String name : List.of("renderLiquid", "renderBatched", "isSolidRender", "getSeed", "handleBlockEntity")) {
            method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/Test", name, "()V", false);
        }
        assertTrue(MeshCompatibility.intact(method));
        ((MethodInsnNode) method.instructions.getLast()).owner = "example/Renderer";
        assertFalse(MeshCompatibility.intact(method));
    }
}
//?}
