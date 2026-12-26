package io.github.cartvault.neoforge.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.kinetics.deployer.DeployerFakePlayer;
import com.simibubi.create.content.kinetics.deployer.DeployerMovementBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Mixin(value = Contraption.class, remap = false)
abstract class RunningDeployerInventoryMixin {
    @ModifyExpressionValue(method = "writeBlocksCompound(Z)Lnet/minecraft/nbt/CompoundTag;",
        at = @At(value = "INVOKE", target = "Ljava/util/Map;values()Ljava/util/Collection;"))
    private Collection<StructureBlockInfo> cartVault$writeRunningDeployerInventories(
        Collection<StructureBlockInfo> blocks, @Local(argsOnly = true) boolean spawnPacket) {
        Contraption contraption = (Contraption) (Object) this;
        AbstractContraptionEntity entity = contraption.entity;
        if (spawnPacket || entity == null || entity.level().isClientSide()) {
            return blocks;
        }
        Map<BlockPos, CompoundTag> inventories = new HashMap<>();
        for (var actor : contraption.getActors()) {
            var block = actor.getLeft();
            if (!(MovementBehaviour.REGISTRY.get(block.state()) instanceof DeployerMovementBehaviour)) {
                continue;
            }
            CompoundTag data = block.nbt() == null ? new CompoundTag() : block.nbt().copy();
            if (actor.getRight().temporaryData instanceof DeployerFakePlayer player) {
                data.put("Inventory", player.getInventory().save(new ListTag()));
            }
            if (data.contains("Inventory", net.minecraft.nbt.Tag.TAG_LIST)) {
                inventories.put(block.pos(), data);
            }
        }
        if (inventories.isEmpty()) {
            return blocks;
        }
        List<StructureBlockInfo> result = new ArrayList<>(blocks.size());
        for (var block : blocks) {
            CompoundTag data = inventories.get(block.pos());
            result.add(data == null ? block : new StructureBlockInfo(block.pos(), block.state(), data));
        }
        return result;
    }
}
