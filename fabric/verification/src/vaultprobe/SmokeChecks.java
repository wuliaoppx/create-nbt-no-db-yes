package vaultprobe;

import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.AllDataComponents;
import com.zurrtum.create.AllItems;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import com.zurrtum.create.content.contraptions.mounted.MinecartContraptionItem;
import com.zurrtum.create.content.contraptions.mounted.MountedContraption;
import com.zurrtum.create.content.fluids.tank.FluidTankBlockEntity;
import com.zurrtum.create.content.fluids.tank.storage.FluidTankMountedStorage;
import com.zurrtum.create.content.kinetics.deployer.DeployerPlayer;
import com.zurrtum.create.infrastructure.fluids.FluidStack;
import io.github.cartvault.storage.CartStore;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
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
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import vaultprobe.FailureGate.Point;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.world.InteractionHand.MAIN_HAND;

/** Destructive dedicated-server checks. Run once, in a disposable new world only. */
public final class SmokeChecks {
    private enum Route { HAND, DISPENSER }

    private static final String CART_NAME = "Create:NBT No！DB Yes！ smoke cart";
    private static final BlockPos BASE = new BlockPos(4, 300, 6);
    private static final BlockPos RAIL = BASE.east(5);
    private static final BlockPos CARGO = BlockPos.ZERO.above();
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

        var stored = pickup(stone);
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
        var barrelRef = pickup(barrel);
        CartStore.closeServer(level.getServer());
        place(Route.HAND, barrelRef, Blocks.BARREL, null, "cold barrel, 17 named diamonds through disassembly");

        var tank = assemble(AllBlocks.FLUID_TANK);
        var tankRef = pickup(tank);
        CartStore.closeServer(level.getServer());
        place(Route.DISPENSER, tankRef, AllBlocks.FLUID_TANK, null, "cold tank, " + WATER + " water");

        new PayloadChecks(this, level, folder).verify(stored, barrelRef, tankRef, inline);
    }

    private Cart assemble(Block cargo) throws Exception {
        level.setBlockAndUpdate(BASE.above(), cargo.defaultBlockState());
        if (cargo == AllBlocks.FLUID_TANK) {
            var tank = (FluidTankBlockEntity) level.getBlockEntity(BASE.above());
            tank.getTankInventory().setFluid(new FluidStack(Fluids.WATER, WATER));
        }
        var mounted = new MountedContraption();
        check(mounted.assemble(level, BASE), "Create assembly: " + cargo);
        mounted.removeBlocksFromWorld(level, BlockPos.ZERO);
        mounted.startMoving(level); // initialize actor contexts before the wrench calls stop()
        var cart = AbstractMinecart.createMinecart(level, BASE.getX() + .5, BASE.getY() + .15, BASE.getZ() + .5,
            EntityType.MINECART, EntitySpawnReason.SPAWN_ITEM_USE, ItemStack.EMPTY, null);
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

    private ItemStack pickup(Cart fixture) {
        var before = snapshot();
        check(MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(player, MAIN_HAND, fixture.cart())
            == InteractionResult.SUCCESS, "wrench pickup succeeds");
        check(fixture.cart().isRemoved() && fixture.assembly().isRemoved(), "pickup discards mounted entities");
        check(before.drops().equals(snapshot().drops()), "pickup does not also drop a copy");
        var inventory = player.getInventory();
        check(inventory.countItem(AllItems.MINECART_CONTRAPTION) == 1, "pickup delivers exactly one item");
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            if (inventory.getItem(i).is(AllItems.MINECART_CONTRAPTION)) {
                var item = inventory.getItem(i).copy();
                check(!item.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA), "no inline data after pickup");
                check(item.getHoverName().getString().equals(CART_NAME), "named pickup");
                id(item);
                inventory.clearContent();
                CustomData.update(DataComponents.CUSTOM_DATA, item, tag -> tag.putString("vault_smoke", "preserve"));
                ok("compact named pickup, exactly one UUID reference");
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

    private void place(Route route, ItemStack item, Block expectedCargo, Point point, String scenario) {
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
                var hit = new BlockHitResult(Vec3.atCenterOf(RAIL), Direction.UP, RAIL, false);
                var result = AllItems.MINECART_CONTRAPTION.useOn(new UseOnContext(player, MAIN_HAND, hit));
                check(result == (success ? InteractionResult.SUCCESS : InteractionResult.FAIL), label + ": result " + result);
            } else {
                // Run the actual scheduled block tick, including behavior lookup and writing back the returned stack.
                var pos = dispenser.getBlockPos();
                level.getBlockState(pos).tick(level, pos, level.getRandom());
            }
        };
        if (point == null) {
            attempt.run();
        } else {
            FailureGate.exercise(point, attempt);
        }
        var remaining = slot(route);
        check(legacy && success ? remaining.isEmpty() : ItemStack.matches(item, remaining), label + ": slot mismatch");
        if (!legacy) {
            check(remaining.getCount() == 1 && !remaining.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA)
                && custom.equals(remaining.get(DataComponents.CUSTOM_DATA).copyTag()),
                label + ": remaining reference must preserve UUID and unrelated custom data without inline NBT");
        }
        if (success) {
            verifySpawn(expectedCargo, label);
        }
        check(before.equals(snapshot()), label + ": unexpected cart, assembly, drop or placed block");
        player.setItemInHand(MAIN_HAND, ItemStack.EMPTY);
        dispenser.clearContent();
        ok(label);
    }

    private ItemStack slot(Route route) {
        return route == Route.HAND ? player.getItemInHand(MAIN_HAND) : dispenser.getItem(0);
    }

    private void verifySpawn(Block expectedCargo, String label) {
        var area = new AABB(RAIL).inflate(2);
        var carts = level.getEntitiesOfClass(AbstractMinecart.class, area);
        var assemblies = level.getEntitiesOfClass(OrientedContraptionEntity.class, area);
        check(carts.size() == 1 && assemblies.size() == 1, label + ": exactly one live cart and assembly");
        var spawned = new Cart(carts.getFirst(), assemblies.getFirst());
        spawned.checkMounted(level);
        var contraption = spawned.assembly().getContraption();
        var blocks = contraption.getBlocks();
        check(blocks.size() == 2 && blocks.get(BlockPos.ZERO).state().is(AllBlocks.MINECART_ANCHOR)
            && blocks.get(CARGO).state().is(expectedCargo), label + ": correct blocks and positions");
        if (expectedCargo == Blocks.BARREL) {
            var items = contraption.getStorage().getAllItemStorages();
            check(items.size() == 1, "one mounted inventory");
            checkBarrel(items.get(CARGO));
            spawned.assembly().disassemble();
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
        var blocks = BlockPos.betweenClosedStream(BASE.offset(-2, -1, -2), RAIL.offset(2, 2, 2))
            .map(level::getBlockState).toList();
        return new Snapshot(vehicles, drops, blocks);
    }

    private record Snapshot(Set<UUID> vehicles, Set<UUID> drops, List<BlockState> blocks) {}

    private record Cart(AbstractMinecart cart, OrientedContraptionEntity assembly) {
        void checkMounted(ServerLevel level) {
            check(cart.isAlive() && assembly.isAlive() && level.getEntity(cart.getId()) == cart
                && level.getEntity(assembly.getId()) == assembly && cart.getFirstPassenger() == assembly
                && assembly.getVehicle() == cart, "both entities are registered and mounted");
        }
    }

    private static ItemStack diamonds() {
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
