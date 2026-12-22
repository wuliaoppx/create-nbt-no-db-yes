package io.github.cartvault.forge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem;
import com.simibubi.create.content.contraptions.mounted.MountedContraption;
import com.simibubi.create.infrastructure.gametest.CreateGameTests;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.AbstractMinecart.Type;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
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
            BuiltInRegistries.ITEM.get(new ResourceLocation("create", "wrench")).getDefaultInstance());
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

    private static final class TestContraption extends MountedContraption {
        private TestContraption() {
            anchor = BlockPos.ZERO;
            bounds = new AABB(BlockPos.ZERO);
            getBlocks().put(BlockPos.ZERO, new StructureBlockInfo(BlockPos.ZERO, Blocks.OAK_PLANKS.defaultBlockState(), null));
        }
    }
}
