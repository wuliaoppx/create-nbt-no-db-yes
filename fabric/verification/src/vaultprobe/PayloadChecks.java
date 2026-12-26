package vaultprobe;

import com.zurrtum.create.AllDataComponents;
import io.github.cartvault.fabric.CartVault;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static vaultprobe.SmokeChecks.check;
import static vaultprobe.SmokeChecks.id;
import static vaultprobe.SmokeChecks.ok;
import static vaultprobe.SmokeChecks.withId;

/** Bad read fixtures bypass the production writer and never reuse a valid record's UUID. */
record PayloadChecks(SmokeChecks smoke, ServerLevel level, Path folder) {
    void verify(ItemStack stone, ItemStack barrel, ItemStack tank, ItemStack inline) throws IOException {
        byte[] contents = Files.readAllBytes(recordPath(stone));
        contents[contents.length - 8] ^= 1; // gzip CRC, not the NBT document
        var corrupt = withId(stone, UUID.randomUUID());
        Files.write(recordPath(corrupt), contents);
        smoke.rejectBoth(corrupt, "corrupt gzip trailer");
        smoke.rejectBoth(withId(stone, UUID.randomUUID()), "missing record");
        var malformed = stone.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, malformed, tag -> tag.putString("cart_vault", "broken"));
        smoke.rejectBoth(malformed, "malformed UUID");

        bad(barrel, "unknown contraption type", tag -> tag.putString("Type", "removed:mounted"));
        bad(barrel, "unknown storage type", tag -> storage(tag, "items").putString("type", "removed:barrel"));
        bad(barrel, "unknown item", tag -> storage(tag, "items").getCompound("value").orElseThrow()
            .getCompound("items").orElseThrow().getCompound("0").orElseThrow().putString("id", "removed:diamond"));
        bad(barrel, "missing storage", tag -> first(tag, "items").remove("storage"));
        bad(barrel, "missing entire inventory", tag -> tag.getList("items").orElseThrow().clear());
        bad(barrel, "invalid item count", tag -> storage(tag, "items").getCompound("value").orElseThrow()
            .getCompound("items").orElseThrow().getCompound("0").orElseThrow().putInt("count", -1));
        bad(barrel, "missing mounted position", tag -> first(tag, "items").remove("pos"));
        bad(barrel, "duplicate mounted position", tag -> tag.getList("items").orElseThrow().add(first(tag, "items").copy()));
        bad(barrel, "unknown block", tag -> barrelState(tag).putString("Name", "removed:barrel"));
        bad(barrel, "invalid block property", tag -> barrelState(tag).getCompound("Properties").orElseThrow()
            .putString("facing", "sideways"));
        bad(stone, "missing anchor", tag -> removeBlock(tag, BlockPos.ZERO));
        bad(stone, "anchor only", tag -> removeBlock(tag, BlockPos.ZERO.above()));
        bad(barrel, "empty block list", tag -> blocks(tag).clear());
        bad(barrel, "duplicate Pos", tag -> blocks(tag).add(blocks(tag).getCompound(0).orElseThrow().copy()));
        bad(barrel, "missing Pos", tag -> blocks(tag).getCompound(0).orElseThrow().remove("Pos"));
        bad(barrel, "missing State", tag -> blocks(tag).getCompound(0).orElseThrow().remove("State"));
        bad(barrel, "invalid State index", tag -> blocks(tag).getCompound(0).orElseThrow().putInt("State", Integer.MAX_VALUE));
        bad(tank, "unknown fluid storage type", tag -> storage(tag, "fluids").putString("type", "removed:tank"));
        bad(tank, "unknown fluid", tag -> fluid(tag).putString("id", "removed:water"));
        bad(tank, "negative fluid amount", tag -> fluid(tag).putInt("amount", -1));
        bad(tank, "tank-over-capacity", tag -> fluid(tag).putInt("amount",
            storage(tag, "fluids").getInt("capacity").orElseThrow() + 1));
        bad(tank, "tank-oversized-handler", tag -> {
            var tankData = storage(tag, "fluids");
            tankData.putInt("capacity", tankData.getInt("capacity").orElseThrow() * 2);
        });
        bad(tank, "missing fluid amount", tag -> fluid(tag).remove("amount"));
        bad(tank, "missing fluid storage", tag -> first(tag, "fluids").remove("storage"));
        bad(tank, "missing entire tank", tag -> tag.getList("fluids").orElseThrow().clear());

        writeBoundaries(inline);
    }

    private void bad(ItemStack template, String label, Consumer<CompoundTag> mutate) throws IOException {
        var baseline = read(template);
        var broken = baseline.copy();
        mutate.accept(broken);
        check(!baseline.equals(broken), label + ": fixture mutation did not match the upstream format");
        var reference = withId(template, UUID.randomUUID());
        NbtIo.writeCompressed(broken, recordPath(reference));
        check(broken.equals(read(reference)), label + ": bad fixture did not round trip through NBT");
        smoke.rejectBoth(reference, label);
    }

    void actor(ItemStack reference, boolean deployer) throws IOException {
        check(read(reference).getList("Actors").orElseThrow().size() == 1, "one actor in the actual record");
        if (deployer) {
            bad(reference, "deployer-missing-data", tag -> {
                for (var entry : blocks(tag)) {
                    var block = (CompoundTag) entry;
                    if (block.getLong("Pos").orElseThrow() == SmokeChecks.CARGO.asLong()) {
                        block.remove("Data");
                    }
                }
            });
        } else {
            bad(reference, "drill-missing-actors", tag -> tag.remove("Actors"));
            bad(reference, "drill-duplicate-actor", tag ->
                tag.getList("Actors").orElseThrow().add(first(tag, "Actors").copy()));
            bad(reference, "drill-wrong-position", tag -> first(tag, "Actors").store("Pos", BlockPos.CODEC, BlockPos.ZERO));
            bad(reference, "drill-wait-type", tag -> breakerData(first(tag, "Actors")).putString("WaitingTicks", "10"));
            bad(reference, "drill-missing-lastpos", tag -> {
                var data = breakerData(first(tag, "Actors"));
                data.putInt("WaitingTicks", 10);
                data.remove("LastPos");
            });
            bad(reference, "drill-bad-lastpos", tag -> breakerData(first(tag, "Actors")).putInt("LastPos", 1));
            bad(reference, "drill-bad-breakingpos", tag -> breakerData(first(tag, "Actors")).putInt("BreakingPos", 1));
        }
    }

    private static CompoundTag breakerData(CompoundTag actor) {
        return actor.getCompound("Data").orElseThrow();
    }

    private static CompoundTag deployer(CompoundTag tag) {
        return blocks(tag).stream().map(CompoundTag.class::cast)
            .filter(block -> block.getLong("Pos").orElseThrow() == SmokeChecks.CARGO.asLong())
            .findFirst().orElseThrow().getCompound("Data").orElseThrow();
    }

    private static ListTag inventoryOnly(CompoundTag payload) {
        first(payload, "Actors").getCompound("Data").orElseThrow().remove("HeldItem");
        var slots = deployer(payload).getCompound("Inventory").orElseThrow().getList("Inventory").orElseThrow();
        check(slots.size() == 1 && slots.getCompound(0).orElseThrow().getByte("Slot").orElseThrow() == 0,
            "deployer fixture starts with one main-hand slot");
        var extra = slots.getCompound(0).orElseThrow().copy();
        extra.putByte("Slot", (byte) 7);
        extra.putInt("count", 3);
        slots.add(extra);
        return slots;
    }

    ItemStack heldItem(ItemStack reference) throws IOException {
        bad(reference, "deployer-old-stale-hand", tag -> deployer(tag).getCompound("Inventory").orElseThrow()
            .getList("Inventory").orElseThrow().clear());
        bad(reference, "deployer-held-count-conflict", tag -> first(tag, "Actors").getCompound("Data").orElseThrow()
            .getCompound("HeldItem").orElseThrow().putInt("count", 2));
        for (boolean handOnly : new boolean[]{false, true}) {
            var payload = read(reference);
            first(payload, "Actors").getCompound("Data").orElseThrow().getCompound("HeldItem").orElseThrow().remove("count");
            if (handOnly) deployer(payload).remove("Inventory");
            var item = reference.getItem().getDefaultInstance();
            item.set(AllDataComponents.MINECRAFT_CONTRAPTION_DATA, payload.copy());
            check(CartVault.store(level, item) && payload.equals(read(item)),
                "accept implicit count=1 and optional Inventory, handOnly=" + handOnly);
        }
        bad(reference, "deployer-unknown-item", tag -> {
            var data = first(tag, "Actors").getCompound("Data").orElseThrow();
            var held = data.getCompound("HeldItem").orElseThrow();
            check(held.getString("id").orElseThrow().equals("minecraft:iron_ingot"), "loaded hand in source record");
            held.putString("id", "removed:ingot");
        });
        bad(reference, "deployer-inventory-unknown-main", tag ->
            inventoryOnly(tag).getCompound(0).orElseThrow().putString("id", "removed:ingot"));
        bad(reference, "deployer-inventory-unknown-extra", tag ->
            inventoryOnly(tag).getCompound(1).orElseThrow().putString("id", "removed:ingot"));
        bad(reference, "deployer-inventory-duplicate-extra", tag -> {
            var slots = inventoryOnly(tag);
            slots.add(slots.getCompound(1).orElseThrow().copy());
        });
        bad(reference, "deployer-inventory-out-of-range", tag ->
            inventoryOnly(tag).getCompound(1).orElseThrow().putByte("Slot", (byte) 36));
        bad(reference, "deployer-inventory-bad-slot", tag ->
            inventoryOnly(tag).getCompound(0).orElseThrow().putString("Slot", "0"));
        bad(reference, "deployer-inventory-bad-count", tag ->
            inventoryOnly(tag).getCompound(1).orElseThrow().putInt("count", -1));
        bad(reference, "deployer-inventory-duplicate-hand", tag -> {
            var slots = deployer(tag).getCompound("Inventory").orElseThrow().getList("Inventory").orElseThrow();
            slots.add(slots.getCompound(0).orElseThrow().copy());
        });
        var payload = read(reference);
        inventoryOnly(payload);
        var legacy = withId(reference, UUID.randomUUID());
        NbtIo.writeCompressed(payload, recordPath(legacy));
        return legacy;
    }

    ItemStack deployerOverflow(ItemStack reference) throws IOException {
        var payload = read(reference);
        var overflow = new ListTag();
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        overflow.add(ItemStack.CODEC.encodeStart(ops, SmokeChecks.diamonds()).getOrThrow());
        overflow.add(new CompoundTag());
        deployer(payload).put("Overflow", overflow);
        var item = reference.getItem().getDefaultInstance();
        item.set(AllDataComponents.MINECRAFT_CONTRAPTION_DATA, payload.copy());
        check(CartVault.store(level, item) && payload.equals(read(item)), "deployer overflow must round trip through storage");
        bad(item, "deployer-overflow-unknown-item", tag ->
            first(deployer(tag), "Overflow").putString("id", "removed:diamond"));
        return item;
    }

    void roller(ItemStack reference) throws IOException {
        bad(reference, "roller-invalid-mode", tag -> {
            for (var entry : blocks(tag)) {
                var block = (CompoundTag) entry;
                if (block.getLong("Pos").orElseThrow() == SmokeChecks.CARGO.asLong()) {
                    block.getCompound("Data").orElseThrow().putInt("ScrollValue", -1);
                }
            }
        });
    }

    ItemStack activeBreaker(ItemStack reference) throws IOException {
        var payload = read(reference);
        var actor = first(payload, "Actors");
        var data = breakerData(actor);
        data.store("BreakingPos", BlockPos.CODEC, SmokeChecks.CARGO.above());
        data.putInt("Progress", 4);
        data.putInt("TicksUntilNextProgress", 1);
        data.putInt("WaitingTicks", 7);
        data.store("LastPos", BlockPos.CODEC, SmokeChecks.CARGO);
        actor.putBoolean("Stall", true);
        var active = reference.getItem().getDefaultInstance();
        active.set(AllDataComponents.MINECRAFT_CONTRAPTION_DATA, payload.copy());
        check(CartVault.store(level, active), "active breaker fixture can be stored");
        return active;
    }

    void inventory(ItemStack reference, String label, int fixedSize) throws IOException {
        bad(reference, label + "-missing-storage", tag -> tag.getList("items").orElseThrow().clear());
        if (fixedSize > 0) {
            bad(reference, label + "-short-inventory", tag -> {
                var value = storage(tag, "items").getCompound("value").orElseThrow();
                check(value.getInt("size").orElseThrow() == fixedSize, "fixed-size fixture");
                value.putInt("size", fixedSize - 1);
            });
        }
    }

    void missingPart(ItemStack reference) throws IOException {
        bad(reference, "tank-missing-part", tag -> {
            var captured = first(tag, "CapturedMultiblocks");
            var parts = captured.getList("Parts").orElseThrow();
            check(parts.size() == 4, "expected all four tank parts");
            parts.set(0, BlockPos.CODEC.encodeStart(NbtOps.INSTANCE, SmokeChecks.CARGO.above(5)).getOrThrow());
        });
    }

    private static CompoundTag first(CompoundTag tag, String list) {
        return tag.getList(list).orElseThrow().getCompound(0).orElseThrow();
    }

    private static CompoundTag storage(CompoundTag tag, String list) {
        return first(tag, list).getCompound("storage").orElseThrow();
    }

    private static CompoundTag fluid(CompoundTag tag) {
        return storage(tag, "fluids").getCompound("fluid").orElseThrow();
    }

    private static CompoundTag barrelState(CompoundTag tag) {
        for (var entry : tag.getCompound("Blocks").orElseThrow().getList("Palette").orElseThrow()) {
            if (entry instanceof CompoundTag state && state.getStringOr("Name", "").equals("minecraft:barrel")) {
                return state;
            }
        }
        throw new AssertionError("barrel missing from palette");
    }

    private static void removeBlock(CompoundTag tag, BlockPos position) {
        blocks(tag).removeIf(t -> t instanceof CompoundTag block && block.getLong("Pos").orElseThrow() == position.asLong());
    }

    private static ListTag blocks(CompoundTag tag) {
        return tag.getCompound("Blocks").orElseThrow().getList("BlockList").orElseThrow();
    }

    private void writeBoundaries(ItemStack inline) throws IOException {
        var valid = inline.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA).copy();
        valid.putString("ascii", "A".repeat(65_535));
        valid.putString("multibyte", "水".repeat(21_845));
        nest(valid, 128);
        var item = inline.copy();
        item.set(AllDataComponents.MINECRAFT_CONTRAPTION_DATA, valid.copy());
        check(CartVault.store(level, item) && !item.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA)
            && valid.equals(read(item)), "valid modified UTF-8 and depth must round trip on disk");
        ok("65535-byte ASCII and Chinese fields and valid nested data");

        rejectWrite(inline, "65536-byte string", tag -> tag.putString("ascii", "A".repeat(65_536)));
        rejectWrite(inline, "multibyte string", tag -> tag.putString("multibyte", "水".repeat(21_846)));
        rejectWrite(inline, "modified UTF-8 NUL", tag -> tag.putString("nul", "\0".repeat(32_768)));
        rejectWrite(inline, "oversized key", tag -> tag.putInt("k".repeat(65_536), 1));
        rejectWrite(inline, "over-depth compound", tag -> nest(tag, 513));
    }

    private void rejectWrite(ItemStack inline, String label, Consumer<CompoundTag> mutate) throws IOException {
        var before = files();
        var item = inline.copy();
        var payload = item.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA).copy();
        mutate.accept(payload);
        item.set(AllDataComponents.MINECRAFT_CONTRAPTION_DATA, payload);
        check(!CartVault.store(level, item) && item.getCount() == 1
            && item.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA)
            && !item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().contains("cart_vault")
            && before.equals(files()), label + ": rejected without UUID or file publication");
        ok("write rejected: " + label);
    }

    private static void nest(CompoundTag tag, int depth) {
        for (int i = 0; i < depth; i++) {
            var child = new CompoundTag();
            tag.put("child", child);
            tag = child;
        }
    }

    private Set<Path> files() throws IOException {
        try (var entries = Files.list(folder)) {
            return entries.collect(Collectors.toSet());
        }
    }

    private Path recordPath(ItemStack reference) {
        return folder.resolve(id(reference) + ".nbt");
    }

    private CompoundTag read(ItemStack reference) throws IOException {
        return NbtIo.readCompressed(recordPath(reference), NbtAccounter.create(512 * 1024 * 1024));
    }
}
