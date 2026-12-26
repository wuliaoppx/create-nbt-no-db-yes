package vaultprobe;

import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.api.behaviour.movement.MovementBehaviour;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import com.zurrtum.create.content.contraptions.actors.psi.PortableStorageInterfaceBlock;
import com.zurrtum.create.content.contraptions.actors.psi.PortableStorageInterfaceBlockEntity;
import com.zurrtum.create.content.contraptions.behaviour.MovementContext;
import com.zurrtum.create.content.kinetics.deployer.DeployerBlockEntity;
import com.zurrtum.create.content.kinetics.deployer.DeployerPlayer;
import com.zurrtum.create.content.kinetics.drill.DrillMovementBehaviour;
import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static vaultprobe.SmokeChecks.BASE;
import static vaultprobe.SmokeChecks.CARGO;
import static vaultprobe.SmokeChecks.RAIL;
import static vaultprobe.SmokeChecks.check;

/** Exercise actual actor saves, not just the presence of the right block in the palette. */
record ActorChecks(SmokeChecks smoke, ServerLevel level, PayloadChecks payloads) {
    void verify() throws Exception {
        var drill = smoke.capture(smoke.assemble(AllBlocks.MECHANICAL_DRILL));
        payloads.actor(drill, false);
        smoke.restore(drill, Direction.NORTH, "drill-save-reload", cart -> {
            actor(cart.assembly(), AllBlocks.MECHANICAL_DRILL);
            var loaded = reload(cart.assembly());
            actor(loaded, AllBlocks.MECHANICAL_DRILL);
            save(loaded);
            cart.assembly().disassemble();
            check(level.getBlockState(RAIL.above()).is(AllBlocks.MECHANICAL_DRILL), "disassembled drill");
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });
        var activeBreaker = payloads.activeBreaker(drill);
        smoke.restore(activeBreaker, Direction.NORTH, "drill-active-breaker-resume", cart -> {
            var context = actor(cart.assembly(), AllBlocks.MECHANICAL_DRILL);
            check(context.stall && context.data.read("BreakingPos", BlockPos.CODEC).orElse(null)
                .equals(CARGO.above()) && context.data.getIntOr("Progress", -1) == 4
                && context.data.getIntOr("TicksUntilNextProgress", -1) == 1
                && context.data.getIntOr("WaitingTicks", -1) == 7
                && context.data.read("LastPos", BlockPos.CODEC).orElse(null).equals(CARGO),
                "active breaker state survives relocation without stale-wait reset");
            cart.assembly().discard();
        });
        deployer(true);
        deployer(false);
        runningDeployerInventory();
        var roller = smoke.capture(smoke.assemble(AllBlocks.MECHANICAL_ROLLER));
        payloads.roller(roller);
        smoke.restore(roller, Direction.NORTH, "roller-save-reload", cart -> {
            actor(reload(cart.assembly()), AllBlocks.MECHANICAL_ROLLER);
            cart.assembly().tick();
            cart.assembly().disassemble();
            check(level.getBlockState(RAIL.above()).is(AllBlocks.MECHANICAL_ROLLER), "disassembled roller");
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });
        psiStaticReplay();
        fallingDrillReplay();
    }

    private void psiStaticReplay() throws Exception {
        level.setBlockAndUpdate(BASE.above(), AllBlocks.PORTABLE_STORAGE_INTERFACE.defaultBlockState()
            .setValue(PortableStorageInterfaceBlock.FACING, Direction.EAST));
        var fixture = smoke.mountExisting(EntityType.MINECART);
        var context = actor(fixture.assembly(), AllBlocks.PORTABLE_STORAGE_INTERFACE);
        fixture.assembly().tickActors();
        fixture.assembly().tickActors();
        check(!context.firstMovement && !context.data.contains("WorkingPos"), "PSI starts stationary without endpoint");
        var fixedPos = BlockPos.containing(context.position).relative(Direction.EAST);
        var reference = smoke.capture(fixture);
        level.setBlockAndUpdate(fixedPos, AllBlocks.PORTABLE_STORAGE_INTERFACE.defaultBlockState()
            .setValue(PortableStorageInterfaceBlock.FACING, Direction.WEST));
        check(level.getBlockEntity(fixedPos) instanceof PortableStorageInterfaceBlockEntity,
            "fixed PSI block entity exists before same-coordinate replay");
        level.setBlockAndUpdate(BASE, Blocks.RAIL.defaultBlockState());
        smoke.restoreAt(reference, Direction.NORTH, "psi-static-same-coordinate-replay", BASE, fixedPos, false, cart -> {
            var restored = actor(cart.assembly(), AllBlocks.PORTABLE_STORAGE_INTERFACE);
            cart.assembly().tickActors();
            cart.assembly().tickActors();
            var endpoint = (PortableStorageInterfaceBlockEntity) level.getBlockEntity(fixedPos);
            boolean workingPos = restored.data.contains("WorkingPos");
            boolean transferring = endpoint.isTransferring();
            System.out.println("CART_VAULT_PROBE psi-static-replay firstMovement=" + restored.firstMovement
                + " workingPos=" + workingPos + " transferring=" + transferring + " fixed=" + fixedPos
                + " stationaryTicks=2");
            check(workingPos && transferring, "same-coordinate PSI replay must rescan and reconnect while stationary");
            cart.assembly().discard();
        });
        level.removeBlockEntity(fixedPos);
        level.setBlockAndUpdate(fixedPos, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(BASE, AllBlocks.CART_ASSEMBLER.defaultBlockState());
    }

    private void fallingDrillReplay() throws Exception {
        var fixture = smoke.assemble(AllBlocks.MECHANICAL_DRILL);
        var context = actor(fixture.assembly(), AllBlocks.MECHANICAL_DRILL);
        var drill = (DrillMovementBehaviour) MovementBehaviour.REGISTRY.get(context.state);
        var oldPos = BASE.above(3);
        level.setBlockAndUpdate(oldPos, Blocks.GRAVEL.defaultBlockState());
        level.setBlockAndUpdate(oldPos.above(), Blocks.GRAVEL.defaultBlockState());
        drill.visitNewPosition(context, oldPos);
        context.data.putInt("Progress", 9);
        context.data.putInt("TicksUntilNextProgress", 0);
        context.motion = new Vec3(1, 0, 0);
        context.relativeMotion = context.motion;
        drill.tickBreaker(context);
        check(level.getBlockState(oldPos).is(Blocks.GRAVEL) && level.getBlockState(oldPos.above()).isAir(),
            "drill breaks the top of a gravel stack");
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(oldPos).inflate(2))) {
            drop.discard();
        }
        check(context.data.getIntOr("WaitingTicks", -1) == 10
            && context.data.read("LastPos", BlockPos.CODEC).orElseThrow().equals(oldPos),
            "falling gravel break leaves ten-tick wait at original position");
        var reference = smoke.capture(fixture);
        smoke.restoreAt(reference, Direction.NORTH, "drill-falling-gravel-replay", RAIL, false, cart -> {
            var restored = actor(cart.assembly(), AllBlocks.MECHANICAL_DRILL);
            boolean waitingAfterPlacement = restored.data.contains("WaitingTicks");
            boolean lastPosAfterPlacement = restored.data.contains("LastPos");
            for (int tick = 0; tick < 11; tick++) {
                cart.assembly().tickActors();
            }
            var revisit = restored.data.read("BreakingPos", BlockPos.CODEC).orElse(null);
            boolean oldCoordinateRevisited = oldPos.equals(revisit);
            System.out.println("CART_VAULT_PROBE drill-gravel-replay waitingAfterPlacement=" + waitingAfterPlacement
                + " lastPosAfterPlacement=" + lastPosAfterPlacement + " breakingPosAfter11Ticks=" + revisit
                + " oldCoordinateRevisited=" + oldCoordinateRevisited);
            check(!waitingAfterPlacement && !lastPosAfterPlacement && !oldCoordinateRevisited,
                "restored drill must not replay an absolute LastPos from the old world");
            cart.assembly().discard();
        });
        level.setBlockAndUpdate(oldPos.above(), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(oldPos, Blocks.AIR.defaultBlockState());
    }

    private void runningDeployerInventory() throws Exception {
        var fixture = smoke.assemble(AllBlocks.DEPLOYER);
        var running = fixture.assembly();
        save(running);
        var source = ((DeployerPlayer) actor(running, AllBlocks.DEPLOYER).temporaryData).cast();
        var iron = new ItemStack(Items.IRON_INGOT);
        var emeralds = new ItemStack(Items.EMERALD, 3);
        source.setItemInHand(MAIN_HAND, iron.copy());
        source.getInventory().setItem(7, emeralds.copy());
        for (int cycle = 1; cycle <= 2; cycle++) {
            var loaded = reload(running);
            save(loaded);
            checkHand(loaded, iron);
            var player = ((DeployerPlayer) actor(loaded, AllBlocks.DEPLOYER).temporaryData).cast();
            var inventory = player.getInventory();
            check(ItemStack.matches(emeralds, inventory.getItem(7)) && inventory.countItem(Items.EMERALD) == 3
                && inventory.countItem(Items.IRON_INGOT) == 1, "running deployer lost or duplicated cargo on save " + cycle);
            if (running != fixture.assembly()) {
                running.discard();
            }
            running = loaded;
        }
        var reloaded = ((DeployerPlayer) actor(running, AllBlocks.DEPLOYER).temporaryData).cast();
        reloaded.getInventory().setItem(7, ItemStack.EMPTY);
        var cleared = reload(running);
        save(cleared);
        checkHand(cleared, iron);
        var afterClear = ((DeployerPlayer) actor(cleared, AllBlocks.DEPLOYER).temporaryData).cast();
        check(afterClear.getInventory().countItem(Items.EMERALD) == 0, "running deployer restored a cleared slot");
        running.discard();
        cleared.discard();
        fixture.checkMounted(level);
        check(ItemStack.matches(emeralds, source.getInventory().getItem(7)), "world save changed the live deployer");
        fixture.assembly().discard();
        fixture.cart().discard();
        SmokeChecks.ok("deployer-running-inventory-reload");
    }

    private void deployer(boolean clear) throws Exception {
        var fixture = smoke.assemble(AllBlocks.DEPLOYER);
        var assembly = fixture.assembly();
        save(assembly); // Create initializes the actor's simulated player lazily.
        var context = actor(assembly, AllBlocks.DEPLOYER);
        var player = ((DeployerPlayer) context.temporaryData).cast();
        var iron = new ItemStack(Items.IRON_INGOT);
        player.setItemInHand(MAIN_HAND, iron.copy());
        var previous = save(assembly).getCompound("Contraption").orElseThrow().getList("Actors").orElseThrow()
            .getCompound(0).orElseThrow().getCompound("Data").orElseThrow();
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        check(ItemStack.CODEC.encodeStart(ops, iron).getOrThrow().equals(previous.get("HeldItem")),
            "the first entity save must actually persist one iron ingot");
        if (clear) {
            player.setItemInHand(MAIN_HAND, ItemStack.EMPTY);
            check(player.getMainHandItem().isEmpty(), "cleared the simulated hand before pickup");
        }
        var reference = smoke.capture(fixture);
        if (clear) {
            payloads.actor(reference, true);
        } else {
            var inventoryOnly = payloads.heldItem(reference);
            smoke.restore(payloads.deployerOverflow(reference), Direction.NORTH, "deployer-overflow-restored", cart -> {
                cart.assembly().disassemble();
                var deployer = (DeployerBlockEntity) level.getBlockEntity(RAIL.above());
                var overflow = deployer.overflowItems;
                check(overflow.size() == 2 && ItemStack.matches(SmokeChecks.diamonds(), overflow.getFirst())
                    && overflow.get(1).isEmpty(), "deployer overflow retains named cargo and empty entries");
                level.removeBlockEntity(RAIL.above());
                level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
            });
            smoke.restore(inventoryOnly, Direction.NORTH, "deployer-inventory-only", cart -> {
                save(cart.assembly());
                checkHand(cart.assembly(), iron);
                var restoredContext = actor(cart.assembly(), AllBlocks.DEPLOYER);
                var inventory = ((DeployerPlayer) restoredContext.temporaryData).cast().getInventory();
                var extra = new ItemStack(Items.IRON_INGOT, 3);
                check(ItemStack.matches(extra, inventory.getItem(7)), "restored secondary deployer inventory slot");
                cart.assembly().disassemble();
                var block = level.getBlockEntity(RAIL.above()).saveWithFullMetadata(level.registryAccess());
                var items = block.getCompound("Inventory").orElseThrow().getList("Inventory").orElseThrow();
                check(items.size() == 2, "inventory-only deployer should retain exactly two slots");
                for (int index = 0; index < items.size(); index++) {
                    var slot = items.getCompound(index).orElseThrow();
                    check(slot.getByte("Slot").orElseThrow() == (index == 0 ? 0 : 7)
                        && ItemStack.matches(index == 0 ? iron : extra, ItemStack.CODEC.parse(ops, slot).getOrThrow()),
                        "inventory-only deployer cargo after disassembly");
                }
                level.removeBlockEntity(RAIL.above());
                level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
            });
        }
        var expected = clear ? ItemStack.EMPTY : iron;
        smoke.restore(reference, Direction.NORTH, clear ? "deployer-saved-cleared" : "deployer-saved-held", cart -> {
            // Save before touching the restored fake player. A lazy, uninitialized hand isn't an empty hand.
            var reloaded = reload(cart.assembly());
            checkHand(cart.assembly(), expected);
            save(reloaded);
            checkHand(reloaded, expected);
            cart.assembly().disassemble();
            check(level.getBlockState(RAIL.above()).is(AllBlocks.DEPLOYER), "disassembled deployer");
            var block = level.getBlockEntity(RAIL.above()).saveWithFullMetadata(level.registryAccess());
            var items = block.getCompound("Inventory").orElseThrow().getList("Inventory").orElseThrow();
            check(items.size() == (clear ? 0 : 1), "deployer inventory after disassembly: " + items);
            if (!clear) {
                var slot = items.getCompound(0).orElseThrow();
                check(slot.getByte("Slot").orElseThrow() == 0 && ItemStack.matches(iron,
                    ItemStack.CODEC.parse(ops, slot).getOrThrow()), "exactly one ingot in deployer slot zero");
            }
            level.removeBlockEntity(RAIL.above());
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });
    }

    private static MovementContext actor(OrientedContraptionEntity assembly, Block block) {
        var actors = assembly.getContraption().getActors();
        check(actors.size() == 1, "expected one actor for " + block);
        var context = actors.getFirst().getRight();
        check(CARGO.equals(context.localPos) && context.state.is(block), "wrong actor position or type");
        return context;
    }

    private static void checkHand(OrientedContraptionEntity assembly, ItemStack expected) {
        var context = actor(assembly, AllBlocks.DEPLOYER);
        var player = ((DeployerPlayer) context.temporaryData).cast();
        check(ItemStack.matches(expected, player.getMainHandItem()), "restored deployer hand: " + player.getMainHandItem());
    }

    private CompoundTag save(OrientedContraptionEntity assembly) {
        var problems = new ProblemReporter.Collector();
        var output = TagValueOutput.createWithContext(problems, level.registryAccess());
        assembly.saveWithoutId(output);
        check(problems.isEmpty(), "entity save: " + problems.getReport());
        return output.buildResult();
    }

    private OrientedContraptionEntity reload(OrientedContraptionEntity assembly) {
        var problems = new ProblemReporter.Collector();
        var input = TagValueInput.create(problems, level.registryAccess(), save(assembly));
        // This second instance is only a decode check. Never register it alongside the original UUID.
        var loaded = EntityType.create(assembly.getType(), input, level, EntitySpawnReason.LOAD).orElseThrow();
        check(problems.isEmpty(), "entity reload: " + problems.getReport());
        return (OrientedContraptionEntity) loaded;
    }
}
