package dev.ohneb.afkcinematics.mixin.input;

import dev.ohneb.afkcinematics.client.CinematicInput;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.ToggleKeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ToggleKeyMapping.class)
public abstract class ToggleKeyMappingMixin {
    // Vanilla transforms presses into toggle state and discards releases before the base setter.
    @Inject(method = "setDown", at = @At("HEAD"), cancellable = true)
    private void afkCinematics$toggleInput(boolean down, CallbackInfo ci) {
        if (CinematicInput.blockMappedBinding((KeyMapping)(Object)this, down)) ci.cancel();
    }
}
