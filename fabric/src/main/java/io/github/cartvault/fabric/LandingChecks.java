package io.github.cartvault.fabric;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import com.zurrtum.create.content.contraptions.StructureTransform;
import com.zurrtum.create.content.contraptions.Contraption;
import com.zurrtum.create.content.contraptions.mounted.MountedContraption;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

/** Preview the actual disassembly transform without changing yaw, actors or mounted storage. */
public final class LandingChecks {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final WeakHashMap<Entity, Long> WARNINGS = new WeakHashMap<>();

    private LandingChecks() {}

    public static boolean safe(Entity entity) {
        return !(entity instanceof OrientedContraptionEntity assembly) || safe(assembly, assembly.yaw);
    }

    public static boolean safe(OrientedContraptionEntity assembly, float yaw) {
        if (!(assembly.level() instanceof ServerLevel level) || !assembly.isAlive()
            || !(assembly.getContraption() instanceof MountedContraption cart)) {
            return true;
        }
        try {
            // Mirrors OrientedContraptionEntity.makeStructureTransform, including its center offset.
            var origin = BlockPos.containing(assembly.getAnchorVec().add(.5, .5, .5));
            var transform = new StructureTransform(origin, 0, assembly.getInitialYaw() - yaw, 0);
            var outside = outsideWorld(level, assembly, cart, transform);
            if (outside != null) {
                return refuse(assembly, "outside world at " + outside, null);
            }
            return multiblocksSafe(assembly, cart, transform, CartPlacement.isPending(assembly))
                || refuse(assembly, "unsafe tank, vault or stabilized child; check orientation and capacity", null);
        } catch (IOException | RuntimeException failure) {
            return refuse(assembly, "could not verify mounted storage", failure);
        }
    }

    private static BlockPos outsideWorld(ServerLevel level, OrientedContraptionEntity assembly,
                                         Contraption contraption, StructureTransform transform) {
        for (var local : contraption.getBlocks().keySet()) {
            var target = transform.apply(local);
            if (!level.isInWorldBounds(target)) {
                return target;
            }
        }
        for (OrientedContraptionEntity child : bearingChildren(assembly, level)) {
            var connected = contraption.getBearingPosOf(child.getUUID());
            if (connected == null || child.getContraption() == null) {
                continue;
            }
            var childAnchor = transform.apply(connected);
            var childTransform = new StructureTransform(childAnchor, 0, child.getInitialYaw() - child.yaw, 0);
            var outside = outsideWorld(level, child, child.getContraption(), childTransform);
            if (outside != null) {
                return outside;
            }
        }
        return null;
    }

    private static boolean multiblocksSafe(OrientedContraptionEntity assembly, Contraption contraption,
                                           StructureTransform transform, boolean allowUnattached) throws IOException {
        if (!MultiblockSafety.canDisassemble(contraption, transform)) {
            return false;
        }
        for (OrientedContraptionEntity child : bearingChildren(assembly, (ServerLevel) assembly.level())) {
            var connected = contraption.getBearingPosOf(child.getUUID());
            if (connected == null || child.getVehicle() != assembly
                && (child.getVehicle() != null || !allowUnattached) || child.getContraption() == null) {
                return false;
            }
            var childAnchor = transform.apply(connected);
            var childTransform = new StructureTransform(childAnchor, 0, child.getInitialYaw() - child.yaw, 0);
            if (!multiblocksSafe(child, child.getContraption(), childTransform, allowUnattached)) {
                return false;
            }
        }
        return true;
    }

    private static List<OrientedContraptionEntity> bearingChildren(OrientedContraptionEntity parent, ServerLevel level) {
        List<OrientedContraptionEntity> children = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (Entity passenger : parent.getPassengers()) {
            if (passenger instanceof OrientedContraptionEntity child
                && parent.getContraption().getBearingPosOf(child.getUUID()) != null && seen.add(child.getUUID())) {
                children.add(child);
            }
        }
        for (OrientedContraptionEntity child : level.getEntitiesOfClass(OrientedContraptionEntity.class,
            parent.getBoundingBox().inflate(1), candidate -> candidate != parent && candidate.isAlive()
                && parent.getContraption().getBearingPosOf(candidate.getUUID()) != null)) {
            if (seen.add(child.getUUID())) {
                children.add(child);
            }
        }
        return children;
    }

    private static boolean refuse(Entity entity, String reason, Exception cause) {
        // A powered rail can ask every tick. Rate-limit diagnostics, never the safety check.
        long now = entity.level().getGameTime();
        synchronized (WARNINGS) {
            Long last = WARNINGS.get(entity);
            if (last != null && now >= last && now - last < 200) {
                return false;
            }
            WARNINGS.put(entity, now);
        }
        if (cause == null) {
            LOGGER.warn("Blocked minecart landing at {}: {}", entity.blockPosition(), reason);
        } else {
            LOGGER.warn("Blocked minecart landing at {}: {}", entity.blockPosition(), reason, cause);
        }
        return false;
    }
}
