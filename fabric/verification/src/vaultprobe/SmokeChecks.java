package vaultprobe;

import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.AllDataComponents;
import com.zurrtum.create.AllItems;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import com.zurrtum.create.content.contraptions.StructureTransform;
import com.zurrtum.create.content.contraptions.actors.contraptionControls.ContraptionControlsMovingInteraction;
import com.zurrtum.create.content.contraptions.glue.SuperGlueEntity;
import com.zurrtum.create.content.contraptions.minecart.CouplingHandler;
import com.zurrtum.create.content.contraptions.minecart.capability.CapabilityMinecartController;
import com.zurrtum.create.content.contraptions.mounted.MinecartContraptionItem;
import com.zurrtum.create.content.contraptions.mounted.MountedContraption;
import com.zurrtum.create.content.fluids.tank.FluidTankBlockEntity;
import com.zurrtum.create.content.fluids.tank.storage.FluidTankMountedStorage;
import com.zurrtum.create.content.kinetics.deployer.DeployerPlayer;
import com.zurrtum.create.infrastructure.fluids.FluidStack;
import io.github.cartvault.fabric.mixin.FurnaceFuelAccessor;
import io.github.cartvault.fabric.CartVault;
import io.github.cartvault.fabric.CartPlacement;
import io.github.cartvault.storage.CartStore;
import io.github.cartvault.fabric.LandingChecks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.MinecartChest;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import vaultprobe.FailureGate.Point;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;

/** Destructive dedicated-server checks. Run once, in a disposable new world only. */
public final class SmokeChecks {
    private enum Route { HAND, DISPENSER }

    private static final String CART_NAME = "Create:NBT No！DB Yes！ smoke cart";
    static final BlockPos BASE = new BlockPos(4, 300, 6);
    static final BlockPos RAIL = BASE.east(5);
    static final BlockPos CARGO = BlockPos.ZERO.above();
    private static final int WATER = 4000;
    private static DedicatedServer prepared;

    private final ServerLevel level;
    private final ServerPlayer player;
    private final DispenserBlockEntity dispenser;
    private final Path folder;

    public static void prepare(DedicatedServer server) {
        var level = server.overworld();
        Path folder = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("cart_vault");
        check(level.getGameTime() == 0 && Files.notExists(folder), "Refusing to modify a used test world");
        // initServer can return before this chunk enters the entity tracker. Wait
        // for a real server tick rather than mistaking a hidden entity for a rollback.
        var chunk = ChunkPos.containing(BASE);
        level.setChunkForced(chunk.x(), chunk.z(), true);
        prepared = server;
    }

    public static boolean runWhenReady(DedicatedServer server) throws Exception {
        check(prepared == server, "No verified disposable world");
        var level = server.overworld();
        var chunk = ChunkPos.containing(BASE);
        if (!level.areEntitiesActuallyLoadedAndTicking(chunk)) {
            check(server.getTickCount() < 200, "Test chunk did not start ticking");
            return false;
        }
        var folder = server.getWorldPath(LevelResource.ROOT).resolve("data/cart_vault");
        check(Files.notExists(folder), "Vault exists before first test");
        try {
            new SmokeChecks(level, folder).verify();
        } finally {
            level.setChunkForced(chunk.x(), chunk.z(), false);
            prepared = null;
        }
        return true;
    }

    private SmokeChecks(ServerLevel level, Path folder) {
        this.level = level;
        this.folder = folder;
        player = DeployerPlayer.create(level, null, null).cast();
        player.setPos(Vec3.atCenterOf(BASE));
        level.setBlockAndUpdate(BASE.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(BASE, AllBlocks.CART_ASSEMBLER.defaultBlockState());
        level.setBlockAndUpdate(RAIL.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(RAIL, Blocks.RAIL.defaultBlockState());
        var state = Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.SOUTH);
        level.setBlockAndUpdate(RAIL.north(), state);
        dispenser = (DispenserBlockEntity) level.getBlockEntity(RAIL.north());
    }

    private void verify() throws Exception {
        var stone = assemble(Blocks.STONE);
        var inline = MinecartContraptionItem.create(EntityType.MINECART, stone.assembly());
        Files.createDirectories(folder.getParent());
        Files.createFile(folder);
        try {
            refusedPickup(stone, false);
        } finally {
            Files.delete(folder);
        }

        var stored = pickup(stone, "stone");
        Path record = folder.resolve(id(stored) + ".nbt");
        check(Files.size(record) > 20, "world sidecar gzip exists");
        Path moved = folder.resolve(id(stored) + ".held-for-cache-test");
        Files.move(record, moved);
        try {
            place(Route.HAND, stored, Blocks.STONE, null, "hot cache with record temporarily absent");
        } finally {
            Files.move(moved, record);
        }
        place(Route.DISPENSER, stored, Blocks.STONE, null, "valid sidecar");
        var legacy = withId(inline, UUID.randomUUID());
        for (Route route : Route.values()) {
            place(route, legacy, Blocks.STONE, null, "legacy inline takes precedence");
            for (Point point : List.of(Point.CART, Point.MOUNT, Point.ASSEMBLY, Point.THROW_AFTER_ASSEMBLY)) {
                place(route, stored, null, point, "rollback " + point);
                place(route, legacy, null, point, "legacy rollback " + point);
            }
        }
        place(Route.HAND, stored, null, Point.MOVE_SOURCE_LEAVE_ONCE, "source change with rollback cleanup retry");
        check(Files.exists(record), "file remains for other references");

        var barrel = assemble(Blocks.BARREL);
        // Load the mounted inventory, not the block entity. Its old snapshot must not mask lost storage.
        var inventory = barrel.assembly().getContraption().getStorage().getAllItemStorages().get(CARGO);
        check(inventory.isEmpty(), "barrel starts empty");
        inventory.setItem(0, diamonds());
        checkBarrel(inventory);
        var backpack = player.getInventory();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            if (i != backpack.getSelectedSlot()) {
                backpack.setItem(i, new ItemStack(Items.STONE, 64));
            }
        }
        refusedPickup(barrel, true);
        checkBarrel(inventory);
        backpack.setItem(Inventory.INVENTORY_SIZE - 1, ItemStack.EMPTY);
        var barrelRef = pickup(barrel, "barrel");
        CartStore.closeServer(level.getServer());
        place(Route.HAND, barrelRef, Blocks.BARREL, null, "cold barrel, 17 named diamonds through disassembly");

        var tank = assemble(AllBlocks.FLUID_TANK);
        var tankRef = pickup(tank, "tank");
        CartStore.closeServer(level.getServer());
        place(Route.DISPENSER, tankRef, AllBlocks.FLUID_TANK, null, "cold tank, " + WATER + " water");

        var payloads = new PayloadChecks(this, level, folder);
        payloads.verify(stored, barrelRef, tankRef, inline);
        rollbackCargo(barrelRef);
        specialBases();
        disabledDeployer(false);
        disabledDeployer(true);
        replayOldDeployer();
        new ActorChecks(this, level, payloads).verify();
        new InventoryChecks(this, level, payloads).verify();
        new ItemRegressionChecks(this, level, player, folder).verify();
        new NestedItemChecks(this, level).verify();
        new TankChecks(this, level, payloads).verify();
        heightRetry(true, "height-uuid-retry");
        heightRetry(false, "height-direct-retry");
        couplingWrench(true);
        couplingWrench(false);
        unsafeHeightPickup();
        unsafeChestCartKeepsContents();
        pickupStopOnce();
        pickupReentrantStop();
        disassemblyReentrantStop();
        pickupRemovalRetry();
        bearingChild();
    }

    private void disabledDeployer(boolean loaded) throws Exception {
        level.setBlockAndUpdate(BASE.above(), AllBlocks.DEPLOYER.defaultBlockState());
        level.setBlockAndUpdate(BASE.above().east(), AllBlocks.CONTRAPTION_CONTROLS.defaultBlockState());
        check(level.addFreshEntity(new SuperGlueEntity(level, SuperGlueEntity.span(BASE.above(), BASE.above().east()))),
            "glue for deployer control");
        var fixture = mountExisting(EntityType.MINECART);
        var ctx = fixture.assembly().getContraption().getActorAt(CARGO).getRight();
        var click = new ContraptionControlsMovingInteraction();
        check(!ctx.disabled && click.handlePlayerInteraction(player, MAIN_HAND, CARGO.east(), fixture.assembly())
            && ctx.disabled, "controller actually disabled the deployer");
        var fake = ((DeployerPlayer) ctx.temporaryData).cast();
        if (loaded) {
            fake.setItemInHand(MAIN_HAND, diamonds());
            fake.getInventory().setItem(7, new ItemStack(Items.IRON_INGOT, 3));
        }
        var ref = capture(fixture);
        var raw = net.minecraft.nbt.NbtIo.readCompressed(folder.resolve(id(ref) + ".nbt"),
            net.minecraft.nbt.NbtAccounter.create(5000000));
        var block = raw.getCompound("Blocks").orElseThrow().getList("BlockList").orElseThrow().stream()
            .map(CompoundTag.class::cast).filter(b -> b.getLong("Pos").orElseThrow() == CARGO.asLong())
            .findFirst().orElseThrow().getCompound("Data").orElseThrow();
        var expected = block.getCompound("Inventory").orElseThrow();
        check(expected.getList("Inventory").orElseThrow().size() == (loaded ? 2 : 0), "stopped inventory on disk");
        var inline = AllItems.MINECART_CONTRAPTION.getDefaultInstance();
        inline.set(AllDataComponents.MINECRAFT_CONTRAPTION_DATA, raw.copy());
        for (var input : List.of(ref, inline)) {
            restore(input, Direction.NORTH, "disabled-deployer loaded=" + loaded + " inline=" + (input == inline), cart -> {
                var actor = cart.assembly().getContraption().getActorAt(CARGO).getRight();
                var holder = ((DeployerPlayer) actor.temporaryData).cast();
                check(actor.disabled && ItemStack.matches(loaded ? diamonds() : ItemStack.EMPTY, holder.getMainHandItem())
                    && ItemStack.matches(loaded ? new ItemStack(Items.IRON_INGOT, 3) : ItemStack.EMPTY,
                    holder.getInventory().getItem(7)), "restored deployer slots");
                cart.assembly().disassemble();
                var saved = level.getBlockEntity(RAIL.above()).saveWithFullMetadata(level.registryAccess());
                check(expected.equals(saved.get("Inventory")), "unpacked deployer inventory");
                level.getEntitiesOfClass(SuperGlueEntity.class, new AABB(RAIL).inflate(2)).forEach(SuperGlueEntity::discard);
                for (var pos : List.of(RAIL.above(), RAIL.above().east())) {
                    level.removeBlockEntity(pos);
                    level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                }
            });
        }
    }

    private void replayOldDeployer() throws Exception {
        String handoff = System.getenv("CART_VAULT_HANDOFF");
        if (handoff == null) return; // Optional real cross-version fixture, not needed by normal CI.
        var dir = Path.of(handoff);
        var ops = level.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE);
        var tag = net.minecraft.nbt.NbtIo.readCompressed(dir.resolve("item.bin"), net.minecraft.nbt.NbtAccounter.create(5000000));
        var reference = ItemStack.CODEC.parse(ops, tag).getOrThrow();
        var file = id(reference) + ".nbt";
        var path = Files.copy(dir.resolve(file), folder.resolve(file));
        var original = Files.readAllBytes(path);
        rejectBoth(reference, "old-empty-inventory-with-stale-hand");
        check(java.util.Arrays.equals(original, Files.readAllBytes(path)), "never rewrite conflicting records");
    }

    private void checkTower(Cart pair) {
        pair.checkMounted(level);
        var c = pair.assembly().getContraption();
        var cargo = c.getStorage().getAllItemStorages().get(BlockPos.ZERO.above(4));
        check(c.getBlocks().size() == 5 && cargo != null && cargo.countItem(Items.IRON_INGOT) == 17,
            "expected a loaded barrel exactly four blocks above the anchor");
    }

    private void moveTower(Cart pair, BlockPos target) {
        pair.cart().setPos(target.getX() + .5, target.getY() + .15, target.getZ() + .5);
        pair.assembly().setPos(pair.cart().position());
    }

    private Cart mountTower(String label) throws Exception {
        for (int y = 1; y <= 3; y++) level.setBlockAndUpdate(BASE.above(y), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(BASE.above(4), Blocks.BARREL.defaultBlockState());
        ((BarrelBlockEntity) level.getBlockEntity(BASE.above(4))).setItem(0, new ItemStack(Items.IRON_INGOT, 17));
        check(level.addFreshEntity(new SuperGlueEntity(level, SuperGlueEntity.span(BASE.above(), BASE.above(4)))),
            label + ": glue");
        var pair = mountExisting(EntityType.MINECART);
        checkTower(pair);
        return pair;
    }

    private void heightRetry(boolean uuid, String label) throws Exception {
        var before = snapshot();
        var pair = mountTower(label);
        // getMaxY() is inclusive. Use separate columns in the forced chunk so a partial placement is visible.
        var high = new BlockPos(RAIL.getX(), level.getMaxY() - 3, RAIL.getZ());
        var low = high.east(2).below();
        check(level.isOutsideBuildHeight(high.above(4)) && !level.isOutsideBuildHeight(low.above(4)),
            label + ": not straddling the build limit");
        for (var rail : List.of(high, low)) {
            level.setBlockAndUpdate(rail.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(rail, Blocks.RAIL.defaultBlockState());
        }
        if (uuid) {
            var reference = capture(pair);
            CartStore.closeServer(level.getServer());
            player.setYRot(Direction.NORTH.toYRot());
            player.setItemInHand(MAIN_HAND, reference.copy());
            check(useHand(high) == InteractionResult.FAIL && ItemStack.matches(reference, player.getMainHandItem())
                && player.getInventory().countItem(reference.getItem()) == 1 && before.equals(snapshot()),
                label + ": over-height placement changed the UUID item or left entities");
        } else {
            moveTower(pair, high);
            var mounted = snapshot();
            pair.assembly().disassemble(); // No wrench, record or placement path.
            checkTower(pair);
            check(mounted.equals(snapshot()), label + ": refusal changed the world");
        }
        check(level.getBlockState(high).is(Blocks.RAIL)
            && BlockPos.betweenClosedStream(high.above(), high.above(3)).allMatch(level::isEmptyBlock),
            label + ": refusal placed a partial tower");
        if (uuid) {
            check(useHand(low) == InteractionResult.SUCCESS && player.getInventory().isEmpty(),
                label + ": could not retry the retained item one block lower");
            pair = spawned(label, low);
        } else {
            moveTower(pair, low);
            player.setItemInHand(MAIN_HAND, ItemStack.EMPTY);
        }
        checkTower(pair);
        pair.assembly().disassemble();
        check(pair.assembly().isRemoved() && pair.cart().isAlive() && pair.cart().getPassengers().isEmpty()
            && BlockPos.betweenClosedStream(low.above(), low.above(3)).allMatch(p -> level.getBlockState(p).is(Blocks.STONE))
            && level.getBlockEntity(low.above(4)) instanceof BarrelBlockEntity barrel && barrel.countItem(Items.IRON_INGOT) == 17,
            label + ": last legal height did not restore all tower cargo");
        pair.cart().discard();
        clearTower(low, List.of(high, low));
        check(before.equals(snapshot()), label + ": unexpected drop, vehicle or world change");
        ok(label);
    }

    private void clearTower(BlockPos low, List<BlockPos> rails) {
        ((BarrelBlockEntity) level.getBlockEntity(low.above(4))).clearContent();
        level.getEntitiesOfClass(SuperGlueEntity.class, new AABB(low).inflate(5)).forEach(SuperGlueEntity::discard);
        for (int y = 4; y >= 1; y--) level.setBlockAndUpdate(low.above(y), Blocks.AIR.defaultBlockState());
        for (var rail : rails) {
            level.setBlockAndUpdate(rail, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(rail.below(), Blocks.AIR.defaultBlockState());
        }
    }

    private void couplingWrench(boolean clickPrimary) throws Exception {
        String label = clickPrimary ? "coupling-wrench-primary" : "coupling-wrench-secondary";
        var before = snapshot();
        var pair = mountTower(label);
        var high = new BlockPos(RAIL.getX(), level.getMaxY() - 3, RAIL.getZ());
        var low = high.east(2).below();
        var rear = low.south(3);
        var rails = List.of(low, high, rear, high.south(3));
        for (var rail : rails) {
            level.setBlockAndUpdate(rail.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(rail, Blocks.RAIL.defaultBlockState());
        }
        moveTower(pair, low);
        var primary = pair.cart();
        var assembly = pair.assembly();
        var secondary = (MinecartChest) AbstractMinecart.createMinecart(level, rear.getX() + .5,
            rear.getY() + .15, rear.getZ() + .5, EntityType.CHEST_MINECART, EntitySpawnReason.SPAWN_ITEM_USE,
            ItemStack.EMPTY, null);
        check(level.addFreshEntity(secondary), label + ": secondary chest cart spawn");
        int last = secondary.getContainerSize() - 1;
        secondary.setItem(last, diamonds());
        CapabilityMinecartController.tick(level);
        check(CouplingHandler.tryToCoupleCarts(null, level, primary.getId(), secondary.getId()),
            label + ": create a contraption coupling");
        assembly.setCouplingId(primary.getUUID());
        assembly.tick();
        var first = CapabilityMinecartController.getIfPresent(level, primary.getUUID());
        var second = CapabilityMinecartController.getIfPresent(level, secondary.getUUID());
        var combined = assembly.getContraption().getStorage().getAllItems();
        check(first != null && second != null && first.hasContraptionCoupling(true) && second.hasContraptionCoupling(false)
            && combined.getContainerSize() > 27 && ItemStack.matches(diamonds(), combined.getItem(combined.getContainerSize() - 1)),
            label + ": coupled inventory did not expose the chest");
        moveTower(pair, high);
        secondary.setPos(primary.position().add(0, 0, 3));
        check(!LandingChecks.safe(assembly), label + ": expected unsafe landing");
        var target = clickPrimary ? primary : secondary;
        var mounted = snapshot();
        Runnable checkRetained = () -> {
            checkTower(pair);
            check(secondary.isAlive() && secondary.getPassengers().isEmpty() && assembly.getCoupledCartsIfPresent() != null
                && primary.getUUID().equals(assembly.getCouplingId()) && secondary.getUUID().equals(first.getCoupledCart(true))
                && primary.getUUID().equals(second.getCoupledCart(false)) && first.hasContraptionCoupling(true)
                && second.hasContraptionCoupling(false), label + ": unsafe action broke the coupling");
            check(mounted.equals(snapshot()) && ItemStack.matches(diamonds(), secondary.getItem(last))
                && ItemStack.matches(diamonds(), combined.getItem(combined.getContainerSize() - 1))
                && BlockPos.betweenClosedStream(high.above(), high.above(3)).allMatch(level::isEmptyBlock),
                label + ": unsafe action changed cargo or materialized the tower");
        };
        couplingClick(target, label);
        checkRetained.run();
        if (!clickPrimary) {
            secondary.hurtServer(level, secondary.damageSources().generic(), 1000);
            checkRetained.run();
            secondary.kill(level);
            checkRetained.run();
            secondary.discard();
            checkRetained.run();
        }
        moveTower(pair, low);
        secondary.setPos(primary.position().add(0, 0, 3));
        check(LandingChecks.safe(assembly), label + ": expected safe landing after descent");
        couplingClick(target, label);
        check(primary.isAlive() && secondary.isAlive() && primary.getPassengers().isEmpty() && assembly.isRemoved()
            && first.getCoupledCart(true) == null && second.getCoupledCart(false) == null
            && level.getBlockEntity(low.above(4)) instanceof BarrelBlockEntity barrel && barrel.countItem(Items.IRON_INGOT) == 17
            && ItemStack.matches(diamonds(), secondary.getItem(last)), label + ": safe retry did not recover both inventories");
        secondary.clearContent();
        secondary.discard();
        primary.discard();
        player.setPos(Vec3.atCenterOf(BASE));
        player.setItemInHand(MAIN_HAND, ItemStack.EMPTY);
        clearTower(low, rails);
        check(before.equals(snapshot()), label + ": unexpected drop, vehicle or world change");
        ok(label);
    }

    private void couplingClick(AbstractMinecart target, String label) {
        player.setPos(target.position().add(1, 0, 0));
        var result = player.interactOn(target, MAIN_HAND, Vec3.ZERO);
        var inventory = player.getInventory();
        check((result == InteractionResult.FAIL || result.consumesAction()) && player.getMainHandItem().is(AllItems.WRENCH)
            && inventory.countItem(AllItems.MINECART_CONTRAPTION) == 0 && inventory.countItem(AllItems.CHEST_MINECART_CONTRAPTION) == 0
            && inventory.countItem(AllItems.MINECART_COUPLING) == 0, label + ": coupling action fell through to pickup");
    }

    private Cart mountBearing() throws Exception {
        level.setBlockAndUpdate(BASE.above(), AllBlocks.MECHANICAL_BEARING.defaultBlockState()
            .setValue(BlockStateProperties.FACING, Direction.UP));
        level.setBlockAndUpdate(BASE.above(2), Blocks.BARREL.defaultBlockState());
        ((BarrelBlockEntity) level.getBlockEntity(BASE.above(2))).setItem(0, diamonds());
        return mountExisting(EntityType.MINECART);
    }

    private void rejectedBearingMount() throws Exception {
        var parent = mountBearing();
        var root = parent.assembly();
        root.tickCount++;
        FailureGate.exercise(Point.BEARING_MOUNT, root::tick);
        var children = level.getEntitiesOfClass(OrientedContraptionEntity.class, root.getBoundingBox().inflate(1),
            child -> child != root && child.isAlive() && root.getContraption().getBearingPosOf(child.getUUID()) != null);
        check(root.tickCount > 0 && root.getPassengers().isEmpty() && children.size() == 1
            && children.getFirst().getVehicle() == null, "stabilized child missed its first mount");
        var child = children.getFirst();
        var start = child.position();
        child.setPos(start.add(0, 12, 0));
        check(!root.getBoundingBox().inflate(1).intersects(child.getBoundingBox())
            && level.getEntity(child.getUUID()) == child, "expected a loaded child outside the initial mount range");
        check(!LandingChecks.safe(root), "distant unattached bearing child was ignored during disassembly");
        var before = snapshot();
        check(MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(player, MAIN_HAND, root)
            == InteractionResult.FAIL, "must not orphan the unmounted child after initialization");
        parent.checkMounted(level);
        check(before.equals(snapshot()) && player.getInventory().countItem(AllItems.MINECART_CONTRAPTION) == 0
            && child.isAlive() && child.getVehicle() == null, "failed bearing pickup changed entities or delivered a copy");
        checkBarrel(child.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO));
        child.setPos(start);
        check(child.startRiding(root), "live child can reattach after mount rejection");
        finishBearing(parent, child);
        ok("bearing-child-mount-refused");
    }

    private void bearingChild() throws Exception {
        rejectedBearingMount();
        var parent = mountBearing();
        for (int tick = 0; tick <= 1; tick++) {
            if (tick == 1) parent.assembly().tick();
            check(parent.assembly().getPassengers().size() == tick, "bearing passenger timing");
            var before = snapshot();
            check(MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(player, MAIN_HAND, parent.cart())
                == InteractionResult.FAIL, "must not detach bearing child at tick " + tick);
            parent.checkMounted(level);
            check(before.equals(snapshot()) && player.getInventory().countItem(AllItems.MINECART_CONTRAPTION) == 0,
                "refusing bearing pickup must not alter the world or deliver a reference");
            if (tick == 0) {
                parent.assembly().disassemble();
                parent.assembly().stopRiding();
                parent.cart().discard();
                parent.checkMounted(level);
                check(before.equals(snapshot()), "premature disassembly orphaned a pending bearing child");
            }
        }
        var child = (OrientedContraptionEntity) parent.assembly().getFirstPassenger();
        checkBarrel(child.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO));
        var rootTransform = landingTransform(parent.assembly());
        var connectedPos = parent.assembly().getContraption().getBearingPosOf(child.getUUID());
        check(connectedPos != null, "stabilized bearing passenger has a connected position");
        var rootTargets = parent.assembly().getContraption().getBlocks().keySet().stream()
            .map(rootTransform::apply).toList();
        var childTargets = landingTargets(child, rootTransform.apply(connectedPos));
        int parentTop = rootTargets.stream().mapToInt(BlockPos::getY).max().orElseThrow();
        int childTop = childTargets.stream().mapToInt(BlockPos::getY).max().orElseThrow();
        int shift = level.getMaxY() - parentTop;
        check(shift > 0 && childTop + shift > level.getMaxY(),
            "bearing child extends above the parent's highest block");
        shiftMounted(parent, shift);
        rootTransform = landingTransform(parent.assembly());
        var edgeRootTargets = parent.assembly().getContraption().getBlocks().keySet().stream()
            .map(rootTransform::apply).toList();
        childTargets = landingTargets(child, rootTransform.apply(connectedPos));
        boolean parentInside = edgeRootTargets.stream().allMatch(level::isInWorldBounds);
        boolean childOutside = childTargets.stream().anyMatch(pos -> !level.isInWorldBounds(pos));
        boolean safe = LandingChecks.safe(parent.assembly());
        System.out.println("CART_VAULT_PROBE bearing-child-boundary parentInside=" + parentInside
            + " childOutside=" + childOutside + " safe=" + safe + " maxY=" + level.getMaxY());
        check(parentInside && childOutside, "parent is in bounds while stabilized child crosses the world limit");
        parent.assembly().stopRiding();
        boolean preserved = parent.assembly().isAlive() && child.isAlive()
            && parent.assembly().getVehicle() == parent.cart() && parent.cart().hasPassenger(parent.assembly());
        System.out.println("CART_VAULT_PROBE bearing-child-fixed parentInside=" + parentInside
            + " childOutside=" + childOutside + " safe=" + safe + " preserved=" + preserved);
        check(!safe && preserved, "unsafe stopRiding must retain the mounted parent and stabilized child");
        child.disassemble();
        child.stopRiding();
        var childCargo = child.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO);
        checkBarrel(childCargo);
        boolean childPreserved = parent.assembly().isAlive() && child.isAlive()
            && parent.assembly().getVehicle() == parent.cart() && child.getVehicle() == parent.assembly()
            && parent.assembly().hasPassenger(child);
        check(childPreserved, "unsafe child disassembly and dismount must retain the mounted bearing child and cargo");
        child.discard();
        child.kill(level);
        check(parent.assembly().isAlive() && child.isAlive() && child.getVehicle() == parent.assembly()
                && parent.assembly().hasPassenger(child),
            "unsafe child removal must retain the mounted bearing child and cargo");
        checkBarrel(childCargo);
        parent.cart().discard();
        boolean discardedPreserved = parent.cart().isAlive() && parent.assembly().isAlive() && child.isAlive()
            && parent.assembly().getVehicle() == parent.cart() && child.getVehicle() == parent.assembly();
        System.out.println("CART_VAULT_PROBE bearing-child-discard preserved=" + discardedPreserved
            + " cartAlive=" + parent.cart().isAlive() + " parentAlive=" + parent.assembly().isAlive()
            + " childAlive=" + child.isAlive());
        check(discardedPreserved, "unsafe base-cart discard must preserve both assemblies and their cargo");
        parent.cart().hurtServer(level, parent.cart().damageSources().generic(), 1000);
        boolean damagePreserved = parent.cart().isAlive() && parent.assembly().isAlive() && child.isAlive()
            && parent.assembly().getVehicle() == parent.cart() && child.getVehicle() == parent.assembly();
        System.out.println("CART_VAULT_PROBE bearing-child-lethal-hurt preserved=" + damagePreserved
            + " cartAlive=" + parent.cart().isAlive() + " parentAlive=" + parent.assembly().isAlive()
            + " childAlive=" + child.isAlive());
        check(damagePreserved, "lethal base-cart damage must preserve both assemblies and their cargo");
        shiftMounted(parent, -shift);
        finishBearing(parent, child);
        ok("bearing-child-boundary");
        ok("bearing-before-after-tick");
    }

    private void finishBearing(Cart parent, OrientedContraptionEntity child) {
        parent.assembly().stopRiding();
        check(parent.assembly().isRemoved() && child.isRemoved(), "in-bounds bearing child can disassemble normally");
        var restored = level.getBlockEntity(BASE.above(2));
        check(level.getBlockState(BASE.above()).is(AllBlocks.MECHANICAL_BEARING)
            && restored instanceof BarrelBlockEntity barrel && ItemStack.matches(diamonds(), barrel.getItem(0)),
            "in-bounds retry restores bearing child cargo");
        ((BarrelBlockEntity) restored).clearContent();
        level.setBlockAndUpdate(BASE.above(2), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(BASE.above(), Blocks.AIR.defaultBlockState());
        parent.cart().discard();
    }

    private static final class CountingContraption extends MountedContraption {
        private int stops;
        private Runnable onFirstStop;

        @Override
        public void stop(net.minecraft.world.level.Level world) {
            if (++stops > 1) {
                throw new IllegalStateException("Repeated actor stop during transfer");
            }
            super.stop(world);
            if (onFirstStop != null) {
                onFirstStop.run();
            }
        }
    }

    private void pickupStopOnce() throws Exception {
        var mounted = new CountingContraption();
        level.setBlockAndUpdate(BASE.above(), Blocks.BARREL.defaultBlockState());
        var fixture = mountExisting(EntityType.MINECART, mounted);
        fixture.inventory().setItem(0, diamonds());
        var reference = capture(fixture);
        check(mounted.stops == 1, "pickup must stop moving actors exactly once");
        restore(reference, Direction.NORTH, "pickup-stop-once", restored -> {
            checkBarrel(restored.inventory());
            restored.assembly().disassemble();
            var barrel = (BarrelBlockEntity) level.getBlockEntity(RAIL.above());
            checkBarrel(barrel);
            barrel.clearContent();
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });
    }

    private void pickupReentrantStop() throws Exception {
        var mounted = new CountingContraption();
        level.setBlockAndUpdate(BASE.above(), Blocks.BARREL.defaultBlockState());
        var fixture = mountExisting(EntityType.MINECART, mounted);
        fixture.inventory().setItem(0, diamonds());
        InteractionResult[] nested = { null };
        mounted.onFirstStop = () -> {
            fixture.assembly().disassemble();
            fixture.assembly().stopRiding();
            fixture.checkMounted(level);
            nested[0] = MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(player, MAIN_HAND, fixture.cart());
        };
        var reference = capture(fixture);
        check(nested[0] == InteractionResult.FAIL && mounted.stops == 1
            && !CartPlacement.isPickupInProgress(fixture.assembly()) && level.getBlockState(BASE.above()).isAir(),
            "reentrant actor-stop pickup must be refused without duplicating the reference");
        restore(reference, Direction.NORTH, "pickup-reentrant-stop", restored -> {
            restored.assembly().disassemble();
            var barrel = (BarrelBlockEntity) level.getBlockEntity(RAIL.above());
            checkBarrel(barrel);
            barrel.clearContent();
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });
    }

    private void disassemblyReentrantStop() throws Exception {
        var before = snapshot();
        var mounted = new CountingContraption();
        level.setBlockAndUpdate(BASE.above(), Blocks.BARREL.defaultBlockState());
        var fixture = mountExisting(EntityType.MINECART, mounted);
        fixture.inventory().setItem(0, diamonds());
        mounted.onFirstStop = () -> {
            fixture.assembly().disassemble();
            check(MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(player, MAIN_HAND, fixture.cart())
                == InteractionResult.FAIL, "pickup during disassembly must fail");
            fixture.checkMounted(level);
            check(level.getBlockState(BASE.above()).isAir(), "nested disassembly placed blocks before the outer call");
        };
        fixture.assembly().disassemble();
        check(mounted.stops == 1 && fixture.assembly().isRemoved() && fixture.cart().isAlive()
            && fixture.cart().getPassengers().isEmpty() && !CartPlacement.isPickupInProgress(fixture.assembly())
            && player.getInventory().countItem(AllItems.MINECART_CONTRAPTION) == 0,
            "outer disassembly must finish once without handing out a reference");
        var barrel = (BarrelBlockEntity) level.getBlockEntity(BASE.above());
        checkBarrel(barrel);
        barrel.clearContent();
        level.setBlockAndUpdate(BASE.above(), Blocks.AIR.defaultBlockState());
        fixture.cart().discard();
        check(before.equals(snapshot()), "reentrant disassembly left drops, entities or blocks");
        ok("disassembly-reentrant-stop");
    }

    private void pickupRemovalRetry() throws Exception {
        level.setBlockAndUpdate(BASE.above(), Blocks.BARREL.defaultBlockState());
        var fixture = mountExisting(EntityType.MINECART);
        fixture.inventory().setItem(0, diamonds());
        ItemStack[] reference = { ItemStack.EMPTY };
        FailureGate.exercise(Point.PICKUP_REMOVE, () -> reference[0] = capture(fixture));
        check(CartVault.hasReference(reference[0]) && fixture.cart().isRemoved() && fixture.assembly().isRemoved()
            && !CartPlacement.isPickupInProgress(fixture.assembly()),
            "pickup removal retry must unregister both entities and release its reservation");
        restore(reference[0], Direction.NORTH, "pickup-removal-retry", restored -> {
            checkBarrel(restored.inventory());
            restored.assembly().disassemble();
            var barrel = (BarrelBlockEntity) level.getBlockEntity(RAIL.above());
            checkBarrel(barrel);
            barrel.clearContent();
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });
        var spoofed = new ItemStack(Items.BOOK);
        UUID referenceId = CartVault.referenceId(reference[0]);
        CustomData.update(DataComponents.CUSTOM_DATA, spoofed,
            tag -> tag.store("cart_vault", UUIDUtil.CODEC, referenceId));
        var inventory = player.getInventory();
        inventory.clearContent();
        inventory.setItem(0, reference[0].copy());
        inventory.setItem(1, spoofed);
        CartPlacement.rollbackPickupReference(inventory, reference[0]);
        check(inventory.getItem(0).isEmpty() && ItemStack.matches(spoofed, inventory.getItem(1)),
            "reference rollback must preserve an ordinary item carrying a colliding custom UUID");
        inventory.clearContent();
        ok("rollback-spoofed-reference-preserved");

        level.setBlockAndUpdate(BASE.above(), Blocks.BARREL.defaultBlockState());
        var inflated = mountExisting(EntityType.MINECART);
        inflated.inventory().setItem(0, diamonds());
        ItemStack[] normalized = { ItemStack.EMPTY };
        FailureGate.exercise(Point.PICKUP_INFLATE_STACK, () -> normalized[0] = capture(inflated), () -> {
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                ItemStack candidate = inventory.getItem(slot);
                if (CartVault.hasReference(candidate)) {
                    candidate.setCount(2);
                    inventory.setItem(inventory.getFreeSlot(), candidate.copy());
                    return;
                }
            }
            throw new AssertionError("Pickup did not deliver its reference before the assembly removal hook");
        });
        check(normalized[0].getCount() == 1 && CartVault.hasReference(normalized[0]),
            "pickup normalization must reduce an inflated UUID reference stack to one");
        restore(normalized[0], Direction.NORTH, "pickup-reference-stack-normalized", restored -> {
            checkBarrel(restored.inventory());
            restored.assembly().disassemble();
            var barrel = (BarrelBlockEntity) level.getBlockEntity(RAIL.above());
            checkBarrel(barrel);
            barrel.clearContent();
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });

        level.setBlockAndUpdate(BASE.above(), Blocks.BARREL.defaultBlockState());
        var cleared = mountExisting(EntityType.MINECART);
        cleared.inventory().setItem(0, diamonds());
        ItemStack[] recoveredReference = { ItemStack.EMPTY };
        FailureGate.exercise(Point.PICKUP_CLEAR_REFERENCE,
            () -> recoveredReference[0] = capture(cleared), () -> {
                for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                    if (CartVault.hasReference(inventory.getItem(slot))) {
                        inventory.setItem(slot, ItemStack.EMPTY);
                        return;
                    }
                }
                throw new AssertionError("Removal callback could not find the delivered UUID reference");
            });
        check(CartVault.hasReference(recoveredReference[0]) && recoveredReference[0].getCount() == 1,
            "pickup must restore its UUID reference after a removal callback clears the player inventory");
        restore(recoveredReference[0], Direction.NORTH, "pickup-cleared-reference-restored", restored -> {
            checkBarrel(restored.inventory());
            restored.assembly().disassemble();
            var barrel = (BarrelBlockEntity) level.getBlockEntity(RAIL.above());
            checkBarrel(barrel);
            barrel.clearContent();
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });

        level.setBlockAndUpdate(BASE.above(), Blocks.BARREL.defaultBlockState());
        var persistent = mountExisting(EntityType.MINECART);
        persistent.inventory().setItem(0, diamonds());
        var before = snapshot();
        FailureGate.exercise(Point.PICKUP_REMOVE_TWICE, () -> check(
            MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(player, MAIN_HAND, persistent.cart())
                == InteractionResult.FAIL,
            "pickup removal exhaustion must reject the delivery"));
        persistent.checkMounted(level);
        check(before.equals(snapshot())
            && player.getInventory().countItem(AllItems.MINECART_CONTRAPTION) == 0
            && !CartPlacement.isPickupInProgress(persistent.assembly()),
            "failed pickup removal must retain one mounted pair without delivering a duplicate reference");
        checkBarrel(persistent.inventory());
        var recovered = pickup(persistent, "pickup-removal-exhausted-retry");
        restore(recovered, Direction.NORTH, "pickup-removal-exhausted-retry", restored -> {
            checkBarrel(restored.inventory());
            restored.assembly().disassemble();
            var barrel = (BarrelBlockEntity) level.getBlockEntity(RAIL.above());
            checkBarrel(barrel);
            barrel.clearContent();
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });
    }

    private void unsafeHeightPickup() throws Exception {
        String label = "unsafe-height-pickup";
        level.setBlockAndUpdate(BASE.above(), Blocks.BARREL.defaultBlockState());
        var source = (BarrelBlockEntity) level.getBlockEntity(BASE.above());
        source.setItem(0, diamonds());
        var cart = mountExisting(EntityType.MINECART);
        var high = new BlockPos(RAIL.getX(), level.getMaxY(), RAIL.getZ());
        shiftMounted(cart, high.getY() - BASE.getY());
        check(!LandingChecks.safe(cart.assembly()), label + ": fixture must be unsafe at the height boundary");
        long recordsBefore;
        try (var entries = Files.list(folder)) {
            recordsBefore = entries.filter(path -> path.toString().endsWith(".nbt")).count();
        }
        var reference = capture(cart);
        long recordsAfter;
        try (var entries = Files.list(folder)) {
            recordsAfter = entries.filter(path -> path.toString().endsWith(".nbt")).count();
        }
        check(cart.cart().isRemoved() && cart.assembly().isRemoved() && recordsAfter == recordsBefore + 1,
            label + ": committed pickup removes exactly one mounted pair after publishing one record");
        restore(reference, Direction.NORTH, label, restored -> {
            check(ItemStack.matches(diamonds(), restored.inventory().getItem(0)), label + ": stored cargo survives pickup");
            restored.assembly().disassemble();
            var barrel = (BarrelBlockEntity) level.getBlockEntity(RAIL.above());
            check(ItemStack.matches(diamonds(), barrel.getItem(0)), label + ": cargo restored after safe retry");
            barrel.clearContent();
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });
    }

    private void unsafeChestCartKeepsContents() throws Exception {
        var before = snapshot();
        level.setBlockAndUpdate(BASE.above(), Blocks.BARREL.defaultBlockState());
        var fixture = mountExisting(EntityType.CHEST_MINECART);
        fixture.inventory().setItem(0, diamonds());
        var chest = (MinecartChest) fixture.cart();
        chest.setItem(0, new ItemStack(Items.EMERALD, 19));
        int shift = level.getMaxY() - BASE.getY();
        shiftMounted(fixture, shift);
        check(!LandingChecks.safe(fixture.assembly()), "unsafe chest-cart fixture must be over the build height");
        chest.discard();
        chest.kill(level);
        chest.hurtServer(level, chest.damageSources().generic(), 1000.0F);
        chest.destroy(level, chest.damageSources().generic());
        fixture.checkMounted(level);
        check(chest.getItem(0).is(Items.EMERALD) && chest.getItem(0).getCount() == 19
            && before.drops().equals(snapshot().drops()),
            "unsafe chest-cart removal must not drop or lose the cart inventory");
        shiftMounted(fixture, -shift);
        fixture.assembly().disassemble();
        check(fixture.assembly().isRemoved() && chest.isAlive() && chest.getPassengers().isEmpty()
            && ItemStack.matches(new ItemStack(Items.EMERALD, 19), chest.getItem(0)),
            "safe retry must preserve the base chest inventory");
        var barrel = (BarrelBlockEntity) level.getBlockEntity(BASE.above());
        checkBarrel(barrel);
        barrel.clearContent();
        level.setBlockAndUpdate(BASE.above(), Blocks.AIR.defaultBlockState());
        chest.clearContent();
        chest.discard();
        check(before.equals(snapshot()), "chest-cart cleanup changed the test world");
        ok("unsafe-chest-cart-keeps-contents");
    }

    private static StructureTransform landingTransform(OrientedContraptionEntity assembly) {
        var origin = BlockPos.containing(assembly.getAnchorVec().add(.5, .5, .5));
        return new StructureTransform(origin, 0, assembly.getInitialYaw() - assembly.yaw, 0);
    }

    private static List<BlockPos> landingTargets(OrientedContraptionEntity assembly, BlockPos anchor) {
        var transform = new StructureTransform(anchor, 0, assembly.getInitialYaw() - assembly.yaw, 0);
        return assembly.getContraption().getBlocks().keySet().stream().map(transform::apply).toList();
    }

    private static void shiftMounted(Cart cart, int y) {
        var entity = cart.cart();
        entity.setPos(entity.getX(), entity.getY() + y, entity.getZ());
        cart.assembly().setPos(entity.position());
    }

    private void rollbackCargo(ItemStack barrel) {
        // A rollback must not erase or change a bystander's inventory, even if it looks like our cargo.
        var neighbour = RAIL.east(2).above();
        level.setBlockAndUpdate(neighbour, Blocks.BARREL.defaultBlockState());
        var bystander = (BarrelBlockEntity) level.getBlockEntity(neighbour);
        bystander.setItem(26, diamonds());
        for (Route route : Route.values()) {
            for (Point point : List.of(Point.ASSEMBLY, Point.REMOVE_BASE, Point.THROW_AFTER_ASSEMBLY, Point.MOVE_SOURCE)) {
                place(route, barrel, null, point, "cargo-rollback-" + point);
            }
            place(route, barrel, Blocks.BARREL, null, "cargo-retry-dismount", true);
        }
        bystander.clearContent();
        level.setBlockAndUpdate(neighbour, Blocks.AIR.defaultBlockState());
    }

    private void specialBases() throws Exception {
        level.setBlockAndUpdate(BASE.above(), Blocks.STONE.defaultBlockState());
        var chest = mountExisting(EntityType.CHEST_MINECART);
        var cargo = (MinecartChest) chest.cart();
        cargo.setItem(0, diamonds());
        var before = snapshot();
        check(MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(player, MAIN_HAND, cargo)
            == InteractionResult.FAIL, "do not package a loaded base as an empty cart");
        chest.checkMounted(level);
        check(before.equals(snapshot()) && ItemStack.matches(diamonds(), cargo.getItem(0))
            && player.getInventory().countItem(AllItems.CHEST_MINECART_CONTRAPTION) == 0,
            "loaded chest base must keep its inventory, not drop it or deliver an item");
        ok("chest-base-loaded-rejected");
        cargo.clearContent();
        restore(capture(chest), Direction.NORTH, "chest-base-empty-retry", cart -> {
            check(cart.cart() instanceof MinecartChest base && base.isEmpty(), "restored empty chest base");
            cart.assembly().disassemble();
            check(level.getBlockState(RAIL.above()).is(Blocks.STONE), "chest base cargo");
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });

        level.setBlockAndUpdate(BASE.above(), Blocks.BARREL.defaultBlockState());
        var furnace = mountExisting(EntityType.FURNACE_MINECART);
        furnace.inventory().setItem(0, new ItemStack(Items.COAL));
        ((FurnaceFuelAccessor) furnace.cart()).cartVault$setFuel(1729);
        restore(capture(furnace), Direction.NORTH, "furnace-base-fuel", cart -> {
            var base = (FurnaceFuelAccessor) cart.cart();
            check(base.cartVault$getFuel() == 1729, "exact remaining furnace fuel after placement");
            cart.assembly().tick();
            check(base.cartVault$getFuel() == 1729 && cart.inventory().countItem(Items.COAL) == 1,
                "assembly tick must not refuel a burning base");
            cart.assembly().disassemble();
            var barrel = (BarrelBlockEntity) level.getBlockEntity(RAIL.above());
            check(ItemStack.matches(new ItemStack(Items.COAL), barrel.getItem(0)) && barrel.countItem(Items.COAL) == 1,
                "unspent coal must survive disassembly");
            barrel.clearContent();
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });
    }

    Cart assemble(Block cargo) throws Exception {
        level.setBlockAndUpdate(BASE.above(), cargo.defaultBlockState());
        if (cargo == AllBlocks.FLUID_TANK) {
            var tank = (FluidTankBlockEntity) level.getBlockEntity(BASE.above());
            tank.getTankInventory().setFluid(new FluidStack(Fluids.WATER, WATER));
        }
        return mountExisting(EntityType.MINECART);
    }

    Cart mountExisting(EntityType<? extends AbstractMinecart> type) throws Exception {
        return mountExisting(type, new MountedContraption());
    }

    private Cart mountExisting(EntityType<? extends AbstractMinecart> type, MountedContraption mounted) throws Exception {
        check(mounted.assemble(level, BASE), "Create assembly: " + level.getBlockState(BASE.above()));
        mounted.removeBlocksFromWorld(level, BlockPos.ZERO);
        mounted.startMoving(level); // initialize actor contexts before the wrench calls stop()
        var cart = AbstractMinecart.createMinecart(level, BASE.getX() + .5, BASE.getY() + .15, BASE.getZ() + .5,
            type, EntitySpawnReason.SPAWN_ITEM_USE, ItemStack.EMPTY, null);
        cart.setCustomName(Component.literal(CART_NAME));
        check(level.addFreshEntity(cart), "fixture cart spawn");
        var assembly = OrientedContraptionEntity.create(level, mounted, Direction.NORTH);
        check(assembly.startRiding(cart), "fixture mount");
        assembly.setPos(cart.getX(), cart.getY(), cart.getZ());
        check(level.addFreshEntity(assembly), "fixture assembly spawn");
        var fixture = new Cart(cart, assembly);
        fixture.checkMounted(level);
        player.setItemInHand(MAIN_HAND, AllItems.WRENCH.getDefaultInstance());
        return fixture;
    }

    private void refusedPickup(Cart fixture, boolean full) {
        String label = full ? "full inventory, drop denied" : "blocked write";
        var before = snapshot();
        Runnable attempt = () -> check(MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(
            player, MAIN_HAND, fixture.cart()) == InteractionResult.FAIL, label + ": pickup must fail");
        if (full) {
            check(player.getInventory().getFreeSlot() < 0 && player.getItemInHand(MAIN_HAND).is(AllItems.WRENCH),
                "full inventory with wrench precondition");
            FailureGate.exercise(Point.DROP, attempt);
        } else {
            attempt.run();
        }
        fixture.checkMounted(level);
        check(before.equals(snapshot()) && player.getInventory().countItem(AllItems.MINECART_CONTRAPTION) == 0,
            label + ": no item delivered or dropped, original entities preserved");
        ok(label);
    }

    private ItemStack pickup(Cart fixture, String cargo) {
        var item = capture(fixture);
        ok("compact-pickup-" + cargo);
        return item;
    }

    ItemStack capture(Cart fixture) {
        var before = snapshot();
        var type = fixture.cart().getType();
        var expected = type == EntityType.FURNACE_MINECART ? AllItems.FURNACE_MINECART_CONTRAPTION
            : type == EntityType.CHEST_MINECART ? AllItems.CHEST_MINECART_CONTRAPTION : AllItems.MINECART_CONTRAPTION;
        check(MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(player, MAIN_HAND, fixture.cart())
            == InteractionResult.SUCCESS, "wrench pickup succeeds");
        check(fixture.cart().isRemoved() && fixture.assembly().isRemoved()
            && level.getEntity(fixture.cart().getId()) == null && level.getEntity(fixture.assembly().getId()) == null,
            "pickup unregisters both mounted entities");
        check(fixture.assembly().getVehicle() == null && !fixture.cart().hasPassenger(fixture.assembly()),
            "committed removal must detach the assembly from its cart");
        check(before.drops().equals(snapshot().drops()), "pickup does not also drop a copy");
        var inventory = player.getInventory();
        check(inventory.countItem(expected) == 1, "pickup delivers exactly one " + expected);
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            if (inventory.getItem(i).is(expected)) {
                var item = inventory.getItem(i).copy();
                check(!item.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA), "no inline data after pickup");
                check(item.getHoverName().getString().equals(CART_NAME), "named pickup");
                id(item);
                inventory.clearContent();
                CustomData.update(DataComponents.CUSTOM_DATA, item, tag -> tag.putString("vault_smoke", "preserve"));
                return item;
            }
        }
        throw new AssertionError("no delivered item in inventory");
    }

    void rejectBoth(ItemStack reference, String reason) {
        for (Route route : Route.values()) {
            CartStore.closeServer(level.getServer());
            place(route, reference, null, null, reason);
        }
    }

    /** Cold-read the last reference, then require all cargo checks and world cleanup before reporting success. */
    void restore(ItemStack reference, Direction facing, String label, Consumer<Cart> verify) {
        restoreAt(reference, facing, label, RAIL, verify);
    }

    void restoreAt(ItemStack reference, Direction facing, String label, BlockPos rail, Consumer<Cart> verify) {
        restoreAt(reference, facing, label, rail, true, verify);
    }

    void restoreAt(ItemStack reference, Direction facing, String label, BlockPos rail, boolean report,
                   Consumer<Cart> verify) {
        restoreAt(reference, facing, label, rail, null, report, verify);
    }

    void restoreAt(ItemStack reference, Direction facing, String label, BlockPos rail, BlockPos allowedChangedBlockEntity,
                   boolean report, Consumer<Cart> verify) {
        CartStore.closeServer(level.getServer());
        var before = snapshot();
        player.setYRot(facing.toYRot());
        check(player.getDirection() == facing, label + ": player orientation");
        player.setItemInHand(MAIN_HAND, reference.copy());
        check(useHand(rail) == InteractionResult.SUCCESS && player.getInventory().isEmpty(), label + ": consume one");
        var spawned = spawned(label, rail);
        verify.accept(spawned);
        check(spawned.assembly().isRemoved(), label + ": disassembly must finish");
        spawned.cart().discard();
        var after = snapshot();
        check(before.vehicles().equals(after.vehicles()) && before.drops().equals(after.drops()),
            label + ": unexpected cart, assembly or drop");
        if (report) {
            check(before.equals(after), label + ": unexpected world change");
        } else {
            var beforeContents = new HashMap<>(before.contents());
            var afterContents = new HashMap<>(after.contents());
            if (allowedChangedBlockEntity != null) {
                beforeContents.remove(allowedChangedBlockEntity);
                afterContents.remove(allowedChangedBlockEntity);
            }
            check(before.blocks().equals(after.blocks()) && beforeContents.equals(afterContents),
                label + ": unexpected world change outside the explicitly allowed block entity");
        }
        if (report) {
            ok(label);
        }
    }

    private InteractionResult useHand() {
        return useHand(RAIL);
    }

    private InteractionResult useHand(BlockPos rail) {
        var hit = new BlockHitResult(Vec3.atCenterOf(rail), Direction.UP, rail, false);
        return player.getMainHandItem().getItem().useOn(new UseOnContext(player, MAIN_HAND, hit));
    }

    private void place(Route route, ItemStack item, Block expectedCargo, Point point, String scenario) {
        place(route, item, expectedCargo, point, scenario, false);
    }

    private void place(Route route, ItemStack item, Block expectedCargo, Point point, String scenario, boolean dismount) {
        String label = route + " " + scenario;
        boolean success = expectedCargo != null;
        boolean legacy = item.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
        // For successful UUID placements, compare a nonempty remainder with an untouched one-item template.
        int count = success && !legacy ? 2 : 1;
        var custom = item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        ItemStack input = item.copyWithCount(count);
        var before = snapshot();
        if (route == Route.HAND) {
            player.setItemInHand(MAIN_HAND, input);
        } else {
            dispenser.setItem(0, input);
        }
        check(slot(route).getCount() == count, label + ": input count");
        Runnable attempt = () -> {
            if (route == Route.HAND) {
                var result = useHand();
                check(result == (success ? InteractionResult.SUCCESS : InteractionResult.FAIL), label + ": result " + result);
            } else {
                // Run the actual scheduled block tick, including behavior lookup and writing back the returned stack.
                var pos = dispenser.getBlockPos();
                level.getBlockState(pos).tick(level, pos, level.getRandom());
            }
        };
        if (point == Point.MOVE_SOURCE || point == Point.MOVE_SOURCE_LEAVE_ONCE) {
            FailureGate.exercise(point, attempt, () -> {
                var moved = slot(route).copy();
                if (route == Route.HAND) {
                    player.setItemInHand(MAIN_HAND, ItemStack.EMPTY);
                    player.setItemInHand(OFF_HAND, moved);
                } else {
                    dispenser.setItem(0, ItemStack.EMPTY);
                    dispenser.setItem(8, moved);
                }
            });
        } else if (point == null && !success) {
            FailureGate.exercise(Point.NO_SPAWN, attempt);
        } else if (point == null) {
            attempt.run();
        } else {
            FailureGate.exercise(point, attempt);
        }
        boolean moved = point == Point.MOVE_SOURCE || point == Point.MOVE_SOURCE_LEAVE_ONCE;
        check(!moved || slot(route).isEmpty(), label + ": callback's source slot was refilled");
        var remaining = !moved ? slot(route) : route == Route.HAND ? player.getOffhandItem() : dispenser.getItem(8);
        check(legacy && success ? remaining.isEmpty() : ItemStack.matches(item, remaining), label + ": slot mismatch");
        if (!legacy) {
            check(remaining.getCount() == 1 && !remaining.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA)
                && custom.equals(remaining.get(DataComponents.CUSTOM_DATA).copyTag()),
                label + ": remaining reference must preserve UUID and unrelated custom data without inline NBT");
        }
        if (success) {
            verifySpawn(expectedCargo, label, dismount);
        }
        if (route == Route.HAND) {
            player.setItemInHand(moved ? OFF_HAND : MAIN_HAND, ItemStack.EMPTY);
        } else {
            dispenser.setItem(moved ? 8 : 0, ItemStack.EMPTY);
        }
        check(player.getInventory().isEmpty() && dispenser.isEmpty(), label + ": unexpected extra item");
        check(before.equals(snapshot()), label + ": unexpected cart, assembly, drop or world change");
        ok(label);
    }

    private ItemStack slot(Route route) {
        return route == Route.HAND ? player.getItemInHand(MAIN_HAND) : dispenser.getItem(0);
    }

    private Cart spawned(String label) {
        return spawned(label, RAIL);
    }

    private Cart spawned(String label, BlockPos rail) {
        var area = new AABB(rail).inflate(2);
        var carts = level.getEntitiesOfClass(AbstractMinecart.class, area);
        var assemblies = level.getEntitiesOfClass(OrientedContraptionEntity.class, area);
        check(carts.size() == 1 && assemblies.size() == 1, label + ": exactly one live cart and assembly");
        var spawned = new Cart(carts.getFirst(), assemblies.getFirst());
        spawned.checkMounted(level);
        return spawned;
    }

    private void verifySpawn(Block expectedCargo, String label, boolean dismount) {
        var spawned = spawned(label);
        var contraption = spawned.assembly().getContraption();
        var blocks = contraption.getBlocks();
        check(blocks.size() == 2 && blocks.get(BlockPos.ZERO).state().is(AllBlocks.MINECART_ANCHOR)
            && blocks.get(CARGO).state().is(expectedCargo), label + ": correct blocks and positions");
        if (expectedCargo == Blocks.BARREL) {
            var items = contraption.getStorage().getAllItemStorages();
            check(items.size() == 1, "one mounted inventory");
            checkBarrel(items.get(CARGO));
            // A real dismount after commit must still trigger Create's normal disassembly.
            if (dismount) {
                spawned.assembly().stopRiding();
            } else {
                spawned.assembly().disassemble();
            }
            var barrel = (BarrelBlockEntity) level.getBlockEntity(RAIL.above());
            checkBarrel(barrel);
            barrel.clearContent();
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        } else {
            if (expectedCargo == AllBlocks.FLUID_TANK) {
                var tanks = contraption.getStorage().getFluids().storages;
                check(tanks.size() == 1 && tanks.get(CARGO) instanceof FluidTankMountedStorage tank
                    && tank.getFluid().getFluid() == Fluids.WATER && tank.getFluid().getAmount() == WATER,
                    "mounted water tank location, fluid and amount");
            }
            spawned.assembly().discard();
        }
        spawned.cart().discard();
    }

    private Snapshot snapshot() {
        Set<UUID> vehicles = new HashSet<>();
        Set<UUID> drops = new HashSet<>();
        for (var entity : level.getAllEntities()) {
            if (entity instanceof AbstractMinecart || entity instanceof OrientedContraptionEntity) {
                vehicles.add(entity.getUUID());
            } else if (entity instanceof ItemEntity) {
                drops.add(entity.getUUID());
            }
        }
        Map<BlockPos, CompoundTag> contents = new HashMap<>();
        List<BlockState> blocks = new ArrayList<>();
        for (var pos : BlockPos.betweenClosed(BASE.offset(-2, -1, -2), RAIL.offset(2, 2, 2))) {
            blocks.add(level.getBlockState(pos));
            var block = level.getBlockEntity(pos);
            if (block != null) {
                contents.put(pos.immutable(), block.saveWithFullMetadata(level.registryAccess()));
            }
        }
        return new Snapshot(vehicles, drops, blocks, contents);
    }

    private record Snapshot(Set<UUID> vehicles, Set<UUID> drops, List<BlockState> blocks,
                            Map<BlockPos, CompoundTag> contents) {}

    record Cart(AbstractMinecart cart, OrientedContraptionEntity assembly) {
        Container inventory() {
            var storages = assembly.getContraption().getStorage().getAllItemStorages();
            check(storages.size() == 1 && storages.containsKey(CARGO), "one mounted inventory at the cargo position");
            return storages.get(CARGO);
        }

        void checkMounted(ServerLevel level) {
            check(cart.isAlive() && assembly.isAlive() && level.getEntity(cart.getId()) == cart
                && level.getEntity(assembly.getId()) == assembly && cart.getFirstPassenger() == assembly
                && assembly.getVehicle() == cart, "both entities are registered and mounted");
        }
    }

    static ItemStack diamonds() {
        var stack = new ItemStack(Items.DIAMOND, 17);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Mounted after assembly"));
        return stack;
    }

    private static void checkBarrel(Container inventory) {
        check(inventory != null && inventory.getContainerSize() == 27 && ItemStack.matches(diamonds(), inventory.getItem(0))
            && inventory.countItem(Items.DIAMOND) == 17, "barrel slot 0: exactly 17 named diamonds");
        for (int i = 1; i < inventory.getContainerSize(); i++) {
            check(inventory.getItem(i).isEmpty(), "unexpected item in barrel slot " + i);
        }
    }

    static UUID id(ItemStack item) {
        var custom = item.get(DataComponents.CUSTOM_DATA).copyTag();
        check(custom.getIntArray("cart_vault").orElseThrow().length == 4, "four-int UUID");
        return custom.read("cart_vault", UUIDUtil.CODEC).orElseThrow();
    }

    static ItemStack withId(ItemStack template, UUID id) {
        var copy = template.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, copy, tag -> tag.store("cart_vault", UUIDUtil.CODEC, id));
        return copy;
    }

    static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }

    static void ok(String description) {
        System.out.println("CART_VAULT_SMOKE_OK " + description);
    }
}
