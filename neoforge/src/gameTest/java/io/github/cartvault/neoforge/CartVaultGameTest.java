package io.github.cartvault.neoforge;

import java.util.UUID;
import java.util.function.Consumer;

import com.simibubi.create.AllDataComponents;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem;
import com.simibubi.create.content.contraptions.mounted.MountedContraption;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.AbstractMinecart.Type;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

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
        helper.assertTrue(CartPayloads.hasReference(reference), "Pickup did not write a UUID");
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
