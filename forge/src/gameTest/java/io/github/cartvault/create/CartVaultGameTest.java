package io.github.cartvault.create;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.api.connectivity.ConnectivityHandler;
import com.simibubi.create.content.contraptions.AssemblyException;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.kinetics.base.BlockBreakingMovementBehaviour;
import com.simibubi.create.content.contraptions.actors.contraptionControls.ContraptionControlsBlockEntity;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import com.simibubi.create.content.contraptions.mounted.CartAssemblerBlock;
import com.simibubi.create.content.contraptions.mounted.CartAssemblerBlockEntity;
import com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem;
import com.simibubi.create.content.contraptions.mounted.MountedContraption;
import com.simibubi.create.content.contraptions.actors.psi.PortableFluidInterfaceBlockEntity;
import com.simibubi.create.content.contraptions.actors.psi.PortableStorageInterfaceBlock;
import com.simibubi.create.content.contraptions.actors.roller.RollerBlock;
import com.simibubi.create.content.contraptions.actors.roller.RollerBlockEntity;
import com.simibubi.create.content.contraptions.actors.roller.RollerMovementBehaviour;
import com.simibubi.create.content.contraptions.minecart.CouplingHandler;
import com.simibubi.create.content.contraptions.minecart.capability.CapabilityMinecartController;
import com.simibubi.create.content.fluids.potion.PotionFluid;
import com.simibubi.create.content.fluids.tank.FluidTankBlockEntity;
import com.simibubi.create.infrastructure.gametest.CreateGameTests;

import com.simibubi.create.content.kinetics.deployer.DeployerBlockEntity;
import com.simibubi.create.content.kinetics.deployer.DeployerFakePlayer;
import io.github.cartvault.storage.CartStore;
import net.createmod.catnip.nbt.NBTHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.AbstractMinecart.Type;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.EntityMountEvent;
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
import net.minecraftforge.items.ItemStackHandler;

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
        helper.assertTrue(CartItemData.hasReference(reference) && reference.getTag().hasUUID("cart_vault"), "UUID not written");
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
        return useHand(player, InteractionHand.MAIN_HAND, rail);
    }

    private static InteractionResult useHand(Player player, InteractionHand hand, BlockPos rail) {
        return player.getItemInHand(hand).getItem().useOn(new UseOnContext(player, hand,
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
            test("uuidjoinexception", f -> f.rejectJoin(Source.HAND, Interrupt.THROW)),
            test("inlinejoincancel", f -> f.rejectJoin(Source.INLINE, Interrupt.CANCEL)),
            test("uuidjoinremove", f -> f.rejectJoin(Source.HAND, Interrupt.REMOVE_CART)),
            test("uuidjoinsourceswap", f -> f.rejectJoin(Source.HAND, Interrupt.MOVE_STACK)),
            test("uuidjoinleavecleanupretry", Fixture::sourceChangedLeaveCleanupRetry),
            test("dispenserjoincancel", f -> f.rejectJoin(Source.DISPENSER, Interrupt.CANCEL)),
            test("dispenserjoinremove", f -> f.rejectJoin(Source.DISPENSER, Interrupt.REMOVE_CART)),
            test("dispenserjoinexception", f -> f.rejectJoin(Source.DISPENSER, Interrupt.THROW)),
            test("dispenserjoinsourceswap", f -> f.rejectJoin(Source.DISPENSER, Interrupt.MOVE_STACK)),
            test("offhandplacement", Fixture::offhandPlacement),
            test("loadedbasechest", f -> f.baseChest(true)),
            test("emptybasechest", f -> f.baseChest(false)),
            test("nestedbearing", f -> f.bearing(true)),
            test("bearingmountcancelled", Fixture::bearingMountCancelled),
            test("emptybearing", f -> f.bearing(false)),
            test("furnacefuel", Fixture::furnaceFuel),
            test("psifluidstalefill", Fixture::fluidPsiStaleFill),
            test("psistationcoldreadreplay", Fixture::psiStationColdReadReplay),
            test("couplingwrenchprimaryguard", f -> f.couplingWrenchGuard(true)),
            test("couplingwrenchsecondaryguard", f -> f.couplingWrenchGuard(false)),
            test("couplingwrenchchainguard", Fixture::couplingWrenchChainGuard),
            test("unsafecartdiscardkeepspair", f -> f.unsafeCartRemovalKeepsPair(AbstractMinecart::discard)),
            test("unsafecartkillkeepspair", f -> f.unsafeCartRemovalKeepsPair(AbstractMinecart::kill)),
            test("unsafecarthitkeepspair", Fixture::unsafeCartHitKeepsPair),
            test("unsafechestcartkeepscontents", Fixture::unsafeChestCartKeepsContents),
            test("unsafeassemblydiscardkeepspair", f -> f.unsafeAssemblyRemovalKeepsPair(OrientedContraptionEntity::discard)),
            test("unsafeassemblykillkeepspair", f -> f.unsafeAssemblyRemovalKeepsPair(OrientedContraptionEntity::kill)),
            test("safehighwrenchpickup", Fixture::safeHighWrenchPickup),
            test("pickupunmountexception", Fixture::pickupUnmountException),
            test("pickupmovedreference", Fixture::pickupMovedReference),
            test("pickupcopiedreference", Fixture::pickupCopiedReference),
            test("pickupleaveexception", fixture -> fixture.pickupLeaveException(false)),
            test("pickupcartleaveexception", fixture -> fixture.pickupLeaveException(true)),
            test("pickupstopcalledonce", Fixture::pickupStopCalledOnce),
            test("pickupreentrantstop", Fixture::pickupReentrantStop),
            test("disassemblyrejectspickup", fixture -> fixture.disassemblyReentrantStop(true)),
            test("disassemblyrejectsrecursion", fixture -> fixture.disassemblyReentrantStop(false)),
            test("pickupleavereferenceremoved", Fixture::pickupLeaveClearsReference),
            test("nestedbearingheightremoval", Fixture::nestedBearingHeightRemoval),
            test("rollergravelcoldread", Fixture::rollerGravelColdRead),
            test("breakercooldownresume", Fixture::breakerCooldownResume),
            test("breakerwaittype", f -> f.rejectBreakerCooldown(data -> data.putString("WaitingTicks", "10"))),
            test("breakermissinglastpos", f -> f.rejectBreakerCooldown(data -> data.remove("LastPos"))),
            test("breakerbadlastpos", f -> f.rejectBreakerCooldown(data -> data.putInt("LastPos", 1))),
            test("breakerbadbreakingpos", f -> f.rejectBreakerCooldown(data -> data.putInt("BreakingPos", 1))),
            test("rollerpavecoldread", Fixture::rollerPaveColdRead),
            test("disableddeployerempty", f -> f.disabledDeployer(false)),
            test("disableddeployerloaded", f -> f.disabledDeployer(true)),
            test("deployerenabledloaded", f -> f.enabledDeployerControl(true, true, false)),
            test("deployerenabledextra", f -> f.enabledDeployerControl(false, true, false)),
            test("deployerinventoryonly", f -> f.enabledDeployerControl(true, true, true)),
            test("deployerworldsave", Fixture::deployerWorldSave),
            test("deployerheldonly", f -> f.enabledDeployerControl(true, false, false)),
            test("deployerheldconflict", f -> f.rejectDeployerHand(true, new ItemStack(Items.DIAMOND_PICKAXE))),
            test("deployeremptyconflict", f -> f.rejectDeployerHand(true, ItemStack.EMPTY)),
            test("deployerghostconflict", f -> f.rejectDeployerHand(false, new ItemStack(Items.DIAMOND))),
            test("deployerduplicateslot", fixture -> fixture.rejectDeployerInventory(0, false,
                (inventory, entry) -> inventory.add(entry.copy()))),
            test("deployerinventoryunknownhand", fixture -> fixture.rejectDeployerInventory(0, true,
                (inventory, entry) -> entry.putString("id", "removed:pickaxe"))),
            test("deployerinventoryunknownextra", fixture -> fixture.rejectDeployerInventory(7, true,
                (inventory, entry) -> entry.putString("id", "removed:ingot"))),
            test("deployerinventoryduplicateextra", fixture -> fixture.rejectDeployerInventory(7, true,
                (inventory, entry) -> inventory.add(entry.copy()))),
            test("deployerinventoryoutofbounds", fixture -> fixture.rejectDeployerInventory(7, true,
                (inventory, entry) -> entry.putByte("Slot", (byte) 50))),
            test("deployeroverflowunknown", fixture -> fixture.deployerOverflow(true)),
            test("deployeroverflowcontrol", fixture -> fixture.deployerOverflow(false)),
            test("deployercontrol", f -> f.actorControl(AllBlocks.DEPLOYER.get())),
            test("missingdeployerdata", f -> f.rejectDeployer(entry -> entry.remove("Data"))),
            test("wrongdeployerid", f -> f.rejectDeployer(entry -> entry.getCompound("Data").putString("id", "minecraft:barrel"))),
            test("invaliddeployerid", f -> f.rejectDeployer(entry -> entry.getCompound("Data").putString("id", "invalid id"))),
            test("unknowndeployeritem", f -> f.rejectRecord(f.actor(AllBlocks.DEPLOYER.get()), data -> {
                var held = new CompoundTag();
                held.putString("id", "removed:ingot");
                held.putByte("Count", (byte) 1);
                data.getList("Actors", Tag.TAG_COMPOUND).getCompound(0).getCompound("Data").put("HeldItem", held);
            })),
            test("drillcontrol", f -> f.actorControl(AllBlocks.MECHANICAL_DRILL.get())),
            test("rollercontrol", f -> f.actorControl(AllBlocks.MECHANICAL_ROLLER.get())),
            test("invalidrollermode", f -> f.rejectActorBlock(AllBlocks.MECHANICAL_ROLLER.get(),
                entry -> entry.getCompound("Data").putInt("ScrollValue", -1))),
            test("vaultcapacity", Fixture::vaultCapacity),
            test("missingdrillactors", f -> f.rejectRecord(f.actor(AllBlocks.MECHANICAL_DRILL.get()),
                data -> data.remove("Actors"))),
            test("duplicatedrillactor", f -> f.rejectRecord(f.actor(AllBlocks.MECHANICAL_DRILL.get()), data -> {
                ListTag actors = data.getList("Actors", Tag.TAG_COMPOUND);
                actors.add(actors.getCompound(0).copy());
            })),
            test("missingmultiblockpart", Fixture::missingMultiblockPart),
            test("legacybarrel", Fixture::legacyBarrel),
            test("semanticretry", Fixture::semanticRetry),
            test("dispensercontrol", f -> f.nineSlotControl(Blocks.DISPENSER)),
            test("dispenserwrongsize", f -> f.rejectNineSlot(Blocks.DISPENSER, false)),
            test("dispensermissingstorage", f -> f.rejectNineSlot(Blocks.DISPENSER, true)),
            test("droppercontrol", f -> f.nineSlotControl(Blocks.DROPPER)),
            test("dropperwrongsize", f -> f.rejectNineSlot(Blocks.DROPPER, false)),
            test("droppermissingstorage", f -> f.rejectNineSlot(Blocks.DROPPER, true)),
            test("fulltank", Fixture::fullTank),
            test("overfulltank", Fixture::overfullTank),
            test("oversizedtankhandler", f -> f.rejectRecord(data -> {
                CompoundTag tank = storage(data, "fluids");
                CompoundTag value = tank.contains("value") ? tank.getCompound("value") : tank;
                f.helper.assertTrue(value.getInt("capacity") > 1250, "Expected a partly filled tank");
                value.putInt("capacity", value.getInt("capacity") * 2);
            })),
            test("tankfillstraight", f -> f.rotatedTank(0, 1000, 7500)),
            test("tankfillquarterturn", f -> f.rotatedTank(90, 1000, 7500)),
            test("tankfillhalfturn", f -> f.rotatedTank(180, 1000, 7500)),
            test("tankdrainquarterturn", f -> f.rotatedTank(90, 7500, 1000)),
            test("tankemptyquarterturn", f -> f.rotatedTank(90, 7500, 0)),
            test("bearingtankdrainhalfturn", f -> f.rotatedBearingTank(7500, 1000)),
            test("bearingtankemptyhalfturn", f -> f.rotatedBearingTank(7500, 0)),
            test("bearingtankfillhalfturn", f -> f.rotatedBearingTank(1000, 7500)),
            test("heightuuidretry", f -> f.heightRetry(true)),
            test("heightdirectretry", f -> f.heightRetry(false)),
            test("partialtankstationretry", Fixture::partialTankStationRetry),
            test("drainedpotion", f -> f.potion(true, false)),
            test("drainedpotionrecord", f -> f.potion(true, true)),
            test("loadedpotion", f -> f.potion(false, false)));
    }

    private enum Source { HAND, INLINE, DISPENSER }

    private enum Interrupt { CANCEL, REMOVE_CART, THROW, MOVE_STACK }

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
            System.out.println("CART_VAULT_GAMETEST_OK " + name);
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

        private AbstractMinecart pair(OrientedContraptionEntity passenger, Type type) {
            AbstractMinecart cart = AbstractMinecart.createMinecart(level, rail.getX() + 0.5, rail.getY(),
                rail.getZ() + 0.5, type);
            helper.assertTrue(level.addFreshEntity(cart) && passenger.startRiding(cart), "Could not mount fixture");
            passenger.setPos(cart.position());
            helper.assertTrue(level.addFreshEntity(passenger), "Could not spawn fixture");
            return cart;
        }

        private ItemStack wrench(boolean expectSuccess) {
            return wrench(pair(assembly, Type.RIDEABLE), expectSuccess);
        }

        private ItemStack wrench(AbstractMinecart cart, boolean expectSuccess) {
            var passenger = (OrientedContraptionEntity) cart.getFirstPassenger();
            player.setItemInHand(InteractionHand.MAIN_HAND,
                BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("create", "wrench")).getDefaultInstance());
            var event = new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, cart);
            MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(event);
            var items = player.getInventory().items;
            List<ItemStack> delivered = items.stream().filter(stack -> stack.getItem() instanceof MinecartContraptionItem).toList();
            helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "Unexpected item drop");
            if (!expectSuccess) {
                helper.assertTrue(event.isCanceled() && event.getCancellationResult() == InteractionResult.FAIL,
                    "Pickup did not report a refusal");
                helper.assertTrue(delivered.isEmpty() && cart.isAlive() && passenger.isAlive() && passenger.getVehicle() == cart
                    && level.getEntity(cart.getUUID()) == cart && level.getEntity(passenger.getUUID()) == passenger,
                    "Refused pickup removed or detached the original, or delivered an item");
                if (passenger == assembly) {
                    assertStorage(assembly.getContraption());
                }
                return ItemStack.EMPTY;
            }
            helper.assertTrue(event.isCanceled() && event.getCancellationResult() == InteractionResult.SUCCESS
                && cart.isRemoved() && passenger.isRemoved() && level.getEntity(cart.getUUID()) == null
                && level.getEntity(passenger.getUUID()) == null, "Wrench did not unregister both entities");
            helper.assertTrue(delivered.size() == 1 && delivered.get(0).getCount() == 1 && CartItemData.hasReference(delivered.get(0)),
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

        private OrientedContraptionEntity redeploy(AbstractMinecart cart) {
            ItemStack reference = wrench(cart, true);
            CartStore.closeServer(level.getServer());
            return place(reference);
        }

        private OrientedContraptionEntity place(ItemStack reference) {
            InteractionResult result = use(player, reference, rail);
            helper.assertTrue(result == InteractionResult.SUCCESS && player.getMainHandItem().isEmpty(),
                "Valid cold record did not place exactly once: result=" + result + ", hand=" + player.getMainHandItem()
                    + ", carts=" + level.getEntitiesOfClass(AbstractMinecart.class, area).size() + ", assemblies="
                    + level.getEntitiesOfClass(OrientedContraptionEntity.class, area).size());
            return placedPair();
        }

        private OrientedContraptionEntity placedPair() {
            var carts = level.getEntitiesOfClass(AbstractMinecart.class, area);
            var passengers = level.getEntitiesOfClass(OrientedContraptionEntity.class, area);
            helper.assertTrue(carts.size() == 1 && passengers.size() == 1 && carts.get(0).getFirstPassenger() == passengers.get(0)
                && passengers.get(0).getVehicle() == carts.get(0), "World did not contain exactly one mounted pair");
            helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "Placement dropped items");
            return passengers.get(0);
        }

        private void placeAndDisassemble(ItemStack reference, String expectedText) {
            OrientedContraptionEntity restored = place(reference);
            var blocks = restored.getContraption().getBlocks();
            helper.assertTrue(blocks.size() == 3 && assembly.getContraption().getBlocks().entrySet().stream().allMatch(entry ->
                blocks.containsKey(entry.getKey()) && blocks.get(entry.getKey()).state().equals(entry.getValue().state())),
                "Block positions or states changed");
            helper.assertTrue(expectedText.equals(blocks.get(BARREL).nbt().getString("Text")), "Block data changed");
            assertStorage(restored.getContraption());
            restored.disassemble();
            assertDisassembledCargo();
        }

        private void assertDisassembledCargo() {
            helper.assertTrue(level.getBlockEntity(rail.above()) instanceof BarrelBlockEntity barrel
                && diamonds(barrel.getItem(0)), "Disassembled barrel lost its diamonds");
            var tank = level.getBlockEntity(rail.above(2)).getCapability(ForgeCapabilities.FLUID_HANDLER).resolve();
            helper.assertTrue(tank.isPresent() && water(tank.get().getFluidInTank(0)), "Disassembled tank lost its water");
            helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "Disassembly dropped items");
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

        // Unlike the lightweight barrel fixture, these cases need Create's actual capture, actors and controllers.
        private void assemblerAt(BlockPos base) {
            level.setBlockAndUpdate(base.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(base, AllBlocks.CART_ASSEMBLER.getDefaultState());
        }

        private OrientedContraptionEntity assemble(BlockPos base, int blocks) throws IOException {
            var mounted = new MountedContraption();
            try {
                helper.assertTrue(mounted.assemble(level, base) && mounted.getBlocks().size() == blocks,
                    "Unexpected assembly at " + base + ": " + mounted.getBlocks().size() + " blocks");
            } catch (AssemblyException failure) {
                throw new IOException("Could not assemble fixture at " + base, failure);
            }
            mounted.removeBlocksFromWorld(level, BlockPos.ZERO);
            mounted.startMoving(level);
            mounted.expandBoundsAroundAxis(Direction.Axis.Y);
            return OrientedContraptionEntity.create(level, mounted, Direction.NORTH);
        }

        private OrientedContraptionEntity actor(Block block) throws IOException {
            BlockPos base = rail.offset(2, 0, 2);
            assemblerAt(base);
            level.setBlockAndUpdate(base.above(), block.defaultBlockState());
            var source = assemble(base, 2);
            helper.assertTrue(source.getContraption().getActors().size() == 1, "Missing source actor: " + block);
            return source;
        }

        private OrientedContraptionEntity enabledDeployer(boolean loaded, boolean extra) throws IOException {
            var source = actor(AllBlocks.DEPLOYER.get());
            var context = source.getContraption().getActorAt(BARREL).getRight();
            MovementBehaviour.REGISTRY.get(context.state).writeExtraData(context);
            helper.assertTrue(!context.disabled && context.temporaryData instanceof DeployerFakePlayer,
                "Expected an active deployer with its real simulated player");
            var fake = (DeployerFakePlayer) context.temporaryData;
            if (loaded) {
                var tool = new ItemStack(Items.DIAMOND_PICKAXE);
                tool.setDamageValue(82);
                fake.setItemInHand(InteractionHand.MAIN_HAND, tool);
            }
            if (extra) {
                fake.getInventory().setItem(7, new ItemStack(Items.IRON_INGOT, 3));
            }
            return source;
        }

        private void enabledDeployerControl(boolean loaded, boolean extra, boolean inventoryOnly) throws IOException {
            var source = enabledDeployer(loaded, extra);
            var context = source.getContraption().getActorAt(BARREL).getRight();
            var inventory = ((DeployerFakePlayer) context.temporaryData).getInventory();
            if (inventoryOnly) {
                inventory.armor.set(0, new ItemStack(Items.IRON_BOOTS));
                inventory.offhand.set(0, new ItemStack(Items.EMERALD, 5));
            }
            var expected = inventory.save(new ListTag());
            OrientedContraptionEntity restored;
            if (inventoryOnly) {
                source.getContraption().stop(level);
                restored = place(writeRecord(source, data -> data.getList("Actors", Tag.TAG_COMPOUND)
                    .getCompound(0).getCompound("Data").remove("HeldItem")));
            } else if (!extra) {
                helper.assertTrue(!context.blockEntityData.contains("Inventory"), "Expected moving hand without Inventory");
                restored = place(writeRecord(source, data -> {}));
            } else {
                restored = redeploy(pair(source, Type.RIDEABLE));
            }
            restored.startAtYaw(restored.getInitialYaw());
            restored.disassemble();
            var unpacked = (DeployerBlockEntity) level.getBlockEntity(rail.above());
            unpacked.initialize();
            helper.assertTrue(expected.equals(unpacked.getPlayer().getInventory().save(new ListTag())),
                "Active deployer changed its hand or non-hand slots during restore");
        }

        private void rejectDeployerHand(boolean loaded, ItemStack replacement) throws IOException {
            var source = enabledDeployer(loaded, true);
            source.getContraption().stop(level);
            var inventory = source.getContraption().getActorAt(BARREL).getRight().blockEntityData
                .getList("Inventory", Tag.TAG_COMPOUND);
            helper.assertTrue(inventory.size() == (loaded ? 2 : 1) && inventory.getCompound(0).getByte("Slot") == (loaded ? 0 : 7),
                "Expected the stopped deployer inventory to reflect the active hand");
            rejectRecord(source, data -> data.getList("Actors", Tag.TAG_COMPOUND).getCompound(0).getCompound("Data")
                .put("HeldItem", replacement.serializeNBT()));
        }

        private void rejectDeployerInventory(int slot, boolean inventoryOnly,
                                              BiConsumer<ListTag, CompoundTag> corrupt) throws IOException {
            var source = enabledDeployer(true, true);
            source.getContraption().stop(level);
            rejectRecord(source, data -> {
                if (inventoryOnly) {
                    data.getList("Actors", Tag.TAG_COMPOUND).getCompound(0).getCompound("Data").remove("HeldItem");
                }
                var inventory = deployerData(data).getList("Inventory", Tag.TAG_COMPOUND);
                var entry = inventory.stream().map(CompoundTag.class::cast)
                    .filter(item -> item.getByte("Slot") == slot).findFirst().orElseThrow();
                corrupt.accept(inventory, entry);
            });
        }

        private static CompoundTag deployerData(CompoundTag data) {
            return data.getCompound("Blocks").getList("BlockList", Tag.TAG_COMPOUND).stream()
                .map(CompoundTag.class::cast).filter(tag -> tag.getLong("Pos") == BARREL.asLong())
                .findFirst().orElseThrow().getCompound("Data");
        }

        private void deployerOverflow(boolean unknown) throws IOException {
            var source = enabledDeployer(true, true);
            source.getContraption().stop(level);
            var contents = List.of(ItemStack.EMPTY, new ItemStack(Items.EMERALD, 5));
            var overflow = NBTHelper.writeItemList(contents);
            if (unknown) {
                overflow.getCompound(1).putString("id", "removed:gem");
                rejectRecord(source, data -> deployerData(data).put("Overflow", overflow));
                return;
            }
            var restored = place(writeRecord(source, data -> deployerData(data).put("Overflow", overflow.copy())));
            restored.startAtYaw(restored.getInitialYaw());
            restored.disassemble();
            var deployer = (DeployerBlockEntity) level.getBlockEntity(rail.above());
            deployer.initialize();
            var saved = new CompoundTag();
            deployer.write(saved, false);
            helper.assertTrue(overflow.equals(saved.get("Overflow")), "Deployer changed its overflow contents");
        }

        private void deployerWorldSave() throws IOException {
            var source = enabledDeployer(true, true);
            var firstWorldSave = source.saveWithoutId(new CompoundTag()).getCompound("Contraption");
            var firstInventory = deployerData(firstWorldSave).getList("Inventory", Tag.TAG_COMPOUND);
            var firstRead = Contraption.fromNBT(level, firstWorldSave.copy(), false);
            var firstEntity = OrientedContraptionEntity.create(level, firstRead, Direction.NORTH);
            var secondWorldSave = firstEntity.saveWithoutId(new CompoundTag()).getCompound("Contraption");
            var expectedHand = new ItemStack(Items.DIAMOND_PICKAXE);
            expectedHand.setDamageValue(82);
            assertRunningDeployerInventory(secondWorldSave, expectedHand,
                "first=" + firstInventory + " second=" + deployerData(secondWorldSave).getList("Inventory", Tag.TAG_COMPOUND));

            var secondRead = Contraption.fromNBT(level, secondWorldSave.copy(), false);
            var secondEntity = OrientedContraptionEntity.create(level, secondRead, Direction.NORTH);
            var thirdWorldSave = secondEntity.saveWithoutId(new CompoundTag()).getCompound("Contraption");
            assertRunningDeployerInventory(thirdWorldSave, expectedHand,
                "secondContext=" + secondContextInventory(secondRead));
        }

        private ListTag secondContextInventory(Contraption contraption) {
            var context = contraption.getActorAt(BARREL).getRight();
            MovementBehaviour.REGISTRY.get(context.state).writeExtraData(context);
            return context.blockEntityData.getList("Inventory", Tag.TAG_COMPOUND);
        }

        private void assertRunningDeployerInventory(CompoundTag payload, ItemStack hand, String snapshots) throws IOException {
            var context = Contraption.fromNBT(level, payload.copy(), false).getActorAt(BARREL).getRight();
            MovementBehaviour.REGISTRY.get(context.state).writeExtraData(context);
            helper.assertTrue(context.temporaryData instanceof DeployerFakePlayer,
                "Reloaded running deployer did not initialize its simulated player");
            var fake = (DeployerFakePlayer) context.temporaryData;
            helper.assertTrue(ItemStack.matches(hand, fake.getMainHandItem())
                && ItemStack.matches(new ItemStack(Items.IRON_INGOT, 3), fake.getInventory().getItem(7)),
                "World entity save lost the deployer's hand or secondary inventory slot: hand="
                    + fake.getMainHandItem() + " slot7=" + fake.getInventory().getItem(7) + " " + snapshots);
        }

        private void disabledDeployer(boolean loaded) throws IOException {
            var base = rail.offset(2, 0, 2);
            assemblerAt(base);
            var arm = base.above();
            var control = arm.east();
            level.setBlockAndUpdate(arm, AllBlocks.DEPLOYER.getDefaultState());
            level.setBlockAndUpdate(control, AllBlocks.CONTRAPTION_CONTROLS.getDefaultState());
            if (loaded) {
                var controls = (ContraptionControlsBlockEntity) level.getBlockEntity(control);
                helper.assertTrue(controls.filtering.setFilter(new ItemStack(AllBlocks.DEPLOYER.get())), "deployer filter");
            }
            helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level, new AABB(arm).minmax(new AABB(control)))),
                "Could not glue control");
            var source = assemble(base, 3);
            var cart = pair(source, Type.RIDEABLE);
            var c = source.getContraption();
            var ctx = c.getActorAt(BARREL).getRight();
            var click = c.getInteractors().get(BARREL.east());
            helper.assertTrue(!ctx.disabled && click.handlePlayerInteraction(player, InteractionHand.MAIN_HAND, BARREL.east(), source)
                && ctx.disabled, "controller must actually disable the deployer");
            var fake = (DeployerFakePlayer) ctx.temporaryData;
            if (loaded) {
                var tool = new ItemStack(Items.DIAMOND_PICKAXE);
                tool.setDamageValue(82);
                fake.setItemInHand(InteractionHand.MAIN_HAND, tool);
                fake.getInventory().setItem(7, new ItemStack(Items.IRON_INGOT, 3));
            }
            var expected = fake.getInventory().save(new ListTag());
            helper.assertTrue(expected.size() == (loaded ? 2 : 0), "missing inventory precondition");
            var restored = redeploy(cart);
            for (int i = 0; i < 2; i++) {
                if (i == 1) restored = redeploy((AbstractMinecart) restored.getVehicle());
                var actor = restored.getContraption().getActorAt(BARREL).getRight();
                helper.assertTrue(actor.disabled && actor.temporaryData instanceof DeployerFakePlayer p
                    && expected.equals(p.getInventory().save(new ListTag())), "disabled inventory after cold reload " + i);
            }
            restored.startAtYaw(restored.getInitialYaw());
            restored.disassemble();
            var unpacked = (DeployerBlockEntity) level.getBlockEntity(rail.above());
            unpacked.initialize();
            helper.assertTrue(expected.equals(unpacked.getPlayer().getInventory().save(new ListTag())), "unpacked inventory");
            helper.assertTrue(((ContraptionControlsBlockEntity) level.getBlockEntity(rail.above().east())).disabled,
                "disassembled controls must remain disabled");
        }

        private void actorControl(Block block) throws IOException {
            var restored = redeploy(pair(actor(block), Type.RIDEABLE));
            CompoundTag saved = restored.saveWithoutId(new CompoundTag());
            var loaded = Contraption.fromNBT(level, saved.getCompound("Contraption"), false);
            helper.assertTrue(loaded.getActors().size() == 1 && loaded.getActors().get(0).getLeft().state().is(block),
                "Actor lost when saving and reading back " + block);
            restored.tick();
            restored.disassemble();
            helper.assertTrue(level.getBlockState(rail.above()).is(block) && level.getBlockEntity(rail.above()) != null,
                "Actor did not disassemble into " + block);
        }

        private void rejectDeployer(Consumer<CompoundTag> corrupt) throws IOException {
            rejectActorBlock(AllBlocks.DEPLOYER.get(), corrupt);
        }

        private void rejectActorBlock(Block block, Consumer<CompoundTag> corrupt) throws IOException {
            rejectRecord(actor(block), data -> {
                var entry = data.getCompound("Blocks").getList("BlockList", Tag.TAG_COMPOUND).stream()
                    .map(CompoundTag.class::cast).filter(tag -> tag.getLong("Pos") == BARREL.asLong()).findFirst().orElseThrow();
                helper.assertTrue(entry.contains("Data", Tag.TAG_COMPOUND), "Actor fixture has no block entity data");
                corrupt.accept(entry);
            });
        }

        private void vaultCapacity() throws IOException {
            BlockPos base = rail.offset(2, 0, 2);
            assemblerAt(base);
            level.setBlockAndUpdate(base.above(), AllBlocks.ITEM_VAULT.getDefaultState());
            var source = assemble(base, 2);
            var inventory = source.getContraption().getStorage().getAllItemStorages().get(BARREL);
            int size = inventory.getSlots();
            helper.assertTrue(size > 1, "Expected a multi-slot vault");
            rejectRecord(source, data -> storage(data, "items").getCompound("value").putInt("size", size + 1));
            helper.assertTrue(inventory.insertItem(size - 1, new ItemStack(Items.DIAMOND, 17), false).isEmpty(), "Vault fill");
            redeploy(pair(source, Type.RIDEABLE)).disassemble();
            var vault = (com.simibubi.create.content.logistics.vault.ItemVaultBlockEntity) level.getBlockEntity(rail.above());
            helper.assertTrue(diamonds(vault.getInventoryOfBlock().getStackInSlot(size - 1)), "Vault lost its last slot");
        }

        private OrientedContraptionEntity nineSlot(Block block) throws IOException {
            var source = actor(block);
            var inventory = source.getContraption().getStorage().getAllItemStorages().get(BARREL);
            helper.assertTrue(inventory != null && inventory.getSlots() == 9
                && inventory.insertItem(0, new ItemStack(Items.DIAMOND, 17), false).isEmpty(), "Could not load " + block);
            return source;
        }

        private void nineSlotControl(Block block) throws IOException {
            var restored = redeploy(pair(nineSlot(block), Type.RIDEABLE));
            var inventory = restored.getContraption().getStorage().getAllItemStorages().get(BARREL);
            helper.assertTrue(inventory.getSlots() == 9 && diamonds(inventory.getStackInSlot(0)), "Mounted cargo changed");
            restored.disassemble();
            helper.assertTrue(level.getBlockState(rail.above()).is(block)
                && level.getBlockEntity(rail.above()) instanceof DispenserBlockEntity target && diamonds(target.getItem(0))
                && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "Disassembly lost or dropped cargo from " + block);
        }

        private void rejectNineSlot(Block block, boolean missing) throws IOException {
            rejectRecord(nineSlot(block), data -> {
                CompoundTag value = storage(data, "items").getCompound("value");
                helper.assertTrue(value.getInt("size") == 9, "Expected nine mounted slots for " + block);
                if (missing) {
                    data.remove("items");
                } else {
                    value.putInt("size", 8); // Slot 0 remains valid, but Create would skip the entire unmount.
                }
            });
        }

        private void baseChest(boolean loaded) {
            var cart = pair(assembly, Type.CHEST);
            if (loaded) {
                var container = (Container) cart;
                container.setItem(0, new ItemStack(Items.EMERALD, 19));
                wrench(cart, false);
                helper.assertTrue(ItemStack.matches(container.getItem(0), new ItemStack(Items.EMERALD, 19)),
                    "Refusing pickup modified the base cart inventory");
            } else {
                var restored = redeploy(cart);
                helper.assertTrue(restored.getVehicle() instanceof AbstractMinecart base && base.getMinecartType() == Type.CHEST
                    && ((Container) base).isEmpty(), "Empty chest cart did not round-trip");
                assertStorage(restored.getContraption());
            }
        }

        private OrientedContraptionEntity bearingParent(boolean nested) throws IOException {
            assemblerAt(rail);
            level.setBlockAndUpdate(rail.above(), AllBlocks.MECHANICAL_BEARING.getDefaultState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
            if (nested) {
                level.setBlockAndUpdate(rail.above(2), Blocks.BARREL.defaultBlockState());
                ((BarrelBlockEntity) level.getBlockEntity(rail.above(2))).setItem(0, new ItemStack(Items.EMERALD, 9));
            }
            var parent = assemble(rail, 2);
            level.setBlockAndUpdate(rail, Blocks.RAIL.defaultBlockState());
            return parent;
        }

        private void bearingMountCancelled() throws IOException {
            var parent = bearingParent(true);
            var cart = pair(parent, Type.RIDEABLE);
            OrientedContraptionEntity[] refused = { null };
            Consumer<EntityMountEvent> cancel = event -> {
                if (event.isMounting() && event.getEntityBeingMounted() == parent
                    && event.getEntityMounting() instanceof OrientedContraptionEntity child) {
                    refused[0] = child;
                    event.setCanceled(true);
                }
            };
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityMountEvent.class, cancel);
            try {
                parent.tickCount++;
                parent.tick();
            } finally {
                MinecraftForge.EVENT_BUS.unregister(cancel);
            }
            var child = refused[0];
            helper.assertTrue(parent.tickCount > 0 && child != null && child.isAlive() && child.getVehicle() == null
                && parent.getPassengers().isEmpty() && parent.getContraption().getBearingPosOf(child.getUUID()) != null
                && !LandingChecks.safe(parent), "Expected a live, unattached bearing child after the first tick");
            var start = child.position();
            child.setPos(start.add(0, 12, 0));
            helper.assertTrue(!parent.getBoundingBox().inflate(1).intersects(child.getBoundingBox())
                && level.getEntity(child.getUUID()) == child, "Expected a loaded child outside the initial mount range");
            helper.assertTrue(!LandingChecks.safe(parent), "Distant unattached bearing child was ignored during disassembly");
            long before = recordCount();
            wrench(cart, false);
            helper.assertTrue(recordCount() == before && level.getEntity(child.getUUID()) == child && child.getVehicle() == null,
                "Pickup published the parent or changed its unattached child");
            child.setPos(start);
            helper.assertTrue(child.startRiding(parent), "Could not attach the child after the mount listener was removed");
            parent.disassemble();
            helper.assertTrue(parent.isRemoved() && child.isRemoved()
                && level.getBlockEntity(rail.above(2)) instanceof BarrelBlockEntity barrel
                && ItemStack.matches(barrel.getItem(0), new ItemStack(Items.EMERALD, 9))
                && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "Reattached bearing did not recover its cargo");
        }

        private void bearing(boolean nested) throws IOException {
            var parent = bearingParent(nested);
            var cart = pair(parent, Type.RIDEABLE);
            if (nested) {
                helper.assertTrue(parent.getPassengers().isEmpty(), "Expected the child to be pending before the first tick");
                wrench(cart, false);
                parent.disassemble();
                parent.stopRiding();
                cart.discard();
                helper.assertTrue(cart.isAlive() && parent.isAlive() && parent.getVehicle() == cart
                    && cart.getFirstPassenger() == parent && level.getBlockEntity(rail.above()) == null,
                    "Dismantled the parent before Create could attach its bearing child");
            }
            parent.tick(); // onEntityInitialize attaches the bearing's actual child passenger.
            if (!nested) {
                helper.assertTrue(parent.getPassengers().isEmpty(), "Unexpected child on empty bearing");
                var restored = redeploy(cart);
                restored.disassemble();
                helper.assertTrue(level.getBlockState(rail.above()).is(AllBlocks.MECHANICAL_BEARING.get()),
                    "Empty bearing did not round-trip");
                return;
            }
            helper.assertTrue(parent.getPassengers().size() == 1 && parent.getFirstPassenger() instanceof OrientedContraptionEntity,
                "Bearing did not capture a child assembly");
            var child = (OrientedContraptionEntity) parent.getFirstPassenger();
            wrench(cart, false);
            var inventory = child.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO);
            helper.assertTrue(child.isAlive() && child.getVehicle() == parent && level.getEntity(child.getUUID()) == child
                && level.getBlockEntity(rail.above(2)) == null && inventory != null
                && ItemStack.matches(inventory.getStackInSlot(0), new ItemStack(Items.EMERALD, 9)),
                "Refusing pickup detached the bearing child or lost its cargo");
        }

        private void furnaceFuel() {
            var inventory = assembly.getContraption().getStorage().getAllItemStorages().get(BARREL);
            helper.assertTrue(inventory.insertItem(1, new ItemStack(Items.COAL, 2), false).isEmpty(), "Could not load coal");
            var cart = pair(assembly, Type.FURNACE);
            assembly.tick();
            cart.tick(); // Persist a partially burned unit; granting a new full coal would also be wrong.
            int fuel = cart.saveWithoutId(new CompoundTag()).getShort("Fuel");
            helper.assertTrue(fuel > 0 && fuel < 3600 && inventory.getStackInSlot(1).getCount() == 1,
                "Engine did not start burning one coal");
            var restored = redeploy(cart);
            var engine = restored.getVehicle();
            var cargo = restored.getContraption().getStorage().getAllItemStorages().get(BARREL);
            helper.assertTrue(engine.saveWithoutId(new CompoundTag()).getShort("Fuel") == fuel
                && ItemStack.matches(cargo.getStackInSlot(1), new ItemStack(Items.COAL)), "Remaining fuel did not round-trip");
            restored.tick();
            helper.assertTrue(engine.saveWithoutId(new CompoundTag()).getShort("Fuel") == fuel
                && ItemStack.matches(cargo.getStackInSlot(1), new ItemStack(Items.COAL)), "Engine unexpectedly took a second coal");
        }

        private void legacyBarrel() throws IOException {
            rejectRecord(data -> {
                var handler = new ItemStackHandler(27);
                handler.setStackInSlot(0, new ItemStack(Items.DIAMOND, 17));
                var entry = new CompoundTag();
                entry.put("Pos", NbtUtils.writeBlockPos(BARREL));
                entry.put("Data", handler.serializeNBT());
                var entries = new ListTag();
                entries.add(entry);
                data.remove("items");
                data.put("Storage", entries); // Fallback storage can decode, but cannot unmount into a Simple barrel.
            });
        }

        private void fullTank() {
            var live = assembly.getContraption().getStorage().getFluids().storages.get(TANK);
            int capacity = live.getTankCapacity(0);
            int remaining = capacity - live.getFluidInTank(0).getAmount();
            helper.assertTrue(remaining > 0 && live.fill(new FluidStack(Fluids.WATER, remaining), FluidAction.EXECUTE) == remaining,
                "Could not fill tank to its rated capacity");
            var restored = redeploy(pair(assembly, Type.RIDEABLE));
            restored.disassemble();
            var tank = (FluidTankBlockEntity) level.getBlockEntity(rail.above(2));
            helper.assertTrue(tank.getTankInventory().getFluidAmount() == capacity
                && tank.getTankInventory().getFluid().getFluid() == Fluids.WATER, "Full tank did not round-trip");
        }

        private void fluidPsiStaleFill() throws IOException {
            BlockPos psiPos = rail.offset(4, 0, 0);
            level.setBlockAndUpdate(psiPos, AllBlocks.PORTABLE_FLUID_INTERFACE.getDefaultState());
            var psi = (PortableFluidInterfaceBlockEntity) level.getBlockEntity(psiPos);
            helper.assertTrue(psi != null, "Fixed fluid PSI did not create its block entity");

            AbstractMinecart cart = pair(assembly, Type.RIDEABLE);
            psi.startTransferringTo(assembly.getContraption(), 1);
            var staleHandler = psi.getCapability(ForgeCapabilities.FLUID_HANDLER).resolve().orElseThrow();
            helper.assertTrue(staleHandler.getTanks() == 1 && staleHandler.getFluidInTank(0).getAmount() == 1250,
                "Fixed fluid PSI did not expose the mounted tank");

            ItemStack reference = wrench(cart, true);
            int filled = staleHandler.fill(new FluidStack(Fluids.WATER, 250), FluidAction.EXECUTE);
            helper.assertTrue(filled == 0 && staleHandler.getFluidInTank(0).getAmount() == 1250,
                "Old fixed-PSI handler transferred fluid after its mounted entity was removed");

            CartStore.closeServer(level.getServer());
            OrientedContraptionEntity restored = place(reference);
            var coldRead = restored.getContraption().getStorage().getFluids().storages.get(TANK);
            helper.assertTrue(coldRead != null && coldRead.getFluidInTank(0).getAmount() == 1250,
                "Expected the UUID cold read to omit post-pickup PSI fill");
            System.out.println("CART_VAULT_PSI_STALE_FILL fill=0 old=1250 cold=1250");
        }

        private void psiStationColdReadReplay() throws IOException {
            BlockPos base = rail.offset(2, 0, 2);
            assemblerAt(base);
            BlockPos actorPos = base.above();
            level.setBlockAndUpdate(actorPos, AllBlocks.PORTABLE_STORAGE_INTERFACE.getDefaultState()
                .setValue(PortableStorageInterfaceBlock.FACING, Direction.EAST));
            try {
                var mounted = new MountedContraption();
                helper.assertTrue(mounted.assemble(level, base) && mounted.getBlocks().size() == 2,
                    "Could not capture the real Create portable PSI actor");
                mounted.removeBlocksFromWorld(level, BlockPos.ZERO);
                mounted.startMoving(level);
                mounted.expandBoundsAroundAxis(Direction.Axis.Y);
                OrientedContraptionEntity source = OrientedContraptionEntity.create(level, mounted, Direction.NORTH);
                AbstractMinecart cart = pair(source, Type.RIDEABLE);
                var context = source.getContraption().getActors().get(0).getRight();
                helper.assertTrue(source.getContraption().getActors().size() == 1 && !context.data.contains("WorkingPos"),
                    "Mounted fixture did not contain exactly one fresh portable PSI actor");

                source.tick();
                source.tick();
                helper.assertTrue(!context.firstMovement && !context.data.contains("WorkingPos"),
                    "Initial parked PSI actor unexpectedly acquired a fixed interface");
                Vec3 facingVector = context.rotation.apply(Vec3.atLowerCornerOf(Direction.EAST.getNormal()));
                Direction facing = Direction.getNearest(facingVector.x, facingVector.y, facingVector.z);
                BlockPos fixedPos = BlockPos.containing(context.position);
                BlockState wrongFacing = AllBlocks.PORTABLE_STORAGE_INTERFACE.getDefaultState()
                    .setValue(PortableStorageInterfaceBlock.FACING, facing);
                level.setBlockAndUpdate(fixedPos, wrongFacing);
                var fixed = level.getBlockEntity(fixedPos);
                helper.assertTrue(fixed instanceof com.simibubi.create.content.contraptions.actors.psi.PortableStorageInterfaceBlockEntity,
                    "Fixed PSI did not create its real stationary block entity");
                level.setBlockAndUpdate(fixedPos, wrongFacing.setValue(PortableStorageInterfaceBlock.FACING, facing.getOpposite()));
                ItemStack reference = wrench(cart, true);
                helper.assertTrue(!reference.isEmpty() && CartItemData.hasReference(reference),
                    "Could not cold-read the actor fixture through the wrench pickup path");
                CartStore.closeServer(level.getServer());
                player.setYRot(Direction.NORTH.toYRot());
                OrientedContraptionEntity restored = place(reference);
                var restoredContext = restored.getContraption().getActors().get(0).getRight();
                helper.assertTrue(restoredContext.firstMovement && !restoredContext.data.contains("WorkingPos"),
                    "Cold-read recovery did not reactivate the parked PSI context");

                restored.tick();
                restored.tick();
                var stationary = (com.simibubi.create.content.contraptions.actors.psi.PortableStorageInterfaceBlockEntity)
                    level.getBlockEntity(fixedPos);
                helper.assertTrue(restoredContext.data.contains("WorkingPos") && stationary.isTransferring(),
                    "Cold-read PSI replay failed: first=" + restoredContext.firstMovement
                        + " data=" + restoredContext.data + " position=" + restoredContext.position
                        + " fixed=" + level.getBlockState(fixedPos) + " facing=" + facing
                        + " transfer=" + stationary.isTransferring());
                System.out.println("CART_VAULT_PSI_COLD_REPLAY workingPos=true transferring=true");
            } catch (AssemblyException failure) {
                throw new IOException("Could not prepare portable PSI actor", failure);
            }
        }

        private OrientedContraptionEntity couplingTower(BlockPos safe) throws IOException {
            BlockPos base = safe.offset(2, 0, 2);
            assemblerAt(base);
            for (int y = 1; y <= 3; y++) {
                level.setBlockAndUpdate(base.above(y), Blocks.STONE.defaultBlockState());
            }
            level.setBlockAndUpdate(base.above(4), Blocks.BARREL.defaultBlockState());
            BarrelBlockEntity barrel = (BarrelBlockEntity) level.getBlockEntity(base.above(4));
            helper.assertTrue(barrel != null, "Could not place the mounted top barrel");
            barrel.setItem(0, new ItemStack(Items.IRON_INGOT, 17));
            helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level, new AABB(base.above()).minmax(new AABB(base.above(4))))),
                "Could not glue the mounted tower");
            var mounted = new MountedContraption();
            try {
                helper.assertTrue(mounted.assemble(level, base) && mounted.getBlocks().size() == 5,
                    "Could not capture the mounted tower");
            } catch (AssemblyException failure) {
                throw new IOException("Could not prepare the mounted tower", failure);
            }
            mounted.removeBlocksFromWorld(level, BlockPos.ZERO);
            mounted.startMoving(level);
            mounted.expandBoundsAroundAxis(Direction.Axis.Y);
            return OrientedContraptionEntity.create(level, mounted, Direction.NORTH);
        }

        private void couplingWrenchGuard(boolean clickPrimary) throws IOException {
            BlockPos safe = new BlockPos(rail.getX(), level.getMaxBuildHeight() - 5, rail.getZ());
            BlockPos high = safe.offset(2, 1, 0);
            BlockPos rear = safe.south(3);
            BlockPos highRear = high.south(3);
            for (BlockPos pos : List.of(safe, high, rear, highRear)) {
                level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(pos, Blocks.RAIL.defaultBlockState());
            }

            OrientedContraptionEntity assembly = couplingTower(safe);

            AbstractMinecart primary = AbstractMinecart.createMinecart(level, safe.getX() + .5, safe.getY(),
                safe.getZ() + .5, Type.RIDEABLE);
            AbstractMinecart secondary = AbstractMinecart.createMinecart(level, rear.getX() + .5, rear.getY(),
                rear.getZ() + .5, Type.CHEST);
            Container chest = (Container) secondary;
            chest.setItem(chest.getContainerSize() - 1, new ItemStack(Items.DIAMOND, 17));
            helper.assertTrue(level.addFreshEntity(primary) && assembly.startRiding(primary), "Could not mount the primary cart");
            assembly.setPos(primary.position());
            helper.assertTrue(level.addFreshEntity(assembly) && level.addFreshEntity(secondary), "Could not spawn coupled carts");

            CapabilityMinecartController.tick(level);
            helper.assertTrue(CouplingHandler.tryToCoupleCarts(null, level, primary.getId(), secondary.getId()),
                "Could not form a Create contraption coupling");
            assembly.setCouplingId(primary.getUUID());
            assembly.tick();
            var first = CapabilityMinecartController.getIfPresent(level, primary.getUUID());
            var second = CapabilityMinecartController.getIfPresent(level, secondary.getUUID());
            var items = assembly.getContraption().getStorage().getAllItems();
            helper.assertTrue(first != null && second != null && first.hasContraptionCoupling(true)
                && second.hasContraptionCoupling(false) && assembly.getCoupledCartsIfPresent() != null
                && items.getSlots() > 27 && diamonds(chest.getItem(chest.getContainerSize() - 1))
                && diamonds(items.getStackInSlot(items.getSlots() - 1)), "Fixture did not attach the secondary chest storage");

            primary.setPos(high.getX() + .5, high.getY(), high.getZ() + .5);
            assembly.setPos(primary.position());
            secondary.setPos(highRear.getX() + .5, highRear.getY(), highRear.getZ() + .5);
            helper.assertTrue(level.isOutsideBuildHeight(high.above(4)) && !level.isOutsideBuildHeight(safe.above(4))
                && !LandingChecks.safe(assembly), "Coupled fixture did not cross the build limit");

            AbstractMinecart target = clickPrimary ? primary : secondary;
            player.setItemInHand(InteractionHand.MAIN_HAND,
                BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("create", "wrench")).getDefaultInstance());
            PlayerInteractEvent.EntityInteract event = new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, target);
            MinecraftForge.EVENT_BUS.post(event);
            assertNoCouplingDrops(high, highRear);
            helper.assertTrue(event.isCanceled() && event.getCancellationResult() == InteractionResult.FAIL
                && player.getInventory().items.stream().noneMatch(stack -> stack.getItem() instanceof MinecartContraptionItem),
                "Unsafe Create coupling wrench event was not fully refused");

            helper.assertTrue(primary.isAlive() && secondary.isAlive() && assembly.isAlive()
                && assembly.getVehicle() == primary && primary.getFirstPassenger() == assembly,
                "Unsafe decoupling did not retain the mounted assembly");
            helper.assertTrue(secondary.getUUID().equals(first.getCoupledCart(true))
                && primary.getUUID().equals(second.getCoupledCart(false))
                && first.hasContraptionCoupling(true) && second.hasContraptionCoupling(false)
                && assembly.getCoupledCartsIfPresent() != null,
                "Unsafe wrench click changed Create's coupling before disassembly");
            var retainedItems = assembly.getContraption().getStorage().getAllItems();
            helper.assertTrue(retainedItems.getSlots() > 27 && diamonds(retainedItems.getStackInSlot(retainedItems.getSlots() - 1))
                && diamonds(chest.getItem(chest.getContainerSize() - 1)),
                "Unsafe refusal changed the secondary chest's live mounted inventory handle");
            System.out.println("CART_VAULT_COUPLING_WRENCH_REFUSED endpoint=" + (clickPrimary ? "primary" : "secondary")
                + " mounted=true coupled=true chest=live");
            helper.assertTrue(secondary.getPassengers().isEmpty(), "Secondary cart must have no passenger of its own");
            for (Consumer<AbstractMinecart> remove : List.<Consumer<AbstractMinecart>>of(
                AbstractMinecart::discard, AbstractMinecart::kill,
                targetCart -> targetCart.hurt(level.damageSources().generic(), 1000.0F))) {
                remove.accept(secondary);
                assertNoCouplingDrops(high, highRear);
                helper.assertTrue(primary.isAlive() && secondary.isAlive() && assembly.isAlive()
                    && assembly.getVehicle() == primary && primary.getFirstPassenger() == assembly
                    && primary.getUUID().equals(assembly.getCouplingId()) && assembly.getCoupledCartsIfPresent() != null
                    && first.hasContraptionCoupling(true) && second.hasContraptionCoupling(false)
                    && secondary.getUUID().equals(first.getCoupledCart(true)) && primary.getUUID().equals(second.getCoupledCart(false))
                    && diamonds(chest.getItem(chest.getContainerSize() - 1)),
                    "Unsafe secondary removal broke the coupled carts or lost the chest inventory");
            }

            primary.setPos(safe.getX() + .5, safe.getY(), safe.getZ() + .5);
            assembly.setPos(primary.position());
            secondary.setPos(rear.getX() + .5, rear.getY(), rear.getZ() + .5);
            PlayerInteractEvent.EntityInteract retry = new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, target);
            MinecraftForge.EVENT_BUS.post(retry);
            assertNoCouplingDrops(safe, rear);
            helper.assertTrue(retry.isCanceled() && retry.getCancellationResult() == InteractionResult.SUCCESS,
                "Safe retry did not complete Create coupling decoupling");
            helper.assertTrue(assembly.isRemoved() && level.getBlockEntity(safe.above(4)) instanceof BarrelBlockEntity restored
                && restored.getItem(0).is(Items.IRON_INGOT) && restored.getItem(0).getCount() == 17
                && primary.isAlive() && secondary.isAlive() && primary.getPassengers().isEmpty()
                && first.getCoupledCart(true) == null && second.getCoupledCart(false) == null
                && chest.getItem(chest.getContainerSize() - 1).is(Items.DIAMOND)
                && chest.getItem(chest.getContainerSize() - 1).getCount() == 17,
                "Safe retry failed to decouple and preserve both the mounted and chest cargo");
            System.out.println("CART_VAULT_COUPLING_WRENCH_SAFE endpoint=" + (clickPrimary ? "primary" : "secondary")
                + " mounted=false coupled=false barrel=17 chest=17");
            chest.clearContent();
            secondary.discard();
            primary.discard();
        }

        private void assertNoCouplingDrops(BlockPos front, BlockPos rear) {
            var bounds = new AABB(front.above(4)).minmax(new AABB(rear)).inflate(1);
            var drops = level.getEntitiesOfClass(ItemEntity.class, bounds);
            var contents = drops.stream().map(drop -> drop.getItem().toString()).toList();
            helper.assertTrue(drops.isEmpty(), "Coupled carts dropped items during the interaction: " + contents);
        }

        private void couplingWrenchChainGuard() throws IOException {
            BlockPos safe = new BlockPos(rail.getX(), level.getMaxBuildHeight() - 5, rail.getZ());
            BlockPos high = safe.offset(2, 1, 0);
            BlockPos second = safe.south(3);
            BlockPos third = safe.south(6);
            BlockPos highSecond = high.south(3);
            BlockPos highThird = high.south(6);
            for (BlockPos pos : List.of(safe, high, second, third, highSecond, highThird)) {
                level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(pos, Blocks.RAIL.defaultBlockState());
            }

            OrientedContraptionEntity assembly = couplingTower(safe);
            AbstractMinecart firstCart = AbstractMinecart.createMinecart(level, safe.getX() + .5, safe.getY(),
                safe.getZ() + .5, Type.RIDEABLE);
            AbstractMinecart middleCart = AbstractMinecart.createMinecart(level, second.getX() + .5, second.getY(),
                second.getZ() + .5, Type.CHEST);
            AbstractMinecart lastCart = AbstractMinecart.createMinecart(level, third.getX() + .5, third.getY(),
                third.getZ() + .5, Type.RIDEABLE);
            Container chest = (Container) middleCart;
            chest.setItem(chest.getContainerSize() - 1, new ItemStack(Items.DIAMOND, 17));
            helper.assertTrue(level.addFreshEntity(firstCart) && assembly.startRiding(firstCart),
                "Could not mount the chain's loaded assembly");
            assembly.setPos(firstCart.position());
            helper.assertTrue(level.addFreshEntity(assembly) && level.addFreshEntity(middleCart) && level.addFreshEntity(lastCart),
                "Could not spawn the three-cart chain");

            CapabilityMinecartController.tick(level);
            helper.assertTrue(CouplingHandler.tryToCoupleCarts(null, level, firstCart.getId(), middleCart.getId())
                && CouplingHandler.tryToCoupleCarts(null, level, middleCart.getId(), lastCart.getId()),
                "Could not form both Create contraption couplings");
            assembly.setCouplingId(firstCart.getUUID());
            assembly.tick();
            var first = CapabilityMinecartController.getIfPresent(level, firstCart.getUUID());
            var middle = CapabilityMinecartController.getIfPresent(level, middleCart.getUUID());
            var last = CapabilityMinecartController.getIfPresent(level, lastCart.getUUID());
            var items = assembly.getContraption().getStorage().getAllItems();
            helper.assertTrue(first != null && middle != null && last != null
                && middle.hasContraptionCoupling(false) && middle.hasContraptionCoupling(true)
                && firstCart.getUUID().equals(middle.getCoupledCart(false))
                && lastCart.getUUID().equals(middle.getCoupledCart(true))
                && items.getSlots() > 27 && diamonds(items.getStackInSlot(items.getSlots() - 1)),
                "Fixture did not create both middle-cart contraption links and attached chest inventory");

            firstCart.setPos(high.getX() + .5, high.getY(), high.getZ() + .5);
            assembly.setPos(firstCart.position());
            middleCart.setPos(highSecond.getX() + .5, highSecond.getY(), highSecond.getZ() + .5);
            lastCart.setPos(highThird.getX() + .5, highThird.getY(), highThird.getZ() + .5);
            helper.assertTrue(!LandingChecks.safe(assembly), "Chain's mounted assembly is not unsafe");

            player.setItemInHand(InteractionHand.MAIN_HAND,
                BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("create", "wrench")).getDefaultInstance());
            PlayerInteractEvent.EntityInteract event = new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, middleCart);
            MinecraftForge.EVENT_BUS.post(event);
            helper.assertTrue(event.isCanceled() && event.getCancellationResult() == InteractionResult.FAIL,
                "Middle-cart wrench did not refuse the unsafe multi-edge decouple");
            helper.assertTrue(first.isLeadingCoupling() && middle.hasContraptionCoupling(false)
                && middle.hasContraptionCoupling(true) && last.isConnectedToCoupling()
                && firstCart.getUUID().equals(middle.getCoupledCart(false))
                && lastCart.getUUID().equals(middle.getCoupledCart(true))
                && assembly.isAlive() && assembly.getVehicle() == firstCart
                && diamonds(items.getStackInSlot(items.getSlots() - 1)) && diamonds(chest.getItem(chest.getContainerSize() - 1)),
                "Unsafe middle-cart refusal changed one of the two coupling edges or attached chest storage");

            firstCart.setPos(safe.getX() + .5, safe.getY(), safe.getZ() + .5);
            assembly.setPos(firstCart.position());
            PlayerInteractEvent.EntityInteract retry = new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, middleCart);
            MinecraftForge.EVENT_BUS.post(retry);
            helper.assertTrue(retry.isCanceled() && retry.getCancellationResult() == InteractionResult.SUCCESS
                && assembly.isRemoved() && middle.getCoupledCart(true) == null && middle.getCoupledCart(false) == null
                && first.getCoupledCart(true) == null && last.getCoupledCart(false) == null
                && level.getBlockEntity(safe.above(4)) instanceof BarrelBlockEntity restored
                && restored.getItem(0).is(Items.IRON_INGOT) && restored.getItem(0).getCount() == 17
                && chest.getItem(chest.getContainerSize() - 1).is(Items.DIAMOND)
                && chest.getItem(chest.getContainerSize() - 1).getCount() == 17,
                "Safe multi-edge retry did not decouple and preserve both cargo stores");
            System.out.println("CART_VAULT_COUPLING_WRENCH_CHAIN endpoint=middle refused=true edges=2 safeRetry=true");
            chest.clearContent();
            middleCart.discard();
            lastCart.discard();
            firstCart.discard();
        }

        private BlockPos removalRail(int delta) {
            BlockPos pos = new BlockPos(rail.getX(), level.getMaxBuildHeight() - 5 + delta, rail.getZ());
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos, Blocks.RAIL.defaultBlockState());
            return pos;
        }

        private OrientedContraptionEntity removalTower(BlockPos targetRail) throws IOException {
            BlockPos base = targetRail.offset(2, 0, 2);
            assemblerAt(base);
            for (int y = 1; y <= 3; y++) {
                level.setBlockAndUpdate(base.above(y), Blocks.STONE.defaultBlockState());
            }
            level.setBlockAndUpdate(base.above(4), Blocks.BARREL.defaultBlockState());
            BarrelBlockEntity barrel = (BarrelBlockEntity) level.getBlockEntity(base.above(4));
            helper.assertTrue(barrel != null, "Could not place the top barrel");
            barrel.setItem(0, new ItemStack(Items.IRON_INGOT, 17));
            helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level, new AABB(base.above()).minmax(new AABB(base.above(4))))),
                "Could not glue the removal tower");
            try {
                var mounted = new MountedContraption();
                helper.assertTrue(mounted.assemble(level, base) && mounted.getBlocks().size() == 5,
                    "Could not capture the removal tower");
                mounted.removeBlocksFromWorld(level, BlockPos.ZERO);
                mounted.startMoving(level);
                mounted.expandBoundsAroundAxis(Direction.Axis.Y);
                return OrientedContraptionEntity.create(level, mounted, Direction.NORTH);
            } catch (AssemblyException failure) {
                throw new IOException("Could not prepare the removal tower", failure);
            }
        }

        private AbstractMinecart removalPair(OrientedContraptionEntity assembly, BlockPos targetRail) {
            return removalPair(assembly, targetRail, Type.RIDEABLE);
        }

        private AbstractMinecart removalPair(OrientedContraptionEntity assembly, BlockPos targetRail, Type type) {
            AbstractMinecart cart = AbstractMinecart.createMinecart(level, targetRail.getX() + .5, targetRail.getY(),
                targetRail.getZ() + .5, type);
            helper.assertTrue(level.addFreshEntity(cart) && assembly.startRiding(cart), "Could not mount the removal tower");
            assembly.setPos(cart.position());
            helper.assertTrue(level.addFreshEntity(assembly), "Could not spawn the removal tower");
            return cart;
        }

        private void moveRemovalPair(AbstractMinecart cart, OrientedContraptionEntity assembly, BlockPos targetRail) {
            cart.setPos(targetRail.getX() + .5, targetRail.getY(), targetRail.getZ() + .5);
            assembly.setPos(cart.position());
        }

        private BlockPos heightRail(int delta) {
            BlockPos pos = new BlockPos(rail.getX() + 2 * delta, level.getMaxBuildHeight() - 5 + delta, rail.getZ());
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos, Blocks.RAIL.defaultBlockState());
            return pos;
        }

        private void nestedBearingHeightRemoval() throws IOException {
            assemblerAt(rail);
            level.setBlockAndUpdate(rail.above(), AllBlocks.MECHANICAL_BEARING.getDefaultState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
            level.setBlockAndUpdate(rail.above(2), Blocks.BARREL.defaultBlockState());
            ((BarrelBlockEntity) level.getBlockEntity(rail.above(2))).setItem(0, new ItemStack(Items.EMERALD, 9));
            OrientedContraptionEntity parent = assemble(rail, 2);
            level.setBlockAndUpdate(rail, Blocks.RAIL.defaultBlockState());
            AbstractMinecart cart = pair(parent, Type.RIDEABLE);
            parent.tick();
            helper.assertTrue(parent.getPassengers().size() == 1
                && parent.getFirstPassenger() instanceof OrientedContraptionEntity,
                "Real bearing did not create a stabilized child");
            OrientedContraptionEntity child = (OrientedContraptionEntity) parent.getFirstPassenger();
            var mounted = child.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO);
            BlockPos high = heightRail(3);
            moveRemovalPair(cart, parent, high);
            helper.assertTrue(mounted != null && mounted.getStackInSlot(0).is(Items.EMERALD)
                && mounted.getStackInSlot(0).getCount() == 9, "Child cargo fixture was not captured");
            helper.assertTrue(!LandingChecks.safe(parent), "Unsafe child landing was not included in parent preflight");

            for (Consumer<AbstractMinecart> removal : List.<Consumer<AbstractMinecart>>of(
                AbstractMinecart::discard, AbstractMinecart::kill,
                target -> target.hurt(level.damageSources().generic(), 1000.0F))) {
                removal.accept(cart);
                helper.assertTrue(cart.isAlive() && parent.isAlive() && parent.getVehicle() == cart
                    && cart.getFirstPassenger() == parent && child.isAlive() && child.getVehicle() == parent
                    && parent.getFirstPassenger() == child,
                    "Unsafe child landing let bottom-cart removal detach the assembly tree");
            }
            child.disassemble();
            child.stopRiding();
            helper.assertTrue(parent.isAlive() && parent.getVehicle() == cart && child.isAlive()
                && child.getVehicle() == parent && parent.getFirstPassenger() == child
                && mounted.getStackInSlot(0).getCount() == 9,
                "Unsafe child disassembly or dismount detached or materialized mounted cargo");
            child.discard();
            child.kill();
            helper.assertTrue(parent.isAlive() && parent.getVehicle() == cart && child.isAlive()
                && child.getVehicle() == parent && parent.getFirstPassenger() == child
                && mounted.getStackInSlot(0).getCount() == 9,
                "Unsafe child removal detached or changed mounted cargo");

            BlockState target = AllBlocks.CART_ASSEMBLER.getDefaultState()
                .setValue(CartAssemblerBlock.RAIL_SHAPE, RailShape.NORTH_SOUTH)
                .setValue(CartAssemblerBlock.BACKWARDS, false);
            level.setBlockAndUpdate(high, target);
            CartAssemblerBlockEntity assembler = (CartAssemblerBlockEntity) level.getBlockEntity(high);
            helper.assertTrue(assembler != null, "High child-bound assembler did not create a block entity");
            for (int i = 0; i < 8; i++) {
                assembler.tick();
            }
            assembler.tryAssemble(cart);
            helper.assertTrue(cart.isAlive() && parent.isAlive() && parent.getVehicle() == cart
                && cart.getFirstPassenger() == parent && child.isAlive() && child.getVehicle() == parent
                && parent.getFirstPassenger() == child && level.getEntity(child.getUUID()) == child,
                "Unsafe nested landing detached or removed the mounted assembly tree");
            helper.assertTrue(level.isEmptyBlock(high.above()) && mounted.getStackInSlot(0).getCount() == 9
                && level.getEntitiesOfClass(ItemEntity.class, new AABB(high).inflate(8)).isEmpty(),
                "Unsafe nested landing partially placed blocks or changed child cargo");
            System.out.println("CART_VAULT_NESTED_BOUNDARY childUnsafe=true discardKillHurtPreserved=true cargo=9");
        }

        private void unsafeCartRemovalKeepsPair(Consumer<AbstractMinecart> removeCart) throws IOException {
            BlockPos safe = removalRail(0);
            BlockPos high = removalRail(1);
            OrientedContraptionEntity assembly = removalTower(safe);
            AbstractMinecart cart = removalPair(assembly, safe);
            moveRemovalPair(cart, assembly, high);
            helper.assertTrue(!LandingChecks.safe(assembly), "Removal fixture did not cross the build limit");

            removeCart.accept(cart);

            var mounted = assembly.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO.above(4));
            AABB area = new AABB(high).inflate(8);
            helper.assertTrue(cart.isAlive() && assembly.isAlive() && assembly.getVehicle() == cart
                && cart.getFirstPassenger() == assembly, "Unsafe cart removal separated the mounted pair");
            helper.assertTrue(mounted != null && mounted.getStackInSlot(0).is(Items.IRON_INGOT)
                && mounted.getStackInSlot(0).getCount() == 17
                && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(),
                "Unsafe cart removal dropped or lost the mounted iron cargo");

            moveRemovalPair(cart, assembly, safe);
            assembly.disassemble();
            helper.assertTrue(assembly.isRemoved() && level.getBlockEntity(safe.above(4)) instanceof BarrelBlockEntity barrel
                && barrel.getItem(0).is(Items.IRON_INGOT) && barrel.getItem(0).getCount() == 17,
                "Preserved pair did not disassemble with cargo at a safe height");
            cart.discard();
        }

        private void unsafeCartHitKeepsPair() throws IOException {
            BlockPos safe = removalRail(0);
            BlockPos high = removalRail(1);
            OrientedContraptionEntity assembly = removalTower(safe);
            AbstractMinecart cart = removalPair(assembly, safe);
            moveRemovalPair(cart, assembly, high);
            helper.assertTrue(!LandingChecks.safe(assembly), "Damage fixture did not cross the build limit");

            boolean hurt = cart.hurt(level.damageSources().generic(), 1000.0F);

            var mounted = assembly.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO.above(4));
            AABB area = new AABB(high).inflate(8);
            helper.assertTrue(hurt && cart.isAlive() && assembly.isAlive() && assembly.getVehicle() == cart
                && cart.getFirstPassenger() == assembly, "Lethal unsafe damage separated the mounted pair: hurt=" + hurt
                    + " cartAlive=" + cart.isAlive() + " assemblyAlive=" + assembly.isAlive()
                    + " vehicle=" + assembly.getVehicle() + " passenger=" + cart.getFirstPassenger());
            helper.assertTrue(mounted != null && mounted.getStackInSlot(0).is(Items.IRON_INGOT)
                && mounted.getStackInSlot(0).getCount() == 17
                && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(),
                "Lethal unsafe damage dropped or lost the mounted iron cargo");

            moveRemovalPair(cart, assembly, safe);
            assembly.disassemble();
            helper.assertTrue(assembly.isRemoved() && level.getBlockEntity(safe.above(4)) instanceof BarrelBlockEntity barrel
                && barrel.getItem(0).is(Items.IRON_INGOT) && barrel.getItem(0).getCount() == 17,
                "Damaged pair did not disassemble with cargo at a safe height");
            cart.discard();
        }

        private void unsafeChestCartKeepsContents() throws IOException {
            BlockPos safe = removalRail(0);
            BlockPos high = removalRail(1);
            OrientedContraptionEntity assembly = removalTower(safe);
            AbstractMinecart cart = removalPair(assembly, safe, Type.CHEST);
            Container chest = (Container) cart;
            chest.setItem(0, new ItemStack(Items.EMERALD, 19));
            moveRemovalPair(cart, assembly, high);
            AABB area = new AABB(high).inflate(8);
            helper.assertTrue(!LandingChecks.safe(assembly), "Unsafe chest-cart fixture was not over the build height");

            cart.discard();
            assertUnsafeChestPair(cart, assembly, chest, area, "discard");
            cart.kill();
            assertUnsafeChestPair(cart, assembly, chest, area, "kill");
            cart.hurt(level.damageSources().generic(), 1000.0F);

            helper.assertTrue(cart.isAlive() && assembly.isAlive() && assembly.getVehicle() == cart
                && cart.getFirstPassenger() == assembly, "Lethal chest-cart damage separated its mounted pair");
            helper.assertTrue(chest.getItem(0).is(Items.EMERALD) && chest.getItem(0).getCount() == 19
                && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(),
                "Lethal chest-cart damage dropped or lost the minecart's own inventory");
        }

        private void assertUnsafeChestPair(AbstractMinecart cart, OrientedContraptionEntity assembly,
                                           Container chest, AABB area, String operation) {
            helper.assertTrue(cart.isAlive() && assembly.isAlive() && assembly.getVehicle() == cart
                && cart.getFirstPassenger() == assembly, "Unsafe chest-cart " + operation + " separated its pair");
            helper.assertTrue(chest.getItem(0).is(Items.EMERALD) && chest.getItem(0).getCount() == 19
                && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(),
                "Unsafe chest-cart " + operation + " dropped or lost the minecart's own inventory");
        }

        private void unsafeAssemblyRemovalKeepsPair(Consumer<OrientedContraptionEntity> removeAssembly) throws IOException {
            BlockPos safe = removalRail(0);
            BlockPos high = removalRail(1);
            OrientedContraptionEntity assembly = removalTower(safe);
            AbstractMinecart cart = removalPair(assembly, safe);
            moveRemovalPair(cart, assembly, high);
            helper.assertTrue(!LandingChecks.safe(assembly), "Assembly removal fixture did not cross the build limit");

            removeAssembly.accept(assembly);

            var mounted = assembly.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO.above(4));
            helper.assertTrue(cart.isAlive() && assembly.isAlive() && assembly.getVehicle() == cart
                && cart.getFirstPassenger() == assembly && mounted != null
                && mounted.getStackInSlot(0).is(Items.IRON_INGOT) && mounted.getStackInSlot(0).getCount() == 17,
                "Unsafe assembly removal orphaned the cart or its mounted iron cargo");
            helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(high).inflate(8)).isEmpty(),
                "Unsafe assembly removal dropped mounted cargo");

            moveRemovalPair(cart, assembly, safe);
            assembly.disassemble();
            helper.assertTrue(assembly.isRemoved() && level.getBlockEntity(safe.above(4)) instanceof BarrelBlockEntity barrel
                && barrel.getItem(0).is(Items.IRON_INGOT) && barrel.getItem(0).getCount() == 17,
                "Assembly removal guard did not allow safe recovery");
            cart.discard();
        }

        private void safeHighWrenchPickup() throws IOException {
            BlockPos safe = removalRail(0);
            OrientedContraptionEntity assembly = removalTower(safe);
            AbstractMinecart cart = removalPair(assembly, safe);
            helper.assertTrue(LandingChecks.safe(assembly), "Top legal tower was marked unsafe");

            ItemStack reference = wrench(cart, true);

            helper.assertTrue(!reference.isEmpty() && CartItemData.hasReference(reference)
                && cart.isRemoved() && assembly.isRemoved(),
                "Legal top-height wrench pickup did not remove its original pair");
            helper.assertTrue(level.getEntitiesOfClass(AbstractMinecart.class, area).isEmpty()
                && level.getEntitiesOfClass(OrientedContraptionEntity.class, area).isEmpty()
                && player.getInventory().items.stream().noneMatch(stack -> stack.getItem() instanceof MinecartContraptionItem),
                "Legal wrench pickup duplicated the cart or left the reference in another slot");
            System.out.println("CART_VAULT_SAFE_HIGH_WRENCH_PICKUP reference=1 cart=0 assembly=0");
        }

        private void pickupMovedReference() throws IOException {
            AbstractMinecart cart = pair(assembly, Type.RIDEABLE);
            var inventory = player.getInventory();
            AtomicInteger moved = new AtomicInteger(-1);
            UUID unrelatedId = UUID.randomUUID();
            Consumer<EntityMountEvent> interrupt = event -> {
                if (event.getEntityMounting() != assembly || !event.isDismounting()) {
                    return;
                }
                for (int slot = 0; slot < inventory.items.size(); slot++) {
                    ItemStack item = inventory.getItem(slot);
                    if (item.getItem() instanceof MinecartContraptionItem && CartItemData.hasReference(item)) {
                        ItemStack inflated = item.copy();
                        inflated.setCount(2);
                        inventory.setItem(inventory.getFreeSlot(), inflated);
                        inventory.setItem(inventory.getFreeSlot(), item.copy());
                        inventory.setItem(inventory.items.size(), item.copy());
                        inventory.setItem(inventory.getContainerSize() - 1, item.copy());
                        ItemStack unrelated = item.copy();
                        unrelated.getTag().putUUID("cart_vault", unrelatedId);
                        inventory.setItem(inventory.items.size() + 1, unrelated);
                        inventory.setItem(slot, new ItemStack(Items.IRON_INGOT, 3));
                        moved.set(slot);
                        throw new IllegalStateException("Injected dismount failure after inventory sort");
                    }
                }
            };
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityMountEvent.class, interrupt);
            try {
                wrench(cart, false);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(interrupt);
            }
            helper.assertTrue(moved.get() >= 0 && inventory.getItem(moved.get()).is(Items.IRON_INGOT)
                && inventory.getItem(moved.get()).getCount() == 3, "Pickup rollback overwrote the replacement stack");
            helper.assertTrue(inventory.getItem(inventory.items.size()).isEmpty()
                && inventory.getItem(inventory.getContainerSize() - 1).isEmpty()
                && CartItemData.referenceId(inventory.getItem(inventory.items.size() + 1)).equals(unrelatedId),
                "Pickup rollback did not clear moved UUID copies across all inventory compartments");
            helper.assertTrue(!CartTransfer.isPending(assembly) && cart.getFirstPassenger() == assembly,
                "Interrupted pickup retained a removal guard or lost its passenger");
            ItemStack retry = wrench(cart, true);
            CartStore.closeServer(level.getServer());
            assertStorage(place(retry).getContraption());
        }

        private void pickupLeaveException(boolean baseCart) {
            AbstractMinecart cart = pair(assembly, Type.RIDEABLE);
            AtomicInteger attempts = new AtomicInteger();
            Consumer<EntityLeaveLevelEvent> interrupt = event -> {
                if (event.getEntity() == (baseCart ? cart : assembly) && attempts.incrementAndGet() == 1) {
                    throw new IllegalStateException("Injected pickup leave failure");
                }
            };
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityLeaveLevelEvent.class, interrupt);
            ItemStack reference;
            try {
                reference = wrench(cart, true);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(interrupt);
            }
            helper.assertTrue(attempts.get() == 2, "Leave callback was not retried exactly once");
            helper.assertTrue(!reference.isEmpty() && CartItemData.hasReference(reference),
                "Pickup did not preserve one external payload reference");
            helper.assertTrue(assembly.isRemoved() && cart.isRemoved()
                && level.getEntitiesOfClass(AbstractMinecart.class, area).isEmpty()
                && level.getEntitiesOfClass(OrientedContraptionEntity.class, area).isEmpty(),
                "Pickup leave failure left a cart or assembly in the world");
            System.out.println("CART_VAULT_PICKUP_LEAVE_EXCEPTION base=" + baseCart + " reference=1 cart=0 assembly=0");
        }

        private void pickupCopiedReference() throws IOException {
            AbstractMinecart cart = pair(assembly, Type.RIDEABLE);
            var inventory = player.getInventory();
            AtomicInteger copied = new AtomicInteger();
            Consumer<EntityMountEvent> duplicate = event -> {
                if (event.getEntityMounting() != assembly || !event.isDismounting()) {
                    return;
                }
                for (int slot = 0; slot < inventory.items.size(); slot++) {
                    ItemStack item = inventory.getItem(slot);
                    if (item.getItem() instanceof MinecartContraptionItem && CartItemData.hasReference(item)) {
                        inventory.setItem(inventory.getFreeSlot(), item.copy());
                        inventory.setItem(inventory.getFreeSlot(), item.copy());
                        inventory.setItem(slot, new ItemStack(Items.IRON_INGOT, 3));
                        copied.incrementAndGet();
                        return;
                    }
                }
            };
            Consumer<EntityLeaveLevelEvent> duplicateOnLeave = event -> {
                if (event.getEntity() != assembly) {
                    return;
                }
                for (int slot = 0; slot < inventory.items.size(); slot++) {
                    ItemStack item = inventory.getItem(slot);
                    if (item.getItem() instanceof MinecartContraptionItem && CartItemData.hasReference(item)) {
                        inventory.setItem(inventory.getFreeSlot(), item.copy());
                        inventory.setItem(inventory.getFreeSlot(), item.copy());
                        inventory.setItem(slot, new ItemStack(Items.IRON_INGOT, 3));
                        copied.incrementAndGet();
                        return;
                    }
                }
            };
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityMountEvent.class, duplicate);
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityLeaveLevelEvent.class, duplicateOnLeave);
            ItemStack reference;
            try {
                reference = wrench(cart, true);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(duplicate);
                MinecraftForge.EVENT_BUS.unregister(duplicateOnLeave);
            }
            helper.assertTrue(copied.get() == 2 && inventory.items.stream()
                .filter(stack -> stack.getItem() instanceof MinecartContraptionItem && CartItemData.hasReference(stack)).count() == 0,
                "Successful dismount callback left a copied reference in the inventory");
            helper.assertTrue(inventory.items.stream().anyMatch(stack -> stack.is(Items.IRON_INGOT) && stack.getCount() == 3),
                "Reference deduplication overwrote the callback replacement stack");
            CartStore.closeServer(level.getServer());
            assertStorage(place(reference).getContraption());
        }

        private void pickupLeaveClearsReference() throws IOException {
            AbstractMinecart cart = pair(assembly, Type.RIDEABLE);
            var inventory = player.getInventory();
            AtomicInteger cleared = new AtomicInteger();
            Consumer<EntityLeaveLevelEvent> removeReference = event -> {
                if (event.getEntity() != assembly) {
                    return;
                }
                for (int slot = 0; slot < inventory.items.size(); slot++) {
                    ItemStack item = inventory.getItem(slot);
                    if (item.getItem() instanceof MinecartContraptionItem && CartItemData.hasReference(item)) {
                        inventory.setItem(slot, ItemStack.EMPTY);
                        cleared.incrementAndGet();
                        return;
                    }
                }
            };
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityLeaveLevelEvent.class, removeReference);
            ItemStack reference;
            try {
                reference = wrench(cart, true);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(removeReference);
            }
            helper.assertTrue(cleared.get() == 1 && CartItemData.hasReference(reference) && reference.getCount() == 1,
                "Pickup did not restore its reference after an entity-leave callback cleared the inventory slot");
            CartStore.closeServer(level.getServer());
            assertStorage(place(reference).getContraption());
        }

        private void pickupUnmountException() {
            AbstractMinecart cart = pair(assembly, Type.RIDEABLE);
            AtomicInteger attempts = new AtomicInteger();
            Consumer<EntityMountEvent> interrupt = event -> {
                if (event.getEntityMounting() == assembly && event.isDismounting() && attempts.incrementAndGet() == 1) {
                    throw new IllegalStateException("Injected assembly dismount failure");
                }
            };
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityMountEvent.class, interrupt);
            RuntimeException failure = null;
            try {
                wrench(cart, false);
            } catch (RuntimeException expected) {
                failure = expected;
            } finally {
                MinecraftForge.EVENT_BUS.unregister(interrupt);
            }
            helper.assertTrue(attempts.get() == 1, "Assembly dismount failure was not injected exactly once");
            helper.assertTrue(failure == null, "Pickup leaked an entity dismount listener failure");
            helper.assertTrue(cart.isAlive() && assembly.isAlive() && assembly.getVehicle() == cart
                && cart.getFirstPassenger() == assembly && level.getEntity(cart.getUUID()) == cart
                && level.getEntity(assembly.getUUID()) == assembly,
                "Failed pickup damaged the mounted pair");
            helper.assertTrue(player.getInventory().items.stream()
                .noneMatch(stack -> stack.getItem() instanceof MinecartContraptionItem),
                "Failed pickup kept a duplicate reference");
            ItemStack retry = wrench(cart, true);
            helper.assertTrue(CartItemData.hasReference(retry) && assembly.isRemoved() && cart.isRemoved(),
                "Pickup could not recover after the dismount listener was removed");
            System.out.println("CART_VAULT_PICKUP_UNMOUNT_EXCEPTION reference=0 cart=1 assembly=1");
        }

        private void pickupStopCalledOnce() {
            OrientedContraptionEntity unstable = OrientedContraptionEntity.create(level,
                new ThrowingStopContraption(), Direction.NORTH);
            AbstractMinecart cart = pair(unstable, Type.RIDEABLE);
            ItemStack reference = wrench(cart, true);
            helper.assertTrue(CartItemData.hasReference(reference) && cart.isRemoved() && unstable.isRemoved(),
                "Pickup failed after its initial actor stop");
            helper.assertTrue(((ThrowingStopContraption) unstable.getContraption()).stops == 1,
                "Pickup invoked the already-completed actor stop a second time");
            helper.assertTrue(((ThrowingStopContraption) unstable.getContraption()).removals == 1,
                "Pickup skipped or repeated Create's contraption removal callback: stops="
                    + ((ThrowingStopContraption) unstable.getContraption()).stops + " removals="
                    + ((ThrowingStopContraption) unstable.getContraption()).removals);
            System.out.println("CART_VAULT_PICKUP_STOP_ONCE reference=1 cart=0 assembly=0 stops=1");
        }

        private void pickupReentrantStop() {
            ThrowingStopContraption unstableContraption = new ThrowingStopContraption();
            OrientedContraptionEntity unstable = OrientedContraptionEntity.create(level, unstableContraption, Direction.NORTH);
            AbstractMinecart cart = pair(unstable, Type.RIDEABLE);
            AtomicInteger nestedAttempts = new AtomicInteger();
            unstableContraption.onFirstStop = () -> {
                nestedAttempts.incrementAndGet();
                unstable.disassemble();
                unstable.stopRiding();
                helper.assertTrue(unstable.getVehicle() == cart && cart.getFirstPassenger() == unstable,
                    "Actor-stop callback detached the reserved cart");
                wrench(cart, false);
            };
            ItemStack reference = wrench(cart, true);
            helper.assertTrue(nestedAttempts.get() == 1 && CartItemData.hasReference(reference)
                && unstableContraption.stops == 1 && unstableContraption.removals == 1
                && !CartTransfer.isPickupInProgress(unstable) && cart.isRemoved() && unstable.isRemoved(),
                "Reentrant actor-stop pickup duplicated the reference or retained its guard: nested="
                    + nestedAttempts.get() + " stops=" + unstableContraption.stops + " removals="
                    + unstableContraption.removals + " reserved=" + CartTransfer.isPickupInProgress(unstable)
                    + " cartRemoved=" + cart.isRemoved() + " assemblyRemoved=" + unstable.isRemoved());
            helper.assertTrue(level.getBlockState(rail).is(Blocks.RAIL),
                "Reentrant disassembly placed the contraption during pickup");
            System.out.println("CART_VAULT_PICKUP_REENTRANT_STOP nested=refused reference=1 stops=1");
        }

        private void disassemblyReentrantStop(boolean pickup) throws IOException {
            var cart = pair(assembly, Type.RIDEABLE);
            var mounted = (TestContraption) assembly.getContraption();
            long before = recordCount();
            mounted.onFirstStop = () -> {
                if (pickup) {
                    wrench(cart, false);
                } else {
                    assembly.disassemble();
                }
                helper.assertTrue(assembly.isAlive() && assembly.getVehicle() == cart
                    && level.getBlockEntity(rail.above()) == null && level.getBlockEntity(rail.above(2)) == null,
                    "Reentrant operation removed the active assembly or placed its cargo early");
            };
            assembly.disassemble();
            helper.assertTrue(mounted.onFirstStop == null && assembly.isRemoved() && cart.isAlive()
                && cart.getPassengers().isEmpty() && !CartTransfer.isPickupInProgress(assembly)
                && recordCount() == before && player.getInventory().items.stream()
                    .noneMatch(stack -> stack.getItem() instanceof MinecartContraptionItem),
                "Outer disassembly left a mounted passenger or a duplicate pickup");
            assertDisassembledCargo();
        }

        private OrientedContraptionEntity rollerAssembly(int mode, boolean paveMaterial) throws IOException {
            BlockPos base = rail.offset(2, 0, 2);
            assemblerAt(base);
            BlockPos barrelPos = base.above();
            BlockPos rollerPos = base.above(2);
            level.setBlockAndUpdate(barrelPos, Blocks.BARREL.defaultBlockState());
            level.setBlockAndUpdate(rollerPos, AllBlocks.MECHANICAL_ROLLER.getDefaultState()
                .setValue(RollerBlock.FACING, Direction.NORTH));
            RollerBlockEntity roller = (RollerBlockEntity) level.getBlockEntity(rollerPos);
            helper.assertTrue(roller != null, "Could not create the real roller block entity");
            roller.mode.setValue(mode);
            if (paveMaterial) {
                helper.assertTrue(roller.filtering.setFilter(new ItemStack(Blocks.STONE)), "Could not set roller fill material");
            }
            helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level, new AABB(barrelPos).minmax(new AABB(rollerPos)))),
                "Could not glue the barrel and roller");
            try {
                var mounted = new MountedContraption();
                helper.assertTrue(mounted.assemble(level, base) && mounted.getBlocks().size() == 3,
                    "Could not capture the barrel and real roller");
                mounted.removeBlocksFromWorld(level, BlockPos.ZERO);
                mounted.startMoving(level);
                mounted.expandBoundsAroundAxis(Direction.Axis.Y);
                OrientedContraptionEntity assembly = OrientedContraptionEntity.create(level, mounted, Direction.NORTH);
                if (paveMaterial) {
                    helper.assertTrue(mounted.getStorage().getAllItems()
                        .insertItem(0, new ItemStack(Items.STONE, 3), false).isEmpty(), "Could not load mounted roller material");
                }
                return assembly;
            } catch (AssemblyException failure) {
                throw new IOException("Could not prepare the real roller contraption", failure);
            }
        }

        private MovementContext rollerVisit(OrientedContraptionEntity assembly, BlockPos visited) {
            var actors = assembly.getContraption().getActors();
            helper.assertTrue(actors.size() == 1 && actors.get(0).getRight() != null, "Missing roller movement context");
            MovementContext context = actors.get(0).getRight();
            context.motion = new Vec3(0, 0, 1);
            context.relativeMotion = context.motion;
            context.position = Vec3.atCenterOf(visited);
            ((RollerMovementBehaviour) MovementBehaviour.REGISTRY.get(context.state)).visitNewPosition(context, visited);
            return context;
        }

        private void rollerGravelColdRead() throws IOException {
            OrientedContraptionEntity assembly = rollerAssembly(0, false);
            AbstractMinecart cart = pair(assembly, Type.RIDEABLE);
            BlockPos visited = rail.offset(3, 0, 2);
            level.setBlockAndUpdate(visited.above(), Blocks.GRAVEL.defaultBlockState());
            MovementContext context = rollerVisit(assembly, visited);
            var roller = (RollerMovementBehaviour) MovementBehaviour.REGISTRY.get(context.state);
            helper.assertTrue(context.data.contains("BreakingPos") && context.stall,
                "Actual roller did not start breaking the gravel");
            for (int i = 0; i < 24 && context.data.contains("BreakingPos"); i++) {
                roller.tickBreaker(context);
            }
            helper.assertTrue(level.isEmptyBlock(visited.above()) && context.data.getInt("WaitingTicks") == 10
                && context.data.contains("LastPos") && context.stall,
                "Actual gravel break did not create its ten-tick falling-block wait");

            ItemStack reference = wrench(cart, true);
            CartStore.closeServer(level.getServer());
            player.setYRot(Direction.NORTH.toYRot());
            OrientedContraptionEntity restored = place(reference);
            MovementContext cold = restored.getContraption().getActors().get(0).getRight();
            for (int i = 0; i < 12; i++) {
                restored.tick();
            }
            helper.assertTrue(!cold.stall && !cold.data.contains("WaitingTicks") && !cold.data.contains("LastPos"),
                "Cold-read stale gravity wait remained after 12 ticks: WaitingTicks=" + cold.data.get("WaitingTicks")
                    + " LastPos=" + cold.data.get("LastPos") + " stall=" + cold.stall
                    + " relativeMotion=" + cold.relativeMotion + " position=" + cold.position);
            helper.assertTrue(level.isEmptyBlock(visited.above()),
                "Cold-read recovery changed the already-broken gravel position");
            System.out.println("CART_VAULT_BREAKER_GRAVEL wait=10 staleWaitCleared=true coldTicks=12 gravel=absent");
        }

        private void breakerCooldownResume() throws IOException {
            OrientedContraptionEntity drill = actor(AllBlocks.MECHANICAL_DRILL.get());
            MovementContext sourceContext = drill.getContraption().getActors().get(0).getRight();
            helper.assertTrue(MovementBehaviour.REGISTRY.get(sourceContext.state) instanceof BlockBreakingMovementBehaviour,
                "Drill fixture is not a block-breaking actor");
            ItemStack cooldownItem = MinecartContraptionItem.create(Type.RIDEABLE, drill);
            CompoundTag cooldownPayload = cooldownItem.getTag().getCompound("Contraption").copy();
            ListTag cooldownActors = cooldownPayload.getList("Actors", Tag.TAG_COMPOUND);
            helper.assertTrue(cooldownActors.size() == 1, "Real drill actor is missing from the cooldown fixture");
            CompoundTag cooldownActor = cooldownActors.getCompound(0);
            CompoundTag cooldownData = cooldownActor.getCompound("Data");
            cooldownData.putInt("WaitingTicks", 10);
            cooldownData.put("LastPos", NbtUtils.writeBlockPos(rail.offset(0, 0, 3)));
            cooldownActor.putBoolean("Stall", false);
            cooldownItem.getTag().put("Contraption", cooldownPayload);
            MovementContext resumed = CartPayloads.loadChecked(level, cooldownItem, null).contraption().getActors().get(0).getRight();
            helper.assertTrue(!resumed.stall && !resumed.data.contains("WaitingTicks") && !resumed.data.contains("LastPos"),
                "Drill cooldown with a cleared stall flag did not reset");

            ItemStack activeItem = MinecartContraptionItem.create(Type.RIDEABLE, drill);
            CompoundTag activePayload = activeItem.getTag().getCompound("Contraption").copy();
            CompoundTag activeActor = activePayload.getList("Actors", Tag.TAG_COMPOUND).getCompound(0);
            CompoundTag activeData = activeActor.getCompound("Data");
            activeData.put("BreakingPos", NbtUtils.writeBlockPos(rail.offset(0, 1, 3)));
            activeData.putInt("Progress", 4);
            activeData.putInt("TicksUntilNextProgress", 1);
            activeData.putInt("WaitingTicks", 7);
            activeData.put("LastPos", NbtUtils.writeBlockPos(rail.offset(0, 0, 3)));
            activeActor.putBoolean("Stall", true);
            activeItem.getTag().put("Contraption", activePayload);
            MovementContext preserved = CartPayloads.loadChecked(level, activeItem, null).contraption().getActors().get(0).getRight();
            helper.assertTrue(preserved.stall && preserved.data.contains("BreakingPos")
                && preserved.data.getInt("Progress") == 4 && preserved.data.getInt("TicksUntilNextProgress") == 1
                && preserved.data.getInt("WaitingTicks") == 7 && preserved.data.contains("LastPos"),
                "Recovery reset active drill BreakingPos/Progress state");
        }

        private void rejectBreakerCooldown(Consumer<CompoundTag> corrupt) throws IOException {
            rejectRecord(actor(AllBlocks.MECHANICAL_DRILL.get()), data -> {
                CompoundTag context = data.getList("Actors", Tag.TAG_COMPOUND).getCompound(0);
                CompoundTag breaker = context.getCompound("Data");
                breaker.putInt("WaitingTicks", 10);
                breaker.put("LastPos", NbtUtils.writeBlockPos(rail.offset(0, 0, 3)));
                corrupt.accept(breaker);
            });
        }

        private void rollerPaveColdRead() throws IOException {
            OrientedContraptionEntity assembly = rollerAssembly(1, true);
            AbstractMinecart cart = pair(assembly, Type.RIDEABLE);
            BlockPos visited = rail.offset(3, 0, 2);
            MovementContext context = rollerVisit(assembly, visited);
            helper.assertTrue(level.getBlockState(visited).is(Blocks.STONE) && context.stall
                && context.data.getInt("WaitingTicks") == 2 && context.data.contains("LastPos"),
                "Actual roller did not create the two-tick paving wait");
            ItemStack reference = wrench(cart, true);
            CartStore.closeServer(level.getServer());
            player.setYRot(Direction.NORTH.toYRot());
            OrientedContraptionEntity restored = place(reference);
            MovementContext cold = restored.getContraption().getActors().get(0).getRight();
            helper.assertTrue(!cold.stall && !cold.data.contains("WaitingTicks") && !cold.data.contains("LastPos")
                && level.getBlockState(visited).is(Blocks.STONE),
                "Completed paving wait did not recover without repeating or losing the placed block");
            System.out.println("CART_VAULT_ROLLER_PAVE wait=2 resumed=true stone=present");
        }

        private void overfullTank() throws IOException {
            int capacity = assembly.getContraption().getStorage().getFluids().storages.get(TANK).getTankCapacity(0);
            rejectRecord(data -> {
                CompoundTag fluid = fluidData(data);
                helper.assertTrue(fluid.getInt("Amount") == 1250, "Unexpected fluid encoding");
                fluid.putInt("Amount", capacity + 1);
            });
        }

        private OrientedContraptionEntity fourTanks(int initial) throws IOException {
            BlockPos base = rail.offset(2, 0, 2);
            assemblerAt(base);
            BlockPos start = base.above();
            BlockPos end = start.offset(1, 0, 1);
            for (BlockPos pos : BlockPos.betweenClosed(start, end)) {
                level.setBlockAndUpdate(pos, AllBlocks.FLUID_TANK.getDefaultState());
            }
            var controller = (FluidTankBlockEntity) level.getBlockEntity(start);
            ConnectivityHandler.formMulti(controller);
            helper.assertTrue(controller.isController() && controller.getWidth() == 2, "Tanks did not form a 2x2 controller");
            controller.getTankInventory().setFluid(new FluidStack(Fluids.WATER, initial));
            helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level, new AABB(start).minmax(new AABB(end)))),
                "Could not glue the tanks");
            return assemble(base, 5);
        }

        private void assertMounted(AbstractMinecart cart, OrientedContraptionEntity passenger) {
            helper.assertTrue(cart.isAlive() && passenger.isAlive() && level.getEntity(cart.getUUID()) == cart
                && level.getEntity(passenger.getUUID()) == passenger && passenger.getVehicle() == cart
                && cart.getFirstPassenger() == passenger, "Refusal detached or removed the original pair");
        }

        private void assertTower(OrientedContraptionEntity passenger) {
            var c = passenger.getContraption();
            var inventory = c.getStorage().getAllItemStorages().get(BlockPos.ZERO.above(4));
            helper.assertTrue(c.getBlocks().size() == 5 && inventory != null
                && ItemStack.matches(new ItemStack(Items.IRON_INGOT, 17), inventory.getStackInSlot(0)),
                "Expected a loaded barrel exactly four blocks above the anchor");
        }

        private void heightRetry(boolean uuid) throws IOException {
            var base = rail.offset(2, 0, 2);
            assemblerAt(base);
            for (int y = 1; y <= 3; y++) level.setBlockAndUpdate(base.above(y), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(base.above(4), Blocks.BARREL.defaultBlockState());
            ((BarrelBlockEntity) level.getBlockEntity(base.above(4))).setItem(0, new ItemStack(Items.IRON_INGOT, 17));
            helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level,
                new AABB(base.above()).minmax(new AABB(base.above(4))))), "Could not glue tower");
            var passenger = assemble(base, 5);
            var cart = pair(passenger, Type.RIDEABLE);
            assertTower(passenger);

            // The exclusive build limit cuts only the barrel off the first tower. No fixture at this height
            // belongs to the GameTest template: keep both rails over this case's footprint and clean them up.
            var high = new BlockPos(rail.getX(), level.getMaxBuildHeight() - 4, rail.getZ());
            var low = high.east(2).below();
            var region = new AABB(high).inflate(4, 6, 4);
            helper.assertTrue(level.isOutsideBuildHeight(high.above(4)) && !level.isOutsideBuildHeight(low.above(4)),
                "Not straddling the build limit");
            for (var pos : List.of(high, low)) {
                level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(pos, Blocks.RAIL.defaultBlockState());
            }
            if (uuid) {
                var reference = wrench(cart, true);
                var expected = reference.copy();
                CartStore.closeServer(level.getServer());
                player.setYRot(Direction.NORTH.toYRot());
                helper.assertTrue(use(player, reference, high) == InteractionResult.FAIL
                    && ItemStack.matches(expected, player.getMainHandItem()) && player.getOffhandItem().isEmpty(),
                    "Over-height placement consumed or changed the UUID item");
                helper.assertTrue(level.getEntitiesOfClass(AbstractMinecart.class, region).isEmpty()
                    && level.getEntitiesOfClass(OrientedContraptionEntity.class, region).isEmpty(),
                    "Over-height placement left entities");
            } else {
                cart.setPos(high.getX() + .5, high.getY() + .15, high.getZ() + .5);
                passenger.setPos(cart.position());
                passenger.disassemble(); // No wrench, record or placement path.
                assertMounted(cart, passenger);
                assertTower(passenger);
            }
            helper.assertTrue(level.getBlockState(high).is(Blocks.RAIL) && level.getEntitiesOfClass(ItemEntity.class, region).isEmpty()
                && BlockPos.betweenClosedStream(high.above(), high.above(3)).allMatch(level::isEmptyBlock),
                "Refusal placed a partial tower or dropped cargo");
            if (uuid) {
                helper.assertTrue(useHand(player, InteractionHand.MAIN_HAND, low) == InteractionResult.SUCCESS
                    && player.getMainHandItem().isEmpty(), "Could not retry the retained reference at the last legal height");
                var carts = level.getEntitiesOfClass(AbstractMinecart.class, region);
                var assemblies = level.getEntitiesOfClass(OrientedContraptionEntity.class, region);
                helper.assertTrue(carts.size() == 1 && assemblies.size() == 1, "Expected one legal tower");
                cart = carts.get(0);
                passenger = assemblies.get(0);
            } else {
                cart.setPos(low.getX() + .5, low.getY() + .15, low.getZ() + .5);
                passenger.setPos(cart.position());
            }
            assertMounted(cart, passenger);
            assertTower(passenger);
            passenger.disassemble();
            helper.assertTrue(passenger.isRemoved() && cart.isAlive() && cart.getPassengers().isEmpty()
                && BlockPos.betweenClosedStream(low.above(), low.above(3)).allMatch(p -> level.getBlockState(p).is(Blocks.STONE))
                && level.getBlockEntity(low.above(4)) instanceof BarrelBlockEntity barrel && barrel.countItem(Items.IRON_INGOT) == 17
                && level.getEntitiesOfClass(ItemEntity.class, region).isEmpty(), "Legal retry did not restore all tower cargo");
            cart.discard();
            ((BarrelBlockEntity) level.getBlockEntity(low.above(4))).clearContent();
            level.getEntitiesOfClass(SuperGlueEntity.class, region).forEach(SuperGlueEntity::discard);
            for (int y = 4; y >= 1; y--) level.setBlockAndUpdate(low.above(y), Blocks.AIR.defaultBlockState());
            for (var pos : List.of(high, low)) {
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(pos.below(), Blocks.AIR.defaultBlockState());
            }
        }

        private void station(AbstractMinecart cart, Direction direction) {
            // Replace the station, not just its facing: the first attempt starts an eight-tick cooldown.
            level.setBlockAndUpdate(rail, Blocks.RAIL.defaultBlockState());
            var target = AllBlocks.CART_ASSEMBLER.getDefaultState()
                .setValue(CartAssemblerBlock.RAIL_SHAPE, RailShape.NORTH_SOUTH)
                .setValue(CartAssemblerBlock.BACKWARDS, direction == Direction.SOUTH);
            level.setBlockAndUpdate(rail, target);
            level.setBlock(rail, target, Block.UPDATE_CLIENTS);
            var machine = (CartAssemblerBlockEntity) level.getBlockEntity(rail);
            helper.assertTrue(machine != null && CartAssemblerBlock.getHorizontalDirection(machine.getBlockState()) == direction
                && CartAssemblerBlock.getActionForCart(machine.getBlockState(), cart).shouldDisassemble(),
                "Expected an active disassembly station facing " + direction);
            machine.tryAssemble(cart);
        }

        private void assertPartialWater(OrientedContraptionEntity passenger) {
            var c = passenger.getContraption();
            var storages = c.getStorage().getFluids().storages;
            var tank = storages.get(BARREL);
            helper.assertTrue(c.getBlocks().size() == 4 && !c.getBlocks().containsKey(BARREL.east().south())
                && storages.size() == 1 && tank != null && tank.getFluidInTank(0).getFluid() == Fluids.WATER
                && tank.getFluidInTank(0).getAmount() == 5500, "L-shaped tank lost its live water");
        }

        private void partialTankStationRetry() throws IOException {
            // Capture a real linked L before it reforms, not three separate tanks or edited NBT.
            var first = fourTanks(7500);
            var base = rail.offset(2, 0, 2);
            var start = base.above();
            var corner = start.east().south();
            level.setBlockAndUpdate(corner, Blocks.BEDROCK.defaultBlockState());
            var original = pair(first, Type.RIDEABLE);
            original.setPos(base.getX() + .5, base.getY(), base.getZ() + .5);
            first.setPos(original.position());
            original.ejectPassengers();
            original.discard();
            helper.assertTrue(first.isRemoved() && level.getBlockState(corner).is(Blocks.BEDROCK), "Missing corner collision");
            var root = (FluidTankBlockEntity) level.getBlockEntity(start);
            for (var pos : List.of(start, start.east(), start.south())) {
                var part = (FluidTankBlockEntity) level.getBlockEntity(pos);
                part.tick();
                helper.assertTrue(part.getControllerBE() == root && part.isController() == pos.equals(start)
                    && root.getWidth() == 2 && root.getHeight() == 1, "Source tanks are not linked: " + pos);
            }
            var partial = assemble(base, 4);
            var cart = pair(partial, Type.RIDEABLE);
            var live = partial.getContraption().getStorage().getFluids().storages.get(BARREL);
            helper.assertTrue(live.getFluidInTank(0).getAmount() == 7500
                && live.drain(2000, FluidAction.EXECUTE).getAmount() == 2000, "Expected 2000 mB drained in motion");
            assertPartialWater(partial);
            player.setYRot(Direction.NORTH.toYRot());
            var restored = redeploy(cart);
            helper.assertTrue(restored.getInitialOrientation() == Direction.NORTH && Direction.fromYRot(restored.yaw) == Direction.NORTH,
                "Expected an unrotated, cold UUID placement");
            assertPartialWater(restored);
            var vehicle = (AbstractMinecart) restored.getVehicle();
            station(vehicle, Direction.SOUTH);
            assertMounted(vehicle, restored);
            assertPartialWater(restored);
            helper.assertTrue(placedPair() == restored && BlockPos.betweenClosedStream(rail.offset(-1, 1, -1), rail.offset(1, 1, 1))
                .allMatch(level::isEmptyBlock), "Unsafe station placed part of the tank");
            station(vehicle, Direction.NORTH);
            helper.assertTrue(restored.isRemoved() && vehicle.isAlive() && vehicle.getPassengers().isEmpty()
                && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "Original orientation did not disassemble cleanly");
            var origin = rail.above();
            var controller = (FluidTankBlockEntity) level.getBlockEntity(origin);
            for (var pos : List.of(origin, origin.east(), origin.south())) {
                var part = (FluidTankBlockEntity) level.getBlockEntity(pos);
                part.tick();
                part.tick();
                var fluid = part.getTankInventory().getFluid();
                helper.assertTrue(part.getControllerBE() == controller && part.isController() == pos.equals(origin)
                    && (pos.equals(origin) ? fluid.getFluid() == Fluids.WATER && fluid.getAmount() == 5500 : fluid.isEmpty())
                    && part.getCapability(ForgeCapabilities.FLUID_HANDLER).resolve()
                        .map(h -> h.getFluidInTank(0).getAmount()).orElse(-1) == 5500,
                    "Original orientation did not restore the linked live tank at " + pos);
            }
            helper.assertTrue(level.isEmptyBlock(origin.east().south()), "Retry created an extra tank");
            vehicle.discard();
        }

        private void missingMultiblockPart() throws IOException {
            rejectRecord(fourTanks(1000), data -> {
                var group = data.getList("CapturedMultiblocks", Tag.TAG_COMPOUND).getCompound(0);
                var parts = group.getList("Parts", Tag.TAG_COMPOUND);
                helper.assertTrue(parts.size() == 4, "Expected four captured tank parts");
                parts.set(0, NbtUtils.writeBlockPos(TANK)); // No tank on the second layer.
            });
        }

        private void rotatedBearingTank(int initial, int expected) throws IOException {
            assemblerAt(rail);
            level.setBlockAndUpdate(rail.above(), AllBlocks.MECHANICAL_BEARING.getDefaultState()
                .setValue(BlockStateProperties.FACING, Direction.EAST));
            var first = rail.above().east();
            var last = first.east().south();
            for (var pos : BlockPos.betweenClosed(first, last)) {
                level.setBlockAndUpdate(pos.immutable(), AllBlocks.FLUID_TANK.getDefaultState());
            }
            var controller = (FluidTankBlockEntity) level.getBlockEntity(first);
            ConnectivityHandler.formMulti(controller);
            helper.assertTrue(controller.isController() && controller.getWidth() == 2 && controller.getHeight() == 1,
                "Horizontal bearing did not form a 2x2 tank");
            controller.getTankInventory().setFluid(new FluidStack(Fluids.WATER, initial));
            helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level, new AABB(first).minmax(new AABB(last)))),
                "Could not glue the bearing tank");
            var parent = assemble(rail, 2);
            level.setBlockAndUpdate(rail, Blocks.RAIL.defaultBlockState());
            var cart = pair(parent, Type.RIDEABLE);
            parent.tick();
            helper.assertTrue(parent.getFirstPassenger() instanceof OrientedContraptionEntity,
                "Horizontal bearing did not attach a stabilized child");
            var child = (OrientedContraptionEntity) parent.getFirstPassenger();
            var fluids = child.getContraption().getStorage().getFluids().storages;
            var live = fluids.get(BlockPos.ZERO);
            helper.assertTrue(!(child.getContraption() instanceof MountedContraption)
                && child.getContraption().getBlocks().size() == 4 && fluids.size() == 1
                && live != null && live.getFluidInTank(0).getAmount() == initial, "Wrong bearing tank snapshot");
            int delta = expected - initial;
            int changed = delta > 0 ? live.fill(new FluidStack(Fluids.WATER, delta), FluidAction.EXECUTE)
                : live.drain(-delta, FluidAction.EXECUTE).getAmount();
            helper.assertTrue(changed == Math.abs(delta) && live.getFluidInTank(0).getAmount() == expected,
                "Could not change the mounted child tank");
            parent.startAtYaw(parent.getInitialYaw() + 180);
            child.tick();
            helper.assertTrue(Math.abs((child.yaw - child.getInitialYaw()) % 360) == 180 && LandingChecks.safe(parent),
                "Expected a safe half-turn of the horizontal bearing child");
            parent.disassemble();
            helper.assertTrue(parent.isRemoved() && child.isRemoved() && cart.isAlive() && cart.getPassengers().isEmpty(),
                "Bearing tank disassembly left a mounted entity");
            int parts = 0;
            int controllers = 0;
            int total = 0;
            StringBuilder tankStates = new StringBuilder();
            BlockPos fixtureTank = helper.absolutePos(new BlockPos(5, 3, 1));
            for (var pos : BlockPos.betweenClosed(rail.offset(-4, 1, -4), rail.offset(4, 1, 4))) {
                if (pos.equals(fixtureTank)) {
                    continue;
                }
                if (!(level.getBlockEntity(pos) instanceof FluidTankBlockEntity part)) {
                    continue;
                }
                parts++;
                var fluid = part.getTankInventory().getFluid();
                if (part.isController()) {
                    controllers++;
                } else {
                    helper.assertTrue(fluid.isEmpty(), "Non-controller retained " + fluid.getAmount() + " mB at " + pos);
                }
                helper.assertTrue(fluid.isEmpty() || fluid.getFluid() == Fluids.WATER, "Unexpected bearing tank fluid at " + pos);
                total += fluid.getAmount();
                if (!tankStates.isEmpty()) {
                    tankStates.append(", ");
                }
                tankStates.append(pos).append(part.isController() ? " controller=" : " part=").append(fluid.getAmount());
            }
            helper.assertTrue(parts == 4 && controllers == 1 && total == expected,
                "Bearing tank half-turn restored " + parts + " parts, " + controllers + " controllers and " + total
                    + " mB (expected 4, 1 and " + expected + "; prior snapshot " + initial + " mB): " + tankStates);
            helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(rail).inflate(4)).isEmpty(),
                "Bearing tank dropped an item");
            cart.discard();
        }

        private void rotatedTank(int turn, int initial, int expected) throws IOException {
            var source = fourTanks(initial);
            var cart = pair(source, Type.RIDEABLE);
            var live = source.getContraption().getStorage().getFluids().storages.get(BARREL);
            helper.assertTrue(live.getFluidInTank(0).getAmount() == initial, "Wrong mounted tank snapshot");
            int delta = expected - initial;
            int changed = delta > 0 ? live.fill(new FluidStack(Fluids.WATER, delta), FluidAction.EXECUTE)
                : live.drain(-delta, FluidAction.EXECUTE).getAmount();
            helper.assertTrue(changed == Math.abs(delta) && live.getFluidInTank(0).getAmount() == expected,
                "Could not change mounted tank contents");
            var restored = redeploy(cart);
            var mounted = restored.getContraption().getStorage().getFluids().storages.get(BARREL);
            helper.assertTrue(mounted.getFluidInTank(0).getAmount() == expected, "UUID round-trip changed the live amount");
            restored.saveWithoutId(new CompoundTag());
            restored.startAtYaw(restored.getInitialYaw() + turn);
            restored.disassemble();

            int parts = 0, controllers = 0, total = 0;
            for (BlockPos pos : BlockPos.betweenClosed(rail.offset(-1, 1, -1), rail.offset(1, 1, 1))) {
                if (level.getBlockEntity(pos) instanceof FluidTankBlockEntity tank) {
                    parts++;
                    if (tank.isController()) {
                        controllers++;
                    }
                    var fluid = tank.getTankInventory().getFluid();
                    helper.assertTrue(fluid.isEmpty() || fluid.getFluid() == Fluids.WATER, "Unexpected fluid after rotation");
                    total += fluid.getAmount();
                }
            }
            helper.assertTrue(parts == 4 && controllers == 1, "Rotation did not restore four tanks and one controller");
            helper.assertTrue(total == expected, "After " + turn + " degrees: expected " + expected + " mB, got " + total
                + " mB (assembly snapshot " + initial + " mB)");
        }

        private void potion(boolean drain, boolean directRecord) throws IOException {
            var live = assembly.getContraption().getStorage().getFluids().storages.get(TANK);
            FluidStack potion = PotionFluid.of(250, Potions.HEALING, PotionFluid.BottleType.REGULAR);
            helper.assertTrue(live.drain(1250, FluidAction.EXECUTE).getAmount() == 1250
                && live.fill(potion.copy(), FluidAction.EXECUTE) == 250, "Could not load healing potion");
            if (drain) {
                helper.assertTrue(live.drain(250, FluidAction.EXECUTE).isFluidStackIdentical(potion)
                    && live.getFluidInTank(0).isEmpty(), "Could not empty the potion tank");
            }

            OrientedContraptionEntity restored;
            if (directRecord) {
                // Old records can contain a tagged empty stack, even if a new writer normalizes it.
                restored = place(writeRecord(data -> {
                    CompoundTag fluid = fluidData(data);
                    helper.assertTrue("minecraft:empty".equals(fluid.getString("FluidName")) && fluid.getInt("Amount") == 0
                        && potion.getTag().equals(fluid.getCompound("Tag")), "Fixture lacks the stale potion tag");
                }));
            } else {
                restored = redeploy(pair(assembly, Type.RIDEABLE));
            }
            var mounted = restored.getContraption().getStorage().getFluids().storages.get(TANK).getFluidInTank(0);
            helper.assertTrue(drain ? mounted.isEmpty() : mounted.isFluidStackIdentical(potion), "Mounted potion changed");
            restored.disassemble();
            var tank = (FluidTankBlockEntity) level.getBlockEntity(rail.above(2));
            FluidStack actual = tank.getTankInventory().getFluid();
            helper.assertTrue(drain ? actual.isEmpty() : actual.isFluidStackIdentical(potion), "Disassembled potion changed");
            helper.assertTrue(level.getBlockEntity(rail.above()) instanceof BarrelBlockEntity barrel && diamonds(barrel.getItem(0))
                && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "Potion round-trip changed the other cargo");
        }

        private void lostOnWrite(String kind) throws IOException {
            ItemStack inline = MinecartContraptionItem.create(Type.RIDEABLE, assembly);
            CompoundTag data = inline.getTag().getCompound("Contraption");
            helper.assertTrue(!data.getList(kind, Tag.TAG_COMPOUND).isEmpty(), "Missing source storage: " + kind);
            data.remove(kind);
            long before = recordCount();
            ItemStack result = CartPayloads.externalize(inline, assembly);
            helper.assertTrue(result.isEmpty() && !CartItemData.hasReference(inline) && recordCount() == before,
                "Published a payload missing live " + kind);
            assertStorage(assembly.getContraption());
        }

        // Write directly under a fresh UUID: read rejection must not depend on a broken production writer.
        private ItemStack writeRecord(Consumer<CompoundTag> edit) throws IOException {
            return writeRecord(assembly, edit);
        }

        private ItemStack writeRecord(OrientedContraptionEntity source, Consumer<CompoundTag> edit) throws IOException {
            ItemStack stack = MinecartContraptionItem.create(Type.RIDEABLE, source);
            CompoundTag data = stack.getTag().getCompound("Contraption");
            edit.accept(data);
            UUID id = UUID.randomUUID();
            try (var stream = Files.newOutputStream(records.resolve(id + ".nbt"), StandardOpenOption.CREATE_NEW)) {
                NbtIo.writeCompressed(data, stream);
            }
            stack.getTag().remove("Contraption");
            stack.getTag().putUUID("cart_vault", id);
            helper.assertTrue(CartItemData.hasReference(stack), "Fixture did not make a reference");
            return stack;
        }

        private void rejectRecord(Consumer<CompoundTag> corrupt) throws IOException {
            rejectRecord(assembly, corrupt);
        }

        private void rejectRecord(OrientedContraptionEntity source, Consumer<CompoundTag> corrupt) throws IOException {
            ItemStack stack = writeRecord(source, data -> {
                CompoundTag original = data.copy();
                corrupt.accept(data);
                helper.assertTrue(!original.equals(data), "Fixture did not modify the record");
            });
            assertRejected(stack);
        }

        private void semanticRetry() throws IOException {
            var valid = new CompoundTag();
            ItemStack stack = writeRecord(data -> {
                valid.merge(data);
                data.remove("items"); // Valid GZIP and NBT, but the barrel cannot be restored.
            });
            CartStore.closeServer(level.getServer());
            assertRejected(stack);
            // Repair this fixture's own UUID, without evicting the cache between attempts.
            Path file = records.resolve(CartItemData.referenceId(stack) + ".nbt");
            try (var stream = Files.newOutputStream(file, StandardOpenOption.TRUNCATE_EXISTING)) {
                NbtIo.writeCompressed(valid, stream);
            }
            placeAndDisassemble(stack, "");
        }

        private void rejectJoin(Source source, Interrupt interrupt) {
            ItemStack stack = source == Source.INLINE ? MinecartContraptionItem.create(Type.RIDEABLE, assembly) : wrench(true);
            BlockPos pos = rail.west();
            if (source == Source.DISPENSER) {
                level.setBlockAndUpdate(pos, Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.EAST));
                stack.setCount(2);
                ((DispenserBlockEntity) level.getBlockEntity(pos)).setItem(8, stack);
            } else {
                player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            }
            ItemStack expected = stack.copy();
            var dispenser = source == Source.DISPENSER ? (DispenserBlockEntity) level.getBlockEntity(pos) : null;
            boolean moved = interrupt == Interrupt.MOVE_STACK;
            Runnable pulse = () -> level.getBlockState(pos).tick(level, pos, level.getRandom());
            List<BlockState> before = nearbyBlocks();
            AtomicInteger attempts = new AtomicInteger();
            Consumer<EntityJoinLevelEvent> reject = event -> {
                if (event.getLevel() != level || !(event.getEntity() instanceof OrientedContraptionEntity passenger)
                    || !passenger.blockPosition().equals(rail)) {
                    return;
                }
                if (interrupt == Interrupt.REMOVE_CART) {
                    passenger.getVehicle().discard(); // A live stopRiding() here used to disassemble before cancellation.
                }
                attempts.incrementAndGet();
                if (interrupt == Interrupt.THROW) {
                    throw new IllegalStateException("Injected assembly join failure");
                }
                if (moved) {
                    // A copy in the new slot is deliberate: shrinking the old Java object must not commit placement.
                    if (dispenser == null) {
                        player.setItemInHand(InteractionHand.OFF_HAND, player.getMainHandItem().copy());
                        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    } else {
                        dispenser.setItem(0, dispenser.getItem(8).copy());
                        dispenser.setItem(8, ItemStack.EMPTY);
                    }
                } else {
                    event.setCanceled(true);
                }
            };
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityJoinLevelEvent.class, reject);
            try {
                if (dispenser == null) {
                    helper.assertTrue(useHand(player, InteractionHand.MAIN_HAND, rail) == InteractionResult.FAIL,
                        "Interrupted placement reported success");
                } else {
                    pulse.run();
                }
            } finally {
                MinecraftForge.EVENT_BUS.unregister(reject);
            }
            helper.assertTrue(attempts.get() == 1, "Assembly join gate did not fire exactly once");
            assertWorldUnchanged(before);

            // Retry the same source without the listener. A committed, live dismount must still put the cargo back.
            if (dispenser == null) {
                InteractionHand hand = moved ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
                helper.assertTrue(ItemStack.matches(expected, player.getItemInHand(hand))
                    && (moved ? player.getMainHandItem() : player.getOffhandItem()).isEmpty(), "Interrupted use changed a hand");
                helper.assertTrue(useHand(player, hand, rail) == InteractionResult.SUCCESS && player.getItemInHand(hand).isEmpty(),
                    "Could not retry the retained item");
            } else {
                int slot = moved ? 0 : 8;
                helper.assertTrue(level.getBlockEntity(pos) == dispenser && ItemStack.matches(expected, dispenser.getItem(slot))
                    && dispenser.getItem(8 - slot).isEmpty(), "Interrupted pulse overwrote the dispenser inventory");
                pulse.run();
                expected.shrink(1);
                helper.assertTrue(ItemStack.matches(expected, dispenser.getItem(slot)), "Retry did not dispense exactly one");
            }
            OrientedContraptionEntity restored = placedPair();
            assertStorage(restored.getContraption());
            restored.stopRiding();
            assertDisassembledCargo();
        }

        private void sourceChangedLeaveCleanupRetry() {
            ItemStack reference = wrench(true);
            player.setItemInHand(InteractionHand.MAIN_HAND, reference);
            AtomicInteger joined = new AtomicInteger();
            AtomicInteger leaveAttempts = new AtomicInteger();
            Consumer<EntityJoinLevelEvent> moveSource = event -> {
                if (event.getLevel() == level && event.getEntity() instanceof OrientedContraptionEntity assembly
                    && assembly.blockPosition().equals(rail)) {
                    joined.incrementAndGet();
                    player.setItemInHand(InteractionHand.OFF_HAND, reference.copy());
                    player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                }
            };
            Consumer<EntityLeaveLevelEvent> interruptCleanup = event -> {
                if (event.getEntity() instanceof OrientedContraptionEntity assembly && assembly.blockPosition().equals(rail)
                    && leaveAttempts.incrementAndGet() == 1) {
                    throw new IllegalStateException("Injected placement rollback leave failure");
                }
            };
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityJoinLevelEvent.class, moveSource);
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityLeaveLevelEvent.class, interruptCleanup);
            try {
                helper.assertTrue(useHand(player, InteractionHand.MAIN_HAND, rail) == InteractionResult.FAIL,
                    "Source change during join did not refuse placement");
            } finally {
                MinecraftForge.EVENT_BUS.unregister(moveSource);
                MinecraftForge.EVENT_BUS.unregister(interruptCleanup);
            }
            helper.assertTrue(joined.get() == 1 && leaveAttempts.get() == 2
                && level.getEntitiesOfClass(AbstractMinecart.class, area).isEmpty()
                && level.getEntitiesOfClass(OrientedContraptionEntity.class, area).isEmpty()
                && player.getMainHandItem().isEmpty() && ItemStack.matches(reference, player.getOffhandItem()),
                "Placement rollback failed to retry cleanup or preserve the moved reference");
            helper.assertTrue(useHand(player, InteractionHand.OFF_HAND, rail) == InteractionResult.SUCCESS
                && player.getOffhandItem().isEmpty(), "Retained reference could not retry after cleanup");
            assertStorage(placedPair().getContraption());
        }

        private void offhandPlacement() {
            ItemStack reference = wrench(true);
            ItemStack main = new ItemStack(Items.IRON_INGOT, 9);
            player.setItemInHand(InteractionHand.MAIN_HAND, main.copy());
            player.setItemInHand(InteractionHand.OFF_HAND, reference.copyWithCount(2));
            helper.assertTrue(useHand(player, InteractionHand.OFF_HAND, rail) == InteractionResult.SUCCESS
                && ItemStack.matches(main, player.getMainHandItem()) && ItemStack.matches(reference, player.getOffhandItem()),
                "Offhand placement did not consume exactly one reference from the correct slot");
            assertStorage(placedPair().getContraption());
        }

        private void assertRejected(ItemStack stack) {
            ItemStack original = stack.copy();
            List<BlockState> before = nearbyBlocks();
            helper.assertTrue(use(player, stack, rail) == InteractionResult.FAIL, "Invalid placement reported success");
            helper.assertTrue(ItemStack.matches(original, player.getMainHandItem()), "Placement changed the held item");
            assertWorldUnchanged(before);
        }

        private void assertWorldUnchanged(List<BlockState> before) {
            helper.assertTrue(level.getEntitiesOfClass(AbstractMinecart.class, area).isEmpty()
                && level.getEntitiesOfClass(OrientedContraptionEntity.class, area).isEmpty()
                && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "Rejected placement left entities");
            helper.assertTrue(before.equals(nearbyBlocks()) && level.getBlockEntity(rail.above()) == null
                && level.getBlockEntity(rail.above(2)) == null, "Rejected placement changed the rail or disassembled blocks");
        }

        private List<BlockState> nearbyBlocks() {
            return BlockPos.betweenClosedStream(rail.offset(-1, -1, -1), rail.offset(1, 3, 1))
                .map(pos -> level.getBlockState(pos)).toList();
        }
    }

    private static class TestContraption extends MountedContraption {
        Runnable onFirstStop;

        @Override
        public void stop(net.minecraft.world.level.Level level) {
            if (onFirstStop != null) {
                Runnable callback = onFirstStop;
                onFirstStop = null;
                callback.run();
            }
            super.stop(level);
        }

        private TestContraption() {
            anchor = BlockPos.ZERO;
            bounds = new AABB(BlockPos.ZERO);
            getBlocks().put(BlockPos.ZERO, new StructureBlockInfo(BlockPos.ZERO, Blocks.OAK_PLANKS.defaultBlockState(), null));
        }

        private TestContraption(GameTestHelper helper) {
            // addBlock derives local positions from the world anchor and registers movement behaviours.
            anchor = helper.absolutePos(new BlockPos(5, 1, 1));
            bounds = new AABB(0, 0, 0, 1, 3, 1);
            Block anchorBlock = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("create", "minecart_anchor"));
            getBlocks().put(BlockPos.ZERO, new StructureBlockInfo(BlockPos.ZERO, anchorBlock.defaultBlockState(), null));
            mount(helper, Fixture.BARREL, Blocks.BARREL);
            mount(helper, Fixture.TANK, BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("create", "fluid_tank")));
            startMoving(helper.getLevel());
        }

        private void mount(GameTestHelper helper, BlockPos local, Block block) {
            ServerLevel level = helper.getLevel();
            BlockPos global = anchor.offset(local);
            level.setBlockAndUpdate(global, block.defaultBlockState());
            helper.assertTrue(level.getBlockEntity(global) != null, "Missing source block entity: " + block);
            addBlock(level, global, capture(level, global));
        }
    }

    private static final class ThrowingStopContraption extends TestContraption {
        private int stops;
        private int removals;

        @Override
        public void onEntityRemoved(com.simibubi.create.content.contraptions.AbstractContraptionEntity entity) {
            removals++;
            super.onEntityRemoved(entity);
        }

        @Override
        public void stop(net.minecraft.world.level.Level level) {
            stops++;
            if (stops > 1) {
                throw new IllegalStateException("Injected persistent contraption stop failure");
            }
            super.stop(level);
        }
    }
}
