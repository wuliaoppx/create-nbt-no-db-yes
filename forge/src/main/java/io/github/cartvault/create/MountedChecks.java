package io.github.cartvault.create;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.api.contraption.storage.fluid.MountedFluidStorage;
import com.simibubi.create.api.contraption.storage.fluid.MountedFluidStorageType;
import com.simibubi.create.api.contraption.storage.item.MountedItemStorage;
import com.simibubi.create.api.contraption.storage.item.MountedItemStorageType;
import com.simibubi.create.content.contraptions.MountedStorageManager;
import com.simibubi.create.content.fluids.tank.FluidTankBlockEntity;
import com.simibubi.create.infrastructure.config.AllConfigs;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.fluids.FluidStack;

/** Validate the actual storages Create installed, including any accepted via resultOrPartial. */
final class MountedChecks {
    private static final long MAX_MOUNTED_SLOTS = 4L * 1024 * 1024;
    private static final Set<String> SLOT_TYPES = Set.of("create:simple", "create:chest", "create:dispenser", "create:vault");
    private long declaredSlots;
    private final DynamicOps<Tag> ops = NbtOps.INSTANCE;
    private final Map<BlockPos, StructureBlockInfo> blocks;
    private final Map<BlockPos, Mount<MountedItemStorage>> items = new HashMap<>();
    private final Map<BlockPos, Mount<MountedFluidStorage>> fluids = new HashMap<>();

    private record Mount<T>(CompoundTag data, T strict, boolean legacy) {
    }

    private MountedChecks(Map<BlockPos, StructureBlockInfo> blocks) {
        this.blocks = blocks;
    }

    static MountedChecks read(ServerLevel level, CompoundTag payload, Map<BlockPos, StructureBlockInfo> blocks) throws IOException {
        MountedChecks checks = new MountedChecks(blocks);
        checks.readEntries(payload, "items", "Storage", MountedItemStorage.CODEC, checks.items);
        checks.readEntries(payload, "fluids", "FluidStorage", MountedFluidStorage.CODEC, checks.fluids);
        return checks;
    }

    private <T> void readEntries(CompoundTag payload, String key, String oldKey, Codec<T> codec,
                                 Map<BlockPos, Mount<T>> mounts) throws IOException {
        boolean inventory = key.equals("items");
        for (Tag element : ContraptionChecks.compounds(payload, key)) {
            CompoundTag entry = (CompoundTag) element;
            BlockPos pos = ContraptionChecks.position(entry, "pos");
            if (!blocks.containsKey(pos) || mounts.containsKey(pos) || !entry.contains("storage", Tag.TAG_COMPOUND)) {
                throw new IOException("Invalid, duplicate or detached " + key + " at " + pos);
            }
            CompoundTag data = entry.getCompound("storage");
            if (inventory) {
                accountSlots(data.getCompound("value"), "size");
            }
            T strict = inventory && plainSlots(data) ? null : complete(codec.parse(ops, data), key + " at " + pos);
            mounts.put(pos, new Mount<>(data, strict, false));
        }
        for (Tag element : ContraptionChecks.compounds(payload, oldKey)) {
            CompoundTag entry = (CompoundTag) element;
            BlockPos pos = ContraptionChecks.position(entry, "Pos");
            CompoundTag data = entry.getCompound("Data");
            if (!blocks.containsKey(pos) || mounts.containsKey(pos) || data.isEmpty()) {
                throw new IOException("Invalid legacy " + oldKey + " at " + pos);
            }
            if (inventory) {
                accountSlots(data, "Size");
            }
            mounts.put(pos, new Mount<>(data, null, true));
        }
    }

    // These Create ItemSlots codecs only carry size, slot -> (vanilla id, count). A dropped
    // slot or defaulted value cannot survive the exact re-encode of the installed handler.
    // Arbitrary tags and third-party codecs can return a partial that re-encodes
    // identically, so retain a strict DataResult check for those.
    private static boolean plainSlots(CompoundTag data) {
        if (!SLOT_TYPES.contains(data.getString("type"))) {
            return false;
        }
        CompoundTag value = data.getCompound("value");
        if (!value.contains("size", Tag.TAG_INT) || !value.contains("items", Tag.TAG_COMPOUND)) {
            return false;
        }
        CompoundTag slots = value.getCompound("items");
        for (String key : slots.getAllKeys()) {
            int slot;
            try {
                slot = Integer.parseInt(key);
            } catch (NumberFormatException malformed) {
                return false;
            }
            CompoundTag stack = slots.getCompound(key);
            ResourceLocation id = ResourceLocation.tryParse(stack.getString("id"));
            if (slot < 0 || slot >= value.getInt("size") || id == null || !id.getNamespace().equals("minecraft")
                || BuiltInRegistries.ITEM.get(id) == Items.AIR || stack.size() != 2
                || !stack.contains("Count", Tag.TAG_ANY_NUMERIC) || stack.getInt("Count") < 1) {
                return false;
            }
        }
        return true;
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

    void compare(MountedStorageManager restored, MountedStorageManager source) throws IOException {
        var inventory = restored.getAllItemStorages(); // includes internal and non-fuel stores
        var tanks = restored.getFluids().storages;
        if (inventory.size() != items.size() || tanks.size() != fluids.size()
            || (source != null && (source.getAllItemStorages().size() != items.size()
                || source.getFluids().storages.size() != fluids.size()))) {
            throw new IOException("Mounted storage count changed during conversion");
        }
        long slots = 0;
        for (var entry : items.entrySet()) {
            BlockPos pos = entry.getKey();
            var mount = entry.getValue();
            MountedItemStorage found = inventory.get(pos);
            // MountedStorageManager.unmount silently skips mismatched types, including legacy Fallback.
            if (found == null || found.type != MountedItemStorageType.REGISTRY.get(blocks.get(pos).state().getBlock())) {
                throw new IOException("Missing or incompatible mounted inventory at " + pos);
            }
            if (found.getSlots() < 0 || (slots += found.getSlots()) > MAX_MOUNTED_SLOTS) {
                throw new IOException("Excessive mounted inventory size");
            }
            if (mount.legacy()) {
                compareLegacyItems(mount.data(), found);
            } else {
                if (!mount.data().equals(complete(MountedItemStorage.CODEC.encodeStart(ops, found), "items at " + pos))) {
                    throw new IOException("Lossy mounted inventory decode at " + pos);
                }
                if (mount.strict() != null) {
                    compareItems(pos, mount.strict(), found);
                }
            }
            if (source != null) {
                compareItems(pos, source.getAllItemStorages().get(pos), found);
            }
        }
        for (var entry : fluids.entrySet()) {
            BlockPos pos = entry.getKey();
            var mount = entry.getValue();
            MountedFluidStorage found = tanks.get(pos);
            if (found == null || found.type != MountedFluidStorageType.REGISTRY.get(blocks.get(pos).state().getBlock())) {
                throw new IOException("Missing or incompatible mounted fluid storage at " + pos);
            }
            if (mount.legacy()) {
                compareLegacyFluid(mount.data(), found);
            } else {
                Tag encoded = complete(MountedFluidStorage.CODEC.encodeStart(ops, found), "fluids at " + pos);
                if (!sameFluidData(mount.data(), encoded)) {
                    throw new IOException("Lossy mounted fluid decode at " + pos);
                }
                compareFluids(pos, mount.strict(), found);
            }
            if (source != null) {
                compareFluids(pos, source.getFluids().storages.get(pos), found);
            }
        }
        for (var block : blocks.values()) {
            checkOwner(block, inventory.get(block.pos()), tanks.get(block.pos()));
        }
    }

    static int vaultSlots(StructureBlockInfo block) throws IOException {
        // ItemStackHandler.deserializeNBT restores Size, falling back to the configured size only if absent.
        var saved = block.nbt() == null ? null : block.nbt().getCompound("Inventory");
        if (saved == null || !saved.contains("Size")) {
            return AllConfigs.server().logistics.vaultCapacity.get();
        }
        int size = saved.getInt("Size");
        if (!saved.contains("Size", Tag.TAG_INT) || size < 1 || size > MAX_MOUNTED_SLOTS) {
            throw new IOException("Invalid vault block inventory size at " + block.pos());
        }
        return size;
    }

    private void checkOwner(StructureBlockInfo block, MountedItemStorage inventory, MountedFluidStorage tank) throws IOException {
        var state = block.state();
        BlockPos pos = block.pos();
        // Each half of a double chest has its own mount. SimpleMountedStorage requires exact equality.
        int fixed = 0;
        if (state.is(Blocks.BARREL) || state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST)
            || (state.getBlock() instanceof ShulkerBoxBlock && BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace().equals("minecraft"))) {
            fixed = 27;
        } else if (state.is(Blocks.DISPENSER) || state.is(Blocks.DROPPER)) {
            fixed = 9;
        }
        if (fixed != 0 && (inventory == null || inventory.getSlots() != fixed)) {
            throw new IOException("Expected " + fixed + " mounted slots at " + pos);
        }
        CompoundTag data = block.nbt();
        if (AllBlocks.ITEM_VAULT.has(state)) {
            int limit = vaultSlots(block);
            // Empty excess slots can still be filled while moving. Rotation can swap the controller's tag.
            if (inventory == null || inventory.getSlots() < 1 || inventory.getSlots() > limit) {
                throw new IOException("Missing or oversized mounted vault at " + pos);
            }
            if (data != null && data.contains("Controller")) {
                var controller = blocks.get(ContraptionChecks.position(data, "Controller"));
                if (controller != null && vaultSlots(controller) != limit) {
                    throw new IOException("Mixed vault capacities at " + pos);
                }
            }
        }
        if (AllBlocks.FLUID_TANK.has(state)) {
            boolean controller = data == null || !data.contains("Controller")
                || pos.equals(ContraptionChecks.position(data, "Controller"));
            if (controller != (tank != null)) {
                throw new IOException("Missing or misplaced mounted fluid tank at " + pos);
            }
            if (controller) {
                int width = data == null ? 1 : data.getInt("Size");
                int height = data == null ? 1 : data.getInt("Height");
                if (width < 1 || width > FluidTankBlockEntity.getMaxSize() || height < 1 || height > FluidTankBlockEntity.getMaxHeight()
                    || tank.getTanks() != 1) {
                    throw new IOException("Invalid tank dimensions at " + pos);
                }
                long target = (long) width * width * height * FluidTankBlockEntity.getCapacityMultiplier();
                int amount = tank.getFluidInTank(0).getAmount();
                int capacity = tank.getTankCapacity(0);
                // The mounted handler can accept more fluid before disassembly, even if currently empty.
                if (target > Integer.MAX_VALUE || capacity <= 0 || capacity > target || amount < 0 || amount > capacity) {
                    throw new IOException("Incompatible mounted tank capacity or amount at " + pos);
                }
            }
        }
    }

    private static void compareItems(BlockPos pos, MountedItemStorage expected, MountedItemStorage found) throws IOException {
        if (expected == null || found.type != expected.type || found.getSlots() != expected.getSlots()) {
            throw new IOException("Mounted inventory changed at " + pos);
        }
        for (int i = 0; i < found.getSlots(); i++) {
            if (!ItemStack.matches(found.getStackInSlot(i), expected.getStackInSlot(i))) {
                throw new IOException("Mounted item changed at " + pos + ", slot " + i);
            }
        }
    }

    // Draining a potion can leave its Tag on an empty Forge stack. Create discards only this
    // tag when decoding. Never normalize a missing/unknown registry id or a nonzero amount.
    private static boolean sameFluidData(CompoundTag data, Tag encoded) {
        if (data.equals(encoded)) {
            return true;
        }
        if (!"create:fluid_tank".equals(data.getString("type"))) {
            return false;
        }
        CompoundTag normalized = data.copy();
        CompoundTag fluid = (normalized.contains("value") ? normalized.getCompound("value") : normalized).getCompound("fluid");
        if (!"minecraft:empty".equals(fluid.getString("FluidName")) || !fluid.contains("Amount", Tag.TAG_INT)
            || fluid.getInt("Amount") != 0 || !fluid.contains("Tag", Tag.TAG_COMPOUND)) {
            return false;
        }
        fluid.remove("Tag");
        return normalized.equals(encoded);
    }

    private static boolean sameFluid(FluidStack a, FluidStack b) {
        return a.isFluidStackIdentical(b) || (a.getFluid() == Fluids.EMPTY && b.getFluid() == Fluids.EMPTY
            && a.getAmount() == 0 && b.getAmount() == 0);
    }

    private static void compareFluids(BlockPos pos, MountedFluidStorage expected, MountedFluidStorage found) throws IOException {
        if (expected == null || found.type != expected.type || found.getTanks() != expected.getTanks()) {
            throw new IOException("Mounted tank changed at " + pos);
        }
        for (int i = 0; i < found.getTanks(); i++) {
            if (found.getTankCapacity(i) != expected.getTankCapacity(i)
                || !sameFluid(found.getFluidInTank(i), expected.getFluidInTank(i))) {
                throw new IOException("Mounted fluid changed at " + pos + ", tank " + i);
            }
        }
    }

    // Pre-codec inline items used ItemStackHandler slots and a single tank per position.
    private static void compareLegacyItems(CompoundTag data, MountedItemStorage storage) throws IOException {
        if (data.contains("Size") && data.getInt("Size") != storage.getSlots()) {
            throw new IOException("Legacy inventory size changed");
        }
        Set<Integer> seen = new HashSet<>();
        for (Tag element : ContraptionChecks.compounds(data, "Items")) {
            CompoundTag tag = (CompoundTag) element;
            int slot = tag.getInt("Slot");
            ItemStack stack = ItemStack.of(tag);
            if (!tag.contains("Slot", Tag.TAG_ANY_NUMERIC) || !seen.add(slot) || slot < 0 || slot >= storage.getSlots()
                || stack.isEmpty() || !ItemStack.matches(storage.getStackInSlot(slot), stack)) {
                throw new IOException("Invalid legacy item: " + tag.getString("id") + " in slot " + slot);
            }
        }
        CompoundTag supplied = data.getCompound("ProvidedStack");
        if (!supplied.isEmpty() && ItemStack.of(supplied).isEmpty()) {
            throw new IOException("Invalid legacy creative crate item: " + supplied.getString("id"));
        }
    }

    private static void compareLegacyFluid(CompoundTag data, MountedFluidStorage storage) throws IOException {
        CompoundTag tag = data.contains("Bottomless") ? data.getCompound("ProvidedStack") : data;
        FluidStack fluid = FluidStack.loadFluidStackFromNBT(tag);
        if (storage.getTanks() != 1 || (fluid.isEmpty() && (tag.getInt("Amount") != 0
            || (tag.contains("FluidName") && !"minecraft:empty".equals(tag.getString("FluidName")))))
            || !sameFluid(storage.getFluidInTank(0), fluid)) {
            throw new IOException("Invalid legacy fluid: " + tag.getString("FluidName"));
        }
    }
}
