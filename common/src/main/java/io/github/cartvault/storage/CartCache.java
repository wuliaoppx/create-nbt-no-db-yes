package io.github.cartvault.storage;

import java.io.InputStream;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongSupplier;

final class CartCache {
    // Account for the allocated arrays and approximate the small objects around them.
    private static final int ENTRY_WEIGHT = 256;
    private static final int BLOCK_SIZE = 1024;
    private static final int BLOCK_WEIGHT = BLOCK_SIZE + 48;

    private final long budget;
    private final long idleNanos;
    private final LongSupplier clock;
    private final Map<Key, Payload> entries = new LinkedHashMap<>(16, 0.75f, true);
    private long allocatedBytes;
    private long lastSweep;

    CartCache(long budget, long idleNanos, LongSupplier clock) {
        this.budget = budget;
        this.idleNanos = idleNanos;
        this.clock = clock;
        lastSweep = clock.getAsLong();
    }

    boolean mightFit(long length) {
        return length > 0 && length <= budget && weightOf(length) <= budget;
    }

    private static long weightOf(long length) {
        return ENTRY_WEIGHT + ((length + BLOCK_SIZE - 1) / BLOCK_SIZE) * BLOCK_WEIGHT;
    }

    synchronized boolean hasSpareSpace(long length) {
        discardExpired(clock.getAsLong());
        return mightFit(length) && weightOf(length) <= budget - allocatedBytes;
    }

    synchronized Payload acquire(CartStore store, UUID id) {
        Key key = new Key(store, id);
        Payload payload = entries.get(key);
        if (payload == null) {
            return null;
        }
        long now = clock.getAsLong();
        if (now - payload.lastAccess >= idleNanos) {
            entries.remove(key);
            release(payload);
            return null;
        }
        payload.lastAccess = now;
        payload.references++;
        return payload;
    }

    synchronized void forget(CartStore store, UUID id, Payload payload) {
        if (entries.remove(new Key(store, id), payload)) {
            release(payload);
        }
    }

    synchronized void release(Payload payload) {
        if (--payload.references == 0) {
            allocatedBytes -= payload.weight;
            payload.head = null;
            payload.tail = null;
        }
    }

    synchronized void sweep() {
        long now = clock.getAsLong();
        if (now - lastSweep < Math.min(idleNanos, 30_000_000_000L)) {
            return;
        }
        discardExpired(now);
        lastSweep = now;
    }

    synchronized void close(CartStore store) {
        store.cacheClosed = true;
        var iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getKey().store() == store) {
                remove(iterator, entry.getValue());
            }
        }
    }

    synchronized long allocatedBytes() {
        return allocatedBytes;
    }

    // Only verified data already held in a small I/O buffer may evict. Do a
    // complete fit check first: leases and in-flight captures are not victims.
    synchronized void admit(CartStore store, UUID id, byte[] data, int length) {
        if (store.cacheClosed || !mightFit(length)) return;
        discardExpired(clock.getAsLong());
        // Another cold reader may have admitted the same immutable record while we decoded it.
        if (entries.containsKey(new Key(store, id))) return;
        long needed = weightOf(length) - (budget - allocatedBytes);
        if (needed > 0) {
            long replaceable = 0;
            for (Payload payload : entries.values()) {
                if (payload.references == 1) replaceable += payload.weight;
                if (replaceable >= needed) break;
            }
            if (replaceable < needed) return;
            var iterator = entries.values().iterator();
            while (needed > 0) {
                Payload eldest = iterator.next();
                if (eldest.references == 1) {
                    needed -= eldest.weight;
                    remove(iterator, eldest);
                }
            }
        }
        try (var capture = new Capture(store)) {
            capture.append(data, 0, length);
            capture.publish(id, length);
        }
    }

    private boolean reserve(CartStore store, long weight) {
        if (store.cacheClosed || weight > budget) return false;
        if (weight > budget - allocatedBytes) discardExpired(clock.getAsLong());
        if (weight > budget - allocatedBytes) return false;
        allocatedBytes += weight;
        return true;
    }

    private void discardExpired(long now) {
        var iterator = entries.values().iterator();
        while (iterator.hasNext()) {
            Payload payload = iterator.next();
            if (now - payload.lastAccess < idleNanos) {
                break;
            }
            remove(iterator, payload);
        }
    }

    private void remove(Iterator<?> iterator, Payload payload) {
        iterator.remove();
        release(payload);
    }

    final class Capture implements AutoCloseable {
        private final CartStore store;
        private Payload payload;
        private boolean discarded;

        // A streaming read may still fail its checksum or codec, even with a known size.
        Capture(CartStore store) {
            this.store = store;
        }

        void append(int value) {
            if (ensureWritable()) {
                payload.tail.bytes[payload.tail.used++] = (byte) value;
                payload.length++;
            }
        }

        void append(byte[] bytes, int offset, int length) {
            if (discarded || length == 0) {
                return;
            }
            if (!mightFit((payload == null ? 0 : payload.length) + (long) length)) {
                close();
                return;
            }
            while (length > 0 && ensureWritable()) {
                Block tail = payload.tail;
                int count = Math.min(length, BLOCK_SIZE - tail.used);
                System.arraycopy(bytes, offset, tail.bytes, tail.used, count);
                tail.used += count;
                payload.length += count;
                offset += count;
                length -= count;
            }
        }

        void publish(UUID id, long length) {
            synchronized (CartCache.this) {
                if (payload == null || payload.length != length || store.cacheClosed) {
                    return;
                }
                payload.lastAccess = clock.getAsLong();
                Payload previous = entries.put(new Key(store, id), payload);
                payload = null;
                if (previous != null) {
                    release(previous);
                }
            }
        }

        private boolean ensureWritable() {
            if (discarded) {
                return false;
            }
            if (payload != null && payload.tail.used < BLOCK_SIZE) {
                return true;
            }
            synchronized (CartCache.this) {
                int weight = BLOCK_WEIGHT + (payload == null ? ENTRY_WEIGHT : 0);
                if (!reserve(store, weight)) {
                    close();
                    return false;
                }
                Block block = new Block();
                if (payload == null) {
                    payload = new Payload();
                    payload.head = block;
                } else {
                    payload.tail.next = block;
                }
                payload.tail = block;
                payload.weight += weight;
                return true;
            }
        }

        long length() {
            return payload == null ? 0 : payload.length;
        }

        @Override
        public void close() {
            discarded = true;
            if (payload != null) {
                release(payload);
                payload = null;
            }
        }
    }

    private record Key(CartStore store, UUID id) {
    }

    private static final class Block {
        private final byte[] bytes = new byte[BLOCK_SIZE];
        private int used;
        private Block next;
    }

    static final class Payload {
        private Block head;
        private Block tail;
        private long length;
        private long weight;
        private long lastAccess;
        private int references = 1;

        InputStream open() {
            return new InputStream() {
                private Block block = head;
                private int offset;
                private long remaining = length;

                @Override
                public int read() {
                    if (block == null) {
                        return -1;
                    }
                    int value = Byte.toUnsignedInt(block.bytes[offset++]);
                    remaining--;
                    advance();
                    return value;
                }

                @Override
                public int read(byte[] bytes, int start, int length) {
                    Objects.checkFromIndexSize(start, length, bytes.length);
                    if (length == 0) {
                        return 0;
                    }
                    if (block == null) {
                        return -1;
                    }
                    int read = 0;
                    while (block != null && read < length) {
                        int count = Math.min(length - read, block.used - offset);
                        System.arraycopy(block.bytes, offset, bytes, start + read, count);
                        read += count;
                        offset += count;
                        advance();
                    }
                    remaining -= read;
                    return read;
                }

                private void advance() {
                    if (offset == block.used) {
                        block = block.next;
                        offset = 0;
                    }
                }

                @Override
                public int available() {
                    return (int) Math.min(remaining, Integer.MAX_VALUE);
                }

                @Override
                public void close() {
                    block = null;
                    remaining = 0;
                }
            };
        }
    }
}
