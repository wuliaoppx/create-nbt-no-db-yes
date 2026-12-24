package io.github.cartvault.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;
import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.api.contraption.ContraptionType;
import com.zurrtum.create.api.contraption.storage.fluid.MountedFluidStorage;
import com.zurrtum.create.api.contraption.storage.fluid.MountedFluidStorageType;
import com.zurrtum.create.api.contraption.storage.item.MountedItemStorage;
import com.zurrtum.create.api.contraption.storage.item.MountedItemStorageType;
import com.zurrtum.create.content.contraptions.Contraption;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import com.zurrtum.create.content.contraptions.mounted.MountedContraption;
import com.zurrtum.create.content.fluids.tank.storage.FluidTankMountedStorage;
import com.zurrtum.create.infrastructure.fluids.FluidStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.storage.TagValueInput;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Validate both the serialized contract and the actual result of Create Fly's tolerant reader. */
record CartPayload(MountedContraption contraption, Direction orientation) {
    // Bound dense ItemStackHandler allocations independently of the sparse NBT representation.
    private static final int MAX_MOUNTED_SLOTS = 4 * 1024 * 1024;

    static CartPayload decode(ServerLevel level, CompoundTag payload, @Nullable OrientedContraptionEntity original)
        throws IOException {
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        ContraptionType type = read(payload, "Type", ContraptionType.CODEC, ops);
        BlockPos anchor = position(payload, "Anchor", ops);
        Direction orientation = read(payload, "InitialOrientation", Direction.CODEC, ops);
        var blocks = blocks(payload.getCompound("Blocks").orElseThrow(), ops);
        var items = mounts(payload, "items", blocks, ops);
        var fluids = mounts(payload, "fluids", blocks, ops);

        var problems = new ProblemReporter.Collector();
        Contraption restored = Contraption.fromData(level,
            TagValueInput.create(problems, level.registryAccess(), payload), false);
        if (!problems.isEmpty()) {
            throw new IOException("Incomplete Create Fly minecart contraption: " + problems.getReport());
        }
        // Permit registered subclasses that actually implement the mounted format, not e.g. a piston.
        if (!(restored instanceof MountedContraption mounted) || mounted.getType() != type
            || !anchor.equals(mounted.anchor) || !blocks.equals(mounted.getBlocks())) {
            throw new IOException("Mismatched minecart type, anchor or blocks");
        }
        var storage = mounted.getStorage();
        var actualItems = storage.getAllItemStorages();
        var actualFluids = storage.getFluids().storages;
        checkContents(items, actualItems, MountedItemStorage.CODEC, ops, "items");
        checkContents(fluids, actualFluids, MountedFluidStorage.CODEC, ops, "fluids");
        for (var block : blocks.values()) {
            var pos = block.pos();
            var state = block.state();
            if (state.is(Blocks.BARREL) || state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST)) {
                if (!actualItems.containsKey(pos) || actualItems.get(pos).getContainerSize() != 27) {
                    throw new IOException("Missing or incompatible container at " + pos);
                }
            }
            if (state.is(AllBlocks.FLUID_TANK)) {
                // captureMultiblock stores the local controller position even on the controller itself.
                var data = block.nbt();
                boolean controller = data == null || !data.contains("Controller")
                    || pos.equals(position(data, "Controller", ops));
                if (controller != actualFluids.containsKey(pos)) {
                    throw new IOException("Missing or misplaced fluid tank at " + pos);
                }
            }
        }
        for (var fluid : actualFluids.values()) {
            if (fluid instanceof FluidTankMountedStorage tank && tank.getFluid().getAmount() > tank.getCapacity()) {
                throw new IOException("Mounted fluid exceeds tank capacity");
            }
        }
        if (original != null) {
            checkOriginal(original, mounted, orientation);
        }
        return new CartPayload(mounted, orientation);
    }

    private static Map<BlockPos, StructureBlockInfo> blocks(CompoundTag data, DynamicOps<Tag> ops) throws IOException {
        ListTag palette = data.getList("Palette").orElseThrow();
        if (palette.isEmpty() || palette.size() > 65536) {
            throw new IOException("Invalid minecart block palette size " + palette.size());
        }
        var states = new BlockState[palette.size()];
        for (int index = 0; index < states.length; index++) {
            Tag encoded = palette.get(index);
            BlockState state = BlockState.CODEC.parse(ops, encoded).getOrThrow(IOException::new);
            // BlockState.CODEC treats invalid Properties as absent. Verify the complete state.
            if (state.isAir() || !encoded.equals(BlockState.CODEC.encodeStart(ops, state).getOrThrow(IOException::new))) {
                throw new IOException("Invalid minecart block state at palette index " + index + ": " + state);
            }
            states[index] = state;
        }
        Map<BlockPos, StructureBlockInfo> blocks = new HashMap<>();
        for (Tag tag : data.getList("BlockList").orElseThrow()) {
            if (!(tag instanceof CompoundTag entry) || !(entry.get("Pos") instanceof LongTag packed)
                || !(entry.get("State") instanceof IntTag index) || index.value() < 0 || index.value() >= states.length
                || entry.contains("Data") && !(entry.get("Data") instanceof CompoundTag)) {
                throw new IOException("Invalid BlockList entry: expected Pos, State and optional Data");
            }
            BlockPos pos = BlockPos.of(packed.value());
            var block = new StructureBlockInfo(pos, states[index.value()], (CompoundTag) entry.get("Data"));
            if (blocks.put(pos, block) != null) {
                throw new IOException("Duplicate minecart block at " + pos);
            }
        }
        var origin = blocks.get(BlockPos.ZERO);
        if (origin == null || !origin.state().is(AllBlocks.MINECART_ANCHOR) || blocks.size() < 2) {
            throw new IOException("Expected a minecart anchor at the origin and a mounted structure");
        }
        return blocks;
    }

    private static Map<BlockPos, CompoundTag> mounts(CompoundTag payload, String key,
        Map<BlockPos, StructureBlockInfo> blocks, DynamicOps<Tag> ops) throws IOException {
        Map<BlockPos, CompoundTag> mounts = new HashMap<>();
        long slots = 0;
        for (Tag tag : payload.getList(key).orElseThrow(() -> new IOException("Missing " + key + " list"))) {
            if (!(tag instanceof CompoundTag entry) || !(entry.get("storage") instanceof CompoundTag storage)) {
                throw new IOException("Missing mounted " + key + " storage");
            }
            BlockPos pos = position(entry, "pos", ops);
            var block = blocks.get(pos);
            if (block == null || mounts.put(pos, storage) != null) {
                throw new IOException("Missing or duplicate mounted " + key + " position " + pos);
            }
            // Unmount silently ignores a storage registered for a different block.
            var owner = block.state().getBlock();
            if (key.equals("items")) {
                if (read(storage, "type", MountedItemStorageType.CODEC, ops) != MountedItemStorageType.REGISTRY.get(owner)) {
                    throw new IOException("Incompatible item storage at " + pos);
                }
                // A sparse ItemSlots map can otherwise request a huge dense handler before decoding fails.
                if (storage.get("value") instanceof CompoundTag value && value.contains("size")) {
                    if (!(value.get("size") instanceof IntTag size) || size.value() < 0
                        || (slots += size.value()) > MAX_MOUNTED_SLOTS) {
                        throw new IOException("Invalid or excessive mounted inventory size at " + pos);
                    }
                }
            } else if (read(storage, "type", MountedFluidStorageType.CODEC, ops) != MountedFluidStorageType.REGISTRY.get(owner)) {
                throw new IOException("Incompatible fluid storage at " + pos);
            }
        }
        return mounts;
    }

    private static <T> void checkContents(Map<BlockPos, CompoundTag> expected, Map<BlockPos, T> actual,
        Codec<T> codec, DynamicOps<Tag> ops, String key) throws IOException {
        if (!expected.keySet().equals(actual.keySet())) {
            throw new IOException("Create Fly omitted mounted " + key);
        }
        // Re-encode the storages Create actually installed, not a second independently decoded copy.
        // This catches skipped slots/components and the codecs' silent count/amount defaults.
        for (var entry : actual.entrySet()) {
            Tag encoded = codec.encodeStart(ops, entry.getValue()).getOrThrow(IOException::new);
            if (!expected.get(entry.getKey()).equals(encoded)) {
                throw new IOException("Lossy mounted " + key + " at " + entry.getKey());
            }
        }
    }

    private static void checkOriginal(OrientedContraptionEntity original, MountedContraption restored,
        Direction orientation) throws IOException {
        Contraption live = original.getContraption();
        if (original.getInitialOrientation() != orientation || live.getType() != restored.getType()
            || !live.anchor.equals(restored.anchor) || !live.getBlocks().equals(restored.getBlocks())) {
            throw new IOException("Encoding changed the minecart structure");
        }
        var items = live.getStorage().getAllItemStorages();
        var fluids = live.getStorage().getFluids().storages;
        var restoredItems = restored.getStorage().getAllItemStorages();
        var restoredFluids = restored.getStorage().getFluids().storages;
        if (!items.keySet().equals(restoredItems.keySet()) || !fluids.keySet().equals(restoredFluids.keySet())) {
            throw new IOException("Encoding changed mounted storage positions");
        }
        for (var pos : items.keySet()) {
            var before = items.get(pos);
            var after = restoredItems.get(pos);
            if (before.type != after.type || before.getContainerSize() != after.getContainerSize()) {
                throw new IOException("Encoding changed mounted inventory at " + pos);
            }
            for (int i = 0; i < before.getContainerSize(); i++) {
                if (!ItemStack.matches(before.getItem(i), after.getItem(i))) {
                    throw new IOException("Encoding changed mounted item at " + pos + " slot " + i);
                }
            }
        }
        for (var pos : fluids.keySet()) {
            var before = fluids.get(pos);
            var after = restoredFluids.get(pos);
            if (before.type != after.type || before.size() != after.size()
                || before.getMaxAmountPerStack() != after.getMaxAmountPerStack()) {
                throw new IOException("Encoding changed mounted tank at " + pos);
            }
            for (int i = 0; i < before.size(); i++) {
                var a = before.getStack(i);
                var b = after.getStack(i);
                if (a.getAmount() != b.getAmount() || !FluidStack.areFluidsAndComponentsEqual(a, b)) {
                    throw new IOException("Encoding changed mounted fluid at " + pos + " tank " + i);
                }
            }
        }
    }

    private static BlockPos position(CompoundTag tag, String key, DynamicOps<Tag> ops) throws IOException {
        if (!(tag.get(key) instanceof IntArrayTag array) || array.size() != 3) {
            throw new IOException("Expected a three-int position: " + key);
        }
        return read(tag, key, BlockPos.CODEC, ops);
    }

    private static <T> T read(CompoundTag tag, String key, Codec<T> codec, DynamicOps<Tag> ops) throws IOException {
        Tag value = tag.get(key);
        if (value == null) {
            throw new IOException("Missing minecart contraption field " + key);
        }
        return codec.parse(ops, value).getOrThrow(IOException::new);
    }
}
