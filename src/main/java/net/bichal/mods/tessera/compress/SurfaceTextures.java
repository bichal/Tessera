package net.bichal.mods.tessera.compress;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.block.Block;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What {@link SurfaceShaders} has to be told of some textures, as the settings an engine keeps with each: which may differ from block to block, which lie
 * the other way round, which stay flat, and what the ground is made of. Resource packs and mods add theirs, in
 * {@code assets/<namespace>/tessera_textures.json}:
 *
 * <pre>{@code {"varied": ["minecraft:block/gravel"], "inverted": ["minecraft:block/bricks"], "flat": ["minecraft:block/tnt*"],
 *  "ground": {"minecraft:grass_block": "minecraft:block/grass_block_top#grass"}}}</pre>
 *
 * A name may end in {@code *}. A block of the ground without a texture ("") is taken off it.
 */
final class SurfaceTextures {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/SurfaceTextures");

    /** Names, and beginnings of names. */
    static final class Names {
        private final Set<String> whole = new HashSet<>();
        private final List<String> beginnings = new ArrayList<>();

        void add(String name) {
            if (name.endsWith("*")) {
                beginnings.add(name.substring(0, name.length() - 1));
            } else {
                whole.add(name);
            }
        }

        boolean has(String name) {
            return whole.contains(name) || beginnings.stream().anyMatch(name::startsWith);
        }
    }

    final Names varied = new Names(), inverted = new Names(), flat = new Names();
    private final Map<String, String> ground = new HashMap<>();

    /** From the resource packs in use. Render thread. */
    static SurfaceTextures load() {
        SurfaceTextures all = new SurfaceTextures();
        ResourceManager resources = Minecraft.getInstance().getResourceManager();
        for (String namespace : resources.getNamespaces()) {
            for (Resource resource : resources.getResourceStack(TesseraCompat.id(namespace, "tessera_textures.json"))) {
                try (Reader reader = resource.openAsReader()) {
                    all.add(JsonParser.parseReader(reader).getAsJsonObject());
                } catch (IOException | RuntimeException e) {
                    LOGGER.warn("tessera_textures.json of {} in {} is not as it should be, and left out: {}", namespace, resource.sourcePackId(),
                            e.toString());
                }
            }
        }
        return all;
    }

    void add(JsonObject json) {
        for (Map.Entry<String, Names> kind : Map.of("varied", varied, "inverted", inverted, "flat", flat).entrySet()) {
            if (json.has(kind.getKey())) {
                for (JsonElement name : json.getAsJsonArray(kind.getKey())) {
                    kind.getValue().add(name.getAsString());
                }
            }
        }
        if (json.has("ground")) {
            json.getAsJsonObject("ground").entrySet().forEach(block -> ground.put(block.getKey(), block.getValue().getAsString()));
        }
    }

    Map<Block, String> ground() {
        Map<Block, String> blocks = new IdentityHashMap<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            String texture = ground.get(BuiltInRegistries.BLOCK.getKey(block).toString());
            if (texture != null && !texture.isEmpty()) {
                blocks.put(block, texture);
            }
        }
        return blocks;
    }
}
