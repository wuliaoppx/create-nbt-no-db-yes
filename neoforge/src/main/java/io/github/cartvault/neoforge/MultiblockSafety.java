package io.github.cartvault.neoforge;

import java.io.IOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.fluids.tank.FluidTankBlockEntity;
import com.simibubi.create.content.fluids.tank.storage.FluidTankMountedStorage;

import io.github.cartvault.neoforge.mixin.MultiblockAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;

/** Read-only preview of Create's controller swaps and unmounts at the cart's current yaw. */
final class MultiblockSafety {
    private MultiblockSafety() {}

    static boolean canDisassemble(Contraption cart, StructureTransform t) throws IOException {
        var blocks = cart.getBlocks();
        var items = cart.getStorage().getAllItemStorages();
        var fluids = cart.getStorage().getFluids().storages;
        var groups = ((MultiblockAccessor) cart).cartVault$getCapturedMultiblocks();
        Map<BlockPos, StructureBlockInfo> swappedVaultTags = new HashMap<>();
        for (var group : groups.asMap().entrySet()) {
            BlockPos key = group.getKey();
            var original = blocks.get(key);
            // Create does not swap a controller left outside the assembly.
            if (original == null || !AllBlocks.FLUID_TANK.has(original.state()) && !AllBlocks.ITEM_VAULT.has(original.state())) {
                continue;
            }
            var parts = group.getValue();
            BlockPos other = controllerSite(parts, t);
            if (key.equals(other)) {
                continue;
            }
            var target = blocks.get(other);
            if (target == null || original.state().getBlock() != target.state().getBlock()
                || !captured(parts, original) || !captured(parts, target)) {
                return false;
            }
            if (AllBlocks.ITEM_VAULT.has(original.state())) {
                // The inventory keys stay put. Only the two receiving block tags trade places.
                swappedVaultTags.put(key, target);
                swappedVaultTags.put(other, original);
            } else if (t.rotationAxis != Axis.Y || t.rotation == Rotation.NONE
                || !(fluids.get(key) instanceof FluidTankMountedStorage) || fluids.containsKey(other)
                || items.containsKey(key) || items.containsKey(other)) {
                return false; // RotatedTankMixin cannot route this swap.
            }
        }

        // Include single blocks and partial groups. Check cargo now, not the handler's old capacity.
        for (var block : blocks.values()) {
            BlockPos pos = block.pos();
            if (AllBlocks.FLUID_TANK.has(block.state()) && fluids.get(pos) instanceof FluidTankMountedStorage tank
                && !fitsTank(block, tank.getFluid().getAmount())) {
                return false;
            }
            if (AllBlocks.ITEM_VAULT.has(block.state())) {
                var inventory = items.get(pos);
                int limit = MountedChecks.vaultSlots(swappedVaultTags.getOrDefault(pos, block));
                for (int slot = limit; inventory != null && slot < inventory.getSlots(); slot++) {
                    if (!inventory.getStackInSlot(slot).isEmpty()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    // translateMultiblockControllers uses the transformed bounding-box corner, not the first occupied cell.
    private static BlockPos controllerSite(Collection<StructureBlockInfo> parts, StructureTransform t) {
        int x = Integer.MAX_VALUE, y = Integer.MAX_VALUE, z = Integer.MAX_VALUE;
        for (var part : parts) {
            BlockPos pos = t.apply(part.pos());
            x = Math.min(x, pos.getX());
            y = Math.min(y, pos.getY());
            z = Math.min(z, pos.getZ());
        }
        return t.unapply(new BlockPos(x, y, z));
    }

    private static boolean captured(Collection<StructureBlockInfo> parts, StructureBlockInfo site) {
        return site.nbt() != null && parts.stream().anyMatch(part -> part.pos().equals(site.pos()) && part.nbt() == site.nbt());
    }

    private static boolean fitsTank(StructureBlockInfo controller, int amount) {
        var data = controller.nbt();
        int width = data == null ? 1 : data.getInt("Size");
        int height = data == null ? 1 : data.getInt("Height");
        int unit = FluidTankBlockEntity.getCapacityMultiplier();
        if (width < 1 || width > FluidTankBlockEntity.getMaxSize() || height < 1 || unit < 1) {
            return false;
        }
        long volume = (long) width * width * height;
        return volume <= Integer.MAX_VALUE / unit && amount >= 0 && amount <= volume * unit;
    }
}
