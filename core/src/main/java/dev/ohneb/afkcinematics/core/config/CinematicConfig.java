package dev.ohneb.afkcinematics.core.config;

import dev.ohneb.afkcinematics.core.Shot;

import java.util.EnumSet;

public final class CinematicConfig {
    public enum Soundtrack { GAME, CREATIVE, DISCS, CUSTOM }
    public enum Motion { GENTLE, REDUCED, STILL }
    public enum Subject { MIXED, PLAYER, SCENERY }
    public enum Transition { CUT, FADE }
    public enum Pace {
        QUICK(6, 10), SHORT(12, 18), RELAXED(20, 30), LONG(32, 46);
        public final double minimumSeconds, maximumSeconds;
        Pace(double minimumSeconds, double maximumSeconds) {
            this.minimumSeconds = minimumSeconds;
            this.maximumSeconds = maximumSeconds;
        }
    }

    public record Range(int min, int max) {
        public boolean contains(int value) { return value >= min && value <= max; }
        public int clamp(int value) { return Math.clamp(value, min, max); }
    }

    public static final Range IDLE_SECONDS = new Range(10, 600);
    public static final Range FPS = new Range(20, 240);
    public static final Range FOV = new Range(30, 140);
    public static final Range PERCENT = new Range(0, 100);
    public static final int MAX_CUSTOM_MUSIC_LENGTH = 256;

    public boolean enabled = true;
    public boolean automatic = true;
    public boolean autoFishing = true;
    public boolean autoSleep = true;
    public boolean frontTravel = true;
    public int idleSeconds = 30;
    public Motion motion = Motion.GENTLE;
    public Subject subject = Subject.MIXED;
    public int playerShare = 25;
    public Pace pace = Pace.RELAXED;
    public Transition transition = Transition.CUT;
    public EnumSet<Shot.Type> shots = EnumSet.allOf(Shot.Type.class);
    public boolean useGameFov = true;
    public int customFov = 90;
    public int cinematicFps = 60;
    public boolean hideHud = true;
    public boolean hidePlayerNames = true;
    public boolean letterbox = false;
    public boolean music = false;
    public Soundtrack soundtrack = Soundtrack.GAME;
    public int musicVolume = 100;
    public String customMusic = "minecraft:music.creative";
    public boolean unfocused = false;
    public boolean keepChat = true;
    public boolean wildlife = true;

    /** Isolate edits, including the mutable shot selection, from any running cinematic. */
    public CinematicConfig copy() {
        var draft = new CinematicConfig();
        draft.copyFrom(this);
        return draft;
    }

    void copyFrom(CinematicConfig source) {
        enabled = source.enabled;
        automatic = source.automatic;
        autoFishing = source.autoFishing;
        autoSleep = source.autoSleep;
        frontTravel = source.frontTravel;
        idleSeconds = source.idleSeconds;
        motion = source.motion;
        subject = source.subject;
        playerShare = source.playerShare;
        pace = source.pace;
        transition = source.transition;
        shots.clear();
        shots.addAll(source.shots);
        useGameFov = source.useGameFov;
        customFov = source.customFov;
        cinematicFps = source.cinematicFps;
        hideHud = source.hideHud;
        hidePlayerNames = source.hidePlayerNames;
        letterbox = source.letterbox;
        music = source.music;
        soundtrack = source.soundtrack;
        musicVolume = source.musicVolume;
        customMusic = source.customMusic;
        unfocused = source.unfocused;
        keepChat = source.keepChat;
        wildlife = source.wildlife;
    }

    void normalize() {
        idleSeconds = IDLE_SECONDS.clamp(idleSeconds);
        cinematicFps = FPS.clamp(cinematicFps);
        customFov = FOV.clamp(customFov);
        playerShare = PERCENT.clamp(playerShare);
        musicVolume = PERCENT.clamp(musicVolume);
        if (shots.isEmpty()) shots.addAll(EnumSet.allOf(Shot.Type.class));
    }

    /** Terrain can still reject a move. Mixed sessions may fall back to either subject. */
    public boolean hasAfkShots() {
        return subject != Subject.SCENERY && !afkShots(false).isEmpty()
            || subject != Subject.PLAYER && !afkShots(true).isEmpty();
    }

    public EnumSet<Shot.Type> afkShots(boolean scenery) {
        if (motion == Motion.STILL || shots.isEmpty()) return EnumSet.of(Shot.Type.STILL);
        var eligible = shots.clone();
        eligible.removeIf(type -> !type.supportsAfk(scenery));
        return eligible;
    }

    public double fieldOfView(double normal) {
        return useGameFov ? normal : FOV.clamp(customFov);
    }

    public double cameraRadius(double aspect, double normalFov) {
        // Enclose the .05-block near-plane corners at any camera rotation.
        double halfHeight = .05 * Math.tan(Math.toRadians(fieldOfView(normalFov)) / 2);
        return Math.max(.25, Math.sqrt(.05 * .05 + halfHeight * halfHeight * (1 + aspect * aspect)) + .001);
    }
}
