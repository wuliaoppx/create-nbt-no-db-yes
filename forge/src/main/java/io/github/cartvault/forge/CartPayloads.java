package io.github.cartvault.forge;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.kinetics.base.BlockBreakingMovementBehaviour;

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
            CartFuel.save(payload, entity);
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

    record Checked(Contraption contraption, Direction orientation, int fuel) {
    }

    static Checked loadChecked(ServerLevel level, ItemStack stack, UUID id) throws IOException {
        // Cache admission (and eviction of a failed hit) must include semantic validation.
        if (id != null) {
            return store(level).read(id, stream -> checked(level, readPayload(stream)));
        }
        return checked(level, load(level, stack, null));
    }

    private static Checked checked(ServerLevel level, CompoundTag payload) throws IOException {
        int fuel = CartFuel.read(payload);
        Direction orientation = Direction.valueOf(payload.getString("InitialOrientation"));
        Contraption contraption = ContraptionChecks.decode(level, payload, null);
        resumeCompletedBreakers(contraption);
        return new Checked(contraption, orientation, fuel);
    }

    /**
     * Post-break wait markers are tied to the position where the actor finished a block.
     * A cold placement can be elsewhere, so resume any block-breaking actor with a valid
     * wait marker and no active BreakingPos. In-progress breaking state remains untouched.
     * The decoded object is a copy, so the item and sidecar are not rewritten.
     */
    private static void resumeCompletedBreakers(Contraption contraption) {
        for (var actor : contraption.getActors()) {
            var context = actor.getRight();
            if (!(MovementBehaviour.REGISTRY.get(context.state) instanceof BlockBreakingMovementBehaviour)
                || context.data.contains("BreakingPos") || !context.data.contains("LastPos")
                || !context.data.contains("WaitingTicks", net.minecraft.nbt.Tag.TAG_INT)) {
                continue;
            }
            int waiting = context.data.getInt("WaitingTicks");
            if (waiting < 0 || waiting > 10) {
                continue;
            }
            context.data.remove("WaitingTicks");
            context.data.remove("LastPos");
            context.stall = false;
        }
    }

    // Raw NBT access for diagnostics and tests. Placement must go through loadChecked.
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
