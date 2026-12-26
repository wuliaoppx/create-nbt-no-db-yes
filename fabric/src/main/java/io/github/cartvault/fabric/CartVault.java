package io.github.cartvault.fabric;

import com.mojang.logging.LogUtils;
import com.zurrtum.create.AllDataComponents;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import io.github.cartvault.storage.CartStore;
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
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.NoSuchFileException;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;

public final class CartVault {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String REFERENCE_KEY = "cart_vault";
    private static final ScopedValue<OrientedContraptionEntity> PICKUP = ScopedValue.newInstance();
    // Fly clears WorkingPos even on failed pickups. Track actual connections, including an
    // endpoint still serving the previous stop, without retaining a world or loading chunks.
    private static final Map<OrientedContraptionEntity, Set<InterfaceLink>> INTERFACES = new WeakHashMap<>();

    private CartVault() {
    }

    public static boolean store(ServerLevel level, ItemStack item) {
        return store(level, item, null);
    }

    public static ItemStack capture(ServerLevel level, OrientedContraptionEntity entity, Supplier<ItemStack> create) {
        try {
            ItemStack item = ScopedValue.where(PICKUP, entity).call(create::get);
            if (item.getCount() == 1 && store(level, item, entity)) {
                return item;
            }
        } catch (RuntimeException exception) {
            LOGGER.warn("Could not encode the picked-up minecart contraption", exception);
        }
        return ItemStack.EMPTY;
    }

    // Only turn Create's normally log-only encoding problems into errors for a wrench pickup.
    public static void checkPickupOutput(OrientedContraptionEntity entity, ProblemReporter.Collector problems) {
        if (PICKUP.isBound() && PICKUP.get() == entity && !problems.isEmpty()) {
            throw new IllegalStateException("Incomplete minecart contraption: " + problems.getReport());
        }
    }

    public interface InterfaceLink {
        void cartVault$disconnectIfOwned(OrientedContraptionEntity assembly);
    }

    public static void rememberInterface(OrientedContraptionEntity assembly, InterfaceLink endpoint) {
        synchronized (INTERFACES) {
            INTERFACES.computeIfAbsent(assembly, ignored -> Collections.newSetFromMap(new WeakHashMap<>())).add(endpoint);
        }
    }

    public static void forgetInterface(OrientedContraptionEntity assembly, InterfaceLink endpoint) {
        synchronized (INTERFACES) {
            var endpoints = INTERFACES.get(assembly);
            if (endpoints != null && endpoints.remove(endpoint) && endpoints.isEmpty()) {
                INTERFACES.remove(assembly);
            }
        }
    }

    public static void disconnectPickupInterfaces(OrientedContraptionEntity assembly) {
        CartPlacement.allowPickupRemoval(assembly);
        Set<InterfaceLink> endpoints;
        synchronized (INTERFACES) {
            endpoints = INTERFACES.remove(assembly);
        }
        if (endpoints == null) return;
        for (var endpoint : endpoints) {
            try {
                endpoint.cartVault$disconnectIfOwned(assembly);
            } catch (RuntimeException failure) {
                // Fly clears the capability before notifying neighbours. A callback must not
                // leave both the already delivered reference and the paid-out assembly alive.
                LOGGER.error("Failed to close portable interface on {}", assembly.getUUID(), failure);
            }
        }
    }

    private static boolean store(ServerLevel level, ItemStack item, @Nullable OrientedContraptionEntity original) {
        CompoundTag payload = item.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
        if (payload == null) {
            return false;
        }

        try {
            if (original != null) {
                CartFuel.save(payload, original);
            }
            NbtBudget.check(payload);
            CartPayload.checkEncoding(level, payload, original);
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

    public static @Nullable UUID referenceId(ItemStack item) {
        if (!hasReference(item)) {
            return null;
        }
        CompoundTag data = item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (!(data.get(REFERENCE_KEY) instanceof IntArrayTag id) || id.size() != 4) {
            return null;
        }
        return data.read(REFERENCE_KEY, UUIDUtil.CODEC).orElse(null);
    }

    static @Nullable CartPayload load(ServerLevel level, ItemStack item) throws IOException {
        CompoundTag inline = item.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
        if (inline != null) {
            // Legacy inline data takes precedence over any unrelated or stale reference.
            NbtBudget.check(inline);
            return CartPayload.restore(level, inline.copy());
        }
        CompoundTag data = item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (!data.contains(REFERENCE_KEY)) {
            return null;
        }
        if (!(data.get(REFERENCE_KEY) instanceof IntArrayTag ints) || ints.size() != 4) {
            throw new IOException("Invalid minecart contraption UUID");
        }
        UUID id = data.read(REFERENCE_KEY, UUIDUtil.CODEC).orElseThrow();
        try {
            return store(level).read(id, stream -> CartPayload.restore(level, readPayload(stream)));
        } catch (NoSuchFileException missing) {
            throw missing;
        } catch (IOException | RuntimeException exception) {
            throw new IOException("Invalid minecart contraption record " + id, exception);
        }
    }

    private static CartStore store(ServerLevel level) {
        var server = level.getServer();
        return CartStore.forServer(server, server.getWorldPath(LevelResource.ROOT));
    }

    private static CompoundTag readPayload(InputStream stream) throws IOException {
        try (DataInputStream data = new DataInputStream(new BufferedInputStream(new GZIPInputStream(stream)))) {
            CompoundTag payload = NbtIo.read(data, NbtAccounter.create(NbtBudget.MAX_BYTES));
            // Check the gzip trailer as well as the NBT document.
            if (data.read() != -1) {
                throw new IOException("Unexpected data after the minecart contraption");
            }
            return payload;
        }
    }
}
