package vaultprobe;

import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.api.connectivity.ConnectivityHandler;
import com.zurrtum.create.content.contraptions.glue.SuperGlueEntity;
import com.zurrtum.create.content.fluids.tank.FluidTankBlockEntity;
import com.zurrtum.create.content.fluids.tank.storage.FluidTankMountedStorage;
import com.zurrtum.create.infrastructure.config.AllConfigs;
import com.zurrtum.create.infrastructure.fluids.FluidStack;
import io.github.cartvault.fabric.LandingChecks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;

import java.util.List;

import static vaultprobe.SmokeChecks.BASE;
import static vaultprobe.SmokeChecks.CARGO;
import static vaultprobe.SmokeChecks.RAIL;
import static vaultprobe.SmokeChecks.check;

/** A rotated controller may have a different local position than the mounted fluid storage. */
record TankChecks(SmokeChecks smoke, ServerLevel level, PayloadChecks payloads) {
    private static final int INITIAL = 4000;

    void verify() throws Exception {
        for (var face : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
            roundTrip(2, 1, face, 6000, "tank-fill-" + face.getName());
        }
        roundTrip(2, 1, Direction.EAST, 1000, "tank-drain-east");
        roundTrip(2, 1, Direction.SOUTH, 0, "tank-empty-south");
        roundTrip(2, 2, Direction.WEST, 6000, "tank-tall-west");
        roundTrip(1, 1, Direction.EAST, 6000, "tank-single-east");
        partialTurnRetry("tank-partial-turn-retry");
        bearingChildFluidSafety();
        rotatedBearingTank(1000, "bearing-child-tank-drain-halfturn");
        rotatedBearingTank(0, "bearing-child-tank-empty-halfturn");
        rotatedBearingTank(6000, "bearing-child-tank-fill-halfturn");
    }

    private void roundTrip(int width, int height, Direction face, int amount, String label) throws Exception {
        var start = BASE.above();
        var end = start.offset(width - 1, height - 1, width - 1);
        for (var pos : BlockPos.betweenClosed(start, end)) {
            level.setBlockAndUpdate(pos.immutable(), AllBlocks.FLUID_TANK.defaultBlockState());
        }
        var controller = (FluidTankBlockEntity) level.getBlockEntity(start);
        if (!start.equals(end)) {
            ConnectivityHandler.formMulti(controller);
            check(level.addFreshEntity(new SuperGlueEntity(level, SuperGlueEntity.span(start, end))), label + ": glue");
        }
        check(controller.isController() && controller.getWidth() == width && controller.getHeight() == height,
            label + ": tank formation");
        controller.getTankInventory().setFluid(new FluidStack(Fluids.WATER, INITIAL));
        var fixture = smoke.mountExisting(EntityType.MINECART);
        int parts = width * width * height;
        var tank = mounted(fixture, parts, INITIAL);
        if (amount > INITIAL) {
            tank.insert(new FluidStack(Fluids.WATER, amount - INITIAL));
        } else {
            tank.extract(new FluidStack(Fluids.WATER, INITIAL - amount));
        }
        mounted(fixture, parts, amount);
        var reference = smoke.capture(fixture);
        if (face == Direction.NORTH) {
            payloads.missingPart(reference);
        }
        smoke.restore(reference, face, label, cart -> {
            mounted(cart, parts, amount);
            cart.assembly().disassemble();
            var origin = RAIL.above();
            int delta = width - 1;
            var target = switch (face) {
                case NORTH -> origin;
                case EAST -> origin.west(delta);
                case SOUTH -> origin.west(delta).north(delta);
                case WEST -> origin.north(delta);
                default -> throw new AssertionError(face);
            };
            var positions = BlockPos.betweenClosedStream(target, target.offset(delta, height - 1, delta))
                .map(BlockPos::immutable).toList();
            int total = 0;
            for (var pos : positions) {
                check(level.getBlockEntity(pos) instanceof FluidTankBlockEntity, label + ": missing part at " + pos);
                var part = (FluidTankBlockEntity) level.getBlockEntity(pos);
                check(part.isController() == pos.equals(target), label + ": wrong controller at " + pos);
                var fluid = part.getTankInventory().getFluid();
                check(fluid.isEmpty() || fluid.getFluid() == Fluids.WATER, label + ": non-water contents");
                total += fluid.getAmount();
                if (part.isController()) {
                    check(fluid.getAmount() == amount, label + ": controller expected " + amount + ", got " + fluid);
                }
            }
            check(total == amount, label + ": expected " + amount + " total water, got " + total);
            // Only tear down the verified fixture. Leave any extra blocks, items or carts for the world assertion.
            level.getEntitiesOfClass(SuperGlueEntity.class, new AABB(origin).inflate(2)).forEach(SuperGlueEntity::discard);
            for (var pos : positions) {
                level.removeBlockEntity(pos);
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            }
        });
    }

    private void partialTurnRetry(String label) throws Exception {
        var start = BASE.above();
        var corner = start.east().south();
        for (var pos : List.of(start, start.east(), start.south(), corner)) {
            level.setBlockAndUpdate(pos, AllBlocks.FLUID_TANK.defaultBlockState());
        }
        check(level.addFreshEntity(new SuperGlueEntity(level, SuperGlueEntity.span(start, corner))), label + ": glue");
        var full = (FluidTankBlockEntity) level.getBlockEntity(start);
        ConnectivityHandler.formMulti(full);
        check(full.isController() && full.getWidth() == 2 && full.getHeight() == 1, label + ": complete square");
        full.getTankInventory().setFluid(new FluidStack(Fluids.WATER, 7500));
        var complete = smoke.mountExisting(EntityType.MINECART);
        int capacity = mounted(complete, 4, 7500).getCapacity();

        // Obstruct only the first disassembly. Recapture the linked L before it reforms, without editing NBT.
        level.setBlockAndUpdate(corner, Blocks.BEDROCK.defaultBlockState());
        complete.assembly().disassemble();
        check(complete.assembly().isRemoved() && level.getBlockState(corner).is(Blocks.BEDROCK), label + ": SE collision");
        complete.cart().discard();
        level.setBlockAndUpdate(corner, Blocks.AIR.defaultBlockState());
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(corner).inflate(.5))) {
            check(drop.getItem().is(AllBlocks.FLUID_TANK.asItem()), label + ": unexpected collision drop");
            drop.discard();
        }
        var root = (FluidTankBlockEntity) level.getBlockEntity(start);
        for (var pos : List.of(start, start.east(), start.south())) {
            var part = (FluidTankBlockEntity) level.getBlockEntity(pos);
            part.tick();
            check(part.getControllerBE() == root && part.isController() == pos.equals(start)
                && root.getWidth() == 2 && root.getHeight() == 1, label + ": linked source " + pos);
        }
        var partial = smoke.mountExisting(EntityType.MINECART);
        var tank = mounted(partial, 3, 7500);
        check(tank.getCapacity() == capacity, label + ": partial assembly lost its controller");
        tank.extract(new FluidStack(Fluids.WATER, 2000));
        mounted(partial, 3, 5500);
        smoke.restore(smoke.capture(partial), Direction.NORTH, label, cart -> {
            var assembly = cart.assembly();
            check(assembly.getInitialOrientation() == Direction.NORTH && Direction.fromYRot(assembly.yaw) == Direction.NORTH
                && mounted(cart, 3, 5500).getCapacity() == capacity, label + ": safe cold placement");
            assembly.startAtYaw(Direction.SOUTH.toYRot());
            assembly.disassemble();
            cart.checkMounted(level);
            mounted(cart, 3, 5500);
            var origin = RAIL.above();
            check(BlockPos.betweenClosedStream(origin.north().west(), origin.south().east()).allMatch(level::isEmptyBlock)
                && level.getEntitiesOfClass(ItemEntity.class, new AABB(origin).inflate(2)).isEmpty(),
                label + ": unsafe turn left blocks or drops");
            assembly.startAtYaw(Direction.NORTH.toYRot());
            assembly.disassemble();
            check(assembly.isRemoved() && cart.cart().isAlive() && cart.cart().getPassengers().isEmpty(),
                label + ": failed to unload in the original direction");
            var controller = (FluidTankBlockEntity) level.getBlockEntity(origin);
            var positions = List.of(origin, origin.east(), origin.south());
            for (var pos : positions) {
                var part = (FluidTankBlockEntity) level.getBlockEntity(pos);
                part.tick();
                part.tick();
                var fluid = part.getTankInventory().getFluid();
                var access = AllBlocks.FLUID_TANK.getFluidInventory(level, pos, level.getBlockState(pos), part, null);
                check(part.getControllerBE() == controller && part.isController() == pos.equals(origin)
                    && (pos.equals(origin) ? fluid.getFluid() == Fluids.WATER && fluid.getAmount() == 5500 : fluid.isEmpty())
                    && access != null && access.size() > 0 && access.getStack(0).getAmount() == 5500,
                    label + ": original direction did not restore the linked live tank at " + pos);
            }
            level.getEntitiesOfClass(SuperGlueEntity.class, new AABB(origin).inflate(2)).forEach(SuperGlueEntity::discard);
            for (var pos : positions) {
                level.removeBlockEntity(pos);
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            }
        });
    }

    private void rotatedBearingTank(int expected, String label) throws Exception {
        var first = BASE.above().east();
        var last = first.east().south();
        level.setBlockAndUpdate(BASE.above(), AllBlocks.MECHANICAL_BEARING.defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING, Direction.EAST));
        for (var pos : BlockPos.betweenClosed(first, last)) {
            level.setBlockAndUpdate(pos.immutable(), AllBlocks.FLUID_TANK.defaultBlockState());
        }
        var controller = (FluidTankBlockEntity) level.getBlockEntity(first);
        ConnectivityHandler.formMulti(controller);
        check(controller.isController() && controller.getWidth() == 2 && controller.getHeight() == 1,
            label + ": 2x2 bearing tank formation");
        controller.getTankInventory().setFluid(new FluidStack(Fluids.WATER, INITIAL));
        check(level.addFreshEntity(new SuperGlueEntity(level, SuperGlueEntity.span(first, last))), label + ": glue");
        var fixture = smoke.mountExisting(EntityType.MINECART);
        var parent = fixture.assembly();
        parent.tick();
        check(parent.getPassengers().size() == 1, label + ": missing stabilized child");
        var child = (com.zurrtum.create.content.contraptions.OrientedContraptionEntity) parent.getFirstPassenger();
        var fluids = child.getContraption().getStorage().getFluids().storages;
        var live = (FluidTankMountedStorage) fluids.get(BlockPos.ZERO);
        check(child.getContraption().getBlocks().size() == 4 && fluids.size() == 1
            && live != null && live.getFluid().getAmount() == INITIAL, label + ": child tank snapshot");
        if (expected > INITIAL) {
            live.insert(new FluidStack(Fluids.WATER, expected - INITIAL));
        } else {
            live.extract(new FluidStack(Fluids.WATER, INITIAL - expected));
        }
        check(live.getFluid().getAmount() == expected, label + ": mounted child water amount");
        parent.startAtYaw(parent.getInitialYaw() + 180);
        child.tick();
        check(Math.abs((child.yaw - child.getInitialYaw()) % 360) == 180 && LandingChecks.safe(parent),
            label + ": expected a safe half-turn of the horizontal bearing child");
        parent.disassemble();
        check(parent.isRemoved() && child.isRemoved() && fixture.cart().isAlive() && fixture.cart().getPassengers().isEmpty(),
            label + ": disassembly left a mounted entity");
        var positions = BlockPos.betweenClosedStream(BASE.offset(-8, -1, -8), BASE.offset(8, 4, 8))
            .map(BlockPos::immutable).filter(pos -> level.getBlockEntity(pos) instanceof FluidTankBlockEntity).toList();
        int controllers = 0;
        int total = 0;
        for (var pos : positions) {
            var part = (FluidTankBlockEntity) level.getBlockEntity(pos);
            var fluid = part.getTankInventory().getFluid();
            if (part.isController()) {
                controllers++;
                check(fluid.getAmount() == expected, label + ": controller at " + pos + " expected " + expected
                    + " mB, got " + fluid);
            } else {
                check(fluid.isEmpty(), label + ": non-controller retained fluid at " + pos + ": " + fluid);
            }
            check(fluid.isEmpty() || fluid.getFluid() == Fluids.WATER, label + ": unexpected fluid at " + pos);
            total += fluid.getAmount();
        }
        check(positions.size() == 4 && controllers == 1 && total == expected, label + ": restored " + positions.size()
            + " parts, " + controllers + " controllers and " + total + " mB (expected 4, 1 and " + expected
            + "; prior snapshot " + INITIAL + " mB)");
        check(level.getEntitiesOfClass(ItemEntity.class, new AABB(BASE).inflate(8)).isEmpty(), label + ": item drop");
        level.getEntitiesOfClass(SuperGlueEntity.class, new AABB(BASE).inflate(3)).forEach(SuperGlueEntity::discard);
        for (var pos : positions) {
            level.removeBlockEntity(pos);
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        }
        level.setBlockAndUpdate(BASE.above(), Blocks.AIR.defaultBlockState());
        fixture.cart().discard();
        SmokeChecks.ok(label);
    }

    private void bearingChildFluidSafety() throws Exception {
        String label = "bearing-child-fluid-safety";
        var start = BASE.above(2);
        var corner = start.east().south();
        level.setBlockAndUpdate(BASE.above(), AllBlocks.MECHANICAL_BEARING.defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING, Direction.UP));
        for (var pos : List.of(start, start.east(), start.south(), corner)) {
            level.setBlockAndUpdate(pos, AllBlocks.FLUID_TANK.defaultBlockState());
        }
        check(level.addFreshEntity(new SuperGlueEntity(level, SuperGlueEntity.span(start, corner))), label + ": glue");
        var controller = (FluidTankBlockEntity) level.getBlockEntity(start);
        ConnectivityHandler.formMulti(controller);
        check(controller.isController() && controller.getWidth() == 2 && controller.getHeight() == 1,
            label + ": child tank formed");
        int originalCapacity = AllConfigs.server().fluids.fluidTankCapacity.get();
        int amount = FluidTankBlockEntity.getCapacityMultiplier() * 4;
        controller.getTankInventory().setFluid(new FluidStack(Fluids.WATER, amount));
        var parent = smoke.mountExisting(EntityType.MINECART);
        parent.assembly().tick();
        check(parent.assembly().getPassengers().size() == 1, label + ": one stabilized child");
        var child = (com.zurrtum.create.content.contraptions.OrientedContraptionEntity) parent.assembly().getFirstPassenger();
        var fluids = child.getContraption().getStorage().getFluids().storages;
        check(child.getContraption().getBlocks().size() == 4 && fluids.size() == 1
            && fluids.values().iterator().next() instanceof FluidTankMountedStorage mounted
            && mounted.getFluid().getAmount() == amount, label + ": child mounted its live tank cargo");
        try {
            AllConfigs.server().fluids.fluidTankCapacity.set(Math.max(1, originalCapacity / 2));
            boolean safe = LandingChecks.safe(parent.assembly());
            System.out.println("CART_VAULT_PROBE bearing-child-fluid-safety safe=" + safe
                + " mountedAmount=" + amount + " reducedTankConfig=" + AllConfigs.server().fluids.fluidTankCapacity.get());
            check(!safe, label + ": reject child fluid that no longer fits configured tank capacity");
            parent.assembly().stopRiding();
            check(parent.assembly().isAlive() && child.isAlive() && child.getVehicle() == parent.assembly(),
                label + ": blocked disassembly retains loaded child entity");
        } finally {
            AllConfigs.server().fluids.fluidTankCapacity.set(originalCapacity);
        }
        parent.assembly().stopRiding();
        check(parent.assembly().isRemoved() && child.isRemoved(), label + ": restored capacity allows disassembly");
        var restored = BlockPos.betweenClosedStream(BASE.offset(-8, -8, -8), RAIL.offset(8, 8, 8))
            .map(BlockPos::immutable).filter(pos -> level.getBlockEntity(pos) instanceof FluidTankBlockEntity).toList();
        System.out.println("CART_VAULT_PROBE bearing-child-fluid-restored positions=" + restored);
        check(restored.size() == 4, label + ": all four child tank blocks restored");
        for (var pos : restored) {
            ((FluidTankBlockEntity) level.getBlockEntity(pos)).tick();
        }
        int restoredAmount = restored.stream().map(level::getBlockEntity).map(FluidTankBlockEntity.class::cast)
            .filter(FluidTankBlockEntity::isController)
            .mapToInt(tank -> tank.getTankInventory().getFluid().getAmount()).sum();
        check(restoredAmount == amount, label + ": child tank lost fluid: " + restoredAmount + " / " + amount);
        level.getEntitiesOfClass(SuperGlueEntity.class, new AABB(RAIL).inflate(6)).forEach(SuperGlueEntity::discard);
        level.getEntitiesOfClass(SuperGlueEntity.class, new AABB(BASE).inflate(6)).forEach(SuperGlueEntity::discard);
        for (var pos : restored) {
            level.removeBlockEntity(pos);
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        }
        level.setBlockAndUpdate(BASE.above(), Blocks.AIR.defaultBlockState());
        parent.cart().discard();
        SmokeChecks.ok(label);
    }

    private static FluidTankMountedStorage mounted(SmokeChecks.Cart cart, int parts, int amount) {
        var contraption = cart.assembly().getContraption();
        var fluids = contraption.getStorage().getFluids().storages;
        check(contraption.getBlocks().size() == parts + 1 && fluids.size() == 1, "all tank parts, one storage");
        var tank = (FluidTankMountedStorage) fluids.get(CARGO);
        check(tank.getFluid().getAmount() == amount && (amount == 0 || tank.getFluid().getFluid() == Fluids.WATER),
            "expected " + amount + " mounted water, got " + tank.getFluid());
        return tank;
    }
}
