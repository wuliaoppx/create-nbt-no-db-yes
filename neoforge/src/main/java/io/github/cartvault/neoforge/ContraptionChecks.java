package io.github.cartvault.neoforge;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.mojang.serialization.DynamicOps;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.api.contraption.ContraptionType;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.actors.roller.RollerMovementBehaviour;
import com.simibubi.create.content.contraptions.mounted.MountedContraption;
import com.simibubi.create.content.equipment.bell.HauntedBellMovementBehaviour;
import com.simibubi.create.content.kinetics.base.BlockBreakingMovementBehaviour;
import com.simibubi.create.content.kinetics.deployer.DeployerFakePlayer;
import com.simibubi.create.content.kinetics.deployer.DeployerMovementBehaviour;
import com.simibubi.create.content.logistics.funnel.FunnelMovementBehaviour;
import com.simibubi.create.content.processing.basin.BasinMovementBehaviour;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;

/** Check Create's input before its tolerant readers can default or merge entries. */
final class ContraptionChecks {
    private ContraptionChecks() {
    }

    static Contraption decode(ServerLevel level, CompoundTag payload, Contraption source) throws IOException {
        Direction.valueOf(payload.getString("InitialOrientation"));
        BlockPos anchor = position(payload, "Anchor");
        String type = payload.getString("Type");
        if (!(ContraptionType.fromType(type) instanceof MountedContraption mounted)) {
            throw new IOException("Unknown or non-mounted contraption type: " + type);
        }
        ListTag bounds = payload.getList("BoundsFront", Tag.TAG_FLOAT);
        if (bounds.size() != 6) {
            throw new IOException("Missing or incomplete contraption bounds");
        }
        for (int i = 0; i < bounds.size(); i++) {
            if (!Float.isFinite(bounds.getFloat(i))) {
                throw new IOException("Invalid contraption bounds");
            }
        }

        Map<BlockPos, StructureBlockInfo> blocks = blocks(level, payload);
        int actors = checkActors(level, payload, blocks);
        checkMultiblocks(payload, blocks);
        MountedChecks storages = MountedChecks.read(level, payload, blocks);
        Contraption restored;
        if (source != null) {
            if (source.getType() != mounted.getType() || !blocks.equals(source.getBlocks()) || !anchor.equals(source.anchor)) {
                throw new IOException("Contraption changed while encoding blocks");
            }
            // A dry run must not enqueue collision work for an entity that will never exist.
            mounted.readNBT(level, payload.copy(), false);
            restored = mounted;
        } else {
            restored = Contraption.fromNBT(level, payload, false);
        }
        if (!(restored instanceof MountedContraption cart) || !sameBlocks(blocks, cart)
            || restored.getActors().size() != actors || !anchor.equals(restored.anchor) || (payload.contains("RotationMode")
            && !cart.rotationMode.name().equals(payload.getString("RotationMode")))) {
            throw new IOException("Contraption did not restore its original structure");
        }
        storages.compare(restored.getStorage(), source == null ? null : source.getStorage());
        return restored;
    }

    private static boolean sameBlocks(Map<BlockPos, StructureBlockInfo> expected, MountedContraption cart) {
        // Restoring DisabledActors calls cancelStall, moving the Inventory written by stopMoving
        // into this actor's fake player. Verify every slot before adjusting the detached snapshot.
        for (var actor : cart.getActors()) {
            var context = actor.getRight();
            if (context == null || !context.disabled || !(context.temporaryData instanceof DeployerFakePlayer player)) {
                continue;
            }
            var block = expected.get(actor.getLeft().pos());
            if (block != null && block.nbt() != null && block.nbt().contains("Inventory")
                && MovementBehaviour.REGISTRY.get(block.state()) instanceof DeployerMovementBehaviour) {
                if (!player.getInventory().save(new ListTag()).equals(block.nbt().get("Inventory"))) {
                    return false;
                }
                block.nbt().remove("Inventory");
            }
        }
        return expected.equals(cart.getBlocks());
    }

    private static int checkActors(ServerLevel level, CompoundTag payload,
                                   Map<BlockPos, StructureBlockInfo> blocks) throws IOException {
        // DisabledActors changes flags on these same contexts; it never replaces an Actors entry.
        Map<BlockPos, CompoundTag> contexts = new HashMap<>();
        for (Tag element : compounds(payload, "Actors")) {
            CompoundTag actor = (CompoundTag) element;
            BlockPos pos = position(actor, "Pos");
            if (contexts.put(pos, actor) != null || !actor.contains("Data", Tag.TAG_COMPOUND)
                || !actor.contains("Stall", Tag.TAG_BYTE) || !actor.contains("FirstMovement", Tag.TAG_BYTE)
                || !vector(actor, "Motion") || !vector(actor, "RelativeMotion")
                || (actor.contains("Position") && !vector(actor, "Position"))) {
                throw new IOException("Invalid or duplicate movement context at " + pos);
            }
        }
        int count = contexts.size();
        for (var block : blocks.values()) {
            MovementBehaviour behaviour = MovementBehaviour.REGISTRY.get(block.state());
            if (behaviour == null) {
                continue;
            }
            CompoundTag context = contexts.remove(block.pos());
            if (context == null) {
                throw new IOException("Missing movement context at " + block.pos());
            }
            if (behaviour instanceof BlockBreakingMovementBehaviour) {
                checkBreakerData(context.getCompound("Data"), block.pos());
            }
            // These behaviours dereference blockEntityData on tick, save or stopMoving.
            if (behaviour instanceof DeployerMovementBehaviour || behaviour instanceof BasinMovementBehaviour
                || behaviour instanceof FunnelMovementBehaviour || behaviour instanceof RollerMovementBehaviour
                || behaviour instanceof HauntedBellMovementBehaviour) {
                CompoundTag data = requiredData(block);
                if (behaviour instanceof DeployerMovementBehaviour) {
                    if (data.contains("Owner") && !data.hasUUID("Owner")) {
                        throw new IOException("Invalid deployer owner at " + block.pos());
                    }
                    checkDeployer(level, data, context.getCompound("Data").get("HeldItem"), block.pos());
                } else if (behaviour instanceof RollerMovementBehaviour) {
                    // Create indexes the three RollingMode values directly, defaulting to zero.
                    Tag value = data.get("ScrollValue");
                    if (value != null && (!(value instanceof IntTag mode) || mode.getAsInt() < 0 || mode.getAsInt() > 2)) {
                        throw new IOException("Invalid roller ScrollValue at " + block.pos());
                    }
                }
            }
        }
        if (!contexts.isEmpty()) {
            throw new IOException("Detached movement context at " + contexts.keySet().iterator().next());
        }
        return count;
    }

    private static void checkBreakerData(CompoundTag data, BlockPos actorPos) throws IOException {
        if (data.contains("WaitingTicks")) {
            if (!data.contains("WaitingTicks", Tag.TAG_INT)) {
                throw new IOException("Invalid block breaker wait at " + actorPos);
            }
            int waiting = data.getInt("WaitingTicks");
            if (waiting < 0 || waiting > 10 || !data.contains("LastPos")) {
                throw new IOException("Invalid block breaker wait position at " + actorPos);
            }
            position(data, "LastPos");
        } else if (data.contains("LastPos")) {
            position(data, "LastPos");
        }
        if (data.contains("BreakingPos")) {
            position(data, "BreakingPos");
        }
        for (String key : List.of("Progress", "TicksUntilNextProgress")) {
            if (data.contains(key) && !data.contains(key, Tag.TAG_INT)) {
                throw new IOException("Invalid block breaker progress at " + actorPos);
            }
        }
    }

    private static void checkDeployer(ServerLevel level, CompoundTag data, Tag held, BlockPos pos) throws IOException {
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        for (Tag entry : compounds(data, "Overflow")) {
            deployerStack(entry, true, ops, pos);
        }
        ItemStack hand = held == null ? ItemStack.EMPTY : deployerStack(held, true, ops, pos);
        if (!data.contains("Inventory")) {
            return;
        }
        ItemStack inventoryHand = ItemStack.EMPTY;
        var used = new HashSet<Integer>();
        for (Tag entry : compounds(data, "Inventory")) {
            CompoundTag slot = (CompoundTag) entry;
            if (!slot.contains("Slot", Tag.TAG_BYTE)) {
                throw new IOException("Invalid deployer inventory slot at " + pos);
            }
            int number = Byte.toUnsignedInt(slot.getByte("Slot"));
            boolean valid = number < Inventory.INVENTORY_SIZE || number >= 100 && number < 104 || number == 150;
            if (!valid || !used.add(number)) {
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
            throw new IOException("Conflicting deployer HeldItem and Inventory hand at " + pos);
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

    private static CompoundTag requiredData(StructureBlockInfo block) throws IOException {
        CompoundTag data = block.nbt();
        if (data == null) {
            throw new IOException("Missing block entity data at " + block.pos());
        }
        // Older tags may omit metadata. If present, it must identify a compatible type.
        if (data.contains("id")) {
            ResourceLocation id = ResourceLocation.tryParse(data.getString("id"));
            var type = id == null ? null : BuiltInRegistries.BLOCK_ENTITY_TYPE.get(id);
            if (type == null || !type.isValid(block.state())) {
                throw new IOException("Incompatible block entity at " + block.pos() + ": " + id);
            }
        }
        return data;
    }

    private static boolean vector(CompoundTag parent, String key) {
        ListTag vector = parent.getList(key, Tag.TAG_DOUBLE);
        return vector.size() == 3 && Double.isFinite(vector.getDouble(0))
            && Double.isFinite(vector.getDouble(1)) && Double.isFinite(vector.getDouble(2));
    }

    private static void checkMultiblocks(CompoundTag payload, Map<BlockPos, StructureBlockInfo> blocks) throws IOException {
        Set<BlockPos> controllers = new HashSet<>();
        Set<BlockPos> parts = new HashSet<>();
        for (Tag element : compounds(payload, "CapturedMultiblocks")) {
            CompoundTag group = (CompoundTag) element;
            BlockPos controller = position(group, "Controller");
            ListTag members = compounds(group, "Parts");
            if (!controllers.add(controller) || members.isEmpty()) {
                throw new IOException("Duplicate or empty multiblock at " + controller);
            }
            Block kind = null;
            boolean includesController = false;
            for (Tag member : members) {
                CompoundTag part = (CompoundTag) member;
                // Create accepts both Pos wrappers and pre-1.21 flat XYZ compounds here.
                BlockPos pos = part.contains("Pos") ? position(part, "Pos") : xyz(part, "Parts");
                StructureBlockInfo info = blocks.get(pos);
                if (info == null || !info.state().hasBlockEntity() || !parts.add(pos)
                    || !controller.equals(position(requiredData(info), "Controller"))
                    || (kind != null && info.state().getBlock() != kind)) {
                    throw new IOException("Invalid multiblock part " + pos + " for " + controller);
                }
                kind = info.state().getBlock();
                includesController |= pos.equals(controller);
            }
            // A partial assembly may leave the controller in the world, but Create swaps its
            // data on rotation if the controller position is present in this contraption.
            if (blocks.containsKey(controller) && !includesController) {
                throw new IOException("Multiblock controller not in its own group: " + controller);
            }
        }
    }

    private static Map<BlockPos, StructureBlockInfo> blocks(ServerLevel level, CompoundTag payload) throws IOException {
        boolean legacy = payload.contains("Blocks", Tag.TAG_LIST);
        CompoundTag data = payload.getCompound("Blocks");
        ListTag entries = legacy ? compounds(payload, "Blocks") : compounds(data, "BlockList");
        ListTag palette = compounds(data, "Palette");
        if (entries.isEmpty() || (!legacy && palette.isEmpty()) || palette.size() > 65536) {
            throw new IOException("Empty blocks or invalid palette size");
        }
        BlockState[] states = new BlockState[palette.size()];
        for (int i = 0; i < states.length; i++) {
            states[i] = state(level, palette.getCompound(i));
        }
        Map<BlockPos, StructureBlockInfo> result = new HashMap<>();
        boolean hasContent = false;
        for (int i = 0; i < entries.size(); i++) {
            CompoundTag entry = entries.getCompound(i);
            BlockPos pos;
            BlockState state;
            if (legacy) {
                pos = position(entry, "Pos");
                state = state(level, entry.getCompound("Block"));
            } else {
                int index = entry.getInt("State");
                if (!entry.contains("Pos", Tag.TAG_LONG) || !entry.contains("State", Tag.TAG_INT)
                    || index < 0 || index >= states.length) {
                    throw new IOException("Invalid position or palette index at block " + i);
                }
                pos = BlockPos.of(entry.getLong("Pos"));
                state = states[index];
            }
            if ((entry.contains("Data") && !entry.contains("Data", Tag.TAG_COMPOUND))
                || (entry.contains("UpdateTag") && !entry.contains("UpdateTag", Tag.TAG_COMPOUND))) {
                throw new IOException("Invalid block entity data at " + pos);
            }
            CompoundTag nbt = (CompoundTag) entry.get("Data");
            // Create reads block tags by reference. Keep the pre-transfer state even on placement.
            if (nbt != null && nbt.contains("Inventory")
                && MovementBehaviour.REGISTRY.get(state) instanceof DeployerMovementBehaviour) {
                nbt = nbt.copy();
            }
            if (nbt != null && nbt.contains("id")) {
                ResourceLocation id = ResourceLocation.tryParse(nbt.getString("id"));
                if (id == null || !BuiltInRegistries.BLOCK_ENTITY_TYPE.containsKey(id)) {
                    throw new IOException("Unknown block entity: " + nbt.getString("id"));
                }
            }
            if (result.put(pos, new StructureBlockInfo(pos, state, nbt)) != null) {
                throw new IOException("Duplicate block position " + pos);
            }
            hasContent |= !BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals("create:minecart_anchor");
        }
        // Old fixtures need not include a minecart_anchor block. Anchors alone carry no assembly.
        if (!hasContent) {
            throw new IOException("Contraption contains only anchors");
        }
        return result;
    }

    private static BlockState state(ServerLevel level, CompoundTag tag) throws IOException {
        String name = tag.getString("Name");
        ResourceLocation id = ResourceLocation.tryParse(name);
        if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) {
            throw new IOException("Unknown block: " + name);
        }
        BlockState state = NbtUtils.readBlockState(level.holderLookup(Registries.BLOCK), tag);
        if (state.isAir() || !NbtUtils.writeBlockState(state).equals(tag)) {
            throw new IOException("Invalid or incomplete block state: " + name);
        }
        return state;
    }

    static BlockPos position(CompoundTag parent, String key) throws IOException {
        if (parent.contains(key, Tag.TAG_INT_ARRAY)) {
            return NbtUtils.readBlockPos(parent, key).orElseThrow(() -> new IOException("Invalid position: " + key));
        }
        // Catnip also accepts complete pre-1.21 compound positions, but defaults missing axes to zero.
        return xyz(parent.getCompound(key), key);
    }

    private static BlockPos xyz(CompoundTag pos, String key) throws IOException {
        if (!pos.contains("X", Tag.TAG_INT) || !pos.contains("Y", Tag.TAG_INT) || !pos.contains("Z", Tag.TAG_INT)) {
            throw new IOException("Missing or invalid position: " + key);
        }
        return new BlockPos(pos.getInt("X"), pos.getInt("Y"), pos.getInt("Z"));
    }

    static ListTag compounds(CompoundTag parent, String key) throws IOException {
        if (!parent.contains(key)) {
            return new ListTag();
        }
        if (!(parent.get(key) instanceof ListTag list) || (!list.isEmpty() && list.getElementType() != Tag.TAG_COMPOUND)) {
            throw new IOException("Expected a compound list: " + key);
        }
        return list;
    }
}
