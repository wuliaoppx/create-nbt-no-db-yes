package io.github.cartvault.fabric;

import java.io.IOException;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import com.zurrtum.create.content.contraptions.StructureTransform;
import com.zurrtum.create.content.contraptions.mounted.MountedContraption;

import io.github.cartvault.fabric.mixin.ContraptionAccessor;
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
            || !(assembly.getContraption() instanceof MountedContraption)) {
            return true;
        }
        try {
            // Mirrors OrientedContraptionEntity.makeStructureTransform, including its center offset.
            var origin = BlockPos.containing(assembly.getAnchorVec().add(.5, .5, .5));
            var transform = new StructureTransform(origin, 0, assembly.getInitialYaw() - yaw, 0);
            return checkLanding(level, assembly, transform, CartPlacement.isPending(assembly), new HashSet<>(), assembly);
        } catch (IOException | RuntimeException failure) {
            return refuse(assembly, "could not verify mounted storage", failure);
        }
    }

    private static boolean checkLanding(ServerLevel level, OrientedContraptionEntity assembly,
                                        StructureTransform transform, boolean allowUnattached, Set<UUID> visited,
                                        OrientedContraptionEntity root) throws IOException {
        var contraption = assembly.getContraption();
        if (contraption == null || !visited.add(assembly.getUUID())) {
            return refuse(root, "missing or repeated bearing contraption", null);
        }
        for (var local : contraption.getBlocks().keySet()) {
            var target = transform.apply(local);
            if (!level.isInWorldBounds(target)) {
                return refuse(root, "outside world at " + target, null);
            }
        }
        if (!MultiblockSafety.canDisassemble(contraption, transform)) {
            return refuse(root, "unsafe tank or vault; check orientation and capacity", null);
        }
        for (var child : bearingChildren(assembly)) {
            var connected = contraption.getBearingPosOf(child.getUUID());
            if (connected == null || child.getVehicle() != assembly && (!allowUnattached || child.getVehicle() != null)) {
                return refuse(root, "unattached stabilized bearing contraption", null);
            }
            var childAnchor = transform.apply(connected);
            var childTransform = new StructureTransform(childAnchor, 0, child.getInitialYaw() - child.yaw, 0);
            if (!checkLanding(level, child, childTransform, allowUnattached, visited, root)) {
                return false;
            }
        }
        return true;
    }

    public static boolean hasBearingChild(OrientedContraptionEntity assembly) {
        return !bearingChildren(assembly).isEmpty();
    }

    private static Collection<OrientedContraptionEntity> bearingChildren(OrientedContraptionEntity parent) {
        var ids = ((ContraptionAccessor) parent.getContraption()).cartVault$getStabilizedSubContraptions().keySet();
        if (ids.isEmpty()) {
            return Set.of();
        }
        Set<OrientedContraptionEntity> children = new LinkedHashSet<>();
        for (Entity passenger : parent.getPassengers()) {
            if (passenger instanceof OrientedContraptionEntity child && ids.contains(child.getUUID())) {
                children.add(child);
            }
        }
        if (parent.level() instanceof ServerLevel level) {
            for (UUID id : ids) {
                if (level.getEntity(id) instanceof OrientedContraptionEntity child && child.isAlive()) {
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
        if (cause == null) {
            LOGGER.warn("Blocked minecart landing at {}: {}", entity.blockPosition(), reason);
        } else {
            LOGGER.warn("Blocked minecart landing at {}: {}", entity.blockPosition(), reason, cause);
        }
        return false;
    }
}
