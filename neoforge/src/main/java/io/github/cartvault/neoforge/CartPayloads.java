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
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;

import io.github.cartvault.storage.CartStore;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.storage.LevelResource;

public final class CartPayloads {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String REFERENCE_KEY = "cart_vault";

    private CartPayloads() {
    }

    /** EMPTY is a pickup veto, never permission to hand out the original inline stack. */
    public static ItemStack externalize(ItemStack stack, OrientedContraptionEntity entity) {
        CompoundTag payload = stack.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
        if (payload == null || !(entity.level() instanceof ServerLevel level)) {
            return ItemStack.EMPTY;
        }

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

        CustomData.update(DataComponents.CUSTOM_DATA, stack, customData -> customData.putUUID(REFERENCE_KEY, id));
        stack.remove(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
        return stack;
    }

    public static boolean hasReference(ItemStack stack) {
        // Explicit inline data takes precedence for legacy items and items restored from backups.
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).contains(REFERENCE_KEY)
            && !stack.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
    }

    public static boolean hasPayload(ItemStack stack) {
        return stack.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA) || hasReference(stack);
    }

    static UUID referenceId(ItemStack stack) throws IOException {
        if (stack.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA)) {
            return null;
        }
        CompoundTag reference = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (!reference.hasUUID(REFERENCE_KEY)) {
            throw new IOException("Invalid minecart contraption reference");
        }
        return reference.getUUID(REFERENCE_KEY);
    }

    static CompoundTag load(ServerLevel level, ItemStack stack, UUID id) throws IOException {
        if (id != null) {
            return store(level).read(id, CartPayloads::readPayload);
        }
        CompoundTag inline = stack.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
        NbtBudget.check(inline);
        return inline.copy(); // Create must not mutate the held item on a failed placement.
    }

    private static CompoundTag readPayload(InputStream stream) throws IOException {
        try (DataInputStream data = new DataInputStream(new BufferedInputStream(new GZIPInputStream(stream)))) {
            CompoundTag payload = NbtIo.read(data, NbtAccounter.create(NbtBudget.LIMIT));
            if (data.read() != -1) {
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
