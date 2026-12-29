package net.bichal.mods.tessera.entity;

import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;

/** {@code fasterEntities}: whether it is on, read once per tick so that a change in the settings is seen at once. */
public final class EntityDrawing {

    public static volatile boolean fast;

    private EntityDrawing() {
    }

    public static void refresh() {
        fast = Config.get(Config.FASTER_ENTITIES) && Health.ok(Module.FASTER_ENTITIES);
        //? >=1.21 && <1.21.10 {
        if (!fast) {
            EntityBatches.release();
        }
        //?}
    }
}
