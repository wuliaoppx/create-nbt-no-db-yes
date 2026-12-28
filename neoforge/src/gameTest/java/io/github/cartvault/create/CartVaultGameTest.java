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
import com.simibubi.create.AllDataComponents;
import com.simibubi.create.api.connectivity.ConnectivityHandler;
import com.simibubi.create.content.contraptions.AssemblyException;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.contraptions.actors.contraptionControls.ContraptionControlsBlockEntity;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import com.simibubi.create.content.contraptions.minecart.CouplingHandler;
import com.simibubi.create.content.contraptions.minecart.capability.CapabilityMinecartController;
import com.simibubi.create.content.contraptions.mounted.CartAssemblerBlock;
import com.simibubi.create.content.contraptions.mounted.CartAssemblerBlockEntity;
import com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem;
import com.simibubi.create.content.contraptions.mounted.MountedContraption;
import com.simibubi.create.content.contraptions.actors.roller.RollerMovementBehaviour;
import com.simibubi.create.content.contraptions.actors.psi.PortableStorageInterfaceBlock;
import com.simibubi.create.content.contraptions.actors.psi.PortableStorageInterfaceBlockEntity;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.equipment.toolbox.ToolboxInventory;
import com.simibubi.create.content.fluids.tank.FluidTankBlockEntity;
import com.simibubi.create.content.kinetics.crafter.RecipeGridHandler;
import com.simibubi.create.content.kinetics.crafter.RecipeGridHandler.GroupedItems;
import com.simibubi.create.infrastructure.config.AllConfigs;

import com.simibubi.create.content.kinetics.deployer.DeployerBlockEntity;
import com.simibubi.create.content.kinetics.deployer.DeployerFakePlayer;
import io.github.cartvault.storage.CartStore;
import net.createmod.catnip.math.Pointing;
import net.createmod.catnip.nbt.NBTHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.AbstractMinecart.Type;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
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
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.ItemStackHandler;

@GameTestHolder("cart_vault")
@PrefixGameTestTemplate(false)
public final class CartVaultGameTest {
    private CartVaultGameTest() {
    }

    @GameTest(template = "game_test", timeoutTicks = 100)
    public static void pickupAndPlacement(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos rail = new BlockPos(2, 2, 2);
        BlockPos dispenserRail = new BlockPos(5, 2, 5);
        BlockPos dispenserPos = dispenserRail.west();
        helper.setBlock(rail.below(), Blocks.STONE);
        helper.setBlock(rail, Blocks.RAIL);
        helper.setBlock(dispenserRail.below(), Blocks.STONE);
        helper.setBlock(dispenserRail, Blocks.RAIL);
        helper.setBlock(dispenserPos, Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.EAST));

        MountedContraption mounted = new TestContraption();
        OrientedContraptionEntity assembly = OrientedContraptionEntity.create(level, mounted, Direction.NORTH);
        BlockPos absoluteRail = helper.absolutePos(rail);
        AbstractMinecart cart = AbstractMinecart.createMinecart(level, absoluteRail.getX() + 0.5, absoluteRail.getY(),
            absoluteRail.getZ() + 0.5, Type.RIDEABLE, ItemStack.EMPTY, null);
        cart.setCustomName(Component.literal("Create:NBT No！DB Yes！ test"));
        helper.assertTrue(level.addFreshEntity(cart), "Could not spawn initial minecart");
        helper.assertTrue(assembly.startRiding(cart), "Could not mount the fixture");
        assembly.setPos(cart.position());
        helper.assertTrue(level.addFreshEntity(assembly), "Could not spawn the involved contraption");
        ItemStack legacy = MinecartContraptionItem.create(Type.RIDEABLE, assembly);

        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        player.setItemInHand(InteractionHand.MAIN_HAND,
            BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("create", "wrench")).getDefaultInstance());
        PlayerInteractEvent.EntityInteract pickup = new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, cart);
        MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(pickup);
        helper.assertTrue(pickup.isCanceled() && cart.isRemoved(), "Wrench pickup did not complete");
        ItemStack reference = player.getInventory().items.stream().filter(stack -> stack.is(legacy.getItem()))
            .findFirst().orElseThrow();
        helper.assertTrue(CartItemData.hasReference(reference), "Pickup did not write a UUID");
        helper.assertFalse(reference.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA), "Pickup kept inline data");
        helper.assertTrue(
            reference.save(level.registryAccess()).toString().length() < legacy.save(level.registryAccess()).toString().length(),
            "Reference item serialized larger than the inline fixture");

        ItemStack missing = reference.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, missing, data -> data.putUUID("cart_vault", UUID.randomUUID()));
        helper.assertTrue(use(player, missing, absoluteRail) == InteractionResult.FAIL, "Missing record placed a cart");
        helper.assertFalse(missing.isEmpty(), "Missing record consumed the item");
        helper.assertTrue(helper.getEntities(EntityType.MINECART).isEmpty(), "Missing record spawned a bare cart");

        Consumer<EntityJoinLevelEvent> rejectAssembly = event -> {
            if (event.getLevel() == level && event.getEntity() instanceof OrientedContraptionEntity) {
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, rejectAssembly);
        try {
            helper.assertTrue(use(player, reference, absoluteRail) == InteractionResult.FAIL && !reference.isEmpty(),
                "Rejected contraption did not keep the reference");
            helper.assertTrue(helper.getEntities(EntityType.MINECART).isEmpty(), "Rejected contraption left a cart");
            helper.assertBlockPresent(Blocks.RAIL, rail);
        } finally {
            NeoForge.EVENT_BUS.unregister(rejectAssembly);
        }

        ItemStack dispenserStack = reference.copy();
        helper.assertTrue(use(player, reference, absoluteRail) == InteractionResult.SUCCESS && reference.isEmpty(),
            "Reference did not place by hand");
        AbstractMinecart deployed = helper.getEntities(EntityType.MINECART, rail, 1).getFirst();
        helper.assertTrue(deployed.getFirstPassenger() instanceof OrientedContraptionEntity restored
            && restored.getContraption().getBlocks().get(BlockPos.ZERO).state().is(Blocks.OAK_PLANKS), "Blocks did not round-trip");
        helper.assertTrue(deployed.getCustomName().getString().equals("Create:NBT No！DB Yes！ test"), "Custom name was lost");

        helper.assertTrue(use(player, legacy, absoluteRail) == InteractionResult.SUCCESS && legacy.isEmpty(),
            "Legacy inline item did not place");

        DispenserBlockEntity dispenser = helper.getBlockEntity(dispenserPos);
        dispenser.setItem(0, dispenserStack);
        helper.setBlock(dispenserPos.west(), Blocks.REDSTONE_BLOCK);
        helper.succeedWhen(() -> {
            helper.assertTrue(dispenser.getItem(0).isEmpty(), "Dispenser did not consume the reference");
            helper.assertTrue(helper.getEntities(EntityType.MINECART, dispenserRail, 1).stream()
                .anyMatch(entity -> entity.getFirstPassenger() instanceof OrientedContraptionEntity),
                "Dispenser did not attach the restored contraption");
        });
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
            test("unknownfluid", f -> f.rejectRecord(data -> fluidData(data).putString("id", "removed:water"))),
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
            test("nestedbearingheightreject", Fixture::nestedBearingHeightReject),
            test("unsafebearingchildremoval", Fixture::unsafeBearingChildRemovalKeepsTree),
            test("nestedbearingtankshrink", Fixture::nestedBearingTankShrink),
            test("nestedbearingeastlanding", Fixture::nestedBearingEastLanding),
            test("emptybearing", f -> f.bearing(false)),
            test("furnacefuel", Fixture::furnaceFuel),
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
                held.putInt("count", 1);
                data.getList("Actors", Tag.TAG_COMPOUND).getCompound(0).getCompound("Data").put("HeldItem", held);
            })),
            test("drillcontrol", f -> f.actorControl(AllBlocks.MECHANICAL_DRILL.get())),
            test("rollercontrol", f -> f.actorControl(AllBlocks.MECHANICAL_ROLLER.get())),
            test("rollerrealfillcoldresume", Fixture::rollerRealFillColdResume),
            test("rollergravelcoldresume", Fixture::rollerGravelColdResume),
            test("drillgravelcoldresume", Fixture::drillGravelColdResume),
            test("drillcooldownresume", Fixture::drillCooldownResume),
            test("malformedbreakerwaittype", f -> f.rejectRecord(f.actor(AllBlocks.MECHANICAL_DRILL.get()), data -> {
                var actorData = data.getList("Actors", Tag.TAG_COMPOUND).getCompound(0).getCompound("Data");
                actorData.putString("WaitingTicks", "10");
                actorData.put("LastPos", NbtUtils.writeBlockPos(BlockPos.ZERO));
            })),
            test("malformedbreakerlastpos", f -> f.rejectRecord(f.actor(AllBlocks.MECHANICAL_DRILL.get()), data -> {
                var actorData = data.getList("Actors", Tag.TAG_COMPOUND).getCompound(0).getCompound("Data");
                actorData.putInt("WaitingTicks", 10);
                actorData.remove("LastPos");
            })),
            test("psicoldreplay", Fixture::psiColdReadReplay),
            test("psifluidstalehandler", Fixture::psiFluidStaleHandler),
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
            test("packagerstone", f -> f.box("packagerstone")),
            test("directtoolbox", f -> f.box("directtoolbox")),
            test("packagertoolbox", f -> f.box("packagertoolbox")),
            test("filtertoolbox", f -> f.box("filtertoolbox")),
            test("sandrelease", f -> f.sand("sandrelease", GameType.SURVIVAL, false)),
            test("sandswitchsurvival", f -> f.sand("sandswitchsurvival", GameType.SURVIVAL, true)),
            test("sandswitchcreative", f -> f.sand("sandswitchcreative", GameType.CREATIVE, true)),
            test("nesteditemguards", Fixture::nestedItemGuards),
            test("nestedcontainercold", Fixture::nestedContainerCold),
            test("mechanicalmap", Fixture::mechanicalMap),
            test("guardpartialtank180", Fixture::guardPartialTank180),
            test("guardmixedvault180", Fixture::guardMixedVault180),
            test("guardshrinkdirect", Fixture::guardShrinkDirect),
            test("heightlegalbarrel", Fixture::heightLegalBarrel),
            test("heightuuidreject", Fixture::heightUuidReject),
            test("heightdirectrecover", Fixture::heightDirectRecover),
            test("couplingwrenchprimaryguard", fixture -> fixture.couplingWrenchGuard(true)),
            test("couplingwrenchsecondaryguard", fixture -> fixture.couplingWrenchGuard(false)),
            test("unsafecartdiscardkeepspair", f -> f.unsafeCartRemovalKeepsPair(AbstractMinecart::discard)),
            test("unsafecartkillkeepspair", f -> f.unsafeCartRemovalKeepsPair(AbstractMinecart::kill)),
            test("unsafecarthitkeepspair", Fixture::unsafeCartHitKeepsPair),
            test("unsafechestcartkeepscontents", Fixture::unsafeChestCartKeepsContents),
            test("unsafeassemblydiscardkeepspair", f -> f.unsafeAssemblyRemovalKeepsPair(OrientedContraptionEntity::discard)),
            test("unsafeassemblykillkeepspair", f -> f.unsafeAssemblyRemovalKeepsPair(OrientedContraptionEntity::kill)),
            test("unsafecartpickupsingle", Fixture::unsafeCartPickupSingleReference),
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
            test("safecartdiscarddisassembles", Fixture::safeCartDiscardDisassembles),
            test("safecarthitdisassembles", Fixture::safeCartHitDisassembles),
            test("loadedtoolbox", f -> f.toolbox(false)),
            test("filteredemptytoolbox", f -> f.toolbox(true)),
            test("changedtoolbox", Fixture::changedToolbox));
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
            player = helper.makeMockPlayer(GameType.SURVIVAL);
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
            NeoForge.EVENT_BUS.addListener(ItemTossEvent.class, reject);
            try {
                // Early refusal is valid: no toss event is required.
                wrench(false);
            } finally {
                NeoForge.EVENT_BUS.unregister(reject);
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
                rail.getZ() + 0.5, type, ItemStack.EMPTY, null);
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
            helper.assertTrue(use(player, reference, rail) == InteractionResult.SUCCESS && player.getMainHandItem().isEmpty(),
                "Valid cold record did not place exactly once");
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
            var tank = level.getCapability(Capabilities.FluidHandler.BLOCK, rail.above(2), null);
            helper.assertTrue(tank != null && water(tank.getFluidInTank(0)), "Disassembled tank lost its water");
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
                .put("HeldItem", replacement.saveOptional(level.registryAccess())));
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
            var overflow = NBTHelper.writeItemList(contents, level.registryAccess());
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
            deployer.write(saved, level.registryAccess(), false);
            helper.assertTrue(overflow.equals(saved.get("Overflow")), "Deployer changed its overflow contents");
        }

        private void deployerWorldSave() throws IOException {
            var source = enabledDeployer(true, true);
            var firstWorldSave = source.saveWithoutId(new CompoundTag()).getCompound("Contraption");
            var firstRead = Contraption.fromNBT(level, firstWorldSave.copy(), false);
            var firstEntity = OrientedContraptionEntity.create(level, firstRead, Direction.NORTH);
            var secondWorldSave = firstEntity.saveWithoutId(new CompoundTag()).getCompound("Contraption");
            var expectedHand = new ItemStack(Items.DIAMOND_PICKAXE);
            expectedHand.setDamageValue(82);
            assertRunningDeployerInventory(secondWorldSave, expectedHand);

            var secondRead = Contraption.fromNBT(level, secondWorldSave.copy(), false);
            var secondEntity = OrientedContraptionEntity.create(level, secondRead, Direction.NORTH);
            var thirdWorldSave = secondEntity.saveWithoutId(new CompoundTag()).getCompound("Contraption");
            assertRunningDeployerInventory(thirdWorldSave, expectedHand);
        }

        private void assertRunningDeployerInventory(CompoundTag payload, ItemStack hand) throws IOException {
            var context = Contraption.fromNBT(level, payload.copy(), false).getActorAt(BARREL).getRight();
            MovementBehaviour.REGISTRY.get(context.state).writeExtraData(context);
            helper.assertTrue(context.temporaryData instanceof DeployerFakePlayer,
                "Reloaded running deployer did not initialize its simulated player");
            var fake = (DeployerFakePlayer) context.temporaryData;
            helper.assertTrue(ItemStack.matches(hand, fake.getMainHandItem())
                && ItemStack.matches(new ItemStack(Items.IRON_INGOT, 3), fake.getInventory().getItem(7)),
                "World entity save lost the deployer's hand or secondary inventory slot: hand="
                    + fake.getMainHandItem() + " slot7=" + fake.getInventory().getItem(7));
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

        /** Actual RollerMovementBehaviour fill path, followed by the same cold UUID round-trip. */
        private void rollerRealFillColdResume() throws IOException {
            BlockPos base = rail.offset(2, 0, 2);
            assemblerAt(base);
            BlockPos rollerPos = base.above();
            BlockPos barrelPos = base.above(2);
            level.setBlockAndUpdate(rollerPos, AllBlocks.MECHANICAL_ROLLER.getDefaultState());
            level.setBlockAndUpdate(barrelPos, Blocks.BARREL.defaultBlockState());
            ((BarrelBlockEntity) level.getBlockEntity(barrelPos)).setItem(0, new ItemStack(Items.STONE, 8));
            helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level,
                new AABB(rollerPos).minmax(new AABB(barrelPos)))), "Could not glue roller cargo");
            OrientedContraptionEntity source = assemble(base, 3);
            helper.assertTrue(source.getContraption().getActors().size() == 1, "Real roller actor was not captured");
            var context = source.getContraption().getActors().getFirst().right;
            helper.assertTrue(context.state.getBlock() == AllBlocks.MECHANICAL_ROLLER.get(), "Captured actor is not roller");
            var roller = (RollerMovementBehaviour) MovementBehaviour.REGISTRY.get(context.state.getBlock());
            context.blockEntityData.put("Filter", Items.STONE.getDefaultInstance().saveOptional(level.registryAccess()));
            var cargo = source.getContraption().getStorage().getAllItemStorages().values().stream().findFirst().orElseThrow();
            helper.assertTrue(cargo.getStackInSlot(0).is(Items.STONE), "Mounted barrel did not carry stone");
            AbstractMinecart cart = pair(source, Type.RIDEABLE);
            source.tickActors();
            var facing = context.state.getValue(com.simibubi.create.content.contraptions.actors.roller.RollerBlock.FACING);
            Vec3 step = source.applyRotation(Vec3.atLowerCornerOf(facing.getNormal()), 1).scale(.125);
            Vec3 moved = source.position().add(step);
            source.setPos(moved.x, moved.y, moved.z);
            BlockPos target = rail.offset(0, 0, 3);
            level.setBlockAndUpdate(target, Blocks.AIR.defaultBlockState());
            roller.visitNewPosition(context, target);
            helper.assertTrue(level.getBlockState(target).is(Blocks.STONE), "Roller did not place its mounted stone");
            helper.assertTrue(context.data.getInt("WaitingTicks") == 2 && context.stall
                && context.data.contains("LastPos"), "Real fill did not produce waiting state");

            ItemStack reference = wrench(cart, true);
            CartStore.closeServer(level.getServer());
            OrientedContraptionEntity restored = place(reference);
            var restoredContext = restored.getContraption().getActors().getFirst().right;
            helper.assertTrue(!restoredContext.stall && !restoredContext.data.contains("WaitingTicks")
                && !restoredContext.data.contains("LastPos"), "Cold placement kept transient roller wait state");
            restored.tickActors();
            // Hand placement follows the player's yaw, not necessarily the original cart's yaw.
            var forward = restored.applyRotation(Vec3.atLowerCornerOf(facing.getNormal()), 1).scale(.125);
            Vec3 start = restored.position();
            double distance = 0;
            double motionSqr = 0;
            int activeTicks = 0;
            for (int i = 0; i < 20; i++) {
                Vec3 p = restored.position().add(forward);
                restored.setPos(p.x, p.y, p.z);
                restored.tickActors();
                distance = restored.position().distanceTo(start);
                motionSqr += restoredContext.relativeMotion.lengthSqr();
                if (roller.isActive(restoredContext)) activeTicks++;
            }
            helper.assertTrue(distance > 1 && motionSqr > 0 && activeTicks > 0,
                "Cold roller did not resume: distance=" + distance + " motionSqr=" + motionSqr
                    + " activeTicks=" + activeTicks);
        }

        private void rollerGravelColdResume() throws IOException {
            BlockPos base = rail.offset(2, 0, 2);
            assemblerAt(base);
            BlockPos rollerPos = base.above();
            BlockPos barrelPos = base.above(2);
            level.setBlockAndUpdate(rollerPos, AllBlocks.MECHANICAL_ROLLER.getDefaultState());
            level.setBlockAndUpdate(barrelPos, Blocks.BARREL.defaultBlockState());
            ((BarrelBlockEntity) level.getBlockEntity(barrelPos)).setItem(0, new ItemStack(Items.GRAVEL, 3));
            helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level, new AABB(rollerPos).minmax(new AABB(barrelPos)))),
                "Could not glue roller gravel storage");
            OrientedContraptionEntity source = assemble(base, 3);
            helper.assertTrue(source.getContraption().getActors().size() == 1, "Real gravel roller actor was not captured");
            var context = source.getContraption().getActors().getFirst().right;
            var roller = (RollerMovementBehaviour) MovementBehaviour.REGISTRY.get(context.state);
            context.blockEntityData.put("Filter", Items.GRAVEL.getDefaultInstance().saveOptional(level.registryAccess()));
            AbstractMinecart cart = pair(source, Type.RIDEABLE);
            source.tickActors();
            BlockPos breakingPos = rail.offset(0, 1, 3);
            BlockPos oldPos = rail.offset(0, 0, 3);
            level.setBlockAndUpdate(breakingPos, Blocks.GRAVEL.defaultBlockState());
            context.relativeMotion = new Vec3(1, 0, 0);
            context.data.put("BreakingPos", NbtUtils.writeBlockPos(breakingPos));
            context.data.putInt("Progress", 9);
            context.data.putInt("TicksUntilNextProgress", 0);
            context.stall = true;
            roller.tickBreaker(context);
            helper.assertTrue(level.isEmptyBlock(breakingPos) && context.data.getInt("WaitingTicks") == 10
                && context.data.contains("LastPos") && !context.data.contains("BreakingPos"),
                "Real gravel break did not enter the 10-tick cooldown");

            ItemStack reference = wrench(cart, true);
            CartStore.closeServer(level.getServer());
            OrientedContraptionEntity restored = placeReferenceAt(reference, rail, Direction.NORTH);
            var restoredContext = restored.getContraption().getActors().getFirst().right;
            helper.assertTrue(!restoredContext.stall && !restoredContext.data.contains("WaitingTicks")
                && !restoredContext.data.contains("LastPos"), "Cold gravel roller kept transient cooldown");

            ItemStack inProgress = MinecartContraptionItem.create(Type.RIDEABLE, restored);
            CompoundTag payload = inProgress.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA).copy();
            ListTag actors = payload.getList("Actors", Tag.TAG_COMPOUND);
            helper.assertTrue(actors.size() == 1, "Restored roller actor was missing from preservation fixture");
            CompoundTag actor = actors.getCompound(0);
            CompoundTag actorData = actor.getCompound("Data");
            actorData.put("BreakingPos", NbtUtils.writeBlockPos(breakingPos));
            actorData.putInt("Progress", 4);
            actorData.putInt("TicksUntilNextProgress", 1);
            actorData.putInt("WaitingTicks", 7);
            actorData.put("LastPos", NbtUtils.writeBlockPos(oldPos));
            actor.put("Data", actorData);
            actor.putBoolean("Stall", true);
            inProgress.set(AllDataComponents.MINECRAFT_CONTRAPTION_DATA, payload);
            var preserved = CartPayloads.loadChecked(level, inProgress, null).contraption().getActors().getFirst().right;
            helper.assertTrue(preserved.stall && preserved.data.contains("BreakingPos")
                && preserved.data.getInt("Progress") == 4 && preserved.data.getInt("TicksUntilNextProgress") == 1
                && preserved.data.getInt("WaitingTicks") == 7 && preserved.data.contains("LastPos"),
                "Recovery reset in-progress block breaking state");
        }

        private void drillGravelColdResume() throws IOException {
            OrientedContraptionEntity source = actor(AllBlocks.MECHANICAL_DRILL.get());
            AbstractMinecart cart = pair(source, Type.RIDEABLE);
            source.tickActors();
            var context = source.getContraption().getActors().getFirst().right;
            var breaker = (com.simibubi.create.content.kinetics.base.BlockBreakingMovementBehaviour)
                MovementBehaviour.REGISTRY.get(context.state);
            BlockPos breakingPos = rail.above(2);
            level.setBlockAndUpdate(breakingPos, Blocks.GRAVEL.defaultBlockState());
            context.relativeMotion = new Vec3(1, 0, 0);
            context.data.put("BreakingPos", NbtUtils.writeBlockPos(breakingPos));
            context.data.putInt("Progress", 9);
            context.data.putInt("TicksUntilNextProgress", 0);
            context.stall = true;
            breaker.tickBreaker(context);
            helper.assertTrue(level.isEmptyBlock(breakingPos) && context.data.getInt("WaitingTicks") == 10
                && context.data.contains("LastPos") && !context.data.contains("BreakingPos"),
                "Real drill break did not enter the 10-tick falling-block cooldown");
            var gravelDrops = level.getEntitiesOfClass(ItemEntity.class, new AABB(breakingPos).inflate(2));
            helper.assertTrue(gravelDrops.size() == 1 && gravelDrops.getFirst().getItem().is(Items.GRAVEL)
                && gravelDrops.getFirst().getItem().getCount() == 1, "Drill gravel break did not yield one expected item");
            gravelDrops.getFirst().discard();
            ItemStack reference = wrench(cart, true);
            CartStore.closeServer(level.getServer());
            var restored = placeReferenceAt(reference, rail, Direction.NORTH);
            var restoredContext = restored.getContraption().getActors().getFirst().right;
            helper.assertTrue(!restoredContext.stall && !restoredContext.data.contains("WaitingTicks")
                && !restoredContext.data.contains("LastPos"),
                "Cold drill kept generic block-break cooldown");
        }

        private void drillCooldownResume() throws IOException {
            OrientedContraptionEntity source = actor(AllBlocks.MECHANICAL_DRILL.get());
            var context = source.getContraption().getActors().getFirst().right;
            var breaker = (com.simibubi.create.content.kinetics.base.BlockBreakingMovementBehaviour)
                MovementBehaviour.REGISTRY.get(context.state);
            BlockPos breakingPos = rail.above(2);
            level.setBlockAndUpdate(breakingPos, Blocks.GRAVEL.defaultBlockState());
            context.relativeMotion = new Vec3(1, 0, 0);
            context.data.put("BreakingPos", NbtUtils.writeBlockPos(breakingPos));
            context.data.putInt("Progress", 9);
            context.data.putInt("TicksUntilNextProgress", 0);
            context.stall = true;
            breaker.tickBreaker(context);
            helper.assertTrue(level.isEmptyBlock(breakingPos) && context.data.getInt("WaitingTicks") == 10
                && context.data.contains("LastPos") && !context.data.contains("BreakingPos"),
                "Real drill break did not enter the 10-tick wait");

            context.stall = false;
            ItemStack cooldownItem = MinecartContraptionItem.create(Type.RIDEABLE, source);
            var resumed = CartPayloads.loadChecked(level, cooldownItem, null).contraption().getActors().getFirst().right;
            helper.assertTrue(!resumed.stall && !resumed.data.contains("WaitingTicks") && !resumed.data.contains("LastPos"),
                "Cold drill kept stale LastPos when the saved stall flag was false");
        }

        private void psiColdReadReplay() throws IOException {
            BlockPos base = rail.offset(2, 0, 2);
            assemblerAt(base);
            level.setBlockAndUpdate(base.above(), AllBlocks.PORTABLE_STORAGE_INTERFACE.getDefaultState()
                .setValue(PortableStorageInterfaceBlock.FACING, Direction.NORTH));
            OrientedContraptionEntity source = assemble(base, 2);
            helper.assertTrue(source.getContraption().getActors().size() == 1, "Real PSI actor was not captured");
            var context = source.getContraption().getActors().getFirst().right;
            helper.assertTrue(context.state.getBlock() == AllBlocks.PORTABLE_STORAGE_INTERFACE.get(),
                "Captured actor is not a PSI");
            AbstractMinecart cart = pair(source, Type.RIDEABLE);
            source.tickActors();
            source.tickActors();
            helper.assertFalse(context.firstMovement, "Stationary PSI actor did not complete its initial visit");
            helper.assertFalse(context.data.contains("WorkingPos"), "Unexpected PSI existed before the scenario");

            Direction localFacing = context.state.getValue(PortableStorageInterfaceBlock.FACING);
            Vec3 facingVector = context.rotation.apply(Vec3.atLowerCornerOf(localFacing.getNormal()));
            Direction movingFacing = Direction.getNearest(facingVector.x, facingVector.y, facingVector.z);
            BlockPos stationPos = BlockPos.containing(context.position);
            helper.assertTrue(level.isEmptyBlock(stationPos), "Stationary PSI fixture position was occupied");
            level.setBlockAndUpdate(stationPos, AllBlocks.PORTABLE_STORAGE_INTERFACE.getDefaultState()
                .setValue(PortableStorageInterfaceBlock.FACING, movingFacing.getOpposite()));
            helper.assertTrue(level.getBlockEntity(stationPos) instanceof PortableStorageInterfaceBlockEntity,
                "Stationary PSI block entity was not created");

            ItemStack reference = wrench(cart, true);
            CartStore.closeServer(level.getServer());
            OrientedContraptionEntity restored = placeReferenceAt(reference, rail, Direction.NORTH);
            var restoredContext = restored.getContraption().getActors().getFirst().right;
            helper.assertTrue(restoredContext.firstMovement, "Cold PSI context was not marked for rediscovery");
            restored.tickActors();
            restored.tickActors();
            Vec3 restoredFacingVector = restoredContext.rotation.apply(Vec3.atLowerCornerOf(
                restoredContext.state.getValue(PortableStorageInterfaceBlock.FACING).getNormal()));
            Direction restoredMovingFacing = Direction.getNearest(restoredFacingVector.x, restoredFacingVector.y,
                restoredFacingVector.z);
            helper.assertTrue(restoredContext.data.contains("WorkingPos")
                && NBTHelper.readBlockPos(restoredContext.data, "WorkingPos").equals(stationPos),
                "Cold PSI placement did not replay interface discovery: firstMovement=" + restoredContext.firstMovement
                    + " oldPosition=" + context.position + " restoredPosition=" + restoredContext.position
                    + " station=" + stationPos + " state=" + restoredContext.state
                    + " originalFacing=" + movingFacing + " restoredFacing=" + restoredMovingFacing
                    + " stationState=" + level.getBlockState(stationPos)
                    + " stationPowered=" + ((PortableStorageInterfaceBlockEntity) level.getBlockEntity(stationPos)).isPowered()
                    + " data=" + restoredContext.data);
            helper.assertTrue(((PortableStorageInterfaceBlockEntity) level.getBlockEntity(stationPos)).isTransferring(),
                "Cold PSI placement did not resume transfer");
        }

        private void psiFluidStaleHandler() throws IOException {
            AbstractMinecart cart = pair(assembly, Type.RIDEABLE);
            int initialAmount = assembly.getContraption().getStorage().getFluids().storages.get(TANK).getFluidInTank(0).getAmount();
            BlockPos stationPos = rail.offset(0, 0, 1);
            level.setBlockAndUpdate(stationPos, AllBlocks.PORTABLE_FLUID_INTERFACE.getDefaultState()
                .setValue(PortableStorageInterfaceBlock.FACING, Direction.SOUTH));
            var station = (PortableStorageInterfaceBlockEntity) level.getBlockEntity(stationPos);
            helper.assertTrue(station != null, "Stationary fluid PSI was not created");
            station.startTransferringTo(assembly.getContraption(), 0);
            helper.assertTrue(station.isTransferring(), "Fluid PSI did not start a transfer");
            IFluidHandler stale = level.getCapability(Capabilities.FluidHandler.BLOCK, stationPos, null);
            helper.assertTrue(stale != null && stale.fill(new FluidStack(Fluids.WATER, 1), FluidAction.SIMULATE) == 1,
                "Connected PSI handler did not simulate a live fill");

            ItemStack reference = wrench(cart, true);
            int simulated = stale.fill(new FluidStack(Fluids.WATER, 1), FluidAction.SIMULATE);
            int executed = stale.fill(new FluidStack(Fluids.WATER, 1), FluidAction.EXECUTE);
            helper.assertTrue(simulated == 0 && executed == 0,
                "Removed assembly's fluid PSI handler accepted stale fill: simulate=" + simulated + " execute=" + executed);
            CartStore.closeServer(level.getServer());
            OrientedContraptionEntity restored = placeReferenceAt(reference, rail, Direction.NORTH);
            var restoredTank = restored.getContraption().getStorage().getFluids().storages.get(BlockPos.ZERO.above(2));
            helper.assertTrue(restoredTank != null && restoredTank.getFluidInTank(0).getFluid() == Fluids.WATER
                && restoredTank.getFluidInTank(0).getAmount() == initialAmount,
                "Stale fluid handler changed cold-read tank contents");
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
            NeoForge.EVENT_BUS.addListener(EntityMountEvent.class, cancel);
            try {
                parent.tickCount++;
                parent.tick();
            } finally {
                NeoForge.EVENT_BUS.unregister(cancel);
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

        private void nestedBearingHeightReject() throws IOException {
            assemblerAt(rail);
            level.setBlockAndUpdate(rail.above(), AllBlocks.MECHANICAL_BEARING.getDefaultState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
            level.setBlockAndUpdate(rail.above(2), Blocks.BARREL.defaultBlockState());
            ((BarrelBlockEntity) level.getBlockEntity(rail.above(2))).setItem(0, new ItemStack(Items.EMERALD, 9));
            var parent = assemble(rail, 2);
            level.setBlockAndUpdate(rail, Blocks.RAIL.defaultBlockState());
            var cart = pair(parent, Type.RIDEABLE);
            parent.tick();
            helper.assertTrue(parent.getPassengers().size() == 1
                && parent.getFirstPassenger() instanceof OrientedContraptionEntity,
                "Real bearing did not create a stabilized child");
            var child = (OrientedContraptionEntity) parent.getFirstPassenger();
            var mounted = child.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO);
            var over = heightRail(3);
            movePair(cart, parent, over);
            helper.assertFalse(LandingChecks.safe(parent), "Unsafe child landing was not included in parent preflight");
            helper.assertTrue(mounted != null && mounted.getStackInSlot(0).is(Items.EMERALD)
                && mounted.getStackInSlot(0).getCount() == 9, "Child cargo fixture was not captured");

            for (Runnable removal : List.<Runnable>of(cart::discard, cart::kill,
                () -> cart.hurt(level.damageSources().generic(), 4))) {
                removal.run();
                helper.assertTrue(cart.isAlive() && parent.isAlive() && parent.getVehicle() == cart
                    && child.isAlive() && child.getVehicle() == parent && parent.getFirstPassenger() == child,
                    "Unsafe child landing let bottom-cart removal detach the assembly tree");
            }

            attemptDisassembleAt(parent, over, Direction.NORTH);

            helper.assertTrue(parent.isAlive() && parent.getVehicle() == cart && cart.isAlive()
                && cart.getFirstPassenger() == parent && child.isAlive() && child.getVehicle() == parent
                && parent.getFirstPassenger() == child && level.getEntity(child.getUUID()) == child,
                "Unsafe nested landing detached or removed the mounted assembly tree");
            helper.assertTrue(level.isEmptyBlock(over.above())
                && mounted.getStackInSlot(0).getCount() == 9
                && level.getEntitiesOfClass(ItemEntity.class, new AABB(over).inflate(8)).isEmpty(),
                "Unsafe nested landing partially placed blocks or changed child cargo");
        }

        private void unsafeBearingChildRemovalKeepsTree() throws IOException {
            assemblerAt(rail);
            level.setBlockAndUpdate(rail.above(), AllBlocks.MECHANICAL_BEARING.getDefaultState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
            level.setBlockAndUpdate(rail.above(2), Blocks.BARREL.defaultBlockState());
            ((BarrelBlockEntity) level.getBlockEntity(rail.above(2))).setItem(0, new ItemStack(Items.EMERALD, 9));
            var parent = assemble(rail, 2);
            level.setBlockAndUpdate(rail, Blocks.RAIL.defaultBlockState());
            var cart = pair(parent, Type.RIDEABLE);
            parent.tick();
            helper.assertTrue(parent.getFirstPassenger() instanceof OrientedContraptionEntity,
                "Real bearing did not create a stabilized child");
            var child = (OrientedContraptionEntity) parent.getFirstPassenger();
            var mounted = child.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO);
            var over = heightRail(3);
            movePair(cart, parent, over);
            helper.assertFalse(LandingChecks.safe(parent), "Child-only boundary fixture was not unsafe");
            helper.assertTrue(mounted != null && mounted.getStackInSlot(0).is(Items.EMERALD)
                && mounted.getStackInSlot(0).getCount() == 9, "Child cargo fixture was not captured");

            child.disassemble();
            helper.assertTrue(parent.isAlive() && parent.getVehicle() == cart && child.isAlive()
                && child.getVehicle() == parent && mounted.getStackInSlot(0).getCount() == 9,
                "Unsafe child disassembly detached or materialized mounted cargo");
            child.stopRiding();
            helper.assertTrue(parent.isAlive() && parent.getVehicle() == cart && child.isAlive()
                && child.getVehicle() == parent, "Unsafe child dismount detached the assembly tree");
            child.discard();
            helper.assertTrue(parent.isAlive() && parent.getVehicle() == cart && child.isAlive()
                && child.getVehicle() == parent && parent.getFirstPassenger() == child
                && mounted.getStackInSlot(0).getCount() == 9, "Unsafe child discard broke the mounted assembly tree");
            child.kill();
            helper.assertTrue(parent.isAlive() && parent.getVehicle() == cart && child.isAlive()
                && child.getVehicle() == parent && parent.getFirstPassenger() == child
                && mounted.getStackInSlot(0).getCount() == 9, "Unsafe child kill broke the mounted assembly tree");
            helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(over).inflate(8)).isEmpty(),
                "Unsafe child removal dropped mounted cargo");

            movePair(cart, parent, rail);
            parent.disassemble();
            helper.assertTrue(parent.isRemoved() && child.isRemoved()
                && level.getBlockEntity(rail.above(2)) instanceof BarrelBlockEntity barrel
                && barrel.getItem(0).is(Items.EMERALD) && barrel.getItem(0).getCount() == 9,
                "Preserved bearing tree did not recover its child cargo at a safe landing");
            cart.discard();
        }

        private void nestedBearingTankShrink() throws IOException {
            assemblerAt(rail);
            level.setBlockAndUpdate(rail.above(), AllBlocks.MECHANICAL_BEARING.getDefaultState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
            BlockPos first = rail.above(2);
            BlockPos last = first.offset(1, 0, 1);
            for (BlockPos pos : BlockPos.betweenClosed(first, last)) {
                level.setBlockAndUpdate(pos, AllBlocks.FLUID_TANK.getDefaultState());
            }
            var controller = (FluidTankBlockEntity) level.getBlockEntity(first);
            ConnectivityHandler.formMulti(controller);
            helper.assertTrue(controller.isController() && controller.getWidth() == 2,
                "Bearing child tank did not form a 2x2 multiblock");
            helper.assertTrue(controller.getTankInventory().fill(new FluidStack(Fluids.WATER, 16000), FluidAction.EXECUTE) == 16000,
                "Child tank did not accept water above a single-block capacity");
            var parent = assemble(rail, 2);
            level.setBlockAndUpdate(rail, Blocks.RAIL.defaultBlockState());
            var cart = pair(parent, Type.RIDEABLE);
            parent.tick();
            helper.assertTrue(parent.getFirstPassenger() instanceof OrientedContraptionEntity,
                "Real bearing did not create stabilized child tank");
            var child = (OrientedContraptionEntity) parent.getFirstPassenger();
            var childContraption = child.getContraption();
            helper.assertTrue(!(childContraption instanceof MountedContraption),
                "Expected a StabilizedContraption rather than a mounted child");
            var childTank = childContraption.getStorage().getFluids().storages.values().stream().findFirst().orElseThrow();
            helper.assertTrue(childTank.getFluidInTank(0).getAmount() == 16000, "Child tank cargo did not transfer to child storage");
            var capturedController = childContraption.getBlocks().values().stream()
                .filter(info -> AllBlocks.FLUID_TANK.has(info.state()) && info.nbt() != null && info.nbt().getInt("Size") == 2)
                .findFirst().orElseThrow();
            capturedController.nbt().putInt("Size", 1);
            capturedController.nbt().putInt("Height", 1);
            helper.assertFalse(LandingChecks.safe(parent),
                "Parent landing ignored child tank configuration shrink below its 16000 mB contents");
            for (Runnable removal : List.<Runnable>of(cart::discard, cart::kill,
                () -> cart.hurt(level.damageSources().generic(), 4))) {
                removal.run();
                helper.assertTrue(cart.isAlive() && parent.isAlive() && parent.getVehicle() == cart
                    && child.isAlive() && child.getVehicle() == parent,
                    "Child tank safety refusal failed to preserve cart/parent/child relationships");
            }
            helper.assertTrue(childTank.getFluidInTank(0).getAmount() == 16000,
                "Unsafe child tank landing changed mounted fluid cargo");
        }

        private void nestedBearingEastLanding() throws IOException {
            assemblerAt(rail);
            level.setBlockAndUpdate(rail.above(), AllBlocks.MECHANICAL_BEARING.getDefaultState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
            level.setBlockAndUpdate(rail.above(2), Blocks.BARREL.defaultBlockState());
            ((BarrelBlockEntity) level.getBlockEntity(rail.above(2))).setItem(0, new ItemStack(Items.EMERALD, 9));
            var parent = assemble(rail, 2);
            level.setBlockAndUpdate(rail, Blocks.RAIL.defaultBlockState());
            var cart = pair(parent, Type.RIDEABLE);
            parent.tick();
            var child = (OrientedContraptionEntity) parent.getFirstPassenger();
            child.tick();
            var connected = parent.getContraption().getBearingPosOf(child.getUUID());
            helper.assertTrue(connected != null, "Missing stabilized bearing connection");
            float eastYaw = Direction.EAST.toYRot();
            var parentTransform = new StructureTransform(BlockPos.containing(parent.getAnchorVec().add(.5, .5, .5)),
                0, parent.getInitialYaw() - eastYaw, 0);
            var childAnchor = parentTransform.apply(connected);
            var childTransform = new StructureTransform(childAnchor, 0, child.getInitialYaw() - child.yaw, 0);
            var expectedBarrel = childTransform.apply(BlockPos.ZERO);

            helper.assertTrue(LandingChecks.safe(parent, eastYaw), "Safe rotated nested landing was rejected");
            attemptDisassembleAt(parent, rail, Direction.EAST);

            helper.assertTrue(parent.isRemoved() && cart.isAlive() && cart.getFirstPassenger() == null
                && child.isRemoved() && level.getEntity(child.getUUID()) == null,
                "Safe rotated nested disassembly left a mounted entity");
            helper.assertTrue(level.getBlockEntity(expectedBarrel) instanceof BarrelBlockEntity barrel
                && barrel.countItem(Items.EMERALD) == 9
                && level.getEntitiesOfClass(ItemEntity.class, new AABB(rail).inflate(8)).isEmpty(),
                "Safe rotated nested disassembly did not materialize the child barrel and cargo");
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
                entry.put("Data", handler.serializeNBT(level.registryAccess()));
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

        private void overfullTank() throws IOException {
            int capacity = assembly.getContraption().getStorage().getFluids().storages.get(TANK).getTankCapacity(0);
            rejectRecord(data -> {
                CompoundTag fluid = fluidData(data);
                helper.assertTrue(fluid.getInt("amount") == 1250, "Unexpected fluid encoding");
                fluid.putInt("amount", capacity + 1);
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

        private void missingMultiblockPart() throws IOException {
            rejectRecord(fourTanks(1000), data -> {
                var group = data.getList("CapturedMultiblocks", Tag.TAG_COMPOUND).getCompound(0);
                var parts = group.getList("Parts", Tag.TAG_COMPOUND);
                helper.assertTrue(parts.size() == 4, "Expected four captured tank parts");
                parts.getCompound(0).put("Pos", NbtUtils.writeBlockPos(TANK)); // No tank on the second layer.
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

        /** B1: a live L-shaped tank must refuse the unsafe 180-degree disassembly, then recover north. */
        private void guardPartialTank180() throws IOException {
            var first = fourTanks(7500);
            var base = rail.offset(2, 0, 2);
            var corner = base.offset(1, 1, 1);
            level.setBlockAndUpdate(corner, Blocks.BEDROCK.defaultBlockState());
            var firstCart = AbstractMinecart.createMinecart(level, base.getX() + .5, base.getY(), base.getZ() + .5,
                Type.RIDEABLE, ItemStack.EMPTY, null);
            helper.assertTrue(level.addFreshEntity(firstCart) && first.startRiding(firstCart), "Could not mount first corner fixture");
            first.setPos(firstCart.position());
            helper.assertTrue(level.addFreshEntity(first), "Could not spawn first corner fixture");
            firstCart.ejectPassengers();
            firstCart.discard();
            helper.assertTrue(level.getBlockState(corner).is(Blocks.BEDROCK), "Corner blocker changed");
            for (var pos : List.of(base.above(), base.above().east(), base.above().south())) {
                helper.assertTrue(level.getBlockEntity(pos) instanceof FluidTankBlockEntity, "Missing residual tank at " + pos);
                ((FluidTankBlockEntity) level.getBlockEntity(pos)).tick();
            }

            var source = assemble(base, 4);
            var cart = pair(source, Type.RIDEABLE);
            var live = source.getContraption().getStorage().getFluids().storages.get(BARREL);
            helper.assertTrue(live.getFluidInTank(0).getAmount() == 7500
                && live.drain(2000, FluidAction.EXECUTE).getAmount() == 2000, "Could not prepare live L tank");
            var reference = wrench(cart, true);
            var expected = reference.copy();
            player.setItemInHand(InteractionHand.MAIN_HAND, reference);
            var southCart = AbstractMinecart.createMinecart(level, rail.getX() + .5, rail.getY(), rail.getZ() + .5,
                Type.RIDEABLE, ItemStack.EMPTY, null);
            var southResult = CartTransfer.place(level, PlacementSource.hand(reference, player, InteractionHand.MAIN_HAND),
                southCart, Direction.SOUTH);
            helper.assertTrue(southResult == InteractionResult.FAIL && ItemStack.matches(expected, player.getMainHandItem()),
                "Unsafe south UUID placement consumed its reference");
            assertNoEntitiesAt(rail);
            var restored = placeReferenceAt(reference, rail, Direction.NORTH);
            var mounted = restored.getContraption().getStorage().getFluids().storages.get(BARREL);
            helper.assertTrue(mounted.getFluidInTank(0).getAmount() == 5500, "UUID placement changed live L tank");

            restored.startAtYaw(restored.getInitialYaw() + 180);
            attemptDisassembleAt(restored, rail, Direction.SOUTH);
            helper.assertTrue(restored.isAlive() && restored.getVehicle() instanceof AbstractMinecart vehicle
                && vehicle.isAlive() && vehicle.getFirstPassenger() == restored && mounted.getFluidInTank(0).getAmount() == 5500,
                "Unsafe south disassembly did not retain the mounted tank and cart");

            restored.startAtYaw(restored.getInitialYaw());
            attemptDisassembleAt(restored, rail, Direction.NORTH);
            int parts = 0, controllers = 0, total = 0;
            for (var pos : BlockPos.betweenClosed(rail.offset(-1, 1, -1), rail.offset(1, 1, 1))) {
                if (level.getBlockEntity(pos) instanceof FluidTankBlockEntity tank) {
                    parts++;
                    if (tank.isController()) controllers++;
                    total += tank.getTankInventory().getFluidAmount();
                }
            }
            helper.assertTrue(restored.isRemoved() && parts == 3 && controllers == 1 && total == 5500,
                "Safe north retry did not disassemble the retained L tank");
        }

        /** B3: mixed 20+10 vaults must retain a high occupied slot across a rejected turn. */
        private void guardMixedVault180() throws IOException {
            var base = rail.offset(2, 0, 2);
            assemblerAt(base);
            var state = AllBlocks.ITEM_VAULT.getDefaultState()
                .setValue(BlockStateProperties.HORIZONTAL_AXIS, Direction.Axis.X);
            var firstPos = base.above();
            var config = AllConfigs.server().logistics.vaultCapacity;
            int old = config.get();
            try {
                level.setBlockAndUpdate(firstPos, state);
                config.set(old / 2);
                level.setBlockAndUpdate(firstPos.east(), state);
                var controller = (com.simibubi.create.content.logistics.vault.ItemVaultBlockEntity) level.getBlockEntity(firstPos);
                ConnectivityHandler.formMulti(controller);
                var fixed = level.getCapability(Capabilities.ItemHandler.BLOCK, firstPos, null);
                helper.assertTrue(fixed != null && fixed.getSlots() == old + old / 2
                    && fixed.insertItem(19, new ItemStack(Items.EMERALD, 17), false).isEmpty(), "Could not prepare mixed vault slot 19");
                var source = assemble(base, 3);
                var cart = pair(source, Type.RIDEABLE);
                var mounted = source.getContraption().getStorage().getAllItemStorages().get(BARREL);
                helper.assertTrue(mounted != null && mounted.getStackInSlot(19).getCount() == 17, "Mixed vault slot 19 was not mounted");

                source.startAtYaw(source.getInitialYaw() + 180);
                attemptDisassembleAt(source, rail, Direction.SOUTH);
                helper.assertTrue(source.isAlive() && cart.isAlive() && cart.getFirstPassenger() == source
                    && mounted.getStackInSlot(19).getCount() == 17, "Unsafe mixed-vault turn changed the high slot");

                source.startAtYaw(source.getInitialYaw());
                attemptDisassembleAt(source, rail, Direction.NORTH);
                var restored = level.getCapability(Capabilities.ItemHandler.BLOCK, rail.above(), null);
                helper.assertTrue(source.isRemoved() && restored != null && restored.getSlots() == old + old / 2
                    && restored.getStackInSlot(19).getCount() == 17
                    && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(),
                    "Safe mixed-vault retry did not restore occupied slot 19");
            } finally {
                config.set(old);
            }
        }

        /** B4: direct disassembly rejects an over-capacity live tank, then permits the same cart at the limit. */
        private void guardShrinkDirect() throws IOException {
            var source = fourTanks(2000);
            var cart = pair(source, Type.RIDEABLE);
            var mounted = source.getContraption().getStorage().getFluids().storages.get(BARREL);
            helper.assertTrue(mounted.fill(new FluidStack(Fluids.WATER, 28000), FluidAction.EXECUTE) == 28000
                && mounted.getFluidInTank(0).getAmount() == 30000, "Could not fill transport tank");
            var config = AllConfigs.server().fluids.fluidTankCapacity;
            int old = config.get();
            try {
                config.set(old / 2);
                int target = 4 * FluidTankBlockEntity.getCapacityMultiplier();
                helper.assertTrue(target > 0 && target < mounted.getFluidInTank(0).getAmount(), "Shrink target is not below live amount");
                attemptDisassembleAt(source, rail, Direction.NORTH);
                helper.assertTrue(source.isAlive() && cart.isAlive() && cart.getFirstPassenger() == source
                    && mounted.getFluidInTank(0).getAmount() == 30000, "Over-capacity direct disassembly consumed the cart or fluid");
                helper.assertTrue(mounted.drain(30000 - target, FluidAction.EXECUTE).getAmount() == 30000 - target
                    && mounted.getFluidInTank(0).getAmount() == target, "Could not drain transport tank to the new limit");
                attemptDisassembleAt(source, rail, Direction.NORTH);
                int parts = 0, controllers = 0, total = 0;
                for (var pos : BlockPos.betweenClosed(rail.offset(-1, 1, -1), rail.offset(1, 1, 1))) {
                    if (level.getBlockEntity(pos) instanceof FluidTankBlockEntity tank) {
                        parts++;
                        if (tank.isController()) controllers++;
                        total += tank.getTankInventory().getFluidAmount();
                    }
                }
                helper.assertTrue(source.isRemoved() && parts == 4 && controllers == 1 && total == target
                    && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "At-limit retry did not restore all fluid");
            } finally {
                config.set(old);
            }
        }

        private BlockPos heightRail(int delta) {
            // Support the rail at each height without putting the higher station inside the legal tower.
            var pos = new BlockPos(rail.getX() + 2 * delta, level.getMaxBuildHeight() - 5 + delta, rail.getZ());
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos, Blocks.RAIL.defaultBlockState());
            return pos;
        }

        private OrientedContraptionEntity tallBarrel(BlockPos targetRail) throws IOException {
            var base = targetRail.offset(2, 0, 2);
            assemblerAt(base);
            for (int y = 1; y <= 3; y++) {
                level.setBlockAndUpdate(base.above(y), Blocks.STONE.defaultBlockState());
            }
            level.setBlockAndUpdate(base.above(4), Blocks.BARREL.defaultBlockState());
            var barrel = (BarrelBlockEntity) level.getBlockEntity(base.above(4));
            helper.assertTrue(barrel != null && barrel.getItem(0).isEmpty(), "Could not place legal top barrel");
            barrel.setItem(0, new ItemStack(Items.IRON_INGOT, 17));
            helper.assertTrue(level.addFreshEntity(new SuperGlueEntity(level,
                new AABB(base.above()).minmax(new AABB(base.above(4))))), "Could not glue tower");
            return assemble(base, 5);
        }

        private AbstractMinecart pairAt(OrientedContraptionEntity passenger, BlockPos targetRail) {
            return pairAt(passenger, targetRail, Type.RIDEABLE);
        }

        private AbstractMinecart pairAt(OrientedContraptionEntity passenger, BlockPos targetRail, Type type) {
            var cart = AbstractMinecart.createMinecart(level, targetRail.getX() + .5, targetRail.getY(), targetRail.getZ() + .5,
                type, ItemStack.EMPTY, null);
            helper.assertTrue(level.addFreshEntity(cart) && passenger.startRiding(cart), "Could not mount high fixture");
            passenger.setPos(cart.position());
            helper.assertTrue(level.addFreshEntity(passenger), "Could not spawn high fixture");
            return cart;
        }

        private void movePair(AbstractMinecart cart, OrientedContraptionEntity passenger, BlockPos targetRail) {
            cart.setPos(targetRail.getX() + .5, targetRail.getY(), targetRail.getZ() + .5);
            passenger.setPos(cart.position());
        }

        private void attemptDisassembleAt(OrientedContraptionEntity moving, BlockPos targetRail, Direction facing) {
            var target = AllBlocks.CART_ASSEMBLER.getDefaultState()
                .setValue(CartAssemblerBlock.RAIL_SHAPE,
                    facing.getAxis() == Direction.Axis.Z ? RailShape.NORTH_SOUTH : RailShape.EAST_WEST)
                .setValue(CartAssemblerBlock.BACKWARDS, facing == Direction.SOUTH || facing == Direction.EAST);
            level.setBlockAndUpdate(targetRail, target);
            var machine = (CartAssemblerBlockEntity) level.getBlockEntity(targetRail);
            helper.assertTrue(machine != null && CartAssemblerBlock.getHorizontalDirection(machine.getBlockState()) == facing,
                "Unexpected regression assembler direction");
            for (int i = 0; i < 8; i++) machine.tick();
            helper.assertTrue(moving.getVehicle() instanceof AbstractMinecart, "Fixture lost its cart before disassembly attempt");
            machine.tryAssemble((AbstractMinecart) moving.getVehicle());
        }

        private void assertNoEntitiesAt(BlockPos pos) {
            var box = new AABB(pos).inflate(2);
            helper.assertTrue(level.getEntitiesOfClass(AbstractMinecart.class, box).isEmpty()
                && level.getEntitiesOfClass(OrientedContraptionEntity.class, box).isEmpty()
                && level.getEntitiesOfClass(ItemEntity.class, box).isEmpty(), "Rejected high placement left entities");
        }

        private OrientedContraptionEntity placeReferenceAt(ItemStack reference, BlockPos targetRail, Direction facing) {
            player.setItemInHand(InteractionHand.MAIN_HAND, reference);
            var cart = AbstractMinecart.createMinecart(level, targetRail.getX() + .5, targetRail.getY(), targetRail.getZ() + .5,
                Type.RIDEABLE, ItemStack.EMPTY, null);
            var result = CartTransfer.place(level, PlacementSource.hand(reference, player, InteractionHand.MAIN_HAND), cart, facing);
            helper.assertTrue(result == InteractionResult.SUCCESS && player.getMainHandItem().isEmpty(),
                "Safe UUID placement did not commit");
            var pair = level.getEntitiesOfClass(AbstractMinecart.class, new AABB(targetRail).inflate(2));
            var passengers = level.getEntitiesOfClass(OrientedContraptionEntity.class, new AABB(targetRail).inflate(2));
            helper.assertTrue(pair.size() == 1 && passengers.size() == 1 && pair.getFirst().getFirstPassenger() == passengers.getFirst(),
                "Safe UUID placement did not leave one mounted pair");
            return passengers.getFirst();
        }

        private void heightLegalBarrel() throws IOException {
            var safe = heightRail(0);
            var source = tallBarrel(safe);
            pairAt(source, safe);
            attemptDisassembleAt(source, safe, Direction.NORTH);
            var barrel = (BarrelBlockEntity) level.getBlockEntity(safe.above(4));
            helper.assertTrue(source.isRemoved() && barrel != null && barrel.getItem(0).is(Items.IRON_INGOT)
                && barrel.getItem(0).getCount() == 17, "Legal top-height barrel did not disassemble");
        }

        private void heightUuidReject() throws IOException {
            var safe = heightRail(0);
            var source = tallBarrel(safe);
            var cart = pairAt(source, safe);
            var reference = wrench(cart, true);
            var expected = reference.copy();
            var over = heightRail(1);
            player.setItemInHand(InteractionHand.MAIN_HAND, reference);
            var overCart = AbstractMinecart.createMinecart(level, over.getX() + .5, over.getY(), over.getZ() + .5,
                Type.RIDEABLE, ItemStack.EMPTY, null);
            var result = CartTransfer.place(level, PlacementSource.hand(reference, player, InteractionHand.MAIN_HAND), overCart, Direction.NORTH);
            helper.assertTrue(result == InteractionResult.FAIL && ItemStack.matches(expected, player.getMainHandItem()),
                "Over-height UUID placement consumed its reference");
            assertNoEntitiesAt(over);
            var restored = placeReferenceAt(reference, safe, Direction.NORTH);
            attemptDisassembleAt(restored, safe, Direction.NORTH);
            helper.assertTrue(restored.isRemoved() && level.getBlockEntity(safe.above(4)) instanceof BarrelBlockEntity barrel
                && barrel.countItem(Items.IRON_INGOT) == 17, "Safe UUID retry failed to restore the top barrel");
        }

        private void heightDirectRecover() throws IOException {
            var safe = heightRail(0);
            var over = heightRail(1);
            var source = tallBarrel(safe);
            var cart = pairAt(source, safe);
            movePair(cart, source, over);
            attemptDisassembleAt(source, over, Direction.NORTH);
            var mounted = source.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO.above(4));
            helper.assertTrue(source.isAlive() && cart.isAlive() && cart.getFirstPassenger() == source
                && mounted != null && mounted.getStackInSlot(0).getCount() == 17, "Over-height direct disassembly did not retain cart cargo");
            movePair(cart, source, safe);
            attemptDisassembleAt(source, safe, Direction.NORTH);
            var barrel = (BarrelBlockEntity) level.getBlockEntity(safe.above(4));
            helper.assertTrue(source.isRemoved() && barrel != null && barrel.getItem(0).getCount() == 17,
                "Returning to safe height did not disassemble the retained cart");
        }

        private void couplingWrenchGuard(boolean clickPrimary) throws IOException {
            var safe = heightRail(0);
            var high = heightRail(1);
            var rear = safe.south(3);
            var highRear = high.south(3);
            for (var pos : List.of(rear, highRear)) {
                level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(pos, Blocks.RAIL.defaultBlockState());
            }
            var assembly = tallBarrel(safe);
            var primary = pairAt(assembly, safe);
            var secondary = AbstractMinecart.createMinecart(level, rear.getX() + .5, rear.getY(), rear.getZ() + .5,
                Type.CHEST, ItemStack.EMPTY, null);
            helper.assertTrue(level.addFreshEntity(secondary), "Could not spawn secondary chest cart");
            var chest = (Container) secondary;
            chest.setItem(chest.getContainerSize() - 1, new ItemStack(Items.DIAMOND, 17));
            CapabilityMinecartController.tick(level);
            helper.assertTrue(CouplingHandler.tryToCoupleCarts(null, level, primary.getId(), secondary.getId()),
                "Could not form a contraption coupling");
            assembly.setCouplingId(primary.getUUID());
            assembly.tick();
            var first = CapabilityMinecartController.getIfPresent(level, primary.getUUID());
            var second = CapabilityMinecartController.getIfPresent(level, secondary.getUUID());
            var items = assembly.getContraption().getStorage().getAllItems();
            helper.assertTrue(first != null && second != null && first.hasContraptionCoupling(true)
                && second.hasContraptionCoupling(false) && assembly.getCoupledCartsIfPresent() != null
                && items.getSlots() > 27 && diamonds(items.getStackInSlot(items.getSlots() - 1)),
                "Fixture did not attach the secondary chest inventory");

            movePair(primary, assembly, high);
            secondary.setPos(highRear.getX() + .5, highRear.getY(), highRear.getZ() + .5);
            helper.assertFalse(LandingChecks.safe(assembly), "Coupled fixture must exceed the build height");
            var target = clickPrimary ? primary : secondary;
            player.setItemInHand(InteractionHand.MAIN_HAND,
                BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("create", "wrench")).getDefaultInstance());
            couplingClick(target, high, highRear, InteractionResult.FAIL);
            helper.assertTrue(assembly.getVehicle() == primary && first.hasContraptionCoupling(true)
                && second.hasContraptionCoupling(false) && assembly.getCoupledCartsIfPresent() != null,
                "Unsafe wrench click changed Create's coupling before disassembly");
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
            var mounted = assembly.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO.above(4));
            var retained = assembly.getContraption().getStorage().getAllItems();
            helper.assertTrue(mounted != null && mounted.getStackInSlot(0).is(Items.IRON_INGOT)
                && mounted.getStackInSlot(0).getCount() == 17 && retained.getSlots() > 27
                && diamonds(retained.getStackInSlot(retained.getSlots() - 1))
                && BlockPos.betweenClosedStream(high.above(), high.above(3)).allMatch(level::isEmptyBlock),
                "Unsafe interaction changed mounted cargo or partially placed the tower");

            movePair(primary, assembly, safe);
            secondary.setPos(rear.getX() + .5, rear.getY(), rear.getZ() + .5);
            couplingClick(target, safe, rear, InteractionResult.SUCCESS);
            helper.assertTrue(primary.isAlive() && secondary.isAlive() && primary.getPassengers().isEmpty()
                && assembly.isRemoved() && first.getCoupledCart(true) == null && second.getCoupledCart(false) == null
                && level.getBlockEntity(safe.above(4)) instanceof BarrelBlockEntity barrel
                && barrel.countItem(Items.IRON_INGOT) == 17 && diamonds(chest.getItem(chest.getContainerSize() - 1)),
                "Safe wrench retry did not restore both carts and their cargo");
            chest.clearContent();
            secondary.discard();
            primary.discard();
        }

        private void couplingClick(AbstractMinecart target, BlockPos front, BlockPos rear, InteractionResult expected) {
            player.setPos(target.position().add(1, 0, 0));
            var event = new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, target);
            NeoForge.EVENT_BUS.post(event);
            assertNoCouplingDrops(front, rear);
            helper.assertTrue(event.isCanceled() && event.getCancellationResult() == expected
                && player.getInventory().items.stream().noneMatch(stack -> stack.getItem() instanceof MinecartContraptionItem),
                "Unexpected coupling wrench result or pickup: " + event.getCancellationResult());
        }

        private void assertNoCouplingDrops(BlockPos front, BlockPos rear) {
            var bounds = new AABB(front.above(4)).minmax(new AABB(rear)).inflate(1);
            var drops = level.getEntitiesOfClass(ItemEntity.class, bounds);
            drops.forEach(ItemEntity::discard);
            helper.assertTrue(drops.isEmpty(), "Coupled carts dropped items during the interaction");
        }

        private void unsafeCartRemovalKeepsPair(Consumer<AbstractMinecart> removeCart) throws IOException {
            var safe = heightRail(0);
            var over = heightRail(1);
            var source = tallBarrel(safe);
            var cart = pairAt(source, safe);
            movePair(cart, source, over);
            var mounted = source.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO.above(4));
            helper.assertFalse(LandingChecks.safe(source), "Over-height fixture was not unsafe");

            removeCart.accept(cart);

            var dropArea = new AABB(over).inflate(8);
            helper.assertTrue(cart.isAlive() && source.isAlive() && source.getVehicle() == cart
                && cart.getFirstPassenger() == source, "Unsafe cart removal did not preserve the mounted pair");
            helper.assertTrue(mounted != null && mounted.getStackInSlot(0).is(Items.IRON_INGOT)
                && mounted.getStackInSlot(0).getCount() == 17
                && level.getEntitiesOfClass(ItemEntity.class, dropArea).isEmpty(),
                "Unsafe mounted pair dropped or lost its iron cargo");
        }

        private void unsafeAssemblyRemovalKeepsPair(Consumer<OrientedContraptionEntity> removeAssembly) throws IOException {
            var safe = heightRail(0);
            var over = heightRail(1);
            var assembly = tallBarrel(safe);
            var cart = pairAt(assembly, safe);
            movePair(cart, assembly, over);
            var mounted = assembly.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO.above(4));
            helper.assertFalse(LandingChecks.safe(assembly), "Assembly removal fixture was not unsafe");

            removeAssembly.accept(assembly);

            var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(over).inflate(8));
            helper.assertTrue(cart.isAlive() && assembly.isAlive() && assembly.getVehicle() == cart
                && cart.getFirstPassenger() == assembly, "Unsafe assembly removal orphaned the cart or assembly");
            helper.assertTrue(mounted != null && mounted.getStackInSlot(0).is(Items.IRON_INGOT)
                && mounted.getStackInSlot(0).getCount() == 17 && drops.isEmpty(),
                "Unsafe assembly removal dropped or lost mounted cargo");

            movePair(cart, assembly, safe);
            assembly.disassemble();
            helper.assertTrue(assembly.isRemoved() && level.getBlockEntity(safe.above(4)) instanceof BarrelBlockEntity barrel
                && barrel.getItem(0).is(Items.IRON_INGOT) && barrel.getItem(0).getCount() == 17,
                "Assembly removal guard did not allow safe recovery");
            cart.discard();
        }

        private void unsafeCartHitKeepsPair() throws IOException {
            var safe = heightRail(0);
            var over = heightRail(1);
            var source = tallBarrel(safe);
            var cart = pairAt(source, safe);
            movePair(cart, source, over);
            var mounted = source.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO.above(4));
            var dropArea = new AABB(over).inflate(8);
            helper.assertFalse(LandingChecks.safe(source), "Over-height fixture was not unsafe");

            boolean hurt = cart.hurt(level.damageSources().generic(), 5.0F);

            helper.assertTrue(hurt && cart.isAlive() && source.isAlive() && source.getVehicle() == cart
                && cart.getFirstPassenger() == source, "Lethal unsafe damage did not preserve the mounted pair");
            helper.assertTrue(mounted != null && mounted.getStackInSlot(0).is(Items.IRON_INGOT)
                && mounted.getStackInSlot(0).getCount() == 17
                && level.getEntitiesOfClass(ItemEntity.class, dropArea).isEmpty(),
                "Lethal unsafe damage dropped the cart or its iron cargo");
        }

        private void unsafeChestCartKeepsContents() throws IOException {
            var safe = heightRail(0);
            var high = heightRail(1);
            var assembly = tallBarrel(safe);
            var cart = pairAt(assembly, safe, Type.CHEST);
            Container chest = (Container) cart;
            chest.setItem(0, new ItemStack(Items.EMERALD, 19));
            movePair(cart, assembly, high);
            var area = new AABB(high).inflate(8);
            helper.assertFalse(LandingChecks.safe(assembly), "Unsafe chest-cart fixture was not over the build height");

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

        private void unsafeCartPickupSingleReference() throws IOException {
            var safe = heightRail(0);
            var over = heightRail(1);
            var source = tallBarrel(safe);
            var cart = pairAt(source, safe);
            movePair(cart, source, over);
            helper.assertFalse(LandingChecks.safe(source), "Over-height pickup fixture was not unsafe");

            var reference = wrench(cart, true);

            var highArea = new AABB(over).inflate(8);
            helper.assertTrue(cart.isRemoved() && source.isRemoved()
                && level.getEntitiesOfClass(AbstractMinecart.class, highArea).isEmpty()
                && level.getEntitiesOfClass(OrientedContraptionEntity.class, highArea).isEmpty()
                && level.getEntitiesOfClass(ItemEntity.class, highArea).isEmpty(),
                "Unsafe pickup left an entity or loose item at the high location");
            helper.assertTrue(CartItemData.hasReference(reference) && CartItemData.referenceId(reference) != null,
                "Unsafe pickup did not deliver one vault reference");

            CartStore.closeServer(level.getServer());
            var restored = place(reference);
            var mounted = restored.getContraption().getStorage().getAllItemStorages().get(BlockPos.ZERO.above(4));
            helper.assertTrue(mounted != null && mounted.getStackInSlot(0).is(Items.IRON_INGOT)
                && mounted.getStackInSlot(0).getCount() == 17,
                "Cold-read unsafe pickup reference did not restore all 17 iron ingots");
            helper.assertTrue(player.getMainHandItem().isEmpty()
                && level.getEntitiesOfClass(AbstractMinecart.class, area).size() == 1
                && level.getEntitiesOfClass(OrientedContraptionEntity.class, area).size() == 1
                && level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(),
                "Unsafe pickup reference did not place once without loose cargo");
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
                        CustomData.update(DataComponents.CUSTOM_DATA, unrelated, tag -> tag.putUUID("cart_vault", unrelatedId));
                        inventory.setItem(inventory.items.size() + 1, unrelated);
                        inventory.setItem(slot, new ItemStack(Items.IRON_INGOT, 3));
                        moved.set(slot);
                        throw new IllegalStateException("Injected dismount failure after inventory sort");
                    }
                }
            };
            NeoForge.EVENT_BUS.addListener(EntityMountEvent.class, interrupt);
            try {
                wrench(cart, false);
            } finally {
                NeoForge.EVENT_BUS.unregister(interrupt);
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
            NeoForge.EVENT_BUS.addListener(EntityLeaveLevelEvent.class, interrupt);
            ItemStack reference;
            try {
                reference = wrench(cart, true);
            } finally {
                NeoForge.EVENT_BUS.unregister(interrupt);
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
            NeoForge.EVENT_BUS.addListener(EntityMountEvent.class, duplicate);
            NeoForge.EVENT_BUS.addListener(EntityLeaveLevelEvent.class, duplicateOnLeave);
            ItemStack reference;
            try {
                reference = wrench(cart, true);
            } finally {
                NeoForge.EVENT_BUS.unregister(duplicate);
                NeoForge.EVENT_BUS.unregister(duplicateOnLeave);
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
            NeoForge.EVENT_BUS.addListener(EntityLeaveLevelEvent.class, removeReference);
            ItemStack reference;
            try {
                reference = wrench(cart, true);
            } finally {
                NeoForge.EVENT_BUS.unregister(removeReference);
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
            NeoForge.EVENT_BUS.addListener(EntityMountEvent.class, interrupt);
            RuntimeException failure = null;
            try {
                wrench(cart, false);
            } catch (RuntimeException expected) {
                failure = expected;
            } finally {
                NeoForge.EVENT_BUS.unregister(interrupt);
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
                && unstableContraption.stops == 1
                && !CartTransfer.isPickupInProgress(unstable) && cart.isRemoved() && unstable.isRemoved(),
                "Reentrant actor-stop pickup duplicated the reference or retained its guard: nested="
                    + nestedAttempts.get() + " stops=" + unstableContraption.stops + " reserved="
                    + CartTransfer.isPickupInProgress(unstable)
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

        private void safeCartDiscardDisassembles() throws IOException {
            var safe = heightRail(0);
            var source = tallBarrel(safe);
            var cart = pairAt(source, safe);
            helper.assertTrue(LandingChecks.safe(source), "Legal-height fixture was unsafe");

            cart.discard();

            var barrel = (BarrelBlockEntity) level.getBlockEntity(safe.above(4));
            var dropArea = new AABB(safe).inflate(8);
            helper.assertTrue(cart.isRemoved() && source.isRemoved() && barrel != null
                && barrel.countItem(Items.IRON_INGOT) == 17
                && level.getEntitiesOfClass(ItemEntity.class, dropArea).isEmpty(),
                "Safe cart discard did not disassemble its cargo normally");
        }

        private void safeCartHitDisassembles() throws IOException {
            var safe = heightRail(0);
            var source = tallBarrel(safe);
            var cart = pairAt(source, safe);
            helper.assertTrue(LandingChecks.safe(source), "Legal-height fixture was unsafe");

            boolean hurt = cart.hurt(level.damageSources().generic(), 5.0F);

            var barrel = (BarrelBlockEntity) level.getBlockEntity(safe.above(4));
            var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(safe).inflate(8));
            helper.assertTrue(hurt && cart.isRemoved() && source.isRemoved() && barrel != null
                && barrel.countItem(Items.IRON_INGOT) == 17 && drops.size() == 1
                && drops.getFirst().getItem().is(Items.MINECART),
                "Safe lethal damage did not disassemble and drop exactly one minecart");
        }

        private ItemStack obtainToolbox() {
            var pos = rail.offset(0, 1, 2);
            var toolbox = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("create", "red_toolbox"));
            level.setBlockAndUpdate(pos, toolbox.defaultBlockState());
            var inv = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
            helper.assertTrue(inv != null && inv.getSlots() == 32, "no toolbox capability");
            for (int i = 0; i < inv.getSlots(); i++) {
                helper.assertTrue(inv.insertItem(i, new ItemStack(Items.IRON_INGOT, 64), false).isEmpty(), "fill toolbox slot " + i);
            }
            level.getBlockState(pos).attack(level, pos, player);
            helper.assertTrue(level.isEmptyBlock(pos), "did not collect toolbox");
            int slot = player.getInventory().items.indexOf(player.getInventory().items.stream()
                .filter(s -> s.is(toolbox.asItem())).findFirst().orElseThrow());
            var box = player.getInventory().removeItemNoUpdate(slot);
            verifyFullBox(box);
            return box;
        }

        private void verifyFullBox(ItemStack box) {
            var content = box.get(AllDataComponents.TOOLBOX_INVENTORY);
            helper.assertTrue(content != null && content.getSlots() == 32, "toolbox component missing");
            for (int i = 0; i < content.getSlots(); i++) {
                helper.assertTrue(ItemStack.matches(content.getStackInSlot(i), new ItemStack(Items.IRON_INGOT, 64)), "bad contents: " + i);
            }
        }

        private void box(String name) throws IOException {
            boolean stone = name.equals("packagerstone");
            var item = stone ? new ItemStack(Items.STONE, 32) : obtainToolbox();
            if (name.startsWith("packager")) {
                var machine = rail.offset(0, 1, 2);
                level.setBlockAndUpdate(machine.east(), Blocks.BARREL.defaultBlockState());
                var input = (BarrelBlockEntity) level.getBlockEntity(machine.east());
                input.setItem(0, item);
                level.setBlockAndUpdate(machine, AllBlocks.PACKAGER.getDefaultState().setValue(BlockStateProperties.FACING, Direction.WEST));
                var pack = (com.simibubi.create.content.logistics.packager.PackagerBlockEntity) level.getBlockEntity(machine);
                pack.tick();
                pack.targetInventory.findNewCapability();
                pack.activate();
                helper.assertTrue(input.isEmpty() && !pack.heldBox.isEmpty(), "did not package source");
                for (int i = 0; i < 20; i++) pack.tick();
                var parcel = pack.inventory.extractItem(0, 1, false);
                var content = parcel.get(AllDataComponents.PACKAGE_CONTENTS);
                helper.assertTrue(content != null && pack.heldBox.isEmpty(), "package was not extracted");
                var inner = content.nonEmptyStream().toList();
                helper.assertTrue(inner.size() == 1, "wrong package size");
                if (stone) helper.assertTrue(ItemStack.matches(inner.getFirst(), new ItemStack(Items.STONE, 32)), "bad stone package");
                else verifyFullBox(inner.getFirst());
                item = parcel;
            } else if (name.equals("filtertoolbox")) {
                var filter = com.simibubi.create.AllItems.FILTER.asStack();
                player.setItemInHand(InteractionHand.MAIN_HAND, filter);
                var menu = com.simibubi.create.content.logistics.filter.FilterMenu.create(1, player.getInventory(), filter);
                menu.setCarried(item);
                menu.clicked(36, 0, net.minecraft.world.inventory.ClickType.PICKUP, player);
                menu.setCarried(ItemStack.EMPTY);
                menu.removed(player);
                verifyFullBox(filter.get(AllDataComponents.FILTER_ITEMS).nonEmptyStream().findFirst().orElseThrow());
                item = player.getInventory().removeItemNoUpdate(0);
            }
            player.getInventory().setItem(0, item);
            player.getInventory().selected = 1;
            mountedCheck(name, player);
        }

        private void sand(String name, GameType mode, boolean switchSlot) throws IOException {
            var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(new com.mojang.authlib.GameProfile(UUID.randomUUID(), "sandtest"), false);
            var p = new net.minecraft.server.level.ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
            var network = new net.minecraft.server.network.ServerGamePacketListenerImpl(level.getServer(),
                new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND), p, cookie);
            p.gameMode.changeGameModeForPlayer(mode);
            p.setPos(Vec3.atCenterOf(rail));
            var paper = com.simibubi.create.AllItems.SAND_PAPER.asStack();
            p.setItemInHand(InteractionHand.MAIN_HAND, paper);
            p.setItemInHand(InteractionHand.OFF_HAND, com.simibubi.create.AllItems.ROSE_QUARTZ.asStack());
            p.getInventory().setItem(1, com.simibubi.create.AllItems.WRENCH.asStack());
            var use = p.gameMode.useItem(p, level, paper, InteractionHand.MAIN_HAND);
            var polishing = AllDataComponents.SAND_PAPER_POLISHING;
            var polishingItem = paper.get(polishing);
            helper.assertTrue(use == InteractionResult.SUCCESS && p.isUsingItem() && polishingItem != null && p.getOffhandItem().isEmpty(), "polishing did not start");
            var change = new net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket(1);
            if (switchSlot) network.handleSetCarriedItem(change);
            network.handlePlayerAction(new net.minecraft.network.protocol.game.ServerboundPlayerActionPacket(
                net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
            if (!switchSlot) network.handleSetCarriedItem(change);
            var cargo = p.getInventory().getItem(0);
            helper.assertTrue(!p.isUsingItem() && p.getMainHandItem().is(com.simibubi.create.AllItems.WRENCH.get())
                && cargo.has(polishing) == switchSlot, "unexpected interruption state");
            mountedCheck(name, p);
        }

        private void mountedCheck(String name, Player p) throws IOException {
            var base = rail.offset(2, 0, 2);
            assemblerAt(base);
            level.setBlockAndUpdate(base.above(), Blocks.BARREL.defaultBlockState());
            var barrel = (BarrelBlockEntity) level.getBlockEntity(base.above());
            var expected = p.getInventory().getItem(0).save(level.registryAccess());
            var menu = barrel.createMenu(3, p.getInventory(), p);
            helper.assertTrue(menu != null && menu.stillValid(p), "unavailable barrel menu");
            menu.clicked(54, 0, net.minecraft.world.inventory.ClickType.QUICK_MOVE, p);
            menu.removed(p);
            helper.assertTrue(p.getInventory().getItem(0).isEmpty() && expected.equals(barrel.getItem(0).save(level.registryAccess())), "menu transfer failed");
            var source = assemble(base, 2);
            var storage = source.getContraption().getStorage().getAllItemStorages().get(BARREL);
            var before = storage.getStackInSlot(0);
            helper.assertTrue(expected.equals(before.save(level.registryAccess())), "assembly changed barrel contents");
            var a = ItemStack.parse(level.registryAccess(), expected).orElseThrow();
            var b = ItemStack.parse(level.registryAccess(), expected).orElseThrow();
            helper.assertTrue(expected.equals(a.save(level.registryAccess())) && expected.equals(b.save(level.registryAccess())), "lossy NBT roundtrip");
            var cart = pair(source, Type.RIDEABLE);
            p.setItemInHand(InteractionHand.MAIN_HAND, com.simibubi.create.AllItems.WRENCH.asStack());
            long n = recordCount();
            var event = new PlayerInteractEvent.EntityInteract(p, InteractionHand.MAIN_HAND, cart);
            MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(event);
            var refs = p.getInventory().items.stream().filter(s -> s.getItem() instanceof MinecartContraptionItem).toList();
            helper.assertTrue(cart.isRemoved() && source.isRemoved() && refs.size() == 1 && CartItemData.hasReference(refs.getFirst()) && recordCount() == n + 1,
                "Lossless cargo was refused: " + name);
            var reference = p.getInventory().removeItemNoUpdate(p.getInventory().items.indexOf(refs.getFirst()));
            CartStore.closeServer(level.getServer());
            var restored = place(reference);
            var recovered = restored.getContraption().getStorage().getAllItemStorages().get(BARREL).getStackInSlot(0);
            helper.assertTrue(expected.equals(recovered.save(level.registryAccess())), "cold decode changed cargo: " + name);
            restored.disassemble();
            var after = (BarrelBlockEntity) level.getBlockEntity(rail.above());
            helper.assertTrue(expected.equals(after.getItem(0).save(level.registryAccess())), "disassembly changed cargo: " + name);
        }

        private void mechanicalMap() throws IOException {
            var original = MapItem.create(level, rail.getX(), rail.getZ(), (byte) 0, true, false);
            // Build the mechanical crafter's 3x3 input: eight papers around a scale-0 map.
            GroupedItems grid = null;
            for (int y = 0; y < 3; y++) {
                GroupedItems row = null;
                for (int x = 0; x < 3; x++) {
                    var next = new GroupedItems(x == 1 && y == 1 ? original.copy() : new ItemStack(Items.PAPER));
                    if (row != null) row.mergeOnto(next, Pointing.LEFT);
                    row = next;
                }
                if (grid != null) grid.mergeOnto(row, Pointing.DOWN);
                grid = row;
            }
            var result = RecipeGridHandler.tryToApplyRecipe(level, grid);
            helper.assertTrue(result != null && result.is(Items.FILLED_MAP) && !result.has(DataComponents.MAP_POST_PROCESSING)
                && !original.get(DataComponents.MAP_ID).equals(result.get(DataComponents.MAP_ID))
                && MapItem.getSavedData(original, level).scale == 0 && MapItem.getSavedData(result, level).scale == 1,
                "Mechanical map expansion did not produce a distinct, finalized map");
            player.getInventory().setItem(0, result);
            player.getInventory().selected = 1;
            mountedCheck("mechanical map", player);
        }

        private void nestedItemGuards() throws IOException {
            var ops = level.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE);
            var box = loadToolbox(false);
            var filter = com.simibubi.create.AllItems.FILTER.asStack();
            var items = AllDataComponents.FILTER_ITEMS;
            filter.set(items, net.minecraft.world.item.component.ItemContainerContents.fromItems(List.of(ItemStack.EMPTY, box)));
            var parcel = com.simibubi.create.content.logistics.box.PackageItem.containing(List.of(filter));
            var encoded = ItemStack.CODEC.encodeStart(ops, parcel).getOrThrow();
            var decoded = ItemStack.CODEC.parse(ops, encoded).getOrThrow();
            helper.assertTrue(MountedItemChecks.sameItem(parcel, decoded, ops) && MountedItemChecks.sameItem(decoded, parcel, ops),
                "package / filter / toolbox must survive independent decoding");
            var moved = filter.copy();
            moved.set(items, net.minecraft.world.item.component.ItemContainerContents.fromItems(List.of(box)));
            helper.assertTrue(!MountedItemChecks.sameItem(filter, moved, ops), "sample moved between slots");
            moved.remove(items);
            helper.assertTrue(!MountedItemChecks.sameItem(filter, moved, ops), "missing sample component");
            var changed = filter.copy();
            changed.set(DataComponents.MAP_POST_PROCESSING, net.minecraft.world.item.component.MapPostProcessing.SCALE);
            helper.assertTrue(!MountedItemChecks.sameItem(filter, changed, ops), "unrelated transient component lost");
            var nestedBox = decoded.get(AllDataComponents.PACKAGE_CONTENTS).getStackInSlot(0).get(items).getStackInSlot(1);
            nestedBox.get(AllDataComponents.TOOLBOX_INVENTORY).setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 4));
            helper.assertTrue(!MountedItemChecks.sameItem(parcel, decoded, ops), "nested toolbox count changed");

            var paper = com.simibubi.create.AllItems.SAND_PAPER.asStack();
            var polishing = AllDataComponents.SAND_PAPER_POLISHING;
            var quartz = com.simibubi.create.AllItems.ROSE_QUARTZ.asStack();
            paper.set(polishing, new com.simibubi.create.content.equipment.sandPaper.SandPaperItemComponent(quartz));
            var baseline = ItemStack.CODEC.parse(ops, ItemStack.CODEC.encodeStart(ops, paper).getOrThrow()).getOrThrow();
            helper.assertTrue(MountedItemChecks.sameItem(paper, baseline, ops), "polishing round trip");
            quartz.setCount(2);
            helper.assertTrue(!MountedItemChecks.sameItem(paper, baseline, ops), "polishing count changed");
            quartz.setCount(1);
            quartz.set(DataComponents.CUSTOM_NAME, Component.literal("changed"));
            helper.assertTrue(!MountedItemChecks.sameItem(paper, baseline, ops), "polishing component changed");
            paper.remove(polishing);
            helper.assertTrue(!MountedItemChecks.sameItem(paper, baseline, ops), "polishing item lost");
        }

        private void nestedContainerCold() throws IOException {
            var ops = level.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE);
            var toolbox = loadToolbox(false).copy();
            var shulker = new ItemStack(Items.SHULKER_BOX);
            shulker.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(
                List.of(ItemStack.EMPTY, toolbox)));
            var bundle = new ItemStack(Items.BUNDLE);
            bundle.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(toolbox.copy())));
            var remote = com.simibubi.create.AllItems.LINKED_CONTROLLER.asStack();
            var slots = new java.util.ArrayList<ItemStack>(java.util.Collections.nCopies(8, ItemStack.EMPTY));
            slots.set(2, toolbox.copy());
            remote.set(AllDataComponents.LINKED_CONTROLLER_ITEMS,
                net.minecraft.world.item.component.ItemContainerContents.fromItems(slots));

            for (ItemStack container : List.of(shulker, bundle, remote)) {
                var decoded = ItemStack.CODEC.parse(ops, ItemStack.CODEC.encodeStart(ops, container).getOrThrow()).getOrThrow();
                helper.assertTrue(MountedItemChecks.sameItem(container, decoded, ops),
                    "Nested container did not survive codec read: " + container.getItem());
            }
            var movedShulker = shulker.copy();
            movedShulker.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(
                List.of(toolbox, ItemStack.EMPTY)));
            helper.assertTrue(!MountedItemChecks.sameItem(shulker, movedShulker, ops),
                "Shulker sample moved slots without detection");
            var reducedToolbox = ItemStack.CODEC.parse(ops, ItemStack.CODEC.encodeStart(ops, toolbox).getOrThrow()).getOrThrow();
            var reducedInventory = new ToolboxInventory(null);
            reducedInventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 4));
            reducedToolbox.set(AllDataComponents.TOOLBOX_INVENTORY, reducedInventory);
            var changedBundle = new ItemStack(Items.BUNDLE);
            changedBundle.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(reducedToolbox)));
            helper.assertTrue(!MountedItemChecks.sameItem(bundle, changedBundle, ops),
                "Bundle nested toolbox count changed without detection");
            var movedSlots = new java.util.ArrayList<ItemStack>(java.util.Collections.nCopies(8, ItemStack.EMPTY));
            movedSlots.set(3, reducedToolbox);
            var changedRemote = remote.copy();
            changedRemote.set(AllDataComponents.LINKED_CONTROLLER_ITEMS,
                net.minecraft.world.item.component.ItemContainerContents.fromItems(movedSlots));
            helper.assertTrue(!MountedItemChecks.sameItem(remote, changedRemote, ops),
                "Wireless remote sample moved frequency slots or changed count without detection");

            var inventory = assembly.getContraption().getStorage().getAllItemStorages().get(BARREL);
            helper.assertTrue(inventory.insertItem(2, shulker, false).isEmpty()
                && inventory.insertItem(3, bundle, false).isEmpty()
                && inventory.insertItem(4, remote, false).isEmpty(), "Could not mount nested container samples");
            var stale = MinecartContraptionItem.create(Type.RIDEABLE, assembly);
            var movedCargo = new java.util.ArrayList<ItemStack>(java.util.Collections.nCopies(2, ItemStack.EMPTY));
            movedCargo.set(0, toolbox.copy());
            var changedShulker = shulker.copy();
            changedShulker.set(DataComponents.CONTAINER,
                net.minecraft.world.item.component.ItemContainerContents.fromItems(movedCargo));
            inventory.setStackInSlot(2, changedShulker);
            long before = recordCount();
            helper.assertTrue(CartPayloads.externalize(stale, assembly).isEmpty() && recordCount() == before,
                "Published stale payload after shulker nested sample moved");

            var cart = pair(assembly, Type.RIDEABLE);
            ItemStack reference = wrench(cart, true);
            var expectedShulker = inventory.getStackInSlot(2).save(level.registryAccess());
            var expectedBundle = inventory.getStackInSlot(3).save(level.registryAccess());
            var expectedRemote = inventory.getStackInSlot(4).save(level.registryAccess());
            CartStore.closeServer(level.getServer());
            var restored = place(reference);
            var recovered = restored.getContraption().getStorage().getAllItemStorages().get(BARREL);
            helper.assertTrue(expectedShulker.equals(recovered.getStackInSlot(2).save(level.registryAccess()))
                && expectedBundle.equals(recovered.getStackInSlot(3).save(level.registryAccess()))
                && expectedRemote.equals(recovered.getStackInSlot(4).save(level.registryAccess())),
                "Nested shulker/bundle/wireless remote cargo changed on cold read");
        }

        private ItemStack loadToolbox(boolean empty) {
            var box = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("create", "red_toolbox")).getDefaultInstance();
            var content = new ToolboxInventory(null);
            content.setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 5));
            if (empty) {
                content.setStackInSlot(0, ItemStack.EMPTY); // Retain the now-empty compartment's filter.
            }
            box.set(AllDataComponents.TOOLBOX_INVENTORY, content);
            var inventory = assembly.getContraption().getStorage().getAllItemStorages().get(BARREL);
            helper.assertTrue(!box.isEmpty() && inventory.insertItem(1, box, false).isEmpty(), "Could not mount toolbox");
            return inventory.getStackInSlot(1);
        }

        private void toolbox(boolean empty) {
            // ToolboxInventory.equals compares filter stacks by identity. Compare the complete persisted representation.
            var expected = loadToolbox(empty).save(level.registryAccess());
            var restored = redeploy(pair(assembly, Type.RIDEABLE));
            var inventory = restored.getContraption().getStorage().getAllItemStorages().get(BARREL);
            helper.assertTrue(expected.equals(inventory.getStackInSlot(1).save(level.registryAccess())), "Mounted toolbox changed");
            restored.disassemble();
            assertDisassembledCargo();
            var actual = ((BarrelBlockEntity) level.getBlockEntity(rail.above())).getItem(1);
            helper.assertTrue(expected.equals(actual.save(level.registryAccess()))
                && actual.get(AllDataComponents.TOOLBOX_INVENTORY).getStackInSlot(0).getCount() == (empty ? 0 : 5),
                "Disassembly changed toolbox contents or filters");
        }

        private void changedToolbox() throws IOException {
            var box = loadToolbox(false);
            var stale = MinecartContraptionItem.create(Type.RIDEABLE, assembly);
            box.get(AllDataComponents.TOOLBOX_INVENTORY).setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 4));
            long before = recordCount();
            helper.assertTrue(CartPayloads.externalize(stale, assembly).isEmpty() && recordCount() == before,
                "Published a stale toolbox after its contents changed");
        }

        private void lostOnWrite(String kind) throws IOException {
            ItemStack inline = MinecartContraptionItem.create(Type.RIDEABLE, assembly);
            CompoundTag data = inline.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA).copy();
            helper.assertTrue(!data.getList(kind, Tag.TAG_COMPOUND).isEmpty(), "Missing source storage: " + kind);
            data.remove(kind);
            inline.set(AllDataComponents.MINECRAFT_CONTRAPTION_DATA, data);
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
            CompoundTag data = stack.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA).copy();
            edit.accept(data);
            UUID id = UUID.randomUUID();
            try (var stream = Files.newOutputStream(records.resolve(id + ".nbt"), StandardOpenOption.CREATE_NEW)) {
                NbtIo.writeCompressed(data, stream);
            }
            stack.remove(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putUUID("cart_vault", id));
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
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, reject);
            try {
                if (dispenser == null) {
                    helper.assertTrue(useHand(player, InteractionHand.MAIN_HAND, rail) == InteractionResult.FAIL,
                        "Interrupted placement reported success");
                } else {
                    pulse.run();
                }
            } finally {
                NeoForge.EVENT_BUS.unregister(reject);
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
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, moveSource);
            NeoForge.EVENT_BUS.addListener(EntityLeaveLevelEvent.class, interruptCleanup);
            try {
                helper.assertTrue(useHand(player, InteractionHand.MAIN_HAND, rail) == InteractionResult.FAIL,
                    "Source change during join did not refuse placement");
            } finally {
                NeoForge.EVENT_BUS.unregister(moveSource);
                NeoForge.EVENT_BUS.unregister(interruptCleanup);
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
