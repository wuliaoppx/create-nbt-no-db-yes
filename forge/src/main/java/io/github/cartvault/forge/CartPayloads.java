package io.github.cartvault.forge;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;

import io.github.cartvault.storage.CartStore;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

public final class CartPayloads {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String INLINE_KEY = "Contraption";
    private static final String REFERENCE_KEY = "cart_vault";

    private CartPayloads() {
    }

    /** EMPTY is a pickup veto, never permission to hand out the original inline stack. */
    public static ItemStack externalize(ItemStack stack, OrientedContraptionEntity entity) {
        CompoundTag data = stack.getTag();
        if (data == null || !data.contains(INLINE_KEY, Tag.TAG_COMPOUND) || !(entity.level() instanceof ServerLevel level)) {
            return ItemStack.EMPTY;
        }
        CompoundTag payload = data.getCompound(INLINE_KEY);

        UUID id;
        try {
            NbtBudget.check(payload);
            if (Direction.valueOf(payload.getString("InitialOrientation")) != entity.getInitialOrientation()) {
                throw new IOException("Minecart orientation changed while encoding");
            }
            ContraptionChecks.decode(level, payload, entity.getContraption());
            id = store(level).write(stream -> NbtIo.writeCompressed(payload, stream));
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Failed to store minecart contraption at {} in {}", entity.blockPosition(), level.dimension().location(), failure);
            return ItemStack.EMPTY;
        }

        data.putUUID(REFERENCE_KEY, id);
        data.remove(INLINE_KEY);
        return stack;
    }

    public static boolean hasReference(ItemStack stack) {
        CompoundTag data = stack.getTag();
        return data != null && !data.contains(INLINE_KEY) && data.contains(REFERENCE_KEY);
    }

    public static boolean hasPayload(ItemStack stack) {
        CompoundTag data = stack.getTag();
        return data != null && (data.contains(INLINE_KEY) || data.contains(REFERENCE_KEY));
    }

    static UUID referenceId(ItemStack stack) throws IOException {
        CompoundTag data = stack.getTag();
        if (data != null && data.contains(INLINE_KEY)) {
            return null;
        }
        if (data == null || !data.hasUUID(REFERENCE_KEY)) {
            throw new IOException("Invalid minecart contraption reference");
        }
        return data.getUUID(REFERENCE_KEY);
    }

    static CompoundTag load(ServerLevel level, ItemStack stack, UUID id) throws IOException {
        if (id != null) {
            return store(level).read(id, CartPayloads::readPayload);
        }
        CompoundTag inline = stack.getTag().getCompound(INLINE_KEY);
        NbtBudget.check(inline);
        return inline.copy(); // Create must not mutate the held item on a failed placement.
    }

    private static CompoundTag readPayload(InputStream stream) throws IOException {
        try (DataInputStream input = new DataInputStream(new BufferedInputStream(new GZIPInputStream(stream)))) {
            CompoundTag payload = NbtIo.read(input, new NbtAccounter(NbtBudget.LIMIT));
            if (input.read() != -1) {
                throw new IOException("Unexpected data after the minecart contraption");
            }
            return payload;
        }
    }

    private static CartStore store(ServerLevel level) {
        var server = level.getServer();
        return CartStore.forServer(server, server.getWorldPath(LevelResource.ROOT));
    }
}
