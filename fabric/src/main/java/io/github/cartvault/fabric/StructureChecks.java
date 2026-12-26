package io.github.cartvault.fabric;

import com.mojang.serialization.DynamicOps;
import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.api.behaviour.movement.MovementBehaviour;
import com.zurrtum.create.content.contraptions.actors.roller.RollerMovementBehaviour;
import com.zurrtum.create.content.kinetics.base.BlockBreakingMovementBehaviour;
import com.zurrtum.create.content.contraptions.mounted.MountedContraption;
import com.zurrtum.create.content.kinetics.deployer.DeployerMovementBehaviour;
import com.zurrtum.create.content.kinetics.deployer.DeployerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.storage.TagValueOutput;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.HashSet;
import java.util.Map;

/** Cross-references that Fly can skip or leave null until the next tick, save or disassembly. */
final class StructureChecks {
    private StructureChecks() {}

    static void checkBlocksAndActors(CompoundTag payload, MountedContraption mounted,
        Map<BlockPos, StructureBlockInfo> blocks, DynamicOps<Tag> ops) throws IOException {
        var encoded = optionalList(payload, "Actors");
        var actors = mounted.getActors();
        if (encoded.size() != actors.size()) {
            throw new IOException("Create Fly omitted a movement actor");
        }
        var seen = new HashSet<BlockPos>();
        for (int i = 0; i < actors.size(); i++) {
            var actor = actors.get(i);
            var pos = actor.getLeft().pos();
            var context = actor.getRight();
            if (!(encoded.get(i) instanceof CompoundTag entry) || !pos.equals(position(entry.get("Pos"), "Actors.Pos"))
                || !seen.add(pos) || context == null || !pos.equals(context.localPos) || context.data == null
                || !context.motion.isFinite() || !context.relativeMotion.isFinite()
                || context.position != null && !context.position.isFinite()) {
                throw new IOException("Duplicate or invalid movement actor at " + pos);
            }
            if (MovementBehaviour.REGISTRY.get(context.state) instanceof DeployerMovementBehaviour) {
                var block = blocks.get(pos);
                if (block == null) {
                    throw new IOException("Missing deployer at " + pos);
                }
                var data = requireData(block, ops);
                checkDeployer(data, context.data.get("HeldItem"), ops, pos);
                // DisabledActors initializes the player and removes the stopped block's Inventory.
                // Compare exactly what stopMoving would save, without stopping or discarding it.
                if (data.contains("Inventory") && context.disabled && context.temporaryData instanceof DeployerPlayer player) {
                    var problems = new ProblemReporter.Collector();
                    var output = TagValueOutput.createWithContext(problems, context.world.registryAccess());
                    player.cast().getInventory().save(output.list("Inventory", ItemStackWithSlot.CODEC));
                    if (!problems.isEmpty() || !output.buildResult().equals(data.get("Inventory"))) {
                        throw new IOException("Deployer inventory changed during transfer at " + pos);
                    }
                    var adjusted = data.copy();
                    adjusted.remove("Inventory");
                    blocks.put(pos, new StructureBlockInfo(pos, block.state(), adjusted));
                }
            } else if (MovementBehaviour.REGISTRY.get(context.state) instanceof BlockBreakingMovementBehaviour) {
                checkBreakerContext(context.data, pos, ops);
            }
        }
        if (!blocks.equals(mounted.getBlocks())) {
            throw new IOException("Mismatched minecart blocks");
        }
        // Contraption.addBlock registers an actor for each such state. DisabledActors changes
        // context.disabled but never removes the actor or its context from this list.
        for (var block : mounted.getBlocks().values()) {
            var behaviour = MovementBehaviour.REGISTRY.get(block.state());
            if ((behaviour != null) != seen.contains(block.pos())) {
                throw new IOException("Missing or unexpected movement actor at " + block.pos());
            }
            if (behaviour instanceof DeployerMovementBehaviour) {
                requireData(block, ops);
            } else if (behaviour instanceof RollerMovementBehaviour) {
                // Fly indexes the three RollingMode values directly, defaulting to zero.
                var value = requireData(block, ops).get("ScrollValue");
                if (value != null && (!(value instanceof IntTag mode) || mode.value() < 0 || mode.value() > 2)) {
                    throw new IOException("Invalid roller ScrollValue at " + block.pos());
                }
            }
        }
    }

    private static void checkBreakerContext(CompoundTag data, BlockPos pos, DynamicOps<Tag> ops) throws IOException {
        Tag waiting = data.get("WaitingTicks");
        if (waiting != null && (!(waiting instanceof IntTag ticks) || ticks.value() < 0 || ticks.value() > 10
            || !validBlockPos(data.get("LastPos"), ops))) {
            throw new IOException("Invalid breaker cooldown at " + pos);
        }
        if (data.contains("LastPos") && !validBlockPos(data.get("LastPos"), ops)) {
            throw new IOException("Invalid breaker LastPos at " + pos);
        }
        if (data.contains("BreakingPos") && !validBlockPos(data.get("BreakingPos"), ops)) {
            throw new IOException("Invalid breaker BreakingPos at " + pos);
        }
        if (data.contains("Progress") && !(data.get("Progress") instanceof IntTag)
            || data.contains("TicksUntilNextProgress") && !(data.get("TicksUntilNextProgress") instanceof IntTag)) {
            throw new IOException("Invalid breaker progress at " + pos);
        }
    }

    private static boolean validBlockPos(@Nullable Tag value, DynamicOps<Tag> ops) {
        if (value == null) {
            return false;
        }
        try {
            BlockPos position = BlockPos.CODEC.parse(ops, value).getOrThrow(IOException::new);
            return value.equals(BlockPos.CODEC.encodeStart(ops, position).getOrThrow(IOException::new));
        } catch (IOException | RuntimeException failure) {
            return false;
        }
    }

    private static void checkDeployer(CompoundTag data, @Nullable Tag held, DynamicOps<Tag> ops, BlockPos pos) throws IOException {
        for (Tag entry : optionalList(data, "Overflow")) {
            deployerStack(entry, true, ops, pos);
        }
        ItemStack hand = held == null ? ItemStack.EMPTY : deployerStack(held, false, ops, pos);
        if (!data.contains("Inventory")) {
            return;
        }
        if (!(data.get("Inventory") instanceof CompoundTag inventory)) {
            throw new IOException("Invalid deployer inventory at " + pos);
        }
        ItemStack inventoryHand = ItemStack.EMPTY;
        var used = new HashSet<Integer>();
        for (Tag entry : optionalList(inventory, "Inventory")) {
            if (!(entry instanceof CompoundTag slot) || !(slot.get("Slot") instanceof ByteTag index)) {
                throw new IOException("Invalid deployer inventory slot at " + pos);
            }
            int number = Byte.toUnsignedInt(index.value());
            if (number >= Inventory.INVENTORY_SIZE || !used.add(number)) {
                throw new IOException("Invalid or duplicate deployer inventory slot " + number + " at " + pos);
            }
            CompoundTag stack = slot.copy();
            stack.remove("Slot");
            ItemStack item = deployerStack(stack, false, ops, pos);
            if (number == 0) {
                inventoryHand = item;
            }
        }
        if (held != null && !MountedItemChecks.sameItem(hand, inventoryHand, ops)) {
            throw new IOException("Conflicting deployer HeldItem and Inventory slot 0 at " + pos);
        }
    }

    private static ItemStack deployerStack(Tag tag, boolean optional, DynamicOps<Tag> ops, BlockPos pos) throws IOException {
        if (optional && tag instanceof CompoundTag empty && empty.isEmpty()) {
            return ItemStack.EMPTY;
        }
        var item = ItemStack.CODEC.parse(ops, tag).getOrThrow(IOException::new);
        var encoded = ItemStack.CODEC.encodeStart(ops, item).getOrThrow(IOException::new);
        if (tag instanceof CompoundTag data && !data.contains("count") && item.getCount() == 1
            && encoded instanceof CompoundTag copy) {
            copy.remove("count");
        }
        if (item.isEmpty() || !tag.equals(encoded)) {
            throw new IOException("Invalid or lossy deployer item at " + pos);
        }
        return item;
    }

    static void checkMultiblocks(CompoundTag payload, Map<BlockPos, StructureBlockInfo> blocks,
        DynamicOps<Tag> ops) throws IOException {
        var controllers = new HashSet<BlockPos>();
        var captured = new HashSet<BlockPos>();
        for (var tag : optionalList(payload, "CapturedMultiblocks")) {
            if (!(tag instanceof CompoundTag group) || !(group.get("Parts") instanceof ListTag parts) || parts.isEmpty()) {
                throw new IOException("Missing captured multiblock parts");
            }
            var controller = position(group.get("Controller"), "CapturedMultiblocks.Controller");
            if (!controllers.add(controller)) {
                throw new IOException("Duplicate captured multiblock controller at " + controller);
            }
            // Split assemblies may refer to a controller outside the captured structure. The listed
            // parts themselves must exist: Fly blindly inserts blocks.get(pos) into the multimap.
            var owner = blocks.get(controller);
            boolean includesController = false;
            for (var part : parts) {
                var pos = position(part, "CapturedMultiblocks.Parts");
                var block = blocks.get(pos);
                if (block == null || !captured.add(pos)) {
                    throw new IOException("Missing or duplicate captured multiblock part at " + pos);
                }
                if (owner == null) {
                    owner = block;
                }
                var data = requireData(block, ops);
                if (!block.state().is(owner.state().getBlock())
                    || !controller.equals(position(data.get("Controller"), "Data.Controller"))) {
                    throw new IOException("Incompatible captured multiblock part at " + pos);
                }
                includesController |= pos.equals(controller);
            }
            if (!includesController && blocks.containsKey(controller)) {
                throw new IOException("Omitted captured multiblock controller at " + controller);
            }
        }
        // A single vault/tank stores its own local Controller but has no multiblock entry.
        for (var block : blocks.values()) {
            var state = block.state();
            var data = block.nbt();
            if ((state.is(AllBlocks.FLUID_TANK) || state.is(AllBlocks.ITEM_VAULT)) && data != null
                && data.contains("Controller") && !captured.contains(block.pos())
                && !block.pos().equals(position(data.get("Controller"), "Data.Controller"))) {
                throw new IOException("Omitted captured multiblock part at " + block.pos());
            }
        }
    }

    private static CompoundTag requireData(StructureBlockInfo block, DynamicOps<Tag> ops) throws IOException {
        var data = block.nbt();
        if (data == null || !block.state().hasBlockEntity() || data.contains("id")
            && !BuiltInRegistries.BLOCK_ENTITY_TYPE.byNameCodec().parse(ops, data.get("id"))
                .getOrThrow(IOException::new).isValid(block.state())) {
            throw new IOException("Missing or incompatible block entity data at " + block.pos());
        }
        return data;
    }

    private static ListTag optionalList(CompoundTag payload, String key) throws IOException {
        if (!payload.contains(key)) {
            return new ListTag();
        }
        return payload.getList(key).orElseThrow(() -> new IOException("Expected a list for " + key));
    }

    static BlockPos position(@Nullable Tag tag, String key) throws IOException {
        if (!(tag instanceof IntArrayTag array) || array.size() != 3) {
            throw new IOException("Expected a three-int position: " + key);
        }
        int[] xyz = array.getAsIntArray();
        return new BlockPos(xyz[0], xyz[1], xyz[2]);
    }
}
