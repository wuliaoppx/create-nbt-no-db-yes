package io.github.cartvault.neoforge.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;

@Mixin(value = AbstractContraptionEntity.class, remap = false)
public interface ContraptionActorStopAccessor {
    @Accessor("skipActorStop")
    void cartVault$setSkipActorStop(boolean skipActorStop);
}
