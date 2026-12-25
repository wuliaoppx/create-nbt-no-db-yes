package io.github.cartvault.neoforge.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import com.google.common.collect.Multimap;
import com.simibubi.create.content.contraptions.Contraption;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;

@Mixin(value = Contraption.class, remap = false)
public interface MultiblockAccessor {
    @Accessor("capturedMultiblocks")
    Multimap<BlockPos, StructureBlockInfo> cartVault$getCapturedMultiblocks();
}
