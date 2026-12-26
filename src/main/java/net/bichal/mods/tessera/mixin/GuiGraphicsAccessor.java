package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? <1.21.10 {
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.gen.Accessor;
//?}

//? <1.21.10 {
@Mixin(GuiGraphics.class)
//?} else {
/*
@Pseudo
@Mixin(targets = "net.minecraft.client.gui.GuiGraphics")
*///?}
public interface GuiGraphicsAccessor {

    //? <1.21.10 {
    @Accessor("managed")
    boolean tessera$managed();
    //?}
}
