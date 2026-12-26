//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.frame;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.texture.AbstractTexture;

import java.util.List;
import java.util.Map;

/**
 * Per-shader sampler table for {@link net.minecraft.client.renderer.ShaderInstance}.
 *
 * <p>Vanilla builds the strings {@code "Sampler0".."Sampler11"}, boxes each texture id and puts all twelve into a
 * {@code HashMap} on every draw, then looks each declared sampler up twice in {@code apply()} and once in
 * {@code clear()}. Keeping the declared samplers in flat arrays avoids string building, boxing and map lookups while
 * issuing the exact same OpenGL calls and leaving the same state after each draw.
 */
public final class ShaderSamplers {

    private static final int DEFAULT_SAMPLER_COUNT = 12;
    private static final int GL_TEXTURE0 = 33984;
    /** Sentinel in {@link #values} meaning the sampler holds an unboxed texture id in {@link #intValues}. */
    private static final Object INT_VALUE = new Object();

    interface Ops {
        int shaderTexture(int unit);

        void uploadSampler(int location, int unit);

        void activeTexture(int glUnit);

        void bindTexture(int textureId);

        void clearActiveTexture(int glUnit);

        void clearBindTexture();

        int textureId(Object sampler);
    }

    private static final Ops GL = new Ops() {
        @Override
        public int shaderTexture(int unit) {
            return RenderSystem.getShaderTexture(unit);
        }

        @Override
        public void uploadSampler(int location, int unit) {
            Uniform.uploadInteger(location, unit);
        }

        @Override
        public void activeTexture(int glUnit) {
            RenderSystem.activeTexture(glUnit);
        }

        @Override
        public void bindTexture(int textureId) {
            RenderSystem.bindTexture(textureId);
        }

        @Override
        public void clearActiveTexture(int glUnit) {
            GlStateManager._activeTexture(glUnit);
        }

        @Override
        public void clearBindTexture() {
            GlStateManager._bindTexture(0);
        }

        @Override
        public int textureId(Object sampler) {
            if (sampler instanceof RenderTarget target) {
                return target.getColorTextureId();
            }
            if (sampler instanceof AbstractTexture texture) {
                return texture.getId();
            }
            if (sampler instanceof Integer id) {
                return id;
            }
            return -1;
        }
    };

    private final String[] names;
    private final int[] locations;
    /** Indices into {@link #names} whose name is {@code "Sampler0".."Sampler11"}. */
    private final int[] defaultSlots;
    /** Corresponding {@code 0..11} texture unit index for each entry in {@link #defaultSlots}. */
    private final int[] defaultUnits;
    private final Object[] values;
    private final int[] intValues;
    /** True when {@link #setDefaults()} updated {@link #values} without updating vanilla's {@code samplerMap}. */
    private boolean unsynced;

    private ShaderSamplers(String[] names, int[] locations, int[] defaultSlots, int[] defaultUnits,
                           Object[] values, int[] intValues) {
        this.names = names;
        this.locations = locations;
        this.defaultSlots = defaultSlots;
        this.defaultUnits = defaultUnits;
        this.values = values;
        this.intValues = intValues;
    }

    public static ShaderSamplers of(List<String> samplerNames, List<Integer> samplerLocations, Map<String, Object> samplerMap) {
        int count = Math.min(samplerNames.size(), samplerLocations.size());
        String[] names = new String[count];
        int[] locations = new int[count];
        Object[] values = new Object[count];
        int[] intValues = new int[count];
        int defaults = 0;
        int[] unitsBySlot = new int[count];
        for (int i = 0; i < count; i++) {
            String name = samplerNames.get(i);
            names[i] = name;
            locations[i] = samplerLocations.get(i);
            Object initial = samplerMap.get(name);
            if (initial instanceof Integer id) {
                values[i] = INT_VALUE;
                intValues[i] = id;
            } else {
                values[i] = initial;
            }
            int unit = parseDefaultUnit(name);
            unitsBySlot[i] = unit;
            if (unit >= 0) {
                defaults++;
            }
        }
        int[] defaultSlots = new int[defaults];
        int[] defaultUnits = new int[defaults];
        for (int i = 0, d = 0; i < count; i++) {
            if (unitsBySlot[i] >= 0) {
                defaultSlots[d] = i;
                defaultUnits[d] = unitsBySlot[i];
                d++;
            }
        }
        return new ShaderSamplers(names, locations, defaultSlots, defaultUnits, values, intValues);
    }

    static int parseDefaultUnit(String name) {
        if (name == null || !name.startsWith("Sampler")) {
            return -1;
        }
        int len = name.length();
        if (len == 8) {
            char c = name.charAt(7);
            return c >= '0' && c <= '9' ? c - '0' : -1;
        }
        if (len == 9 && name.charAt(7) == '1') {
            char c = name.charAt(8);
            if (c == '0') {
                return 10;
            }
            if (c == '1') {
                return 11;
            }
        }
        return -1;
    }

    public int count() {
        return locations.length;
    }

    public void set(String name, Object texture) {
        // A pack can declare a name twice. The game reads both slots from the same map entry.
        for (int i = 0; i < names.length; i++) {
            String declared = names[i];
            if (declared == name || declared.equals(name)) {
                if (texture instanceof Integer id) {
                    values[i] = INT_VALUE;
                    intValues[i] = id;
                } else {
                    values[i] = texture;
                }
            }
        }
    }

    public void setDefaults() {
        setDefaults(GL);
    }

    void setDefaults(Ops ops) {
        for (int i = 0; i < defaultSlots.length; i++) {
            int slot = defaultSlots[i];
            values[slot] = INT_VALUE;
            intValues[slot] = ops.shaderTexture(defaultUnits[i]);
        }
        unsynced = true;
    }

    public void apply() {
        apply(GL);
    }

    void apply(Ops ops) {
        for (int j = 0; j < locations.length; j++) {
            Object sampler = values[j];
            if (sampler != null) {
                ops.uploadSampler(locations[j], j);
                ops.activeTexture(GL_TEXTURE0 + j);
                int id = sampler == INT_VALUE ? intValues[j] : ops.textureId(sampler);
                if (id != -1) {
                    ops.bindTexture(id);
                }
            }
        }
    }

    public void clear() {
        clear(GL);
    }

    void clear(Ops ops) {
        for (int j = 0; j < values.length; j++) {
            if (values[j] != null) {
                ops.clearActiveTexture(GL_TEXTURE0 + j);
                ops.clearBindTexture();
            }
        }
    }

    /**
     * Brings vanilla's {@code samplerMap} up to date if {@link #setDefaults()} skipped writing to it and the feature is
     * later turned off mid-session.
     */
    public void syncTo(Map<String, Object> samplerMap) {
        if (!unsynced) {
            return;
        }
        for (int i = 0; i < defaultSlots.length; i++) {
            int slot = defaultSlots[i];
            Object value = values[slot];
            samplerMap.put(names[slot], value == INT_VALUE ? Integer.valueOf(intValues[slot]) : value);
        }
        unsynced = false;
    }

    public static int defaultSamplerCount() {
        return DEFAULT_SAMPLER_COUNT;
    }
}
//?}
