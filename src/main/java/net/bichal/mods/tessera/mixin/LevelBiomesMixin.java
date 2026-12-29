//? <1.21.11 {
package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.world.NearbyBiomes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.BiomeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Who mixes the colour of the sky or the fog gets the biomes from {@link NearbyBiomes}. */
@Mixin(Level.class)
public abstract class LevelBiomesMixin {

    /** It goes away with the world. */
    @Unique
    private NearbyBiomes tessera$nearby;

    @Inject(method = "getBiomeManager", at = @At("RETURN"), cancellable = true)
    private void tessera$nearby(CallbackInfoReturnable<BiomeManager> cir) {
        if (NearbyBiomes.wanted()) {
            if (tessera$nearby == null) {
                tessera$nearby = new NearbyBiomes(cir.getReturnValue());
            }
            tessera$nearby.used();
            cir.setReturnValue(tessera$nearby);
        }
    }
}
//?}
