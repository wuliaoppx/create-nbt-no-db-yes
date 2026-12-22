package io.github.cartvault.fabric;

import com.mojang.logging.LogUtils;
import com.zurrtum.create.AllDataComponents;
import com.zurrtum.create.api.contraption.ContraptionType;
import com.zurrtum.create.content.contraptions.Contraption;
import io.github.cartvault.storage.CartStore;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.TagValueInput;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

public final class CartVault {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String REFERENCE_KEY = "cart_vault";
    private static final int MAX_PAYLOAD_BYTES = 512 * 1024 * 1024;
    private static final ScopedValue<Placement> ACTIVE_PLACEMENT = ScopedValue.newInstance();

    private CartVault() {
    }

    public static boolean store(ServerLevel level, ItemStack item) {
        CompoundTag payload = item.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
        if (payload == null) {
            return false;
        }

        try {
            validatePayload(payload);
            if (payload.sizeInBytes() > MAX_PAYLOAD_BYTES) {
                throw new IOException("Minecart contraption exceeds the Create:NBT No! DB Yes! NBT budget");
            }
            UUID id = store(level).write(stream -> NbtIo.writeCompressed(payload, stream));
            CustomData.update(DataComponents.CUSTOM_DATA, item, tag -> tag.store(REFERENCE_KEY, UUIDUtil.CODEC, id));
            item.remove(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
            return true;
        } catch (IOException | RuntimeException exception) {
            LOGGER.warn("Could not save the picked-up minecart contraption", exception);
            return false;
        }
    }

    public static boolean hasReference(ItemStack item) {
        CustomData customData = item.get(DataComponents.CUSTOM_DATA);
        return !item.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA)
            && customData != null && customData.copyTag().contains(REFERENCE_KEY);
    }

    public static @Nullable Placement forPlacement(ServerLevel level, ItemStack item) {
        CustomData customData = item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        if (item.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA) || customData.isEmpty()) {
            return new Placement(item, null);
        }
        CompoundTag data = customData.copyTag();
        if (!data.contains(REFERENCE_KEY)) {
            return new Placement(item, null);
        }

        UUID id = null;
        try {
            if (data.get(REFERENCE_KEY) instanceof IntArrayTag) {
                id = data.read(REFERENCE_KEY, UUIDUtil.CODEC).orElse(null);
            }
            if (id == null) {
                throw new IOException("Invalid Create:NBT No! DB Yes! UUID");
            }
            CompoundTag payload = store(level).read(id, CartVault::readPayload);
            var problems = new ProblemReporter.Collector();
            Contraption contraption = Contraption.fromData(level,
                TagValueInput.create(problems, level.registryAccess(), payload), false);
            if (!problems.isEmpty()) {
                throw new IOException("Invalid Create Fly minecart contraption: " + problems.getReport());
            }
            ItemStack placementItem = item.copy();
            placementItem.set(AllDataComponents.MINECRAFT_CONTRAPTION_DATA, payload);
            return new Placement(placementItem, contraption);
        } catch (IOException | RuntimeException exception) {
            LOGGER.warn("Could not restore minecart contraption {}", id, exception);
            return null;
        }
    }

    public static @Nullable Contraption decodedFor(ItemStack item) {
        if (ACTIVE_PLACEMENT.isBound() && ACTIVE_PLACEMENT.get().item() == item) {
            return ACTIVE_PLACEMENT.get().contraption();
        }
        return null;
    }

    public record Placement(ItemStack item, @Nullable Contraption contraption) {
        public void attach(Runnable upstreamAttachment) {
            if (contraption == null) {
                upstreamAttachment.run();
            } else {
                // Reuse the contraption decoded before spawning through Create's normal attachment logic.
                ScopedValue.where(ACTIVE_PLACEMENT, this).run(upstreamAttachment);
            }
        }
    }

    private static CartStore store(ServerLevel level) {
        var server = level.getServer();
        return CartStore.forServer(server, server.getWorldPath(LevelResource.ROOT));
    }

    private static CompoundTag readPayload(InputStream stream) throws IOException {
        try (DataInputStream data = new DataInputStream(new BufferedInputStream(new GZIPInputStream(stream)))) {
            CompoundTag payload = NbtIo.read(data, NbtAccounter.create(MAX_PAYLOAD_BYTES));
            // Check the gzip trailer as well as the NBT document.
            if (data.read() != -1) {
                throw new IOException("Unexpected data after the minecart contraption");
            }
            validatePayload(payload);
            return payload;
        }
    }

    private static void validatePayload(CompoundTag payload) throws IOException {
        if (payload.read("Type", ContraptionType.CODEC).isEmpty()
            || payload.read("Anchor", BlockPos.CODEC).isEmpty()
            || payload.read("InitialOrientation", Direction.CODEC).isEmpty()
            || payload.getCompound("Blocks").isEmpty()) {
            throw new IOException("Invalid Create Fly minecart contraption data");
        }
    }
}
