package dev.ohneb.afkcinematics.mixin.input;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(KeyMapping.class)
public interface KeyMappingAccess {
    @Accessor("key") InputConstants.Key afkCinematics$key();
    @Accessor("isDown") void afkCinematics$down(boolean down);
    @Accessor("clickCount") void afkCinematics$clicks(int count);
}
