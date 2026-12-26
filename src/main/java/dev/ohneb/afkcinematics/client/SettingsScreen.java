package dev.ohneb.afkcinematics.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.core.CinematicConfig;
import dev.ohneb.afkcinematics.core.ConfigStore;
import dev.ohneb.afkcinematics.core.Shot;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
//? if >=1.21.9 {
import net.minecraft.client.input.KeyEvent;
//?}
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

import static dev.ohneb.afkcinematics.client.SettingsWidgets.*;

public final class SettingsScreen extends Screen {
    private enum Page { GENERAL, AFK, CAMERA, SHOTS, MUSIC }
    private enum ShotSet {
        SCENERY, TRAVEL, FISHING;

        boolean includes(Shot.Type type) {
            return switch (this) {
                case SCENERY -> !type.travelOnly() && !type.fishingOnly();
                case TRAVEL -> type.travelOnly();
                case FISHING -> type.fishingOnly();
            };
        }
    }

    private static final int ROW = 22;
    private final Screen parent;
    private final ConfigStore store = AfkCinematics.store();
    private final CinematicConfig draft = store.config().copy();
    private final EnumMap<Page, List<AbstractWidget>> pages = new EnumMap<>(Page.class);
    private final EnumMap<Page, Integer> offsets = new EnumMap<>(Page.class);
    private final EnumMap<Shot.Type, Button> shots = new EnumMap<>(Shot.Type.class);
    private Page page = Page.GENERAL;
    private ShotSet shotSet = ShotSet.SCENERY;
    private Button binding, group, all, moving, up, down, done;
    private NumberField delay, fps;
    private EditBox sound;
    private boolean saveFailed, missingSound;
    private AbstractWidget firstVisible, pendingFocus;
    private int left, top, panelWidth, contentLeft, contentWidth;
    private int offset, visibleRows, maxOffset;

    public SettingsScreen(Screen parent) {
        super(text("settings"));
        this.parent = parent;
        AfkCinematics.stop();
    }

    // Keep the controls alive through resizing, scrolling and trips to vanilla's key bindings.
    // In particular, invalid text must survive even though it cannot go into the typed draft.
    private void createControls() {
        pages.put(Page.GENERAL, general());
        pages.put(Page.AFK, afk());
        pages.put(Page.CAMERA, camera());
        pages.put(Page.MUSIC, music());
        createShotControls();
        up = scrollButton("↑", "scroll.up", -1);
        down = scrollButton("↓", "scroll.down", 1);
        done = Button.builder(CommonComponents.GUI_DONE, button -> onClose()).build();
    }

    private List<AbstractWidget> general() {
        binding = Button.builder(Component.empty(), button -> {
            pendingFocus = button;
            AfkCinematics.showScreen(new KeyBindsScreen(this, minecraft.options));
        }).build();
        return List.of(
            toggle("enabled", () -> draft.enabled, value -> draft.enabled = value),
            binding,
            toggle("frontTravel", () -> draft.frontTravel, value -> draft.frontTravel = value),
            toggle("autoFishing", () -> draft.autoFishing, value -> draft.autoFishing = value),
            toggle("autoSleep", () -> draft.autoSleep, value -> draft.autoSleep = value),
            toggle("hideHud", () -> draft.hideHud, value -> draft.hideHud = value),
            toggle("hidePlayerNames", () -> draft.hidePlayerNames, value -> draft.hidePlayerNames = value),
            toggle("letterbox", () -> draft.letterbox, value -> draft.letterbox = value)
        );
    }

    private List<AbstractWidget> afk() {
        delay = new NumberField(font, "delay", CinematicConfig.IDLE_SECONDS, draft.idleSeconds, value -> draft.idleSeconds = value);
        fps = new NumberField(font, "fps", CinematicConfig.FPS, draft.cinematicFps, value -> draft.cinematicFps = value);
        var share = slider("playerShare", CinematicConfig.PERCENT, draft.playerShare, value -> draft.playerShare = value);
        var wildlife = toggle("wildlife", () -> draft.wildlife, value -> draft.wildlife = value);
        share.active = draft.subject == CinematicConfig.Subject.MIXED;
        wildlife.active = draft.subject != CinematicConfig.Subject.PLAYER;
        return List.of(
            toggle("automatic", () -> draft.automatic, value -> draft.automatic = value),
            delay,
            new Choice<>("subject", draft.subject, value -> text(name(value)), value -> {
                draft.subject = value;
                share.active = value == CinematicConfig.Subject.MIXED;
                wildlife.active = value != CinematicConfig.Subject.PLAYER;
            }),
            share, wildlife, fps,
            toggle("keepChat", () -> draft.keepChat, value -> draft.keepChat = value),
            toggle("unfocused", () -> draft.unfocused, value -> draft.unfocused = value)
        );
    }

    private List<AbstractWidget> camera() {
        var fov = slider("customFov", CinematicConfig.FOV, draft.customFov, value -> draft.customFov = value);
        fov.active = !draft.useGameFov;
        return List.of(
            new Choice<>("transition", draft.transition, value -> text("transition." + name(value)), value -> draft.transition = value),
            new Choice<>("motion", draft.motion, value -> text(name(value)), value -> draft.motion = value),
            new Choice<>("pace", draft.pace, value -> text("pace.range", (int)value.minimumSeconds, (int)value.maximumSeconds),
                value -> draft.pace = value, value -> text("pace.help", (int)value.minimumSeconds, (int)value.maximumSeconds)),
            toggle("useGameFov", () -> draft.useGameFov, value -> {
                draft.useGameFov = value;
                fov.active = !value;
            }),
            fov
        );
    }

    private List<AbstractWidget> music() {
        sound = new EditBox(font, 120, 20, text("customMusic"));
        sound.setMaxLength(CinematicConfig.MAX_CUSTOM_MUSIC_LENGTH);
        sound.setHint(text("customMusic.hint"));
        sound.setTooltip(Tooltip.create(text("customMusic.help")));
        sound.setResponder(value -> {
            draft.customMusic = value.strip();
            checkSound();
        });
        sound.setValue(draft.customMusic);
        sound.active = draft.soundtrack == CinematicConfig.Soundtrack.CUSTOM;
        return List.of(
            toggle("music", () -> draft.music, value -> draft.music = value),
            new Choice<>("soundtrack", draft.soundtrack, value -> text("soundtrack." + name(value)), value -> {
                draft.soundtrack = value;
                sound.active = value == CinematicConfig.Soundtrack.CUSTOM;
                sound.setEditable(sound.active);
            }),
            slider("musicVolume", CinematicConfig.PERCENT, draft.musicVolume, value -> draft.musicVolume = value),
            sound
        );
    }

    private void createShotControls() {
        group = new Choice<>("shots.set", shotSet, value -> text("shots.set." + name(value)), value -> {
            shotSet = value;
            offset = 0;
            rebuildWidgets();
            focus(group);
        });
        all = Button.builder(text("shots.all"), button -> preset(false)).build();
        moving = Button.builder(text("shots.moving"), button -> preset(true)).build();
        for (Shot.Type type : Shot.Type.values()) {
            shots.put(type, Button.builder(Component.empty(), button -> {
                if (!draft.shots.contains(type)) draft.shots.add(type);
                else if (draft.shots.size() > 1) draft.shots.remove(type);
                refreshShots();
            }).build());
        }
    }

    private void checkSound() {
        missingSound = !CinematicMusic.customAvailable(draft.customMusic);
        sound.setTextColor(missingSound ? 0xFFFF7777 : 0xFFFFFFFF);
    }

    private boolean blockedByTravelSetting(Shot.Type type) {
        return type == Shot.Type.LEAD && !draft.frontTravel;
    }

    private void preset(boolean movingOnly) {
        for (Shot.Type type : Shot.Type.values()) {
            if (shotSet.includes(type) && !blockedByTravelSetting(type)) draft.shots.add(type);
        }
        if (movingOnly) {
            draft.shots.remove(Shot.Type.PAN);
            draft.shots.remove(Shot.Type.STILL);
        }
        refreshShots();
    }

    private void refreshShots() {
        shots.forEach((type, button) -> {
            boolean enabled = draft.shots.contains(type);
            boolean last = enabled && draft.shots.size() == 1;
            boolean front = blockedByTravelSetting(type);
            String key = "shot." + name(type);
            button.active = store.readable() && !last && !front;
            button.setMessage(toggleLabel(key, enabled));
            button.setTooltip(Tooltip.create(text(front ? "shots.front_off" : last ? "shots.last" : key + ".help")));
        });
    }

    private List<List<AbstractWidget>> rows() {
        if (page != Page.SHOTS) return pages.get(page).stream().map(List::of).toList();
        refreshShots();
        List<List<AbstractWidget>> rows = new ArrayList<>();
        rows.add(List.of(group));
        if (shotSet != ShotSet.SCENERY) rows.add(List.of(all));
        else if (contentWidth >= 180) rows.add(List.of(all, moving));
        else {
            rows.add(List.of(all));
            rows.add(List.of(moving));
        }
        var buttons = shots.entrySet().stream().filter(entry -> shotSet.includes(entry.getKey()))
            .<AbstractWidget>map(entry -> entry.getValue()).toList();
        int columns = contentWidth >= 280 ? 2 : 1;
        for (int i = 0; i < buttons.size(); i += columns) rows.add(buttons.subList(i, Math.min(i + columns, buttons.size())));
        return rows;
    }

    @Override protected void init() {
        if (pages.isEmpty()) createControls();
        binding.setMessage(text("toggle.binding", AfkCinematics.TOGGLE.getTranslatedKeyMessage()));
        binding.setTooltip(Tooltip.create(bindingHelp()));
        if (page == Page.MUSIC) checkSound();

        panelWidth = Math.min(440, width - 16);
        left = (width - panelWidth) / 2;
        top = height < 180 ? 20 : 32;
        int available = height - 46 - top;
        int sidebar = width < 320 ? 50 : 72;
        int gap = height < 180 ? 1 : 2;
        int tabHeight = Math.min(20, (available - (Page.values().length - 1) * gap) / Page.values().length);
        for (Page destination : Page.values()) {
            var tab = Button.builder(text("page." + name(destination)), button -> open(destination)).build();
            tab.active = page != destination;
            place(tab, left, top + destination.ordinal() * (tabHeight + gap), sidebar, tabHeight);
        }

        contentLeft = left + sidebar + (width < 320 ? 6 : 12);
        contentWidth = left + panelWidth - contentLeft - 16;
        visibleRows = Math.max(1, available / ROW);
        placeRows(rows());
        int right = left + panelWidth;
        if (store.readable()) {
            var cancel = Button.builder(CommonComponents.GUI_CANCEL, button -> AfkCinematics.showScreen(parent)).build();
            place(cancel, right - 148, height - 24, 72, 20);
        }
        place(done, right - 72, height - 24, 72, 20);
    }

    private void placeRows(List<List<AbstractWidget>> rows) {
        maxOffset = Math.max(0, rows.size() - visibleRows);
        offset = Math.clamp(offset, 0, maxOffset);
        firstVisible = done;
        for (int i = offset; i < Math.min(offset + visibleRows, rows.size()); i++) {
            var row = rows.get(i);
            int columnWidth = (contentWidth - (row.size() - 1) * 4) / row.size();
            int x = contentLeft;
            for (var widget : row) {
                int w = columnWidth;
                if (widget instanceof EditBox input) {
                    w = input == sound ? Math.max(50, w - font.width(input.getMessage()) - 8) : 52;
                    input.setEditable(store.readable() && input.active);
                }
                widget.active &= store.readable();
                if (firstVisible == done && widget.active) firstVisible = widget;
                place(widget, x + columnWidth - w, top + (i - offset) * ROW, w, 20);
                x += columnWidth + 4;
            }
        }
        if (maxOffset > 0) {
            int x = left + panelWidth - 14;
            up.active = offset > 0;
            down.active = offset < maxOffset;
            place(up, x, top, 14, 14);
            place(down, x, top + visibleRows * ROW - 16, 14, 14);
        }
    }

    private Button scrollButton(String arrow, String tooltip, int step) {
        return Button.builder(Component.literal(arrow), button -> {
            scroll(step);
            pendingFocus = button.active ? button : firstVisible;
        }).tooltip(Tooltip.create(text(tooltip))).build();
    }

    private void place(AbstractWidget widget, int x, int y, int width, int height) {
        if (widget.getWidth() != width) {
            widget.setWidth(width);
            if (widget instanceof EditBox input) {
                // Recompute the visible text at the new width without losing the selection.
                int caret = input.getCursorPosition();
                input.setCursorPosition(0);
                input.setCursorPosition(caret);
            }
        }
        widget.setX(x);
        widget.setY(y);
        widget.setHeight(height);
        addRenderableWidget(widget);
    }

    private void open(Page destination) {
        offsets.put(page, offset);
        page = destination;
        offset = offsets.getOrDefault(page, 0);
        rebuildWidgets();
        pendingFocus = firstVisible;
    }

    // Minecraft assigns mouse focus after the pressed button's callback.
    @Override public void tick() {
        super.tick();
        if (pendingFocus != null) {
            if (children().contains(pendingFocus)) focus(pendingFocus);
            pendingFocus = null;
        }
    }

    private void focus(AbstractWidget target) {
        setFocused(target);
        target.setFocused(true);
    }

    private NumberField invalid() {
        if (!delay.valid()) return delay;
        return fps.valid() ? null : fps;
    }

    @Override public void onClose() {
        if (!store.readable()) {
            AfkCinematics.showScreen(parent);
            return;
        }
        NumberField field = invalid();
        if (field != null) {
            offsets.put(page, offset);
            page = Page.AFK;
            offset = pages.get(page).indexOf(field);
            rebuildWidgets();
            pendingFocus = field;
        } else if (store.save(draft)) {
            AfkCinematics.showScreen(parent);
        } else {
            saveFailed = true;
            done.setMessage(text("retry"));
            done.setTooltip(Tooltip.create(text("save_error")));
            pendingFocus = done;
        }
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (maxOffset == 0 || vertical == 0) return super.mouseScrolled(x, y, horizontal, vertical);
        scroll(vertical > 0 ? -1 : 1);
        return true;
    }

    private void scroll(int amount) {
        int next = Math.clamp(offset + amount, 0, maxOffset);
        if (next == offset) return;
        offset = next;
        rebuildWidgets();
    }

    //? if >=1.21.9 {
    @Override public boolean keyPressed(KeyEvent event) {
        int key = event.key();
    //?} else {
    /*@Override public boolean keyPressed(int key, int scan, int modifiers) {
    *///?}
        if (maxOffset > 0 && (key == InputConstants.KEY_PAGEUP || key == InputConstants.KEY_PAGEDOWN)) {
            scroll(key == InputConstants.KEY_PAGEUP ? -visibleRows : visibleRows);
            pendingFocus = firstVisible;
            return true;
        }
        //? if >=1.21.9 {
        return super.keyPressed(event);
        //?} else {
        /*return super.keyPressed(key, scan, modifiers);
        *///?}
    }

    static Component bindingHelp() {
        return AfkCinematics.TOGGLE.isUnbound() ? text("key.unbound")
            : text("bindings.help", AfkCinematics.TOGGLE.getTranslatedKeyMessage());
    }

    Component status() {
        if (!store.readable()) return text("read_error");
        NumberField invalid = invalid();
        if (invalid != null) return invalid.error();
        if (saveFailed) return text("save_error");
        if (page == Page.MUSIC && draft.music && sound.active && missingSound) return text("customMusic.missing");
        if (!AfkCinematics.conflict().isEmpty()) return text("conflict", AfkCinematics.conflict());
        return Component.empty();
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.render(graphics, mouseX, mouseY, delta);
        graphics.drawString(font, title, left, top - 15, 0xFFFFFFFF);
        for (var child : children()) {
            if (child instanceof EditBox input) {
                var label = font.substrByWidth(input.getMessage(), input.getX() - contentLeft - 4);
                graphics.drawString(font, label.getString(), contentLeft, input.getY() + 6, input.active ? 0xFFFFFFFF : 0xFFA0A0A0);
            }
        }
        var lines = font.split(status(), panelWidth);
        for (int i = 0; i < Math.min(2, lines.size()); i++)
            graphics.drawString(font, lines.get(i), left, height - 45 + i * 10, 0xFFFFBE89);
        if (maxOffset > 0) {
            int y = top + 16, space = visibleRows * ROW - 34;
            int thumb = Math.max(4, space * visibleRows / (maxOffset + visibleRows));
            int start = y + (space - thumb) * offset / maxOffset;
            int x = left + panelWidth - 8;
            graphics.fill(x, y, x + 2, y + space, 0xFF404040);
            graphics.fill(x, start, x + 2, start + thumb, 0xFFC0C0C0);
        }
    }
}
