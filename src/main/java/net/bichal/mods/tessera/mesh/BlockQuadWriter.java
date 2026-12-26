//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mesh;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.bichal.mods.tessera.entity.DirectVertexWriter;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import org.lwjgl.system.MemoryUtil;

/**
 * Writes pure-translation terrain quads straight into {@link DirectVertexWriter} (32-byte
 * {@code DefaultVertexFormat.BLOCK} layout), avoiding matrix multiplies, normal transforms, and per-quad
 * temporary arrays while remaining bit-for-bit identical to {@link VertexConsumer#putBulkData}.
 */
public final class BlockQuadWriter {

    private static final int[] DIRECTION_NORMALS = new int[6];
    //? if neoforge {
    private static final int[] NORMAL_BYTE_LUT = new int[256];
    private static final int[] ALPHA_LUT = new int[256];
    //?}

    static {
        for (Direction dir : Direction.values()) {
            Vec3i n = dir.getNormal();
            DIRECTION_NORMALS[dir.get3DDataValue()] = packNormal(n.getX())
                    | packNormal(n.getY()) << 8
                    | packNormal(n.getZ()) << 16;
        }
        //? if neoforge {
        for (int i = 0; i < 256; i++) {
            // Exact replica of IVertexConsumerExtension.applyBakedNormals + BufferBuilder.setNormal under identity normal matrix.
            NORMAL_BYTE_LUT[i] = packNormal((byte) i / 127.0F);
            // Exact replica of VertexConsumer.putBulkData NeoForge alpha scaling for alpha == 1.0F.
            ALPHA_LUT[i] = (int) ((1.0F * (float) i / 255.0F) * 255);
        }
        //?}
    }

    private BlockQuadWriter() {
    }

    private static int packNormal(float v) {
        return (int) (Mth.clamp(v, -1.0F, 1.0F) * 127.0F) & 255;
    }

    /**
     * Emits one terrain quad at pure translation {@code (tx, ty, tz)} with identity normal matrix,
     * falling back to {@link VertexConsumer#putBulkData} for custom consumers or non-standard quads.
     */
    public static void write(DirectVertexWriter out, VertexConsumer consumer, PoseStack poseStack,
                             BakedQuad quad, float tx, float ty, float tz,
                             float r, float g, float b,
                             float br0, float br1, float br2, float br3,
                             int lm0, int lm1, int lm2, int lm3) {
        if (out == null || out.tessera$stride() != DirectVertexWriter.BLOCK || quad.getClass() != BakedQuad.class) {
            fallback(consumer, poseStack, quad, tx, ty, tz, r, g, b, br0, br1, br2, br3, lm0, lm1, lm2, lm3);
            return;
        }
        int[] data = quad.getVertices();
        if (data.length != 32) {
            fallback(consumer, poseStack, quad, tx, ty, tz, r, g, b, br0, br1, br2, br3, lm0, lm1, lm2, lm3);
            return;
        }

        int normal = DIRECTION_NORMALS[quad.getDirection().get3DDataValue()];
        //? if neoforge
        int lastBakedNorm = 0;
        long p = out.tessera$reserveVertices(4);

        for (int i = 0; i < 4; i++, p += 32L) {
            int v = i << 3;
            float br;
            int uv;
            if (i == 0) {
                br = br0; uv = lm0;
            } else if (i == 1) {
                br = br1; uv = lm1;
            } else if (i == 2) {
                br = br2; uv = lm2;
            } else {
                br = br3; uv = lm3;
            }

            int c = data[v + 3];
            int cr = (int) ((float) (c & 255) * br * r);
            int cg = (int) ((float) (c >> 8 & 255) * br * g);
            int cb = (int) ((float) (c >> 16 & 255) * br * b);
            //? if neoforge {
            int ca = ALPHA_LUT[c >>> 24];
            //?} else {
            /*int ca = 255;*/
            //?}
            int abgr = FastColor.ABGR32.fromArgb32(FastColor.ARGB32.color(ca, cr, cg, cb));

            //? if neoforge {
            int bakedLight = data[v + 6];
            if (bakedLight != 0) {
                uv = Math.max(uv & 65535, bakedLight & 65535) | Math.max(uv >>> 16, bakedLight >>> 16) << 16;
            }
            int n = data[v + 7] & 0xFFFFFF;
            if (n != 0 && n != lastBakedNorm) {
                lastBakedNorm = n;
                normal = NORMAL_BYTE_LUT[n & 255] | NORMAL_BYTE_LUT[n >> 8 & 255] << 8 | NORMAL_BYTE_LUT[n >> 16 & 255] << 16;
            }
            //?}

            MemoryUtil.memPutFloat(p, Float.intBitsToFloat(data[v]) + tx);
            MemoryUtil.memPutFloat(p + 4L, Float.intBitsToFloat(data[v + 1]) + ty);
            MemoryUtil.memPutFloat(p + 8L, Float.intBitsToFloat(data[v + 2]) + tz);
            MemoryUtil.memPutInt(p + 12L, abgr);
            MemoryUtil.memPutInt(p + 16L, data[v + 4]);
            MemoryUtil.memPutInt(p + 20L, data[v + 5]);
            MemoryUtil.memPutInt(p + 24L, uv);
            // Fourth normal byte is padding; leave untouched just as BufferBuilder does.
            MemoryUtil.memPutShort(p + 28L, (short) normal);
            MemoryUtil.memPutByte(p + 30L, (byte) (normal >> 16));
        }
    }

    private static void fallback(VertexConsumer consumer, PoseStack poseStack, BakedQuad quad,
                                 float tx, float ty, float tz, float r, float g, float b,
                                 float br0, float br1, float br2, float br3,
                                 int lm0, int lm1, int lm2, int lm3) {
        PoseStack.Pose pose = poseStack.last();
        pose.pose().translation(tx, ty, tz);
        consumer.putBulkData(pose, quad, new float[]{br0, br1, br2, br3}, r, g, b, 1.0F,
                new int[]{lm0, lm1, lm2, lm3}, OverlayTexture.NO_OVERLAY, true);
    }
}
//?}
