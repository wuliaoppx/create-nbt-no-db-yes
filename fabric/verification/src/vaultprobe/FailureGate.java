package vaultprobe;

import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;

/** Only intercept the synchronous operation under test, never world setup or subsequent cases. */
public final class FailureGate {
    enum Point { CART, MOUNT, BEARING_MOUNT, ASSEMBLY, REMOVE_BASE, MOVE_SOURCE, MOVE_SOURCE_LEAVE_ONCE,
        THROW_AFTER_ASSEMBLY, PICKUP_REMOVE, PICKUP_REMOVE_TWICE, PICKUP_INFLATE_STACK,
        PICKUP_CLEAR_REFERENCE, DROP, NO_SPAWN }

    private static final ScopedValue<FailureGate> ACTIVE = ScopedValue.newInstance();
    private final Point point;
    private final Runnable moveSource;
    private final IllegalStateException injected = new IllegalStateException("Smoke: injected assembly failure");
    private int hits;
    private int removalHits;

    private FailureGate(Point point, Runnable moveSource) {
        this.point = point;
        this.moveSource = moveSource;
    }

    static void exercise(Point point, Runnable operation) {
        exercise(point, operation, null);
    }

    static void exercise(Point point, Runnable operation, Runnable moveSource) {
        var gate = new FailureGate(point, moveSource);
        // Propagating an injected exception could kick the player or stop a server tick.
        ScopedValue.where(ACTIVE, gate).run(operation);
        // A full inventory may be refused before attempting a drop.
        int expected = point == Point.NO_SPAWN ? 0
            : point == Point.PICKUP_REMOVE || point == Point.PICKUP_REMOVE_TWICE
                || point == Point.MOVE_SOURCE_LEAVE_ONCE ? 2 : 1;
        int observed = point == Point.PICKUP_REMOVE || point == Point.PICKUP_REMOVE_TWICE
            || point == Point.PICKUP_INFLATE_STACK || point == Point.PICKUP_CLEAR_REFERENCE
            || point == Point.MOVE_SOURCE_LEAVE_ONCE ? gate.removalHits : gate.hits;
        if ((observed != expected || point == Point.MOVE_SOURCE_LEAVE_ONCE && gate.hits != 1)
            && !(point == Point.DROP && gate.hits == 0)) {
            throw new AssertionError(point + " intercepted " + observed + " removal operations and " + gate.hits + " setup operations");
        }
    }

    public static boolean rejectMount(Entity rider, Entity vehicle) {
        if (!ACTIVE.isBound() || !(rider instanceof OrientedContraptionEntity)) {
            return false;
        }
        var gate = ACTIVE.get();
        return (gate.point == Point.MOUNT && vehicle instanceof AbstractMinecart
            || gate.point == Point.BEARING_MOUNT && vehicle instanceof OrientedContraptionEntity) && gate.firstHit();
    }

    public static boolean rejectSpawn(Entity entity) {
        if (!ACTIVE.isBound()) {
            return false;
        }
        var gate = ACTIVE.get();
        return switch (gate.point) {
            case CART -> entity instanceof AbstractMinecart && gate.firstHit();
            case ASSEMBLY -> entity instanceof OrientedContraptionEntity && gate.firstHit();
            case REMOVE_BASE, MOVE_SOURCE, MOVE_SOURCE_LEAVE_ONCE -> {
                if (entity instanceof OrientedContraptionEntity && gate.firstHit()) {
                    if (!(entity.getVehicle() instanceof AbstractMinecart base) || !base.isAlive()) {
                        throw new AssertionError("Expected a live provisional mount");
                    }
                    if (gate.point == Point.REMOVE_BASE) {
                        base.discard(); // Dismounts the live passenger *before* rejecting its registration.
                        yield true;
                    }
                    gate.moveSource.run(); // Don't reject the spawn: ownership must be rechecked at commit.
                }
                yield false;
            }
            case NO_SPAWN -> {
                if (entity instanceof AbstractMinecart || entity instanceof OrientedContraptionEntity) {
                    throw new AssertionError("Invalid payload reached entity registration");
                }
                yield false;
            }
            case DROP -> entity instanceof ItemEntity && gate.firstHit();
            case MOUNT, BEARING_MOUNT, THROW_AFTER_ASSEMBLY, PICKUP_REMOVE, PICKUP_REMOVE_TWICE, PICKUP_INFLATE_STACK,
                PICKUP_CLEAR_REFERENCE -> false;
        };
    }

    public static boolean throwBeforePickupRemoval(Entity entity) {
        if (!ACTIVE.isBound() || !(entity instanceof OrientedContraptionEntity)) {
            return false;
        }
        var gate = ACTIVE.get();
        if (gate.point != Point.PICKUP_REMOVE && gate.point != Point.PICKUP_REMOVE_TWICE
            && gate.point != Point.PICKUP_INFLATE_STACK && gate.point != Point.PICKUP_CLEAR_REFERENCE
            && gate.point != Point.MOVE_SOURCE_LEAVE_ONCE) {
            return false;
        }
        int hit = ++gate.removalHits;
        if (gate.point == Point.PICKUP_INFLATE_STACK && hit == 1) {
            gate.moveSource.run();
            return false;
        }
        if (gate.point == Point.PICKUP_CLEAR_REFERENCE && hit == 1) {
            gate.moveSource.run();
            return false;
        }
        return hit == 1 || gate.point == Point.PICKUP_REMOVE_TWICE && hit == 2;
    }

    public static void afterSpawn(Entity entity) {
        if (ACTIVE.isBound() && ACTIVE.get().point == Point.THROW_AFTER_ASSEMBLY
            && entity instanceof OrientedContraptionEntity && ACTIVE.get().firstHit()) {
            throw ACTIVE.get().injected;
        }
    }

    private boolean firstHit() {
        return ++hits == 1;
    }
}
