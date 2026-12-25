package io.github.cartvault.neoforge.mixin;

import java.util.IdentityHashMap;
import java.util.Map;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.google.common.collect.Multimap;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.fluids.tank.storage.FluidTankMountedStorage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;

@Mixin(value = Contraption.class, remap = false)
abstract class RotatedTankMixin {
    @Shadow protected Multimap<BlockPos, StructureBlockInfo> capturedMultiblocks;
    @Unique private Map<StructureBlockInfo, BlockPos> cartVault$tankKeys;

    @Inject(method = "addBlocksToWorld", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
        target = "Lcom/simibubi/create/content/contraptions/Contraption;translateMultiblockControllers(Lcom/simibubi/create/content/contraptions/StructureTransform;)V"))
    private void cartVault$trackTankSwaps(Level level, StructureTransform transform, CallbackInfo callback) {
        cartVault$tankKeys = null;
        if (!(level instanceof ServerLevel)
            || transform.rotationAxis != Axis.Y || transform.rotation == Rotation.NONE || capturedMultiblocks.isEmpty()) {
            return;
        }

        Contraption cart = (Contraption) (Object) this;
        var fluids = cart.getStorage().getFluids().storages;
        var items = cart.getStorage().getAllItemStorages();
        for (var group : capturedMultiblocks.asMap().entrySet()) {
            BlockPos key = group.getKey();
            StructureBlockInfo oldSite = cart.getBlocks().get(key);
            if (oldSite == null || !(fluids.get(key) instanceof FluidTankMountedStorage) || items.containsKey(key)) {
                continue;
            }

            // Captured parts retain their original tags. Create swaps the tag references in
            // blocks, not the mounted storage keys. Require both sides of that exact swap.
            StructureBlockInfo original = null;
            StructureBlockInfo newSite = null;
            for (StructureBlockInfo part : group.getValue()) {
                if (part.pos().equals(key)) {
                    original = part;
                } else if (part.nbt() == oldSite.nbt()) {
                    newSite = cart.getBlocks().get(part.pos());
                }
            }
            if (original == null || newSite == null || newSite.nbt() != original.nbt()
                || newSite.state().getBlock() != oldSite.state().getBlock()
                || fluids.containsKey(newSite.pos()) || items.containsKey(newSite.pos())) {
                continue;
            }
            if (cartVault$tankKeys == null) {
                cartVault$tankKeys = new IdentityHashMap<>();
            }
            cartVault$tankKeys.put(newSite, key);
            cartVault$tankKeys.put(oldSite, newSite.pos());
        }
    }

    // Route the live tank exactly once, retaining Create's type checks and original world positions.
    @ModifyArg(method = "addBlocksToWorld", index = 1, at = @At(value = "INVOKE", target =
        "Lcom/simibubi/create/content/contraptions/MountedStorageManager;unmount(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplate$StructureBlockInfo;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;)V"))
    private StructureBlockInfo cartVault$tankStorageKey(StructureBlockInfo block) {
        BlockPos key = cartVault$tankKeys == null ? null : cartVault$tankKeys.remove(block);
        return key == null ? block : new StructureBlockInfo(key, block.state(), block.nbt());
    }
}
