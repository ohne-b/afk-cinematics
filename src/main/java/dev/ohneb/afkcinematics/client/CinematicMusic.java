package dev.ohneb.afkcinematics.client;

import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.mixin.audio.MusicManagerAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Items;

public final class CinematicMusic {
    private static Track owned;
    private static Recast recast;
    private static String previousDisc = "";
    private static final String[] DISCS = {"cat", "blocks", "chirp", "far", "mall", "mellohi", "stal", "strad", "ward", "wait", "otherside", "relic", "creator", "creator_music_box", "precipice"};
    private static final RandomSource RANDOM = RandomSource.create();

    private CinematicMusic() { }

    public static boolean manages() {
        return owned != null && access().afkCinematics$current() == owned;
    }

    private record Recast(PlayerContext context, long expires) {
        boolean valid(Minecraft client, CinematicConfig config) {
            var player = context.player;
            return context.current(client) && System.nanoTime() - expires < 0
                && player.isAlive() && !player.isSpectator() && player.hurtTime == 0
                && !client.isPaused() && AfkCinematics.screen() == null
                && (client.isWindowActive() || config.unfocused) && config.enabled && config.autoFishing
                && (player.getMainHandItem().is(Items.FISHING_ROD) || player.getOffhandItem().is(Items.FISHING_ROD));
        }
    }

    public static void tick() {
        var client = Minecraft.getInstance();
        var config = AfkCinematics.config();
        boolean playing = AfkCinematics.showing();
        boolean enabled = config.music && config.musicVolume > 0;
        if (recast != null && (playing || !enabled || !recast.valid(client, config))) recast = null;
        boolean wanted = enabled && (playing || AfkCinematics.sleeping() || recast != null);
        if (!wanted && owned == null) return;
        var access = access();
        if (owned != null) {
            // Paused sound engines do not advance tickable fades.
            if ((!wanted && client.isPaused()) || access.afkCinematics$current() != owned
                || owned.isStopped() || !client.getSoundManager().isActive(owned)) clear();
            else owned.fading = !wanted || owned.skip || !owned.matches(config);
        }
        if (wanted && playing && !AfkCinematics.sleeping() && owned == null && access.afkCinematics$current() == null
            && client.options.getSoundSourceVolume(SoundSource.MUSIC) > 0
            && client.options.getSoundSourceVolume(SoundSource.MASTER) > 0) {
            SoundEvent sound = nextSound(config);
            if (sound == null) return;
            owned = new Track(sound, config, access.afkCinematics$delay());
            access.afkCinematics$current(owned);
            client.getSoundManager().play(owned);
        }
    }

    public static void clear() {
        recast = null;
        if (owned == null) return;
        var client = Minecraft.getInstance();
        client.getSoundManager().stop(owned);
        var access = access();
        if (access.afkCinematics$current() == owned) {
            access.afkCinematics$current(null);
            access.afkCinematics$delay(Math.max(100, owned.savedDelay));
        }
        owned = null;
    }

    static void finishCast(PlayerContext context) {
        if (manages()) recast = new Recast(context, System.nanoTime() + 5_000_000_000L);
    }

    public static void next() { if (manages()) owned.skip = true; }

    public static int enabled(boolean enabled) {
        var store = AfkCinematics.store();
        var draft = store.config().copy();
        draft.music = enabled;
        boolean saved = store.save(draft);
        var player = Minecraft.getInstance().player;
        if (player != null) {
            String key = saved ? (enabled ? "music.on" : "music.off") : (store.readable() ? "save_error" : "read_error");
            var message = net.minecraft.network.chat.Component.translatable("ohneb_afk_cinematics." + key);
            //? if >=26.1 {
            /*player.sendSystemMessage(message);
            *///?} else {
            player.displayClientMessage(message, false);
            //?}
        }
        return saved ? 1 : 0;
    }

    public static boolean customAvailable(String value) {
        var id = Identifier.tryParse(value);
        var event = id == null ? null : Minecraft.getInstance().getSoundManager().getSoundEvent(id);
        return event != null && event.getWeight() > 0;
    }

    private static SoundEvent nextSound(CinematicConfig config) {
        String name = switch (config.soundtrack) {
            case GAME -> "minecraft:music.game";
            case CREATIVE -> "minecraft:music.creative";
            case CUSTOM -> config.customMusic;
            case DISCS -> {
                var choices = java.util.Arrays.stream(DISCS).filter(disc -> !disc.equals(previousDisc)).toList();
                previousDisc = choices.get(RANDOM.nextInt(choices.size()));
                yield "minecraft:music_disc." + previousDisc;
            }
        };
        return customAvailable(name) ? SoundEvent.createVariableRangeEvent(Identifier.parse(name)) : null;
    }

    private static MusicManagerAccess access() { return (MusicManagerAccess) Minecraft.getInstance().getMusicManager(); }

    private static final class Track extends AbstractTickableSoundInstance {
        boolean fading, skip;
        final int savedDelay;
        final CinematicConfig.Soundtrack soundtrack;
        final String custom;

        Track(SoundEvent sound, CinematicConfig config, int savedDelay) {
            super(sound, SoundSource.MUSIC, RandomSource.create());
            this.savedDelay = savedDelay;
            soundtrack = config.soundtrack;
            custom = config.customMusic;
            relative = true;
            attenuation = Attenuation.NONE;
            volume = 0.001F;
        }

        boolean matches(CinematicConfig config) {
            return soundtrack == config.soundtrack && (soundtrack != CinematicConfig.Soundtrack.CUSTOM || custom.equals(config.customMusic));
        }

        @Override public void tick() {
            float target = fading ? 0 : CinematicConfig.PERCENT.clamp(AfkCinematics.config().musicVolume) / 100F;
            volume += Math.clamp(target - volume, -0.05F, 0.025F);
            if (fading && volume == 0) stop();
        }
    }
}
