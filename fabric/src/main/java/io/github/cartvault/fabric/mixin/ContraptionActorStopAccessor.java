package io.github.cartvault.fabric.mixin;

import com.zurrtum.create.content.contraptions.AbstractContraptionEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = AbstractContraptionEntity.class, remap = false)
public interface ContraptionActorStopAccessor {
    @Accessor("skipActorStop")
    void cartVault$setSkipActorStop(boolean skipActorStop);
}
