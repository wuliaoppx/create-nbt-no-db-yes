package vaultsmoke;

import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.AllDataComponents;
import com.zurrtum.create.AllItems;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import com.zurrtum.create.content.contraptions.mounted.MinecartContraptionItem;
import com.zurrtum.create.content.contraptions.mounted.MountedContraption;
import com.zurrtum.create.content.kinetics.deployer.DeployerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.core.dispenser.DispenseItemBehavior;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

@Mixin(DedicatedServer.class)
public abstract class DedicatedServerSmoke {
    @Inject(method = "initServer", at = @At("RETURN"))
    private void vaultSmoke$run(CallbackInfoReturnable<Boolean> callback) {
        if (!callback.getReturnValueZ()) {
            return;
        }
        var server = (DedicatedServer) (Object) this;
        try {
            vaultSmoke$verify(server);
            System.out.println("CART_VAULT_SMOKE_PASS");
        } catch (Exception | AssertionError failure) {
            System.err.println("CART_VAULT_SMOKE_FAILED");
            failure.printStackTrace();
        }
        server.halt(false);
    }

    @Unique
    private static void vaultSmoke$verify(DedicatedServer server) throws Exception {
        var level = server.overworld();
        var player = DeployerPlayer.create(level, null, null).cast();
        player.setItemInHand(InteractionHand.MAIN_HAND, AllItems.WRENCH.getDefaultInstance());
        BlockPos pos = new BlockPos(0, 110, 0);
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, AllBlocks.CART_ASSEMBLER.defaultBlockState());
        level.setBlockAndUpdate(pos.above(), Blocks.STONE.defaultBlockState());
        var mounted = new MountedContraption();
        vaultSmoke$check(mounted.assemble(level, pos), "Create assembly");
        var cart = AbstractMinecart.createMinecart(level, 0.5, 110.15, 0.5, EntityType.MINECART,
            EntitySpawnReason.SPAWN_ITEM_USE, ItemStack.EMPTY, null);
        cart.setCustomName(Component.literal("Create:NBT No！DB Yes！ smoke cart"));
        level.addFreshEntity(cart);
        var oriented = OrientedContraptionEntity.create(level, mounted, Direction.NORTH);
        vaultSmoke$check(oriented.startRiding(cart), "mount");
        oriented.setPos(cart.getX(), cart.getY(), cart.getZ());
        level.addFreshEntity(oriented);
        ItemStack inline = MinecartContraptionItem.create(EntityType.MINECART, oriented);
        var cartItem = (MinecartContraptionItem) inline.getItem();

        Path folder = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("cart_vault");
        Files.createDirectories(folder.getParent());
        Files.createFile(folder);
        vaultSmoke$check(MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(player,
            InteractionHand.MAIN_HAND, cart) == InteractionResult.FAIL, "blocked write cancels pickup");
        vaultSmoke$check(cart.isAlive() && oriented.isAlive(), "blocked write preserves entities");
        Files.delete(folder);

        vaultSmoke$check(MinecartContraptionItem.wrenchCanBeUsedToPickUpMinecartContraptions(player,
            InteractionHand.MAIN_HAND, cart) == InteractionResult.SUCCESS, "wrench pickup succeeds");
        vaultSmoke$check(cart.isRemoved() && oriented.isRemoved(), "pickup discards mounted entities");
        ItemStack stored = ItemStack.EMPTY;
        for (int i = 0; i < player.getInventory().getContainerSize(); ++i) {
            ItemStack slot = player.getInventory().getItem(i);
            if (slot.is(cartItem)) {
                stored = slot;
                break;
            }
        }
        vaultSmoke$check(!stored.isEmpty(), "pickup delivers item");
        vaultSmoke$check(!stored.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA), "no inline data after pickup");
        vaultSmoke$check(stored.getHoverName().getString().equals("Create:NBT No！DB Yes！ smoke cart"), "named pickup");
        var custom = stored.get(DataComponents.CUSTOM_DATA).copyTag();
        vaultSmoke$check(custom.getIntArray("cart_vault").orElseThrow().length == 4, "four-int UUID");
        UUID id = custom.read("cart_vault", UUIDUtil.CODEC).orElseThrow();
        Path record = folder.resolve(id + ".nbt");
        byte[] contents = Files.readAllBytes(record);
        vaultSmoke$check(contents.length > 20, "world sidecar gzip exists");
        CustomData.update(DataComponents.CUSTOM_DATA, stored, tag -> tag.putString("vault_smoke", "preserve"));

        BlockPos rail = pos.offset(3, 0, 0);
        level.setBlockAndUpdate(rail.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(rail, Blocks.RAIL.defaultBlockState());
        ItemStack validPlacement = stored.copy();
        Path moved = folder.resolve(id + ".held-for-cache-test");
        Files.move(record, moved);
        try {
            vaultSmoke$check(vaultSmoke$place(cartItem, player, rail, validPlacement) == InteractionResult.SUCCESS,
                "first player placement uses the cache without opening the file");
        } finally {
            Files.move(moved, record);
        }
        vaultSmoke$check(validPlacement.isEmpty(), "server consumes original held item");
        vaultSmoke$check(!stored.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA), "inventory stays compact");
        vaultSmoke$confirmCart(level, rail, true);

        UUID corruptId = UUID.randomUUID();
        contents[contents.length - 8] ^= 1;
        Files.write(folder.resolve(corruptId + ".nbt"), contents);
        UUID invalidPayloadId = UUID.randomUUID();
        var invalidPayload = inline.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA).copy();
        invalidPayload.getCompoundOrEmpty("Blocks").getListOrEmpty("BlockList").getCompound(0).orElseThrow()
            .putInt("State", Integer.MAX_VALUE);
        NbtIo.writeCompressed(invalidPayload, folder.resolve(invalidPayloadId + ".nbt"));
        ItemStack corrupt = vaultSmoke$withId(stored, corruptId);
        ItemStack invalidPayloadItem = vaultSmoke$withId(stored, invalidPayloadId);
        ItemStack missing = vaultSmoke$withId(stored, UUID.randomUUID());
        ItemStack malformed = stored.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, malformed, tag -> tag.putString("cart_vault", "broken"));
        for (ItemStack invalid : List.of(corrupt, invalidPayloadItem, missing, malformed)) {
            vaultSmoke$check(vaultSmoke$place(cartItem, player, rail, invalid) == InteractionResult.FAIL,
                "player rejects invalid reference");
            vaultSmoke$check(invalid.getCount() == 1 && !invalid.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA),
                "failed player use retains original item");
            vaultSmoke$confirmCart(level, rail, false);
        }

        ItemStack legacy = vaultSmoke$withId(inline, UUID.randomUUID());
        vaultSmoke$check(vaultSmoke$place(cartItem, player, rail, legacy) == InteractionResult.SUCCESS,
            "legacy inline item places normally");
        vaultSmoke$confirmCart(level, rail, true);

        BlockPos dispenserPos = rail.north();
        var state = Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.SOUTH);
        level.setBlockAndUpdate(dispenserPos, state);
        var blockEntity = (DispenserBlockEntity) level.getBlockEntity(dispenserPos);
        var source = new BlockSource(level, dispenserPos, state, blockEntity);
        var field = MinecartContraptionItem.class.getDeclaredField("DISPENSER_BEHAVIOR");
        field.setAccessible(true);
        var behavior = (DispenseItemBehavior) field.get(null);
        for (ItemStack invalid : List.of(corrupt, invalidPayloadItem, missing, malformed)) {
            vaultSmoke$check(behavior.dispense(source, invalid) == invalid && invalid.getCount() == 1,
                "dispenser rejects invalid reference and retains stack");
            vaultSmoke$confirmCart(level, rail, false);
        }
        ItemStack validDispense = stored.copy();
        vaultSmoke$check(behavior.dispense(source, validDispense).isEmpty(), "dispenser consumes valid item");
        vaultSmoke$check(!validDispense.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA),
            "dispenser item stays compact");
        vaultSmoke$confirmCart(level, rail, true);
        vaultSmoke$check(Files.exists(folder.resolve(id + ".nbt")), "file remains for other references");
        vaultSmoke$check(stored.get(DataComponents.CUSTOM_DATA).copyTag().getString("vault_smoke")
            .orElseThrow().equals("preserve"), "unrelated custom data remains intact");
    }

    @Unique
    private static InteractionResult vaultSmoke$place(MinecartContraptionItem item, ServerPlayer player,
        BlockPos pos, ItemStack stack) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        return item.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false)));
    }

    @Unique
    private static ItemStack vaultSmoke$withId(ItemStack item, UUID id) {
        var copy = item.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, copy, tag -> tag.store("cart_vault", UUIDUtil.CODEC, id));
        return copy;
    }

    @Unique
    private static void vaultSmoke$confirmCart(ServerLevel level, BlockPos rail, boolean present) {
        var carts = level.getEntitiesOfClass(AbstractMinecart.class, new AABB(rail).inflate(1));
        vaultSmoke$check(carts.size() == (present ? 1 : 0), "expected cart spawn state " + present);
        if (present) {
            var cart = carts.getFirst();
            vaultSmoke$check(cart.getFirstPassenger() instanceof OrientedContraptionEntity entity
                && entity.getContraption().getBlocks().size() >= 2, "restored mounted block payload");
            cart.getFirstPassenger().discard();
            cart.discard();
        }
    }

    @Unique
    private static void vaultSmoke$check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
        System.out.println("CART_VAULT_SMOKE_OK " + description);
    }
}
