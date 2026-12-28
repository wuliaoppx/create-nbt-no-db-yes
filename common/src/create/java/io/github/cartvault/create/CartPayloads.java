package io.github.cartvault.create;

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
import com.simibubi.create.content.contraptions.actors.psi.PortableStorageInterfaceMovement;
import com.simibubi.create.content.kinetics.base.BlockBreakingMovementBehaviour;

import io.github.cartvault.storage.CartStore;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

public final class CartPayloads {
    private static final Logger LOGGER = LogUtils.getLogger();

    private CartPayloads() {
    }

    /** EMPTY is a pickup veto, never permission to hand out the original inline stack. */
    public static ItemStack externalize(ItemStack stack, OrientedContraptionEntity entity) {
        CompoundTag payload = CartItemData.inline(stack);
        if (payload == null || !(entity.level() instanceof ServerLevel level)) {
            return ItemStack.EMPTY;
        }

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

        CartItemData.reference(stack, id);
        return stack;
    }

    record Checked(Contraption contraption, Direction orientation, int fuel) {
    }

    static Checked loadChecked(ServerLevel level, ItemStack stack, UUID id) throws IOException {
        // Cache admission (and eviction of a failed hit) must include semantic validation.
        if (id != null) {
            return store(level).read(id, stream -> checked(level, readPayload(stream)));
        }
        CompoundTag inline = CartItemData.inline(stack);
        if (inline == null) {
            throw new IOException("Missing minecart contraption data");
        }
        NbtBudget.check(inline);
        return checked(level, inline.copy());
    }

    private static Checked checked(ServerLevel level, CompoundTag payload) throws IOException {
        int fuel = CartFuel.read(payload);
        Direction orientation = Direction.valueOf(payload.getString("InitialOrientation"));
        Contraption contraption = ContraptionChecks.decode(level, payload, null);
        resumeActors(contraption);
        return new Checked(contraption, orientation, fuel);
    }

    private static void resumeActors(Contraption contraption) {
        for (var actor : contraption.getActors()) {
            var context = actor.getRight();
            var behaviour = MovementBehaviour.REGISTRY.get(context.state);
            if (behaviour instanceof PortableStorageInterfaceMovement) {
                context.firstMovement = true;
            }
            if (!(behaviour instanceof BlockBreakingMovementBehaviour)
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

    private static CompoundTag readPayload(InputStream stream) throws IOException {
        try (DataInputStream data = new DataInputStream(new BufferedInputStream(new GZIPInputStream(stream)))) {
            CompoundTag payload = NbtIo.read(data, NbtBudget.reader());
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
