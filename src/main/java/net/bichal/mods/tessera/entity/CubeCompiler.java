//? >=1.21 {
package net.bichal.mods.tessera.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
//? <26.4
import net.bichal.mods.tessera.mixin.SpriteCoordinatesAccessor;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SpriteCoordinateExpander;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
//? if >=1.21.10 {
/*import net.minecraft.util.ARGB;
*///?} else {
import net.minecraft.util.FastColor;
//?}
import org.joml.Vector3f;

/** Models can replace polygons, vertices and normals between draws. Only the transformed vector is reused. */
public final class CubeCompiler {

    private static final ThreadLocal<Vector3f> TEMP = ThreadLocal.withInitial(Vector3f::new);

    private CubeCompiler() {
    }

    /** What chests, signs and the like draw through only moves the texture coordinates into the sprite. */
    public static boolean write(VertexConsumer consumer, ModelPart.Cube cube, PoseStack.Pose pose, int light, int overlay, int color) {
        if (consumer.getClass() == SpriteCoordinateExpander.class) {
            //? if >=26.4 {
            /*SpriteCoordinateExpander into = (SpriteCoordinateExpander) consumer;
            return into.mapping() instanceof TextureAtlasSprite sprite
                    && write(DirectVertexWriter.model(into.delegate()), sprite, cube, pose, light, overlay, color);
            *///?} else {
            SpriteCoordinatesAccessor sprite = (SpriteCoordinatesAccessor) consumer;
            return write(DirectVertexWriter.model(sprite.tessera$delegate()), sprite.tessera$sprite(), cube, pose, light, overlay, color);
            //?}
        }
        return write(DirectVertexWriter.model(consumer), null, cube, pose, light, overlay, color);
    }

    static boolean write(DirectVertexWriter out, TextureAtlasSprite sprite, ModelPart.Cube cube, PoseStack.Pose pose,
                         int light, int overlay, int color) {
        // An overridden getU or getV could re-enter the builder and move the reserved memory.
        if (out == null || cube.getClass() != ModelPart.Cube.class || sprite != null && sprite.getClass() != TextureAtlasSprite.class) {
            return false;
        }
        ModelPart.Polygon[] faces = cube.polygons;
        if (faces.length == 0 || faces.length > 6) {
            return false;
        }
        for (ModelPart.Polygon face : faces) {
            if (face./*? if >=1.21.10 {*//*vertices()*//*?} else {*/ vertices /*?}*/.length != 4) {
                return false;
            }
        }
        Vector3f temp = TEMP.get();
        int abgr = /*? if >=1.21.10 {*//*ARGB.toABGR(color)*//*?} else {*/ FastColor.ABGR32.fromArgb32(color) /*?}*/;
        int stride = out.tessera$stride();
        long p = out.tessera$reserveVertices(faces.length * 4);
        for (ModelPart.Polygon face : faces) {
            //? if >=1.21.10 {
            /*int normal = ModelVertices.normal(pose.transformNormal(face.normal(), temp));
            ModelPart.Vertex[] corners = face.vertices();
            *///?} else {
            int normal = ModelVertices.normal(pose.transformNormal(face.normal, temp));
            ModelPart.Vertex[] corners = face.vertices;
            //?}
            for (int i = 0; i < 4; i++, p += stride) {
                ModelPart.Vertex vertex = corners[i];
                //? if >=1.21.10 {
                /*pose.pose().transformPosition(vertex.x() / 16f, vertex.y() / 16f, vertex.z() / 16f, temp);
                float u = vertex.u(), v = vertex.v();
                *///?} else {
                Vector3f at = vertex.pos;
                pose.pose().transformPosition(at.x / 16f, at.y / 16f, at.z / 16f, temp);
                float u = vertex.u, v = vertex.v;
                //?}
                ModelVertices.put(p, stride, temp.x, temp.y, temp.z, abgr, sprite == null ? u : sprite.getU(u),
                        sprite == null ? v : sprite.getV(v), overlay, light, normal);
            }
        }
        return true;
    }
}
//?}
