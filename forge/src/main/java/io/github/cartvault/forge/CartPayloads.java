package io.github.cartvault.forge;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;

import io.github.cartvault.storage.CartStore;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

public final class CartPayloads {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String INLINE_KEY = "Contraption";
    private static final String REFERENCE_KEY = "cart_vault";
    private static final int MAX_PAYLOAD_BYTES = 512 * 1024 * 1024;

    private CartPayloads() {
    }

    public static ItemStack externalize(ItemStack stack, OrientedContraptionEntity entity) {
        CompoundTag data = stack.getTag();
        if (data == null || !data.contains(INLINE_KEY, Tag.TAG_COMPOUND) || !(entity.level() instanceof ServerLevel level)) {
            return stack;
        }
        CompoundTag payload = data.getCompound(INLINE_KEY);

        UUID id;
        try {
            if (payload.sizeInBytes() > MAX_PAYLOAD_BYTES) {
                throw new IOException("Minecart contraption exceeds the Create:NBT No! DB Yes! NBT budget");
            }
            id = store(level).write(stream -> NbtIo.writeCompressed(payload, stream));
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Failed to store minecart contraption at {} in {}", entity.blockPosition(), level.dimension().location(), failure);
            return stack;
        }

        data.putUUID(REFERENCE_KEY, id);
        data.remove(INLINE_KEY);
        return stack;
    }

    public static boolean hasReference(ItemStack stack) {
        CompoundTag data = stack.getTag();
        return data != null && !data.contains(INLINE_KEY, Tag.TAG_COMPOUND) && data.contains(REFERENCE_KEY);
    }

    public static boolean place(ServerLevel level, ItemStack stack, AbstractMinecart cart, Direction facing) {
        CompoundTag data = stack.getTag();
        if (data == null || !data.hasUUID(REFERENCE_KEY)) {
            return false;
        }

        UUID id = data.getUUID(REFERENCE_KEY);
        OrientedContraptionEntity assembly;
        try {
            CompoundTag payload = store(level).read(id, CartPayloads::readPayload);
            Direction orientation = Direction.valueOf(payload.getString("InitialOrientation"));
            Contraption contraption = Contraption.fromNBT(level, payload, false);
            if (contraption.getBlocks().isEmpty()) {
                throw new IOException("Minecart contraption contains no blocks");
            }
            assembly = facing == null
                ? OrientedContraptionEntity.create(level, contraption, orientation)
                : OrientedContraptionEntity.createAtYaw(level, contraption, orientation, facing.toYRot());
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Failed to restore minecart contraption {} in {}", id, level.dimension().location(), failure);
            return false;
        }

        if (!level.addFreshEntity(cart)) {
            return false;
        }
        if (!assembly.startRiding(cart)) {
            cart.discard();
            return false;
        }
        assembly.setPos(cart.getX(), cart.getY(), cart.getZ());
        if (!level.addFreshEntity(assembly)) {
            // Removing the assembly first keeps Create from disassembling it when it dismounts.
            assembly.setRemoved(Entity.RemovalReason.DISCARDED);
            cart.discard();
            return false;
        }
        stack.shrink(1);
        return true;
    }

    private static CompoundTag readPayload(InputStream stream) throws IOException {
        try (DataInputStream input = new DataInputStream(new BufferedInputStream(new GZIPInputStream(stream)))) {
            CompoundTag payload = NbtIo.read(input, new NbtAccounter(MAX_PAYLOAD_BYTES));
            if (input.read() != -1) {
                throw new IOException("Unexpected data after the minecart contraption");
            }
            CompoundTag blocks = payload.getCompound("Blocks");
            if (!payload.contains("Type", Tag.TAG_STRING) || !payload.contains("Anchor", Tag.TAG_COMPOUND)
                || blocks.getList("Palette", Tag.TAG_COMPOUND).isEmpty() || blocks.getList("BlockList", Tag.TAG_COMPOUND).isEmpty()) {
                throw new IOException("Incomplete contraption payload");
            }
            return payload;
        }
    }

    private static CartStore store(ServerLevel level) {
        var server = level.getServer();
        return CartStore.forServer(server, server.getWorldPath(LevelResource.ROOT));
    }
}
