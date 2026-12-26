//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.bichal.mods.tessera.mixin.SpriteCoordinatesAccessor;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SpriteCoordinateExpander;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.FastColor;
import org.joml.Vector3f;

/** Models can replace polygons, vertices and normals between draws. Only the transformed vector is reused. */
public final class CubeCompiler {

    private static final ThreadLocal<Vector3f> TEMP = ThreadLocal.withInitial(Vector3f::new);

    private CubeCompiler() {
    }

    /** What chests, signs and the like draw through only moves the texture coordinates into the sprite. */
    public static boolean write(VertexConsumer consumer, ModelPart.Cube cube, PoseStack.Pose pose, int light, int overlay, int color) {
        if (consumer.getClass() == SpriteCoordinateExpander.class) {
            SpriteCoordinatesAccessor sprite = (SpriteCoordinatesAccessor) consumer;
            return write(DirectVertexWriter.model(sprite.tessera$delegate()), sprite.tessera$sprite(), cube, pose, light, overlay, color);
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
            if (face.vertices.length != 4) {
                return false;
            }
        }
        Vector3f temp = TEMP.get();
        int abgr = FastColor.ABGR32.fromArgb32(color);
        int stride = out.tessera$stride();
        long p = out.tessera$reserveVertices(faces.length * 4);
        for (ModelPart.Polygon face : faces) {
            int normal = ModelVertices.normal(pose.transformNormal(face.normal, temp));
            for (int i = 0; i < 4; i++, p += stride) {
                ModelPart.Vertex vertex = face.vertices[i];
                Vector3f v = vertex.pos;
                pose.pose().transformPosition(v.x / 16f, v.y / 16f, v.z / 16f, temp);
                ModelVertices.put(p, stride, temp.x, temp.y, temp.z, abgr, sprite == null ? vertex.u : sprite.getU(vertex.u),
                        sprite == null ? vertex.v : sprite.getV(vertex.v), overlay, light, normal);
            }
        }
        return true;
    }
}
//?}
