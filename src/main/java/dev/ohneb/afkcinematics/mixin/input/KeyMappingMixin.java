package dev.ohneb.afkcinematics.mixin.input;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.client.CinematicInput;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyMapping.class)
public abstract class KeyMappingMixin {
    @Shadow private InputConstants.Key key;
    @Shadow private boolean isDown;
    @Shadow private int clickCount;
    @Unique private static int afkCinematics$restoring;

    // Resets synthesize setDown(false) even when a controller button remains held.
    @WrapMethod(method = {"releaseAll", "setAll", "resetToggleKeys"})
    private static void afkCinematics$restoreBindings(Operation<Void> original) {
        afkCinematics$restoring++;
        try { original.call(); }
        finally { afkCinematics$restoring--; }
    }

    @Inject(method = "set", at = @At("HEAD"), cancellable = true)
    private static void afkCinematics$mappedKey(InputConstants.Key key, boolean down, CallbackInfo ci) {
        if (CinematicInput.blockMappedKey(key, down, afkCinematics$restoring > 0)) ci.cancel();
    }

    @Inject(method = "setDown", at = @At("HEAD"), cancellable = true)
    private void afkCinematics$restoredKey(boolean down, CallbackInfo ci) {
        if (CinematicInput.blockMappedKey(key, down, afkCinematics$restoring > 0) || CinematicInput.suppressed(key)) {
            isDown = false;
            clickCount = 0;
            ci.cancel();
        }
    }

    @Inject(method = "click", at = @At("HEAD"), cancellable = true)
    private static void afkCinematics$click(InputConstants.Key key, CallbackInfo ci) {
        if (CinematicInput.blockMappedClick(key)) ci.cancel();
    }
}
