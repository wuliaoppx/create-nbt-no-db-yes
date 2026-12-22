package io.github.cartvault.neoforge;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.simibubi.create.AllDataComponents;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;

import io.github.cartvault.storage.CartStore;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.storage.LevelResource;

public final class CartPayloads {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String REFERENCE_KEY = "cart_vault";
    private static final int MAX_PAYLOAD_BYTES = 512 * 1024 * 1024;

    private CartPayloads() {
    }

    public static ItemStack externalize(ItemStack stack, OrientedContraptionEntity entity) {
        CompoundTag payload = stack.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
        if (payload == null || !(entity.level() instanceof ServerLevel level)) {
            return stack;
        }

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

        CustomData.update(DataComponents.CUSTOM_DATA, stack, customData -> customData.putUUID(REFERENCE_KEY, id));
        stack.remove(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
        return stack;
    }

    public static boolean hasReference(ItemStack stack) {
        // Explicit inline data takes precedence for legacy items and items restored from backups.
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).contains(REFERENCE_KEY)
            && !stack.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
    }

    public static boolean place(ServerLevel level, ItemStack stack, AbstractMinecart cart, Direction facing) {
        CompoundTag reference = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (!reference.hasUUID(REFERENCE_KEY)) {
            return false;
        }

        UUID id = reference.getUUID(REFERENCE_KEY);
        Contraption contraption;
        Direction orientation;
        try {
            CompoundTag payload = store(level).read(id, CartPayloads::readPayload);
            orientation = Direction.valueOf(payload.getString("InitialOrientation"));
            contraption = Contraption.fromNBT(level, payload, false);
            if (contraption.getBlocks().isEmpty()) {
                throw new IOException("Minecart contraption contains no blocks");
            }
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Failed to restore minecart contraption {} in {}", id, level.dimension().location(), failure);
            return false;
        }

        OrientedContraptionEntity assembly = facing == null
            ? OrientedContraptionEntity.create(level, contraption, orientation)
            : OrientedContraptionEntity.createAtYaw(level, contraption, orientation, facing.toYRot());
        if (!level.addFreshEntity(cart)) {
            return false;
        }
        if (!assembly.startRiding(cart)) {
            cart.discard();
            return false;
        }
        assembly.setPos(cart.getX(), cart.getY(), cart.getZ());
        if (!level.addFreshEntity(assembly)) {
            // Create disassembles living contraptions when they stop riding.
            assembly.setRemoved(Entity.RemovalReason.DISCARDED);
            cart.discard();
            return false;
        }
        stack.shrink(1);
        return true;
    }

    private static CompoundTag readPayload(InputStream stream) throws IOException {
        try (DataInputStream data = new DataInputStream(new BufferedInputStream(new GZIPInputStream(stream)))) {
            CompoundTag payload = NbtIo.read(data, NbtAccounter.create(MAX_PAYLOAD_BYTES));
            if (data.read() != -1) {
                throw new IOException("Unexpected data after the minecart contraption");
            }
            CompoundTag blocks = payload.getCompound("Blocks");
            if (!payload.contains("Type", Tag.TAG_STRING) || !payload.contains("Anchor", Tag.TAG_INT_ARRAY)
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
