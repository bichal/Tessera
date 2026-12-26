//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.frame;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Proves that {@link ShaderSamplers} produces the exact same sequence of OpenGL sampler uploads, active texture
 * switches and texture binds/unbinds as vanilla {@code ShaderInstance}, including across mid-session toggling.
 */
class ShaderSamplersTest {

    private record FakeTarget(int colorTextureId) {
    }

    private record FakeTexture(int id) {
    }

    private static final class Recorder implements ShaderSamplers.Ops {
        final int[] shaderTextures = new int[12];
        final List<String> calls = new ArrayList<>();
        final int[] bound = new int[16];
        final Map<Integer, Integer> uniformValues = new HashMap<>();
        int activeUnit = 33984;

        @Override
        public int shaderTexture(int unit) {
            return shaderTextures[unit];
        }

        @Override
        public void uploadSampler(int location, int unit) {
            calls.add("uniform:" + location + "=" + unit);
            uniformValues.put(location, unit);
        }

        @Override
        public void activeTexture(int glUnit) {
            calls.add("active:" + glUnit);
            activeUnit = glUnit;
        }

        @Override
        public void bindTexture(int textureId) {
            calls.add("bind:" + textureId);
            bound[activeUnit - 33984] = textureId;
        }

        @Override
        public void clearActiveTexture(int glUnit) {
            calls.add("clearActive:" + glUnit);
            activeUnit = glUnit;
        }

        @Override
        public void clearBindTexture() {
            calls.add("clearBind:0");
            bound[activeUnit - 33984] = 0;
        }

        @Override
        public int textureId(Object sampler) {
            if (sampler instanceof FakeTarget target) {
                return target.colorTextureId();
            }
            if (sampler instanceof FakeTexture texture) {
                return texture.id();
            }
            if (sampler instanceof Integer id) {
                return id;
            }
            return -1;
        }
    }

    private static void vanillaSetDefaults(Map<String, Object> samplerMap, Recorder ops) {
        for (int i = 0; i < 12; i++) {
            samplerMap.put("Sampler" + i, ops.shaderTexture(i));
        }
    }

    private static void vanillaApply(List<String> names, List<Integer> locations, Map<String, Object> samplerMap, Recorder ops) {
        int saved = ops.activeUnit;
        for (int j = 0; j < locations.size(); j++) {
            String s = names.get(j);
            if (samplerMap.get(s) != null) {
                ops.uploadSampler(locations.get(j), j);
                ops.activeTexture(33984 + j);
                int id = ops.textureId(samplerMap.get(s));
                if (id != -1) {
                    ops.bindTexture(id);
                }
            }
        }
        ops.activeTexture(saved);
    }

    private static void vanillaClear(List<String> names, List<Integer> locations, Map<String, Object> samplerMap, Recorder ops) {
        int saved = ops.activeUnit;
        for (int j = 0; j < locations.size(); j++) {
            if (samplerMap.get(names.get(j)) != null) {
                ops.clearActiveTexture(33984 + j);
                ops.clearBindTexture();
            }
        }
        ops.clearActiveTexture(saved);
    }

    @Test
    void parsesOnlyDefaultSamplerNames() {
        for (int i = 0; i < 12; i++) {
            assertEquals(i, ShaderSamplers.parseDefaultUnit("Sampler" + i));
        }
        for (String other : List.of("", "Sampler", "Sampler12", "Sampler-1", "Sampler00", "Sampler01", "DiffuseSampler", "sampler0")) {
            assertEquals(-1, ShaderSamplers.parseDefaultUnit(other), other);
        }
    }

    @Test
    void matchesVanillaAcrossLayoutsAndSequences() {
        List<List<String>> layouts = List.of(
                List.of(),
                List.of("Sampler0"),
                List.of("Sampler0", "Sampler2"),
                List.of("Sampler0", "DiffuseSampler", "Sampler0", "DiffuseSampler"),
                List.of("Sampler0", "Sampler1", "Sampler2"),
                List.of("DiffuseSampler"),
                List.of("Sampler2", "DiffuseSampler", "Sampler0", "Sampler11"),
                List.of("Sampler0", "Sampler1", "Sampler2", "Sampler3", "Sampler4", "Sampler5",
                        "Sampler6", "Sampler7", "Sampler8", "Sampler9", "Sampler10", "Sampler11")
        );

        Random random = new Random(20261226L);
        String[] extraNames = {"Sampler0", "Sampler1", "Sampler2", "Sampler11", "Sampler12", "DiffuseSampler", "Unused"};

        for (List<String> names : layouts) {
            List<Integer> locations = new ArrayList<>();
            Map<String, Object> vanillaMap = new HashMap<>();
            Map<String, Object> fastMap = new HashMap<>();
            for (int i = 0; i < names.size(); i++) {
                locations.add(10 + i * 3);
                if (random.nextBoolean()) {
                    vanillaMap.put(names.get(i), null);
                    fastMap.put(names.get(i), null);
                }
            }

            ShaderSamplers samplers = ShaderSamplers.of(names, locations, fastMap);
            Recorder vanilla = new Recorder();
            Recorder fast = new Recorder();

            for (int step = 0; step < 300; step++) {
                int startUnit = 33984 + random.nextInt(4);
                vanilla.activeUnit = startUnit;
                fast.activeUnit = startUnit;
                vanilla.calls.clear();
                fast.calls.clear();

                int action = random.nextInt(6);
                if (action <= 1) {
                    for (int u = 0; u < 12; u++) {
                        int tex = random.nextInt(5) == 0 ? -1 : random.nextInt(500);
                        vanilla.shaderTextures[u] = tex;
                        fast.shaderTextures[u] = tex;
                    }
                    vanillaSetDefaults(vanillaMap, vanilla);
                    samplers.setDefaults(fast);
                } else if (action <= 3) {
                    String key = names.isEmpty() || random.nextInt(4) == 0
                            ? extraNames[random.nextInt(extraNames.length)]
                            : names.get(random.nextInt(names.size()));
                    // Force a fresh String instance so equality (not just reference identity) is exercised.
                    String freshKey = new String(key.toCharArray());
                    Object val = switch (random.nextInt(6)) {
                        case 0 -> null;
                        case 1 -> -1;
                        case 2 -> random.nextInt(500);
                        case 3 -> new FakeTarget(random.nextInt(500) - 1);
                        case 4 -> new FakeTexture(random.nextInt(500) - 1);
                        default -> "other";
                    };
                    vanillaMap.put(key, val);
                    fastMap.put(freshKey, val);
                    samplers.set(freshKey, val);
                } else if (action == 4) {
                    // Simulate toggling fasterFrames off and falling back to vanilla's map.
                    samplers.syncTo(fastMap);
                    vanillaApply(names, locations, vanillaMap, vanilla);
                    vanillaApply(names, locations, fastMap, fast);
                    vanillaClear(names, locations, vanillaMap, vanilla);
                    vanillaClear(names, locations, fastMap, fast);
                    assertEquals(vanilla.calls, fast.calls);
                    assertEquals(vanilla.activeUnit, fast.activeUnit);
                    assertEquals(vanilla.uniformValues, fast.uniformValues);
                    continue;
                }

                vanillaApply(names, locations, vanillaMap, vanilla);
                int saved = fast.activeUnit;
                samplers.apply(fast);
                fast.activeTexture(saved);
                assertEquals(vanilla.calls, fast.calls, "apply calls differ at step " + step + " for " + names);
                assertEquals(vanilla.activeUnit, fast.activeUnit);
                assertEquals(vanilla.uniformValues, fast.uniformValues);
                for (int u = 0; u < 16; u++) {
                    assertEquals(vanilla.bound[u], fast.bound[u], "bound texture differs on unit " + u);
                }

                vanilla.calls.clear();
                fast.calls.clear();
                vanillaClear(names, locations, vanillaMap, vanilla);
                int savedClear = fast.activeUnit;
                samplers.clear(fast);
                fast.clearActiveTexture(savedClear);
                assertEquals(vanilla.calls, fast.calls, "clear calls differ at step " + step + " for " + names);
                assertEquals(vanilla.activeUnit, fast.activeUnit);
                for (int u = 0; u < 16; u++) {
                    assertEquals(vanilla.bound[u], fast.bound[u], "bound texture after clear differs on unit " + u);
                }
            }
        }
    }
}
//?}
