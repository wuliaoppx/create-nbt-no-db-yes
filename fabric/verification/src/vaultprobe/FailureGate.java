package vaultprobe;

import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;

/** Only intercept the synchronous operation under test, never world setup or subsequent cases. */
public final class FailureGate {
    enum Point { CART, MOUNT, ASSEMBLY, THROW_AFTER_ASSEMBLY, DROP }

    private static final ScopedValue<FailureGate> ACTIVE = ScopedValue.newInstance();
    private final Point point;
    private final IllegalStateException injected = new IllegalStateException("Smoke: injected assembly failure");
    private int hits;

    private FailureGate(Point point) {
        this.point = point;
    }

    static void exercise(Point point, Runnable operation) {
        var gate = new FailureGate(point);
        // Propagating an injected exception could kick the player or stop a server tick.
        ScopedValue.where(ACTIVE, gate).run(operation);
        // A full inventory may be refused before attempting a drop.
        if (gate.hits != 1 && !(point == Point.DROP && gate.hits == 0)) {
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
        boolean matches = switch (gate.point) {
            case CART -> entity instanceof AbstractMinecart;
            case ASSEMBLY -> entity instanceof OrientedContraptionEntity;
            case DROP -> entity instanceof ItemEntity;
            case MOUNT, THROW_AFTER_ASSEMBLY -> false;
        };
        return matches && gate.firstHit();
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
