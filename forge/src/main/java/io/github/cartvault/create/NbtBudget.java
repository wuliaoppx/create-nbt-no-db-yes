package io.github.cartvault.create;

import java.io.IOException;

import io.github.cartvault.storage.NbtLimits;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

/** Mirror Forge 47's NbtIo.read/load charges without allocating a second serialized payload. */
final class NbtBudget {
    static final long LIMIT = 512L * 1024 * 1024;

    private NbtBudget() {
    }

    static NbtAccounter reader() {
        return new NbtAccounter(LIMIT);
    }

    static void check(Tag payload) throws IOException {
        NbtAccounter budget = reader();
        budget.accountBytes(1 + 2 + 4); // root type, empty UTF name, reference
        visit(payload, budget, 0);
    }

    private static void visit(Tag tag, NbtAccounter budget, int depth) throws IOException {
        // 1.20.1 passes a zero-based depth to the two container loaders.
        if (depth > Tag.MAX_DEPTH && (tag instanceof CompoundTag || tag instanceof ListTag)) {
            throw new IOException("NBT nesting exceeds the reader's depth limit");
        }
        if (tag instanceof CompoundTag compound) {
            budget.accountBytes(48 + 2); // includes the terminating tag type
            for (String key : compound.getAllKeys()) {
                NbtLimits.checkString(key);
                budget.readUTF(key);
                // Forge 47 charges the Java key string as well as its wire representation.
                budget.accountBytes(2 + 28 + 2L * key.length() + 4 + 36);
                visit(compound.get(key), budget, depth + 1);
            }
        } else if (tag instanceof ListTag list) {
            budget.accountBytes(37 + 4L * list.size());
            for (Tag element : list) {
                visit(element, budget, depth + 1);
            }
        } else if (tag instanceof StringTag string) {
            NbtLimits.checkString(string.getAsString());
            budget.accountBytes(36);
            budget.readUTF(string.getAsString());
        } else if (tag instanceof ByteArrayTag bytes) {
            budget.accountBytes(24L + bytes.size());
        } else if (tag instanceof IntArrayTag ints) {
            budget.accountBytes(24 + 4L * ints.size());
        } else if (tag instanceof LongArrayTag longs) {
            budget.accountBytes(24 + 8L * longs.size());
        } else if (tag instanceof NumericTag number) {
            budget.accountBytes(number.sizeInBytes());
        } else {
            throw new IOException("Unsupported NBT value");
        }
    }
}
