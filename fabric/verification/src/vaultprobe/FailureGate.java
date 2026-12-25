package vaultprobe;

import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;

/** Only intercept the synchronous operation under test, never world setup or subsequent cases. */
public final class FailureGate {
    enum Point { CART, MOUNT, ASSEMBLY, REMOVE_BASE, MOVE_SOURCE, THROW_AFTER_ASSEMBLY, DROP, NO_SPAWN }

    private static final ScopedValue<FailureGate> ACTIVE = ScopedValue.newInstance();
    private final Point point;
    private final Runnable moveSource;
    private final IllegalStateException injected = new IllegalStateException("Smoke: injected assembly failure");
    private int hits;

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
        int expected = point == Point.NO_SPAWN ? 0 : 1;
        if (gate.hits != expected && !(point == Point.DROP && gate.hits == 0)) {
            throw new AssertionError(point + " intercepted " + gate.hits + " operations");
        }
    }

    public static boolean rejectMount(Entity rider, Entity vehicle) {
        return ACTIVE.isBound() && ACTIVE.get().point == Point.MOUNT
            && rider instanceof OrientedContraptionEntity && vehicle instanceof AbstractMinecart
            && ACTIVE.get().firstHit();
    }

    public static boolean rejectSpawn(Entity entity) {
        if (!ACTIVE.isBound()) {
            return false;
        }
        var gate = ACTIVE.get();
        return switch (gate.point) {
            case CART -> entity instanceof AbstractMinecart && gate.firstHit();
            case ASSEMBLY -> entity instanceof OrientedContraptionEntity && gate.firstHit();
            case REMOVE_BASE, MOVE_SOURCE -> {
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
            case MOUNT, THROW_AFTER_ASSEMBLY -> false;
        };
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
