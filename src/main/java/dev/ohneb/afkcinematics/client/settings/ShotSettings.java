package dev.ohneb.afkcinematics.client.settings;

import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

import static dev.ohneb.afkcinematics.client.settings.SettingsWidgets.*;

/** Group edits apply to the draft, leaving unavailable shots and other groups untouched. */
final class ShotSettings {
    private enum Group {
        SCENERY, TRAVEL, FISHING;

        boolean includes(Shot.Type type) {
            return switch (this) {
                case SCENERY -> !type.travelOnly() && !type.fishingOnly();
                case TRAVEL -> type.travelOnly();
                case FISHING -> type.fishingOnly();
            };
        }
    }

    private final CinematicConfig draft;
    private final EnumMap<Shot.Type, Button> toggles = new EnumMap<>(Shot.Type.class);
    private final Button selector, all, moving;
    private Group group = Group.SCENERY;
    private Component summary;

    ShotSettings(CinematicConfig draft, Runnable changeGroup) {
        this.draft = draft;
        selector = new Choice<>("shots.set", group, value -> text("shots.set." + name(value)), value -> {
            group = value;
            changeGroup.run();
        });
        all = Button.builder(text("shots.all"), button -> preset(false)).build();
        moving = Button.builder(text("shots.moving"), button -> preset(true)).build();
        for (Shot.Type type : Shot.Type.values()) {
            toggles.put(type, new ShiftButton(Component.empty()) {
                @Override void press(boolean shift) { select(type, shift); }
            });
        }
    }

    Button selector() { return selector; }
    Component summary() { return summary; }

    private boolean editable(Shot.Type type) {
        return group.includes(type) && (type != Shot.Type.LEAD || draft.frontTravel);
    }

    private void select(Shot.Type type, boolean only) {
        if (only) {
            draft.shots.removeIf(this::editable);
            draft.shots.add(type);
        } else if (draft.shots.contains(type)) {
            if (draft.shots.size() > 1) draft.shots.remove(type);
        } else {
            draft.shots.add(type);
        }
        refresh();
    }

    private void preset(boolean movingOnly) {
        for (Shot.Type type : toggles.keySet()) {
            if (!editable(type)) continue;
            if (movingOnly && (type == Shot.Type.PAN || type == Shot.Type.STILL)) draft.shots.remove(type);
            else draft.shots.add(type);
        }
        refresh();
    }

    private void refresh() {
        int selected = 0, total = 0;
        for (var entry : toggles.entrySet()) {
            Shot.Type type = entry.getKey();
            if (!group.includes(type)) continue;
            Button button = entry.getValue();
            boolean enabled = draft.shots.contains(type);
            boolean last = enabled && draft.shots.size() == 1;
            boolean locked = !editable(type);
            String key = "shot." + name(type);
            button.active = !last && !locked;
            button.setMessage(toggleLabel(key, enabled));
            button.setTooltip(Tooltip.create(text(locked ? "shots.front_off" : last ? "shots.last" : key + ".help")));
            if (!locked) {
                if (enabled) selected++;
                total++;
            }
        }
        summary = text("shots.selected", selected, total);
    }

    List<List<AbstractWidget>> rows(Font font, int width) {
        refresh();
        List<List<AbstractWidget>> rows = new ArrayList<>();
        rows.add(List.of(selector));
        if (group != Group.SCENERY) rows.add(List.of(all));
        else if (fits(font, width, all.getMessage(), moving.getMessage())) rows.add(List.of(all, moving));
        else {
            rows.add(List.of(all));
            rows.add(List.of(moving));
        }

        // Measure both states so a toggle never moves the button under the pointer.
        List<AbstractWidget> buttons = new ArrayList<>();
        int columns = 2;
        for (var entry : toggles.entrySet()) {
            Shot.Type type = entry.getKey();
            if (!group.includes(type)) continue;
            buttons.add(entry.getValue());
            String key = "shot." + name(type);
            if (!fits(font, width, toggleLabel(key, true), toggleLabel(key, false))) columns = 1;
        }
        for (int i = 0; i < buttons.size(); i += columns) rows.add(buttons.subList(i, Math.min(i + columns, buttons.size())));
        return rows;
    }

    private static boolean fits(Font font, int width, Component first, Component second) {
        return (width - 4) / 2 >= Math.max(font.width(first), font.width(second)) + 8;
    }
}
