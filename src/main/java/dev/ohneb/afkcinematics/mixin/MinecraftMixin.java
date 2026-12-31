package dev.ohneb.afkcinematics.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.ohneb.afkcinematics.client.AfkCinematics;
import dev.ohneb.afkcinematics.client.CinematicInput;
import dev.ohneb.afkcinematics.client.CinematicMusic;
import dev.ohneb.afkcinematics.client.RenderScope;
import dev.ohneb.afkcinematics.mixin.input.KeyMappingAccess;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
    @WrapMethod(method = "handleKeybinds")
    private void afkCinematics$realOptions(Operation<Void> original) {
        CinematicInput.guardQueuedDrop();
        RenderScope.input(() -> original.call());
    }

    //? if <26.2 {
    @ModifyExpressionValue(method = "renderNames",
        at = @At(value = "FIELD", target = "Lnet/minecraft/client/Options;hideGui:Z", opcode = 180))
    private static boolean afkCinematics$hiddenNames(boolean original) {
        return original || AfkCinematics.hideHud();
    }
    //?}

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void afkCinematics$attack(CallbackInfoReturnable<Boolean> cir) {
        if (AfkCinematics.ownsCamera() && !AfkCinematics.manualControl()) {
            CinematicInput.blockInput(((KeyMappingAccess)Minecraft.getInstance().options.keyAttack).afkCinematics$key());
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void afkCinematics$use(CallbackInfo ci) {
        if (AfkCinematics.ownsCamera() && !CinematicInput.allowActivityUse()) {
            CinematicInput.blockInput(((KeyMappingAccess)Minecraft.getInstance().options.keyUse).afkCinematics$key());
            ci.cancel();
        }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void afkCinematics$hold(boolean down, CallbackInfo ci) {
        if (down && AfkCinematics.ownsCamera() && !AfkCinematics.manualControl()) {
            CinematicInput.blockInput(((KeyMappingAccess)Minecraft.getInstance().options.keyAttack).afkCinematics$key());
            ci.cancel();
        }
    }

    @Inject(method = "reloadResourcePacks", at = @At("HEAD"))
    private void afkCinematics$reload(CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        AfkCinematics.stop();
        CinematicMusic.clear();
    }

    //? if <26.2 {
    @Inject(method = "setScreen", at = @At("HEAD"))
    private void afkCinematics$screen(net.minecraft.client.gui.screens.Screen screen, CallbackInfo ci) {
        CinematicInput.screenChanged(screen);
    }
    //?}
}
