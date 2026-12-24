package io.github.cartvault.neoforge;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.simibubi.create.api.contraption.storage.fluid.MountedFluidStorage;
import com.simibubi.create.api.contraption.storage.fluid.MountedFluidStorageType;
import com.simibubi.create.api.contraption.storage.item.MountedItemStorage;
import com.simibubi.create.api.contraption.storage.item.MountedItemStorageType;
import com.simibubi.create.content.contraptions.MountedStorageManager;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.neoforged.neoforge.fluids.FluidStack;

/** Create accepts partial codec results. Require a complete, reversible result for every mount instead. */
final class MountedChecks {
    private static final long MAX_MOUNTED_SLOTS = 4L * 1024 * 1024;
    private static final ResourceLocation TANK = ResourceLocation.fromNamespaceAndPath("create", "fluid_tank");
    private long declaredSlots;
    private final DynamicOps<Tag> ops;
    private final Map<BlockPos, MountedItemStorage> items = new HashMap<>();
    private final Map<BlockPos, MountedFluidStorage> fluids = new HashMap<>();
    private final Map<BlockPos, CompoundTag> legacyItems = new HashMap<>();
    private final Map<BlockPos, CompoundTag> legacyFluids = new HashMap<>();

    private MountedChecks(ServerLevel level) {
        ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
    }

    static MountedChecks read(ServerLevel level, CompoundTag payload, Map<BlockPos, StructureBlockInfo> blocks) throws IOException {
        MountedChecks checks = new MountedChecks(level);
        checks.readEntries(payload, blocks, "items", "Storage", MountedItemStorage.CODEC, checks.items, checks.legacyItems);
        checks.readEntries(payload, blocks, "fluids", "FluidStorage", MountedFluidStorage.CODEC, checks.fluids, checks.legacyFluids);
        checks.checkOwners(level, blocks);
        return checks;
    }

    private void checkOwners(ServerLevel level, Map<BlockPos, StructureBlockInfo> blocks) throws IOException {
        var tank = level.registryAccess().registryOrThrow(Registries.BLOCK).getOptional(TANK).orElse(null);
        for (var block : blocks.values()) {
            var state = block.state();
            BlockPos pos = block.pos();
            // Each half of a double chest is mounted separately. Legacy handlers have their own layout.
            if ((state.is(Blocks.BARREL) || state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST))
                && !legacyItems.containsKey(pos) && (!items.containsKey(pos) || items.get(pos).getSlots() != 27)) {
                throw new IOException("Missing or incompatible mounted inventory at " + pos);
            }
            if (state.getBlock() == tank && !legacyFluids.containsKey(pos)) {
                // captureMultiblock writes the local Controller even on the controller itself.
                var data = block.nbt();
                boolean controller = data == null || !data.contains("Controller")
                    || pos.equals(ContraptionChecks.position(data, "Controller"));
                if (controller != fluids.containsKey(pos)) {
                    throw new IOException("Missing or misplaced mounted fluid tank at " + pos);
                }
            }
        }
    }

    private <T> void readEntries(CompoundTag payload, Map<BlockPos, StructureBlockInfo> blocks, String key, String oldKey,
                                 Codec<T> codec, Map<BlockPos, T> current, Map<BlockPos, CompoundTag> legacy) throws IOException {
        for (Tag element : ContraptionChecks.compounds(payload, key)) {
            CompoundTag entry = (CompoundTag) element;
            BlockPos pos = ContraptionChecks.position(entry, "pos");
            StructureBlockInfo block = blocks.get(pos);
            if (block == null || current.containsKey(pos) || !entry.contains("storage", Tag.TAG_COMPOUND)) {
                throw new IOException("Invalid, duplicate or detached " + key + " at " + pos);
            }
            CompoundTag data = entry.getCompound("storage");
            String context = key + " at " + pos + " (" + data.getString("type") + ")";
            if (key.equals("items")) {
                accountSlots(data.getCompound("value"), "size");
            }
            T storage = complete(codec.parse(ops, data), context);
            if (!data.equals(complete(codec.encodeStart(ops, storage), context))) {
                throw new IOException("Lossy mounted storage decode: " + context);
            }
            // This is also the condition Create requires to unmount back into the block.
            if ((storage instanceof MountedItemStorage item && item.type != MountedItemStorageType.REGISTRY.get(block.state().getBlock()))
                || (storage instanceof MountedFluidStorage tank && tank.type != MountedFluidStorageType.REGISTRY.get(block.state().getBlock()))) {
                throw new IOException("Mounted storage does not match its block: " + context);
            }
            current.put(pos, storage);
        }
        for (Tag element : ContraptionChecks.compounds(payload, oldKey)) {
            CompoundTag entry = (CompoundTag) element;
            BlockPos pos = ContraptionChecks.position(entry, "Pos");
            CompoundTag data = entry.getCompound("Data");
            if (!blocks.containsKey(pos) || current.containsKey(pos) || data.isEmpty() || legacy.put(pos, data) != null) {
                throw new IOException("Invalid legacy " + oldKey + " at " + pos);
            }
            if (key.equals("items")) {
                accountSlots(data, "Size");
            }
        }
    }

    // Sparse ItemSlots/legacy handlers allocate dense arrays before the ordinary NBT budget can help.
    private void accountSlots(CompoundTag data, String key) throws IOException {
        if (data.contains(key)) {
            int size = data.getInt(key);
            if (!data.contains(key, Tag.TAG_INT) || size < 0 || (declaredSlots += size) > MAX_MOUNTED_SLOTS) {
                throw new IOException("Invalid or excessive mounted inventory size: " + size);
            }
        }
    }

    private static <T> T complete(DataResult<T> result, String context) throws IOException {
        if (result.error().isPresent()) {
            String detail = result.error().get().message();
            throw new IOException("Invalid " + context + ": " + detail.substring(0, Math.min(512, detail.length())));
        }
        return result.result().orElseThrow(() -> new IOException("Missing " + context));
    }

    void compare(MountedStorageManager actual) throws IOException {
        var inventory = actual.getAllItemStorages(); // includes internal and non-fuel stores
        var tanks = actual.getFluids().storages;
        if (inventory.size() != items.size() + legacyItems.size() || tanks.size() != fluids.size() + legacyFluids.size()) {
            throw new IOException("Mounted storage count changed during conversion");
        }
        if (inventory.values().stream().mapToLong(MountedItemStorage::getSlots).sum() > MAX_MOUNTED_SLOTS) {
            throw new IOException("Excessive mounted inventory size");
        }
        for (var entry : items.entrySet()) {
            BlockPos pos = entry.getKey();
            MountedItemStorage expected = entry.getValue();
            MountedItemStorage found = inventory.get(pos);
            if (found == null || found.type != expected.type || found.getSlots() != expected.getSlots()) {
                throw new IOException("Mounted inventory changed at " + pos);
            }
            for (int i = 0; i < found.getSlots(); i++) {
                if (!ItemStack.matches(found.getStackInSlot(i), expected.getStackInSlot(i))) {
                    throw new IOException("Mounted item changed at " + pos + ", slot " + i);
                }
            }
        }
        for (var entry : fluids.entrySet()) {
            BlockPos pos = entry.getKey();
            MountedFluidStorage expected = entry.getValue();
            MountedFluidStorage found = tanks.get(pos);
            if (found == null || found.type != expected.type || found.getTanks() != expected.getTanks()) {
                throw new IOException("Mounted tank changed at " + pos);
            }
            for (int i = 0; i < found.getTanks(); i++) {
                if (found.getTankCapacity(i) != expected.getTankCapacity(i)
                    || !FluidStack.matches(found.getFluidInTank(i), expected.getFluidInTank(i))) {
                    throw new IOException("Mounted fluid changed at " + pos + ", tank " + i);
                }
            }
        }
        for (var entry : legacyItems.entrySet()) {
            compareLegacyItems(entry.getValue(), inventory.get(entry.getKey()));
        }
        for (var entry : legacyFluids.entrySet()) {
            compareLegacyFluid(entry.getValue(), tanks.get(entry.getKey()));
        }
    }

    // Pre-codec inline items used ItemStackHandler slots and a single tank per position.
    private void compareLegacyItems(CompoundTag data, MountedItemStorage storage) throws IOException {
        if (storage == null) {
            throw new IOException("Missing legacy inventory");
        }
        Set<Integer> seen = new HashSet<>();
        for (Tag element : ContraptionChecks.compounds(data, "Items")) {
            CompoundTag tag = (CompoundTag) element;
            int slot = tag.getInt("Slot");
            ItemStack stack = complete(ItemStack.CODEC.parse(ops, tag), "legacy slot " + slot);
            if (!tag.contains("Slot", Tag.TAG_ANY_NUMERIC) || !seen.add(slot) || slot < 0 || slot >= storage.getSlots()
                || stack.isEmpty() || !ItemStack.matches(storage.getStackInSlot(slot), stack)) {
                throw new IOException("Invalid legacy item: " + tag.getString("id") + " in slot " + slot);
            }
        }
        CompoundTag supplied = data.getCompound("ProvidedStack");
        if (!supplied.isEmpty() && complete(ItemStack.CODEC.parse(ops, supplied), "legacy creative crate").isEmpty()) {
            throw new IOException("Invalid legacy creative crate item: " + supplied.getString("id"));
        }
    }

    private void compareLegacyFluid(CompoundTag data, MountedFluidStorage storage) throws IOException {
        CompoundTag tag = data.contains("Bottomless") ? data.getCompound("ProvidedStack") : data;
        FluidStack fluid = tag.contains("id") ? complete(FluidStack.CODEC.parse(ops, tag), "legacy tank") : FluidStack.EMPTY;
        if (storage == null || storage.getTanks() != 1 || (fluid.isEmpty() && tag.getInt("amount") > 0)
            || !FluidStack.matches(storage.getFluidInTank(0), fluid)) {
            throw new IOException("Invalid legacy fluid: " + tag.getString("id"));
        }
    }
}
