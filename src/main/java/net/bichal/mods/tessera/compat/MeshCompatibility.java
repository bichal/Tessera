//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.compat;

import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;

import java.lang.reflect.AnnotatedElement;
import java.util.List;

/** Inspect the transformed classes once. A class resource can still contain the bytes from before transformation. */
public final class MeshCompatibility {
    /** The loaders, and mods that keep blocks in less memory or answer the same questions faster: what is drawn stays the same. */
    private static final List<String> TRUSTED = List.of("net.bichal.mods.tessera.mixin.", "net.neoforged.fml.", "net.neoforged.neoforge.",
            "net.fabricmc.loader.", "malte0811.ferritecore.", "org.embeddedt.modernfix.", "net.caffeinemc.mods.lithium.",
            "me.jellysquid.mods.lithium.");

    private static volatile String conflict;

    private MeshCompatibility() {}

    public static String check(Class<?>... types) {
        for (Class<?> type : types) {
            if (merged(type.getDeclaredFields()) || merged(type.getDeclaredMethods())) {
                return type.getName();
            }
        }
        return conflict;
    }

    private static boolean merged(AnnotatedElement[] members) {
        for (AnnotatedElement member : members) {
            MixinMerged annotation = member.getDeclaredAnnotation(MixinMerged.class);
            if (annotation != null && !trusted(annotation.mixin())) {
                return true;
            }
        }
        return false;
    }

    static void inspect(ClassNode node) {
        if (conflict != null) {
            return;
        }
        for (var field : node.fields) {
            if (foreign(field.visibleAnnotations) || foreign(field.invisibleAnnotations)) {
                conflict = node.name + "." + field.name;
                return;
            }
        }
        for (MethodNode method : node.methods) {
            if (foreign(method.visibleAnnotations) || foreign(method.invisibleAnnotations) || !intact(method)) {
                conflict = node.name + "." + method.name;
                return;
            }
        }
    }

    static boolean foreign(List<AnnotationNode> annotations) {
        if (annotations != null) {
            for (AnnotationNode annotation : annotations) {
                if (annotation.desc.equals("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;")) {
                    int key = annotation.values == null ? -1 : annotation.values.indexOf("mixin");
                    if (key < 0 || key + 1 >= annotation.values.size() || !trusted(String.valueOf(annotation.values.get(key + 1)))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    static boolean trusted(String owner) {
        return TRUSTED.stream().anyMatch(owner::startsWith);
    }

    // NeoForge keeps delegating overloads. Check the body that does the work, including on intermediary Fabric.
    static boolean intact(MethodNode method) {
        return switch (method.name) {
            case "compile", "method_60904" -> calls(method, "compile", "method_60904")
                    || calls(method, "handleBlockEntity", "method_60902") && calls(method, "renderLiquid", "method_3352")
                    && calls(method, "renderBatched", "method_3355") && calls(method, "isSolidRender", "method_26216")
                    //? if neoforge
                    && calls(method, "getSeed", "method_26190")
                    ;
            case "renderBatched", "method_3355" -> calls(method, "renderBatched", "method_3355")
                    || calls(method, "tesselateBlock", "method_3374") && calls(method, "getSeed", "method_26190");
            case "tesselateBlock", "method_3374" -> calls(method, "tesselateBlock", "method_3374")
                    || calls(method, "tesselateWithAO", "method_3361") && calls(method, "tesselateWithoutAO", "method_3373");
            case "tesselateWithAO", "method_3361", "tesselateWithoutAO", "method_3373" ->
                    calls(method, method.name, method.name) || calls(method, "shouldRenderFace", "method_9607");
            case "renderModelFaceAO", "method_3363" -> calls(method, "calculate", "method_3388")
                    && calls(method, "putQuadData", "method_23073");
            case "renderModelFaceFlat", "method_3370" -> calls(method, "putQuadData", "method_23073");
            default -> true;
        };
    }

    private static boolean calls(MethodNode method, String name, String intermediary) {
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && call.owner.startsWith("net/minecraft/")
                    && (name.equals(call.name) || intermediary.equals(call.name))) {
                return true;
            }
        }
        return false;
    }
}
//?}
