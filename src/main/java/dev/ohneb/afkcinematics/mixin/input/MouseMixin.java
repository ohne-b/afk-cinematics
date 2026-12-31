package dev.ohneb.afkcinematics.mixin.input;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.InputConstants;
//? if >=1.21.9 && <26.3 {
import com.mojang.blaze3d.platform.Window;
//?}
import dev.ohneb.afkcinematics.client.AfkCinematics;
import dev.ohneb.afkcinematics.client.CinematicInput;
import dev.ohneb.afkcinematics.client.MappedInput;
import dev.ohneb.afkcinematics.client.MouseButtons;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.Minecraft;
//? if >=1.21.9 {
import net.minecraft.client.input.MouseButtonInfo;
//?}
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//? if >=1.21.9 && <26.3 {
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;
//?}

@Mixin(MouseHandler.class)
public abstract class MouseMixin {
    @Shadow private boolean ignoreFirstMove;
    @Shadow private double xpos;
    @Shadow private double ypos;
    //? if <1.21.9 {
    /*@Shadow private int fakeRightMouse;
    *///?}
    @Unique private final MouseButtons afkCinematics$buttons = new MouseButtons();

    // A forwarded release still has to finish vanilla's touch or screen drag.
    //? if >=1.21.9 {
    @WrapOperation(method = "onButton", at = @At(value = "INVOKE",
    //?} else {
    /*@WrapOperation(method = "onPress", at = @At(value = "INVOKE",
    *///?}
        target = "Lnet/minecraft/client/KeyMapping;set(Lcom/mojang/blaze3d/platform/InputConstants$Key;Z)V"))
    private void afkCinematics$physicalButton(InputConstants.Key key, boolean down, Operation<Void> original) {
        MappedInput.vanillaUpdate(() -> original.call(key, down));
    }

    // Resolve the effective button before touchscreen filtering can discard a release.
    //? if >=26.3 {
    /*@Inject(method = "onButton", at = @At("HEAD"), cancellable = true)
    private void afkCinematics$button(long window, MouseButtonInfo button, int action, CallbackInfo ci) {
        int code = button.button();
        int physicalCode = code;
    *///?} else if >=1.21.9 {
    @Inject(method = "onButton", at = @At(value = "INVOKE_ASSIGN",
        target = "Lnet/minecraft/client/MouseHandler;simulateRightClick(Lnet/minecraft/client/input/MouseButtonInfo;Z)Lnet/minecraft/client/input/MouseButtonInfo;"),
        locals = LocalCapture.CAPTURE_FAILHARD, cancellable = true)
    private void afkCinematics$button(long window, MouseButtonInfo raw, int action, CallbackInfo ci,
                                      Window gameWindow, boolean pressed, MouseButtonInfo button) {
        int code = button.button();
        int physicalCode = raw.button();
    //?} else {
    /*@Inject(method = "onPress", at = @At("HEAD"), cancellable = true)
    private void afkCinematics$button(long window, int code, int action, int modifiers, CallbackInfo ci) {
        int physicalCode = code;
        // Legacy vanilla normalizes inline; inspect its state without changing its counter.
        if (Minecraft.ON_OSX && code == InputConstants.MOUSE_BUTTON_LEFT
            && (action == InputConstants.PRESS && (modifiers & 2) != 0 || action == InputConstants.RELEASE && fakeRightMouse > 0))
            code = InputConstants.MOUSE_BUTTON_RIGHT;
    *///?}
        if (window == AfkCinematics.window() && afkCinematics$buttons.consume(physicalCode, code, action)) ci.cancel();
    }

    @Inject(method = "onMove", at = @At("HEAD"))
    //? if >=26.3 {
    /*private void afkCinematics$move(long window, double x, double y, double dx, double dy, CallbackInfo ci) {
        if (window == AfkCinematics.window() && !ignoreFirstMove) CinematicInput.mouseMoved(dx, dy);
    }
    *///?} else {
    private void afkCinematics$move(long window, double x, double y, CallbackInfo ci) {
        if (window == AfkCinematics.window() && !ignoreFirstMove) CinematicInput.mouseMoved(x - xpos, y - ypos);
    }
    //?}

    @Inject(method = "onScroll", at = @At("HEAD"))
    private void afkCinematics$scroll(long window, double x, double y, CallbackInfo ci) {
        if (window == AfkCinematics.window() && (x != 0 || y != 0)) CinematicInput.mouseScrolled();
    }
}
