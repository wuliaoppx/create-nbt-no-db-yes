package io.github.cartvault.fabric.mixin;

import java.util.Map;
import java.util.UUID;

import com.google.common.collect.Multimap;
import com.zurrtum.create.content.contraptions.Contraption;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = Contraption.class, remap = false)
public interface ContraptionAccessor {
    @Accessor("capturedMultiblocks")
    Multimap<BlockPos, StructureBlockInfo> cartVault$getCapturedMultiblocks();

    @Accessor("stabilizedSubContraptions")
    Map<UUID, ?> cartVault$getStabilizedSubContraptions();
}
