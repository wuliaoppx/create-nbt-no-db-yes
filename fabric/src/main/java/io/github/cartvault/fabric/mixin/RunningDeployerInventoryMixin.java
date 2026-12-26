package io.github.cartvault.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.zurrtum.create.api.behaviour.movement.MovementBehaviour;
import com.zurrtum.create.content.contraptions.Contraption;
import com.zurrtum.create.content.contraptions.AbstractContraptionEntity;
import com.zurrtum.create.content.kinetics.deployer.DeployerMovementBehaviour;
import com.zurrtum.create.content.kinetics.deployer.DeployerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.storage.TagValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Mixin(value = Contraption.class, remap = false)
abstract class RunningDeployerInventoryMixin {
    @ModifyExpressionValue(method = "writeBlocksCompound(Lnet/minecraft/world/level/storage/ValueOutput;Z)V",
        at = @At(value = "INVOKE", target = "Ljava/util/Map;values()Ljava/util/Collection;"))
    private Collection<StructureBlockInfo> cartVault$writeRunningDeployerInventories(
        Collection<StructureBlockInfo> blocks, @Local(argsOnly = true) boolean spawnPacket) {
        Contraption contraption = (Contraption) (Object) this;
        AbstractContraptionEntity entity = contraption.entity;
        if (spawnPacket || entity == null || !(entity.level() instanceof ServerLevel level)) {
            return blocks;
        }
        Map<BlockPos, CompoundTag> inventories = new HashMap<>();
        for (var actor : contraption.getActors()) {
            var block = actor.getLeft();
            if (!(MovementBehaviour.REGISTRY.get(actor.getRight().state) instanceof DeployerMovementBehaviour)) {
                continue;
            }
            CompoundTag data = block.nbt() == null ? new CompoundTag() : block.nbt().copy();
            if (actor.getRight().temporaryData instanceof DeployerPlayer player) {
                var problems = new ProblemReporter.Collector();
                var output = TagValueOutput.createWithContext(problems, level.registryAccess());
                player.cast().getInventory().save(output.list("Inventory", ItemStackWithSlot.CODEC));
                if (!problems.isEmpty()) {
                    continue;
                }
                data.put("Inventory", output.buildResult());
            }
            if (data.get("Inventory") instanceof CompoundTag) {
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
