package io.github.cartvault.fabric;

import io.github.cartvault.storage.NbtLimits;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.io.IOException;

/** Mirror the 26.1.2 NBT reader's accounting without serializing a second copy of the payload. */
final class NbtBudget {
    static final int MAX_BYTES = 512 * 1024 * 1024;
    private static final int COMPOUND = 48;
    private static final int ENTRY = 36 + Tag.STRING_SIZE;

    private NbtBudget() {
    }

    static void check(CompoundTag payload) throws IOException {
        check(payload, NbtAccounter.create(MAX_BYTES));
    }

    private static void check(Tag tag, NbtAccounter budget) throws IOException {
        switch (tag) {
            case CompoundTag compound -> {
                budget.pushDepth();
                budget.accountBytes(COMPOUND);
                for (var entry : compound.entrySet()) {
                    NbtLimits.checkString(entry.getKey());
                    budget.accountBytes(ENTRY + 2L * entry.getKey().length());
                    check(entry.getValue(), budget);
                }
                budget.popDepth();
            }
            case ListTag list -> {
                budget.pushDepth();
                budget.accountBytes(36L + (long) Tag.OBJECT_REFERENCE * list.size());
                // ListTag.write wraps heterogeneous elements and literal {"": ...} compounds
                // in a synthetic compound with an empty key. It costs a depth level on read.
                boolean compounds = !list.isEmpty() && (list.getFirst() instanceof CompoundTag
                    || list.stream().anyMatch(element -> element.getId() != list.getFirst().getId()));
                for (Tag element : list) {
                    boolean wrapped = compounds && (!(element instanceof CompoundTag value)
                        || value.size() == 1 && value.contains(""));
                    if (wrapped) {
                        budget.pushDepth();
                        budget.accountBytes(COMPOUND + ENTRY);
                    }
                    check(element, budget);
                    if (wrapped) {
                        budget.popDepth();
                    }
                }
                budget.popDepth();
            }
            case ByteArrayTag array -> budget.accountBytes(24L + array.size());
            case IntArrayTag array -> budget.accountBytes(24L + 4L * array.size());
            case LongArrayTag array -> budget.accountBytes(24L + 8L * array.size());
            case StringTag text -> {
                NbtLimits.checkString(text.value());
                budget.accountBytes(text.sizeInBytes());
            }
            default -> {
                if (tag.getId() == Tag.TAG_END) {
                    throw new IOException("Unexpected end tag in minecart contraption");
                }
                budget.accountBytes(tag.sizeInBytes()); // Fixed-size numeric primitives only.
            }
        }
    }
}
