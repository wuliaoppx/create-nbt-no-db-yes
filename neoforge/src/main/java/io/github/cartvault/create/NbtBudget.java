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

/** Mirror NeoForge 21.1's NbtIo.read/load charges without allocating a second serialized payload. */
final class NbtBudget {
    static final long LIMIT = 512L * 1024 * 1024;

    private NbtBudget() {
    }

    static NbtAccounter reader() {
        return NbtAccounter.create(LIMIT);
    }

    static void check(Tag payload) throws IOException {
        NbtAccounter budget = reader();
        budget.accountBytes(1 + 2 + 4); // root type, empty UTF name, reference
        visit(payload, budget);
    }

    private static void visit(Tag tag, NbtAccounter budget) throws IOException {
        if (tag instanceof CompoundTag compound) {
            budget.pushDepth();
            budget.accountBytes(48 + 2); // includes the terminating tag type
            for (String key : compound.getAllKeys()) {
                NbtLimits.checkString(key);
                budget.readUTF(key);
                budget.accountBytes(2 + 4 + 36); // type, reference, map entry
                visit(compound.get(key), budget);
            }
            budget.popDepth();
        } else if (tag instanceof ListTag list) {
            budget.pushDepth();
            budget.accountBytes(37 + 4L * list.size());
            for (Tag element : list) {
                visit(element, budget);
            }
            budget.popDepth();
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
