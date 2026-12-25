package io.github.cartvault.neoforge;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.contraptions.mounted.MountedContraption;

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
            var outside = outsideWorld(cart, transform, level);
            if (outside != null) {
                return refuse(assembly, "outside world at " + outside, null);
            }
            if (!MultiblockSafety.canDisassemble(cart, transform)) {
                return refuse(assembly, "unsafe tank or vault; check orientation and capacity", null);
            }
            if (!stabilizedChildrenSafe(assembly, transform, level, CartTransfer.isPending(assembly))) {
                return refuse(assembly, "unsafe stabilized subcontraption landing", null);
            }
            return true;
        } catch (IOException | RuntimeException failure) {
            return refuse(assembly, "could not verify mounted storage", failure);
        }
    }

    private static BlockPos outsideWorld(Contraption contraption,
                                         StructureTransform transform, ServerLevel level) {
        for (var local : contraption.getBlocks().keySet()) {
            var target = transform.apply(local);
            if (!level.isInWorldBounds(target)) {
                return target;
            }
        }
        return null;
    }

    private static boolean stabilizedChildrenSafe(AbstractContraptionEntity parent, StructureTransform parentTransform,
                                                  ServerLevel level, boolean allowUnattached) throws IOException {
        for (OrientedContraptionEntity child : bearingChildren(parent, level)) {
            BlockPos connectedPos = parent.getContraption().getBearingPosOf(child.getUUID());
            if (connectedPos == null || child.getVehicle() != parent
                && (child.getVehicle() != null || !allowUnattached)) {
                return false;
            }
            BlockPos childAnchor = parentTransform.apply(connectedPos);
            var childTransform = new StructureTransform(childAnchor, 0, child.getInitialYaw() - child.yaw, 0);
            Contraption childContraption = child.getContraption();
            if (childContraption == null || outsideWorld(childContraption, childTransform, level) != null
                || !MultiblockSafety.canDisassemble(childContraption, childTransform)
                || !stabilizedChildrenSafe(child, childTransform, level, allowUnattached)) {
                return false;
            }
        }
        return true;
    }

    private static List<OrientedContraptionEntity> bearingChildren(AbstractContraptionEntity parent, ServerLevel level) {
        List<OrientedContraptionEntity> children = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (Entity passenger : parent.getPassengers()) {
            if (passenger instanceof OrientedContraptionEntity child
                && parent.getContraption().getBearingPosOf(child.getUUID()) != null && seen.add(child.getUUID())) {
                children.add(child);
            }
        }
        if (parent instanceof OrientedContraptionEntity assembly) {
            for (OrientedContraptionEntity child : level.getEntitiesOfClass(OrientedContraptionEntity.class,
                assembly.getBoundingBox().inflate(1), candidate -> candidate != assembly && candidate.isAlive()
                    && parent.getContraption().getBearingPosOf(candidate.getUUID()) != null)) {
                if (seen.add(child.getUUID())) {
                    children.add(child);
                }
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
        LOGGER.warn("Blocked minecart landing at {}: {}", entity.blockPosition(), reason, cause);
        return false;
    }
}
