package io.github.cartvault.fabric;

import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.content.contraptions.Contraption;
import com.zurrtum.create.content.contraptions.StructureTransform;
import com.zurrtum.create.content.fluids.tank.FluidTankBlockEntity;
import com.zurrtum.create.content.fluids.tank.storage.FluidTankMountedStorage;
import com.zurrtum.create.infrastructure.config.AllConfigs;
import io.github.cartvault.fabric.mixin.ContraptionAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;

import java.io.IOException;
import java.util.Collection;

/** Read-only preview of Create Fly's controller swaps and unmounts at the cart's current yaw. */
final class MultiblockSafety {
    private MultiblockSafety() {}

    static boolean canDisassemble(Contraption contraption, StructureTransform t) throws IOException {
        var blocks = contraption.getBlocks();
        var items = contraption.getStorage().getAllItemStorages();
        var fluids = contraption.getStorage().getFluids().storages;
        var groups = ((ContraptionAccessor) contraption).cartVault$getCapturedMultiblocks();
        for (var group : groups.asMap().entrySet()) {
            BlockPos key = group.getKey();
            var original = blocks.get(key);
            // Create does not swap a controller left outside the assembly.
            if (original == null || !original.state().is(AllBlocks.FLUID_TANK) && !original.state().is(AllBlocks.ITEM_VAULT)) {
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
            if (original.state().is(AllBlocks.FLUID_TANK)
                && (t.rotationAxis != Axis.Y || t.rotation == Rotation.NONE
                    || !(fluids.get(key) instanceof FluidTankMountedStorage) || fluids.containsKey(other)
                    || items.containsKey(key) || items.containsKey(other))) {
                return false; // RotatedTankMixin cannot route this swap.
            }
        }

        // Include single blocks and partial groups. Check cargo now, not the handler's old capacity.
        for (var block : blocks.values()) {
            BlockPos pos = block.pos();
            if (block.state().is(AllBlocks.FLUID_TANK) && fluids.get(pos) instanceof FluidTankMountedStorage tank
                && !fitsTank(block, tank.getFluid().getAmount())) {
                return false;
            }
            if (block.state().is(AllBlocks.ITEM_VAULT)) {
                // Every Fly vault has the same configured size, even after a tag swap. The compact
                // snapshot must load before applyInventoryToBlock writes the live slots over it.
                int limit = AllConfigs.server().logistics.vaultCapacity.get();
                if (block.nbt() != null && block.nbt().getListOrEmpty("Inventory").size() > limit) {
                    return false;
                }
                var inventory = items.get(pos);
                for (int slot = limit; inventory != null && slot < inventory.getContainerSize(); slot++) {
                    if (!inventory.getItem(slot).isEmpty()) {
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
        int width = data == null ? 1 : data.getIntOr("Size", 0);
        int height = data == null ? 1 : data.getIntOr("Height", 0);
        int unit = FluidTankBlockEntity.getCapacityMultiplier();
        if (width < 1 || width > FluidTankBlockEntity.getMaxSize() || height < 1 || unit < 1) {
            return false;
        }
        long volume = (long) width * width * height;
        return volume <= Integer.MAX_VALUE / unit && amount >= 0 && amount <= volume * unit;
    }
}
