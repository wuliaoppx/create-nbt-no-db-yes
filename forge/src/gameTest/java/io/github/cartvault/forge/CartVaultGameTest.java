package io.github.cartvault.forge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem;
import com.simibubi.create.content.contraptions.mounted.MountedContraption;
import com.simibubi.create.infrastructure.gametest.CreateGameTests;

import io.github.cartvault.storage.CartStore;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.AbstractMinecart.Type;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.item.ItemTossEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLModContainer;
import net.minecraftforge.gametest.GameTestHolder;

@GameTestHolder("cart_vault")
@EventBusSubscriber(modid = "cart_vault", bus = EventBusSubscriber.Bus.MOD)
public final class CartVaultGameTest {
    private CartVaultGameTest() {
    }

    @SubscribeEvent
    public static void excludeBrokenUpstreamTestGenerator(FMLCommonSetupEvent event) {
        // Create 6.0.8 validates an incomplete upstream fixture before Forge filters test namespaces.
        event.enqueueWork(() -> ModList.get().getModContainerById("create").ifPresent(container -> {
            if (container instanceof FMLModContainer create) {
                create.getEventBus().unregister(CreateGameTests.class);
            }
        }));
    }

    @GameTestGenerator
    public static List<TestFunction> tests() {
        return List.of(new TestFunction("defaultBatch", "cart_vault.pickupandplacement", "cart_vault:game_test",
            100, 0, true, helper -> {
                try {
                    pickupAndPlacement(helper);
                } catch (IOException failure) {
                    throw new IllegalStateException("Game test could not prepare a damaged record", failure);
                }
            }));
    }

    private static void pickupAndPlacement(GameTestHelper helper) throws IOException {
        ServerLevel level = helper.getLevel();
        BlockPos rail = new BlockPos(2, 2, 2);
        BlockPos dispenserRail = new BlockPos(5, 2, 5);
        BlockPos dispenserPos = dispenserRail.west();
        helper.setBlock(rail.below(), Blocks.STONE);
        helper.setBlock(rail, Blocks.RAIL);
        helper.setBlock(dispenserRail.below(), Blocks.STONE);
        helper.setBlock(dispenserRail, Blocks.RAIL);
        helper.setBlock(dispenserPos, Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.EAST));

        BlockPos absoluteRail = helper.absolutePos(rail);
        AbstractMinecart cart = AbstractMinecart.createMinecart(level, absoluteRail.getX() + 0.5, absoluteRail.getY(),
            absoluteRail.getZ() + 0.5, Type.RIDEABLE);
        cart.setCustomName(Component.literal("Create:NBT No！DB Yes！ test"));
        OrientedContraptionEntity assembly = OrientedContraptionEntity.create(level, new TestContraption(), Direction.NORTH);
        helper.assertTrue(level.addFreshEntity(cart), "Could not spawn initial minecart");
        helper.assertTrue(assembly.startRiding(cart), "Could not mount the fixture");
        assembly.setPos(cart.position());
        helper.assertTrue(level.addFreshEntity(assembly), "Could not spawn fixture contraption");
        ItemStack legacy = MinecartContraptionItem.create(Type.RIDEABLE, assembly);

        Player player = helper.makeMockPlayer();
        player.setItemInHand(InteractionHand.MAIN_HAND,
            BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("create", "wrench")).getDefaultInstance());
        PlayerInteractEvent.EntityInteract pickup = new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, cart);
        MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(pickup);
        helper.assertTrue(pickup.isCanceled() && cart.isRemoved(), "Wrench pickup did not complete");
        ItemStack reference = player.getInventory().items.stream().filter(stack -> stack.is(legacy.getItem()))
            .findFirst().orElseThrow();
        helper.assertTrue(CartPayloads.hasReference(reference) && reference.getTag().hasUUID("cart_vault"), "UUID not written");
        helper.assertTrue(!reference.getTag().contains("Contraption"), "Pickup kept inline data");
        helper.assertTrue(reference.serializeNBT().sizeInBytes() < legacy.serializeNBT().sizeInBytes(), "Item did not shrink");
        Path worldRoot = level.getServer().getWorldPath(LevelResource.ROOT);
        UUID id = reference.getTag().getUUID("cart_vault");
        helper.assertTrue(Files.isRegularFile(worldRoot.resolve("data/cart_vault").resolve(id + ".nbt")), "World record missing");

        UUID damaged = UUID.randomUUID();
        Files.write(worldRoot.resolve("data/cart_vault").resolve(damaged + ".nbt"), new byte[] {0, 1, 2});
        for (UUID rejected : List.of(UUID.randomUUID(), damaged)) {
            ItemStack invalid = reference.copy();
            invalid.getOrCreateTag().putUUID("cart_vault", rejected);
            helper.assertTrue(use(player, invalid, absoluteRail) == InteractionResult.FAIL && !invalid.isEmpty(),
                "Missing or damaged record did not fail closed");
            helper.assertTrue(carts(level, absoluteRail).isEmpty(), "Missing or damaged record spawned a bare cart");
        }

        Consumer<EntityJoinLevelEvent> rejectAssembly = event -> {
            if (event.getLevel() == level && event.getEntity() instanceof OrientedContraptionEntity) {
                event.setCanceled(true);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityJoinLevelEvent.class, rejectAssembly);
        try {
            helper.assertTrue(use(player, reference, absoluteRail) == InteractionResult.FAIL && !reference.isEmpty(),
                "Rejected contraption did not keep the reference");
            helper.assertTrue(carts(level, absoluteRail).isEmpty(), "Rejected contraption left a cart");
            helper.assertBlockPresent(Blocks.RAIL, rail);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(rejectAssembly);
        }

        ItemStack dispenserStack = reference.copy();
        helper.assertTrue(use(player, reference, absoluteRail) == InteractionResult.SUCCESS && reference.isEmpty(),
            "Reference did not place by hand");
        AbstractMinecart deployed = carts(level, absoluteRail).get(0);
        helper.assertTrue(deployed.getFirstPassenger() instanceof OrientedContraptionEntity restored
            && restored.getContraption().getBlocks().get(BlockPos.ZERO).state().is(Blocks.OAK_PLANKS), "Blocks did not round-trip");
        helper.assertTrue(deployed.getCustomName().getString().equals("Create:NBT No！DB Yes！ test"), "Custom name was lost");
        helper.assertTrue(use(player, legacy, absoluteRail) == InteractionResult.SUCCESS && legacy.isEmpty(),
            "Legacy inline item did not place");

        DispenserBlockEntity dispenser = (DispenserBlockEntity) helper.getBlockEntity(dispenserPos);
        BlockPos trigger = dispenserPos.west();
        ItemStack invalid = dispenserStack.copy();
        invalid.getOrCreateTag().putUUID("cart_vault", damaged);
        dispenser.setItem(0, invalid);
        helper.setBlock(trigger, Blocks.REDSTONE_BLOCK);
        helper.runAfterDelay(8, () -> {
            helper.assertTrue(!dispenser.getItem(0).isEmpty(), "Dispenser consumed a damaged reference");
            helper.assertTrue(carts(level, helper.absolutePos(dispenserRail)).isEmpty(), "Dispenser spawned a bare cart");
            helper.setBlock(trigger, Blocks.AIR);
            dispenser.setItem(0, dispenserStack);
            helper.runAfterDelay(1, () -> helper.setBlock(trigger, Blocks.REDSTONE_BLOCK));
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(dispenser.getItem(0).isEmpty(), "Dispenser did not consume the reference");
            helper.assertTrue(carts(level, helper.absolutePos(dispenserRail)).stream()
                .anyMatch(entity -> entity.getFirstPassenger() instanceof OrientedContraptionEntity),
                "Dispenser did not restore the contraption");
        });
    }

    private static List<AbstractMinecart> carts(ServerLevel level, BlockPos rail) {
        return level.getEntitiesOfClass(AbstractMinecart.class, new AABB(rail).inflate(1));
    }

    private static InteractionResult use(Player player, ItemStack stack, BlockPos rail) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        return stack.getItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(rail), Direction.UP, rail, false)));
    }

    @GameTestGenerator
    public static List<TestFunction> reliability() {
        return List.of(
            test("fullinventory", Fixture::fullInventory),
            test("blockedwrite", Fixture::blockedWrite),
            test("absentitems", f -> f.rejectRecord(data -> data.getList("items", Tag.TAG_COMPOUND).clear())),
            test("absentfluids", f -> f.rejectRecord(data -> data.getList("fluids", Tag.TAG_COMPOUND).clear())),
            test("invalidslots", f -> f.rejectRecord(data -> storage(data, "items").getCompound("value").putInt("size", 0))),
            test("emptyblocks", f -> f.rejectRecord(data -> data.getCompound("Blocks").getList("BlockList", Tag.TAG_COMPOUND).clear())),
            test("lastslotcoldstorage", Fixture::coldStorage),
            test("recordcontrol", f -> f.placeAndDisassemble(f.writeRecord(data -> {}), "")),
            test("unknownstorage", f -> f.rejectRecord(data -> storage(data, "items").putString("type", "removed:barrel"))),
            test("missingstorage", f -> f.rejectRecord(data -> data.getList("items", Tag.TAG_COMPOUND).getCompound(0).remove("storage"))),
            test("unknownitem", f -> f.rejectRecord(data -> storage(data, "items").getCompound("value")
                .getCompound("items").getCompound("0").putString("id", "removed:diamond"))),
            test("unknownfluid", f -> f.rejectRecord(data -> fluidData(data).putString("FluidName", "removed:water"))),
            test("unknownblock", f -> f.rejectRecord(data -> data.getCompound("Blocks").getList("Palette", Tag.TAG_COMPOUND)
                .stream().map(CompoundTag.class::cast).filter(state -> "minecraft:barrel".equals(state.getString("Name")))
                .findFirst().orElseThrow().putString("Name", "removed:barrel"))),
            test("duplicatepos", f -> f.rejectRecord(data -> {
                var blocks = data.getCompound("Blocks").getList("BlockList", Tag.TAG_COMPOUND);
                blocks.add(blocks.getCompound(0).copy());
            })),
            test("missingstate", f -> f.rejectRecord(data -> data.getCompound("Blocks").getList("BlockList", Tag.TAG_COMPOUND)
                .getCompound(0).remove("State"))),
            test("missingitemswrite", f -> f.lostOnWrite("items")),
            test("missingfluidswrite", f -> f.lostOnWrite("fluids")),
            test("utfboundary", f -> {
                f.barrelData().putString("Text", "桶".repeat(21845)); // exactly 65,535 modified UTF-8 bytes
                f.coldStorage();
            }),
            test("longstring", f -> f.rejectData(data -> data.putString("Text", "a".repeat(65536)))),
            test("longmultibyte", f -> f.rejectData(data -> data.putString("Text", "桶".repeat(21845) + "x"))),
            test("longkey", f -> f.rejectData(data -> data.putInt("x".repeat(65536), 1))),
            test("deeptag", f -> f.rejectData(data -> {
                for (int i = 0; i < 513; i++) {
                    CompoundTag child = new CompoundTag();
                    data.put("child", child);
                    data = child;
                }
            })),
            test("uuidjoinexception", f -> f.rejectJoin(true)),
            test("inlinejoincancel", f -> f.rejectJoin(false)));
    }

    @FunctionalInterface
    private interface Check {
        void run(Fixture fixture) throws IOException;
    }

    private static TestFunction test(String name, Check check) {
        return new TestFunction("defaultBatch", "cart_vault." + name, "cart_vault:game_test", 100, 0, true, helper -> {
            try {
                check.run(new Fixture(helper));
            } catch (IOException failure) {
                throw new IllegalStateException("Could not prepare " + name, failure);
            }
            helper.succeed();
        });
    }

    private static CompoundTag storage(CompoundTag data, String kind) {
        return data.getList(kind, Tag.TAG_COMPOUND).getCompound(0).getCompound("storage");
    }

    private static CompoundTag fluidData(CompoundTag data) {
        CompoundTag tank = storage(data, "fluids");
        return (tank.contains("value") ? tank.getCompound("value") : tank).getCompound("fluid");
    }

    private static final class Fixture {
        private static final BlockPos BARREL = BlockPos.ZERO.above();
        private static final BlockPos TANK = BlockPos.ZERO.above(2);
        private final GameTestHelper helper;
        private final ServerLevel level;
        private final BlockPos rail;
        private final AABB area;
        private final Player player;
        private final OrientedContraptionEntity assembly;
        private final Path records;

        private Fixture(GameTestHelper helper) throws IOException {
            this.helper = helper;
            level = helper.getLevel();
            BlockPos relativeRail = new BlockPos(2, 2, 2);
            helper.setBlock(relativeRail.below(), Blocks.STONE);
            helper.setBlock(relativeRail, Blocks.RAIL);
            rail = helper.absolutePos(relativeRail);
            area = new AABB(rail).inflate(2);
            player = helper.makeMockPlayer();
            player.setPos(Vec3.atCenterOf(rail));
            records = Files.createDirectories(level.getServer().getWorldPath(LevelResource.ROOT).resolve("data/cart_vault"));

            TestContraption mounted = new TestContraption(helper);
            assembly = OrientedContraptionEntity.create(level, mounted, Direction.NORTH);
            // Load only after mounting. An old block-entity snapshot cannot rescue a broken storage codec.
            var barrel = mounted.getStorage().getAllItemStorages().get(BARREL);
            var tank = mounted.getStorage().getFluids().storages.get(TANK);
            helper.assertTrue(barrel != null && barrel.getSlots() == 27 && tank != null, "Fixture failed to mount storage");
            helper.assertTrue(barrel.insertItem(0, new ItemStack(Items.DIAMOND, 17), false).isEmpty(), "Barrel rejected diamonds");
            helper.assertTrue(tank.fill(new FluidStack(Fluids.WATER, 1250), FluidAction.EXECUTE) == 1250, "Tank rejected water");
        }

        private CompoundTag barrelData() {
            return assembly.getContraption().getBlocks().get(BARREL).nbt();
        }

        private void fillInventory(int free) {
            for (int i = 0; i < player.getInventory().items.size() - free; i++) {
                player.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
            }
        }

        private void fullInventory() {
            fillInventory(0);
            Consumer<ItemTossEvent> reject = event -> {
                if (event.getPlayer() == player) {
                    event.setCanceled(true);
                }
            };
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ItemTossEvent.class, reject);
            try {
                // Early refusal is valid: no toss event is required.
                wrench(false);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(reject);
            }
        }

        private void blockedWrite() throws IOException {
            // Bind only this synchronous call to an impossible store root. Never
            // rename the actual vault shared with other tests in this batch.
            var server = level.getServer();
            Path blocker = Files.createTempFile(records, "blocked", ".tmp");
            CartStore.closeServer(server);
            try {
                CartStore.forServer(server, blocker);
                wrench(false);
            } finally {
                CartStore.closeServer(server);
                Files.delete(blocker);
            }
        }

        private void rejectData(Consumer<CompoundTag> corrupt) throws IOException {
            corrupt.accept(barrelData());
            long before = recordCount();
            try {
                wrench(false);
                helper.assertTrue(recordCount() == before, "Lossy NBT was published to disk");
            } finally {
                // Do not let the test world's own autosave serialize the oversized fixture.
                var cart = assembly.getVehicle();
                assembly.discard();
                if (cart != null) {
                    cart.discard();
                }
            }
        }

        private long recordCount() throws IOException {
            try (var files = Files.list(records)) {
                return files.filter(file -> file.toString().endsWith(".nbt")).count();
            }
        }

        private ItemStack wrench(boolean expectSuccess) {
            AbstractMinecart cart = AbstractMinecart.createMinecart(level, rail.getX() + 0.5, rail.getY(),
                rail.getZ() + 0.5, Type.RIDEABLE);
            helper.assertTrue(level.addFreshEntity(cart) && assembly.startRiding(cart), "Could not mount fixture");
            assembly.setPos(cart.position());
            helper.assertTrue(level.addFreshEntity(assembly), "Could not spawn fixture");
            player.setItemInHand(InteractionHand.MAIN_HAND,
                BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("create", "wrench")).getDefaultInstance());
            var event = new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, cart);
            MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(event);
            var items = player.getInventory().items;
            List<ItemStack> delivered = items.stream().filter(stack -> stack.getItem() instanceof MinecartContraptionItem).toList();
            helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "Unexpected item drop");
            if (!expectSuccess) {
                helper.assertTrue(delivered.isEmpty() && cart.isAlive() && assembly.isAlive() && assembly.getVehicle() == cart
                    && level.getEntity(cart.getUUID()) == cart && level.getEntity(assembly.getUUID()) == assembly,
                    "Refused pickup removed or detached the original, or delivered an item");
                assertStorage(assembly.getContraption());
                return ItemStack.EMPTY;
            }
            helper.assertTrue(event.isCanceled() && cart.isRemoved() && assembly.isRemoved(), "Wrench did not remove fixture");
            helper.assertTrue(delivered.size() == 1 && delivered.get(0).getCount() == 1 && CartPayloads.hasReference(delivered.get(0)),
                "Expected exactly one reference");
            return player.getInventory().removeItemNoUpdate(items.indexOf(delivered.get(0)));
        }

        private void coldStorage() {
            fillInventory(1);
            String expectedText = barrelData().getString("Text");
            ItemStack reference = wrench(true);
            CartStore.closeServer(level.getServer());
            placeAndDisassemble(reference, expectedText);
        }

        private void placeAndDisassemble(ItemStack reference, String expectedText) {
            helper.assertTrue(use(player, reference, rail) == InteractionResult.SUCCESS && player.getMainHandItem().isEmpty(),
                "Valid cold record did not place exactly once");
            var carts = level.getEntitiesOfClass(AbstractMinecart.class, area);
            var passengers = level.getEntitiesOfClass(OrientedContraptionEntity.class, area);
            helper.assertTrue(carts.size() == 1 && passengers.size() == 1 && carts.get(0).getFirstPassenger() == passengers.get(0)
                && passengers.get(0).getVehicle() == carts.get(0), "World did not contain exactly one mounted pair");
            OrientedContraptionEntity restored = passengers.get(0);
            var blocks = restored.getContraption().getBlocks();
            helper.assertTrue(blocks.size() == 3 && assembly.getContraption().getBlocks().entrySet().stream().allMatch(entry ->
                blocks.containsKey(entry.getKey()) && blocks.get(entry.getKey()).state().equals(entry.getValue().state())),
                "Block positions or states changed");
            helper.assertTrue(expectedText.equals(blocks.get(BARREL).nbt().getString("Text")), "Block data changed");
            assertStorage(restored.getContraption());
            restored.disassemble();
            helper.assertTrue(level.getBlockEntity(rail.above()) instanceof BarrelBlockEntity barrel
                && diamonds(barrel.getItem(0)), "Disassembled barrel lost its diamonds");
            var tank = level.getBlockEntity(rail.above(2)).getCapability(ForgeCapabilities.FLUID_HANDLER).resolve();
            helper.assertTrue(tank.isPresent() && water(tank.get().getFluidInTank(0)), "Disassembled tank lost its water");
        }

        private void assertStorage(Contraption contraption) {
            var items = contraption.getStorage().getAllItemStorages();
            var fluids = contraption.getStorage().getFluids().storages;
            helper.assertTrue(items.size() == 1 && items.containsKey(BARREL) && items.get(BARREL).getSlots() == 27
                && diamonds(items.get(BARREL).getStackInSlot(0)), "Mounted barrel did not retain 17 diamonds in slot 0");
            helper.assertTrue(fluids.size() == 1 && fluids.containsKey(TANK) && water(fluids.get(TANK).getFluidInTank(0)),
                "Mounted tank did not retain 1250 mB water");
        }

        private static boolean diamonds(ItemStack stack) {
            return stack.is(Items.DIAMOND) && stack.getCount() == 17;
        }

        private static boolean water(FluidStack stack) {
            return stack.getFluid() == Fluids.WATER && stack.getAmount() == 1250;
        }

        private void lostOnWrite(String kind) throws IOException {
            ItemStack inline = MinecartContraptionItem.create(Type.RIDEABLE, assembly);
            CompoundTag data = inline.getTag().getCompound("Contraption");
            helper.assertTrue(!data.getList(kind, Tag.TAG_COMPOUND).isEmpty(), "Missing source storage: " + kind);
            data.remove(kind);
            long before = recordCount();
            ItemStack result = CartPayloads.externalize(inline, assembly);
            helper.assertTrue(result.isEmpty() && !CartPayloads.hasReference(inline) && recordCount() == before,
                "Published a payload missing live " + kind);
            assertStorage(assembly.getContraption());
        }

        // Write directly under a fresh UUID: read rejection must not depend on a broken production writer.
        private ItemStack writeRecord(Consumer<CompoundTag> edit) throws IOException {
            ItemStack stack = MinecartContraptionItem.create(Type.RIDEABLE, assembly);
            CompoundTag data = stack.getTag().getCompound("Contraption");
            edit.accept(data);
            UUID id = UUID.randomUUID();
            try (var stream = Files.newOutputStream(records.resolve(id + ".nbt"), StandardOpenOption.CREATE_NEW)) {
                NbtIo.writeCompressed(data, stream);
            }
            stack.getTag().remove("Contraption");
            stack.getTag().putUUID("cart_vault", id);
            helper.assertTrue(CartPayloads.hasReference(stack), "Fixture did not make a reference");
            return stack;
        }

        private void rejectRecord(Consumer<CompoundTag> corrupt) throws IOException {
            ItemStack stack = writeRecord(data -> {
                CompoundTag original = data.copy();
                corrupt.accept(data);
                helper.assertTrue(!original.equals(data), "Fixture did not modify the record");
            });
            assertRejected(stack);
        }

        private void rejectJoin(boolean throwOnUuid) {
            ItemStack stack = throwOnUuid ? wrench(true) : MinecartContraptionItem.create(Type.RIDEABLE, assembly);
            IllegalStateException injected = throwOnUuid ? new IllegalStateException("Injected assembly join failure") : null;
            AtomicInteger attempts = new AtomicInteger();
            Consumer<EntityJoinLevelEvent> reject = event -> {
                if (event.getLevel() == level && event.getEntity() instanceof OrientedContraptionEntity passenger
                    && passenger.blockPosition().equals(rail)) {
                    attempts.incrementAndGet();
                    if (injected != null) {
                        throw injected;
                    }
                    event.setCanceled(true);
                }
            };
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityJoinLevelEvent.class, reject);
            try {
                assertRejected(stack);
                helper.assertTrue(attempts.get() == 1, "Assembly join gate did not fire exactly once");
            } finally {
                MinecraftForge.EVENT_BUS.unregister(reject);
            }
        }

        private void assertRejected(ItemStack stack) {
            ItemStack original = stack.copy();
            List<BlockState> before = nearbyBlocks();
            helper.assertTrue(use(player, stack, rail) == InteractionResult.FAIL, "Invalid placement reported success");
            helper.assertTrue(ItemStack.matches(original, player.getMainHandItem()), "Placement changed the held item");
            helper.assertTrue(level.getEntitiesOfClass(AbstractMinecart.class, area).isEmpty()
                && level.getEntitiesOfClass(OrientedContraptionEntity.class, area).isEmpty()
                && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "Rejected placement left entities");
            helper.assertTrue(before.equals(nearbyBlocks()), "Rejected placement changed the rail or disassembled blocks");
        }

        private List<BlockState> nearbyBlocks() {
            return BlockPos.betweenClosedStream(rail.offset(-1, -1, -1), rail.offset(1, 3, 1))
                .map(pos -> level.getBlockState(pos)).toList();
        }
    }

    private static final class TestContraption extends MountedContraption {
        private TestContraption() {
            anchor = BlockPos.ZERO;
            bounds = new AABB(BlockPos.ZERO);
            getBlocks().put(BlockPos.ZERO, new StructureBlockInfo(BlockPos.ZERO, Blocks.OAK_PLANKS.defaultBlockState(), null));
        }

        private TestContraption(GameTestHelper helper) {
            anchor = BlockPos.ZERO;
            bounds = new AABB(0, 0, 0, 1, 3, 1);
            Block anchorBlock = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("create", "minecart_anchor"));
            getBlocks().put(anchor, new StructureBlockInfo(anchor, anchorBlock.defaultBlockState(), null));
            mount(helper, Fixture.BARREL, Blocks.BARREL);
            mount(helper, Fixture.TANK, BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("create", "fluid_tank")));
        }

        private void mount(GameTestHelper helper, BlockPos local, Block block) {
            BlockPos source = local.offset(5, 1, 1);
            helper.setBlock(source, block);
            BlockPos global = helper.absolutePos(source);
            ServerLevel level = helper.getLevel();
            BlockState state = level.getBlockState(global);
            var sourceEntity = level.getBlockEntity(global);
            helper.assertTrue(sourceEntity != null, "Missing source block entity: " + block);
            getBlocks().put(local, new StructureBlockInfo(local, state, sourceEntity.saveWithoutMetadata()));
            getStorage().addBlock(level, state, global, local, sourceEntity);
        }
    }
}
