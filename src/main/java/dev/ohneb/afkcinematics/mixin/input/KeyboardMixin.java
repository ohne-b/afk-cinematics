package dev.ohneb.afkcinematics.mixin.input;

import com.mojang.blaze3d.platform.InputConstants;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ohneb.afkcinematics.client.AfkCinematics;
import dev.ohneb.afkcinematics.client.CinematicInput;
import dev.ohneb.afkcinematics.client.MappedInput;
import dev.ohneb.afkcinematics.client.RenderScope;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
//? if >=1.21.9 {
import net.minecraft.client.input.KeyEvent;
//?}
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
public abstract class KeyboardMixin {
    @WrapOperation(method = "keyPress", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/KeyMapping;set(Lcom/mojang/blaze3d/platform/InputConstants$Key;Z)V"))
    private void afkCinematics$physicalKey(InputConstants.Key key, boolean down, Operation<Void> original) {
        MappedInput.vanillaUpdate(() -> original.call(key, down));
    }

    //? if <26.2 {
    @WrapMethod(method = "keyPress")
    //? if >=1.21.9 {
    private void afkCinematics$realF1(long window, int action, KeyEvent event, Operation<Void> original) {
        RenderScope.input(() -> original.call(window, action, event));
    }
    //?} else {
    /*private void afkCinematics$realF1(long window, int key, int scan, int action, int modifiers, Operation<Void> original) {
        RenderScope.input(() -> original.call(window, key, scan, action, modifiers));
    }
    *///?}
    //?}

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    //? if >=1.21.9 {
    private void afkCinematics$key(long window, int action, KeyEvent event, CallbackInfo ci) {
        InputConstants.Key key = InputConstants.getKey(event);
        boolean screenshot = CinematicInput.matches(Minecraft.getInstance().options.keyScreenshot, key);
    //?} else {
    /*private void afkCinematics$key(long window, int keyCode, int scan, int action, int modifiers, CallbackInfo ci) {
        InputConstants.Key key = InputConstants.getKey(keyCode, scan);
        boolean screenshot = keyCode == InputConstants.KEY_F2;
    *///?}
        if (window == AfkCinematics.window()
            && CinematicInput.handle(key, action, screenshot || CinematicInput.fabrishotKey(key))) ci.cancel();
    }
}
