package dev.ohneb.afkcinematics.mixin.camera;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

//? if >=26.1 {
/*@Mixin(net.minecraft.client.Camera.class)
*///?} else {
@Mixin(net.minecraft.client.renderer.GameRenderer.class)
//?}
public interface LensAccess {
    //? if >=1.21.2 {
    @Accessor("oldFovModifier") float afkCinematics$oldModifier();
    @Accessor("fovModifier") float afkCinematics$modifier();
    //?} else {
    /*@Accessor("oldFov") float afkCinematics$oldModifier();
    @Accessor("fov") float afkCinematics$modifier();
    *///?}
}
