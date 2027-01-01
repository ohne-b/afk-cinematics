package dev.ohneb.afkcinematics.mixin.hud;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.ohneb.afkcinematics.client.RenderScope;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(GameRenderer.class)
public abstract class HudRenderMixin {
    //? if >=26.2 {
    /*@WrapMethod(method = "extract")
    *///?} else if >=26.1 {
    /*// Split the name to bypass Stonecutter's GUI render-to-extraction replacement.
    @WrapMethod(method = {"extract", "ren" + "der(Lnet/minecraft/client/DeltaTracker;Z)V"})
    *///?} else {
    @WrapMethod(method = "render(Lnet/minecraft/client/DeltaTracker;Z)V")
    //?}
    private void afkCinematics$renderOptions(DeltaTracker delta, boolean advance, Operation<Void> original) {
        RenderScope.render(() -> original.call(delta, advance));
    }
}
