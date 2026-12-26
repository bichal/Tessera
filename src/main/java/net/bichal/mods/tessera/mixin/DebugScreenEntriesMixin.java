package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? if >=1.21.10 {
/*import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.gui.DebugOverlay;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.client.gui.components.debug.DebugScreenEntryStatus;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.HashMap;
import java.util.Map;
*///?}
//? if >=26.4 {
/*import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.gui.components.debug.DebugColumn;
import net.minecraft.client.gui.components.debug.DebugGroup;
import net.minecraft.core.Registry;
import net.minecraft.core.WritableRegistry;
import net.minecraft.resources.ResourceKey;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
*///?} else if >=1.21.10 {
/*import net.minecraft.client.gui.components.debug.DebugScreenProfile;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
*///?}

/**
 * From 1.21.9 on: Tessera's two debug screen entries, the summary shown with F3 unless the player has chosen otherwise. The
 * target does not exist before that: see {@link DebugScreenMixin}. NeoForge's event for them only came with 1.21.10.
 */
@Pseudo
@Mixin(targets = "net.minecraft.client.gui.components.debug.DebugScreenEntries")
public abstract class DebugScreenEntriesMixin {

    //? if >=26.4 {
    /*@Inject(method = "bootstrap", at = @At("TAIL"))
    private static void tessera$registerEntries(WritableRegistry<DebugScreenEntry> registry, CallbackInfo ci) {
        DebugGroup summary = DebugGroup.Builder.titled("Tessera")
                .withAccentColor(0xD875FF)
                .withPreferredColumn(DebugColumn.Side.RIGHT)
                .build();
        DebugGroup breakdown = DebugGroup.Builder.titled("Tessera Atlases")
                .withAccentColor(0xD875FF)
                .withPreferredColumn(DebugColumn.Side.RIGHT)
                .build();
        Registry.register(registry, tessera$key("atlas_compression"),
                (displayer, level, clientChunk, serverChunk) -> DebugOverlay.displaySummary(displayer, summary));
        Registry.register(registry, tessera$key("atlas_compression_breakdown"),
                (displayer, level, clientChunk, serverChunk) -> DebugOverlay.displayBreakdown(displayer, breakdown));
    }

    /^* The default profile as it is made: NeoForge keeps the map of profiles to itself, and adds the entries of other mods to it later. ^/
    @ModifyVariable(method = "<clinit>", at = @At("STORE"), ordinal = 0)
    private static Map<ResourceKey<DebugScreenEntry>, DebugScreenEntryStatus> tessera$show(Map<ResourceKey<DebugScreenEntry>, DebugScreenEntryStatus> profile) {
        Map<ResourceKey<DebugScreenEntry>, DebugScreenEntryStatus> shown = new HashMap<>(profile);
        shown.put(tessera$key("atlas_compression"), DebugOverlay.shownStatus());
        return Map.copyOf(shown);
    }

    @Unique
    private static ResourceKey<DebugScreenEntry> tessera$key(String path) {
        return ResourceKey.create(ClientRegistries.DEBUG_SCREEN_ENTRY, TesseraCompat.id(path));
    }
    *///?} else if >=1.21.10 {
    /*@Shadow
    @Final
    @Mutable
    public static Map<DebugScreenProfile, Map<Object, DebugScreenEntryStatus>> PROFILES;

    //? if >=1.21.11 {
    /^@Shadow
    private static net.minecraft.resources.Identifier register(net.minecraft.resources.Identifier id, DebugScreenEntry entry) {
        throw new AssertionError();
    }
    ^///?} else {
    @Shadow
    private static net.minecraft.resources.ResourceLocation register(net.minecraft.resources.ResourceLocation id, DebugScreenEntry entry) {
        throw new AssertionError();
    }
    //?}

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessera$registerEntries(CallbackInfo ci) {
        var summary = TesseraCompat.id("atlas_compression");
        var breakdown = TesseraCompat.id("atlas_compression_breakdown");
        register(summary, (displayer, level, clientChunk, serverChunk) -> displayer.addToGroup(summary, DebugOverlay.summaryLines()));
        register(breakdown, (displayer, level, clientChunk, serverChunk) -> displayer.addToGroup(breakdown, DebugOverlay.breakdownLines()));
        // The game's own maps take nothing more.
        Map<DebugScreenProfile, Map<Object, DebugScreenEntryStatus>> profiles = new HashMap<>(PROFILES);
        Map<Object, DebugScreenEntryStatus> shown = new HashMap<>(profiles.getOrDefault(DebugScreenProfile.DEFAULT, Map.of()));
        shown.put(summary, DebugOverlay.shownStatus());
        profiles.put(DebugScreenProfile.DEFAULT, Map.copyOf(shown));
        PROFILES = Map.copyOf(profiles);
    }
    *///?}
}
