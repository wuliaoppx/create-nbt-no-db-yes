package io.github.cartvault.neoforge;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import com.simibubi.create.api.contraption.ContraptionType;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.mounted.MountedContraption;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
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
        MountedChecks storages = MountedChecks.read(level, payload, blocks);
        Contraption restored;
        if (source != null) {
            if (source.getType() != mounted.getType() || !blocks.equals(source.getBlocks()) || !anchor.equals(source.anchor)) {
                throw new IOException("Contraption changed while encoding blocks");
            }
            storages.compare(source.getStorage());
            // A dry run must not enqueue collision work for an entity that will never exist.
            mounted.readNBT(level, payload.copy(), false);
            restored = mounted;
        } else {
            restored = Contraption.fromNBT(level, payload, false);
        }
        if (!(restored instanceof MountedContraption cart) || !blocks.equals(restored.getBlocks())
            || !anchor.equals(restored.anchor) || (payload.contains("RotationMode")
            && !cart.rotationMode.name().equals(payload.getString("RotationMode")))) {
            throw new IOException("Contraption did not restore its original structure");
        }
        storages.compare(restored.getStorage());
        return restored;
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
        CompoundTag pos = parent.getCompound(key);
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
