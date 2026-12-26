//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mesh;

import com.mojang.blaze3d.vertex.MeshData;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.Direction;

import java.nio.ByteBuffer;

/** Compare results made from the same frozen inputs, including light, biome and model data. */
final class MeshVerifier {
    private static final Direction[] DIRECTIONS = Direction.values();

    public static String diffResults(SectionCompiler.Results fast, SectionCompiler.Results ref) {
        for (Direction d1 : DIRECTIONS) {
            for (Direction d2 : DIRECTIONS) {
                if (fast.visibilitySet.visibilityBetween(d1, d2) != ref.visibilitySet.visibilityBetween(d1, d2)) {
                    return "visibilitySet differs for " + d1 + " -> " + d2;
                }
            }
        }
        if (!fast.blockEntities.equals(ref.blockEntities)) {
            return "blockEntities differ: fast=" + fast.blockEntities.size() + " ref=" + ref.blockEntities.size();
        }
        if (!fast.globalBlockEntities.equals(ref.globalBlockEntities)) {
            return "globalBlockEntities differ: fast=" + fast.globalBlockEntities.size() + " ref=" + ref.globalBlockEntities.size();
        }
        if (!fast.renderedLayers.keySet().equals(ref.renderedLayers.keySet())) {
            return "renderedLayers keys differ: fast=" + fast.renderedLayers.keySet() + " ref=" + ref.renderedLayers.keySet();
        }
        for (RenderType rt : ref.renderedLayers.keySet()) {
            MeshData a = fast.renderedLayers.get(rt);
            MeshData b = ref.renderedLayers.get(rt);
            String name = shortLayerName(rt);
            if (a.drawState().vertexCount() != b.drawState().vertexCount()
                    || a.drawState().indexCount() != b.drawState().indexCount()
                    || a.drawState().mode() != b.drawState().mode()
                    || a.drawState().format() != b.drawState().format()) {
                return "layer " + name + " drawState differs: fast=" + a.drawState() + " ref=" + b.drawState();
            }
            String vDiff = diffBuffer(name + " vertexBuffer", a.vertexBuffer(), b.vertexBuffer(), a.drawState().format().getVertexSize());
            if (vDiff != null) {
                return vDiff;
            }
            ByteBuffer ia = a.indexBuffer();
            ByteBuffer ib = b.indexBuffer();
            if ((ia == null) != (ib == null)) {
                return "layer " + name + " indexBuffer null mismatch";
            }
            if (ia != null) {
                String iDiff = diffBuffer(name + " indexBuffer", ia, ib, 0);
                if (iDiff != null) {
                    return iDiff;
                }
            }
        }
        return null;
    }

    private static String shortLayerName(RenderType rt) {
        String s = rt.toString();
        int colon = s.indexOf(':');
        return colon > 0 ? s.substring(0, colon) : s;
    }

    static String diffBuffer(String label, ByteBuffer a, ByteBuffer b, int stride) {
        int lenA = a.remaining();
        int lenB = b.remaining();
        if (lenA != lenB) {
            return label + " size differs: fast=" + lenA + " ref=" + lenB;
        }
        int posA = a.position();
        int posB = b.position();
        for (int i = 0; i < lenA; i++) {
            // DefaultVertexFormat.BLOCK ends with 1 uninitialized padding byte (offset 31).
            if (stride == 32 && (i & 31) == 31) {
                continue;
            }
            byte ba = a.get(posA + i);
            byte bb = b.get(posB + i);
            if (ba != bb) {
                if (stride == 32) {
                    int v = i / 32;
                    int base = v * 32;
                    return label + " first diff at byte " + i + " (vertex " + v + ", off " + (i - base) + "): "
                            + "fast=[" + dumpBlockVertex(a, posA + base) + "] ref=[" + dumpBlockVertex(b, posB + base) + "]";
                }
                return label + " first diff at byte " + i + ": fast=0x"
                        + Integer.toHexString(ba & 0xFF) + " ref=0x" + Integer.toHexString(bb & 0xFF);
            }
        }
        return null;
    }

    private static String dumpBlockVertex(ByteBuffer buf, int off) {
        return String.format("pos=(%.4f,%.4f,%.4f) abgr=0x%08x uv=(%.4f,%.4f) light=0x%08x norm=0x%08x",
                buf.getFloat(off), buf.getFloat(off + 4), buf.getFloat(off + 8),
                buf.getInt(off + 12), buf.getFloat(off + 16), buf.getFloat(off + 20),
                buf.getInt(off + 24), buf.getInt(off + 28));
    }
}
//?}
