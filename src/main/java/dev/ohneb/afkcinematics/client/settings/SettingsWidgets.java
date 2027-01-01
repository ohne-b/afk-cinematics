package dev.ohneb.afkcinematics.client.settings;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.core.config.CinematicConfig.Range;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
//? if >=1.21.9 {
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
//?} else {
/*import net.minecraft.client.gui.screens.Screen;
*///?}
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;

final class SettingsWidgets {
    private SettingsWidgets() { }

    static Component text(String key, Object... values) {
        return Component.translatable("ohneb_afk_cinematics." + key, values);
    }

    static String name(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }

    private static Component label(String key, Component value) {
        return Component.translatable("options.generic_value", text(key), value);
    }

    static Component toggleLabel(String key, boolean enabled) {
        return label(key, enabled ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF);
    }

    static Button toggle(String key, BooleanSupplier get, Consumer<Boolean> set) {
        return Button.builder(toggleLabel(key, get.getAsBoolean()), button -> {
            set.accept(!get.getAsBoolean());
            button.setMessage(toggleLabel(key, get.getAsBoolean()));
        }).tooltip(Tooltip.create(text(key + ".help"))).build();
    }

    static final class NumberField extends EditBox {
        private final Range range;
        private boolean valid;

        NumberField(Font font, String key, Range range, int initial, IntConsumer change) {
            super(font, 52, 20, text(key + ".input"));
            this.range = range;
            setTooltip(Tooltip.create(text(key + ".help", range.min(), range.max())));
            // A paste must reach validation before any truncation could turn it into a valid prefix.
            int digits = Integer.toString(range.max()).length();
            setResponder(raw -> {
                int number = !raw.isEmpty() && raw.length() <= digits && raw.chars().allMatch(Character::isDigit)
                    ? Integer.parseInt(raw) : -1;
                valid = range.contains(number);
                setTextColor(valid ? 0xFFFFFFFF : 0xFFFF7777);
                if (valid) change.accept(number);
            });
            setValue(Integer.toString(initial));
        }

        boolean valid() { return valid; }
        Component error() { return text("number.invalid", range.min(), range.max(), getMessage()); }
    }

    static AbstractSliderButton slider(String key, Range range, int initial, IntConsumer change) {
        int span = range.max() - range.min();
        return new AbstractSliderButton(0, 0, 100, 20, text(key, initial), (double)(initial - range.min()) / span) {
            { setTooltip(Tooltip.create(text(key + ".help", range.min(), range.max()))); }

            private int number() { return range.min() + (int)Math.round(value * span); }
            @Override protected void updateMessage() { setMessage(text(key, number())); }
            @Override protected void applyValue() { change.accept(number()); }

            // Vanilla keyboard steps depend on the slider's pixel width. Keep a single unit per key.
            //? if >=1.21.9 {
            @Override public boolean keyPressed(KeyEvent event) {
                int key = event.key();
                int previous = number();
                boolean handled = super.keyPressed(event);
            //?} else {
            /*@Override public boolean keyPressed(int key, int scan, int modifiers) {
                int previous = number();
                boolean handled = super.keyPressed(key, scan, modifiers);
            *///?}
                if (handled && (key == InputConstants.KEY_LEFT || key == InputConstants.KEY_RIGHT)) {
                    int next = range.clamp(previous + (key == InputConstants.KEY_RIGHT ? 1 : -1));
                    value = (double)(next - range.min()) / span;
                    applyValue();
                    updateMessage();
                }
                return handled;
            }
        };
    }

    //? if >=1.21.11 {
    abstract static class ShiftButton extends Button.Plain {
    //?} else {
    /*abstract static class ShiftButton extends Button {
    *///?}
        ShiftButton(Component message) {
            super(0, 0, 100, 20, message, ignored -> { }, DEFAULT_NARRATION);
        }

        abstract void press(boolean shift);

        //? if >=1.21.9 {
        @Override public void onPress(InputWithModifiers input) { press(input.hasShiftDown()); }
        //?} else {
        /*@Override public void onPress() { press(Screen.hasShiftDown()); }
        *///?}
    }

    // The wheel belongs to the page. A vanilla CycleButton would also change the hovered setting.
    static final class Choice<T extends Enum<T>> extends ShiftButton {
        private final String key;
        private final T[] values;
        private final Function<T, Component> title;
        private final Function<T, Component> help;
        private final Consumer<T> change;
        private int index;

        Choice(String key, T initial, Function<T, Component> title, Consumer<T> change) {
            this(key, initial, title, change, ignored -> text(key + ".help"));
        }

        Choice(String key, T initial, Function<T, Component> title, Consumer<T> change, Function<T, Component> help) {
            super(label(key, title.apply(initial)));
            this.key = key;
            this.title = title;
            this.help = help;
            this.change = change;
            values = initial.getDeclaringClass().getEnumConstants();
            index = initial.ordinal();
            setTooltip(Tooltip.create(help.apply(initial)));
        }

        @Override void press(boolean shift) {
            index = Math.floorMod(index + (shift ? -1 : 1), values.length);
            T next = values[index];
            setMessage(label(key, title.apply(next)));
            setTooltip(Tooltip.create(help.apply(next)));
            change.accept(next);
        }

        //? if >=1.21.9 {
        @Override public boolean keyPressed(KeyEvent event) {
            int key = event.key();
        //?} else {
        /*@Override public boolean keyPressed(int key, int scan, int modifiers) {
        *///?}
            if (active && isFocused() && (key == InputConstants.KEY_LEFT || key == InputConstants.KEY_RIGHT)) {
                press(key == InputConstants.KEY_LEFT);
                return true;
            }
            //? if >=1.21.9 {
            return super.keyPressed(event);
            //?} else {
            /*return super.keyPressed(key, scan, modifiers);
            *///?}
        }
    }
}
