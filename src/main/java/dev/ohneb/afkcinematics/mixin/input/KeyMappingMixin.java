package dev.ohneb.afkcinematics.mixin.input;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.client.CinematicInput;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.ToggleKeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyMapping.class)
public abstract class KeyMappingMixin {
    // Screen changes synthesize releases and restore toggles without controller input.
    //? if >=1.21.9 {
    @WrapMethod(method = {"releaseAll", "setAll", "resetToggleKeys", "restoreToggleStatesOnScreenClosed"})
    //?} else {
    /*@WrapMethod(method = {"releaseAll", "setAll", "resetToggleKeys"})
    *///?}
    private static void afkCinematics$restoreBindings(Operation<Void> original) {
        CinematicInput.restoreBindings(() -> original.call());
    }

    @Inject(method = "set", at = @At("HEAD"), cancellable = true)
    private static void afkCinematics$mappedKey(InputConstants.Key key, boolean down, CallbackInfo ci) {
        if (CinematicInput.blockMappedKey(key, down)) ci.cancel();
    }

    @Inject(method = "setDown", at = @At("HEAD"), cancellable = true)
    private void afkCinematics$binding(boolean down, CallbackInfo ci) {
        var binding = (KeyMapping)(Object)this;
        if (!(binding instanceof ToggleKeyMapping) && CinematicInput.blockMappedBinding(binding, down)) ci.cancel();
    }

    @Inject(method = "click", at = @At("HEAD"), cancellable = true)
    private static void afkCinematics$click(InputConstants.Key key, CallbackInfo ci) {
        if (CinematicInput.blockMappedClick(key)) ci.cancel();
    }
}
