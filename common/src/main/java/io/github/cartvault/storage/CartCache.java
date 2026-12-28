package io.github.cartvault.storage;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

final class CartCache {
    private static final int ENTRY_WEIGHT = 256;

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
        return length > 0 && length <= Integer.MAX_VALUE - 8 && weight(length) <= budget;
    }

    private static long weight(long length) {
        return length + ENTRY_WEIGHT;
    }

    synchronized Payload reserve(CartStore store, long length) {
        if (store.cacheClosed || !mightFit(length)) {
            return null;
        }
        discardExpired(clock.getAsLong());
        if (weight(length) > budget - allocatedBytes) {
            return null;
        }
        return allocate(new byte[(int) length]);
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
            allocatedBytes -= weight(payload.bytes.length);
            payload.bytes = null;
        }
    }

    synchronized void sweep() {
        long now = clock.getAsLong();
        if (now - lastSweep >= Math.min(idleNanos, 30_000_000_000L)) {
            discardExpired(now);
            lastSweep = now;
        }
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

    synchronized void publish(CartStore store, UUID id, Payload payload) {
        Key key = new Key(store, id);
        if (!store.cacheClosed && !entries.containsKey(key)) {
            payload.lastAccess = clock.getAsLong();
            payload.references++;
            entries.put(key, payload);
        }
    }

    void admit(CartStore store, UUID id, byte[] bytes) {
        admit(store, id, bytes, bytes.length);
    }

    synchronized void admit(CartStore store, UUID id, byte[] bytes, int length) {
        if (store.cacheClosed || !mightFit(length) || entries.containsKey(new Key(store, id))) {
            return;
        }
        discardExpired(clock.getAsLong());
        long needed = weight(length) - (budget - allocatedBytes);
        if (needed > 0 && !evict(needed)) {
            return;
        }
        Payload payload = allocate(length == bytes.length ? bytes : Arrays.copyOf(bytes, length));
        publish(store, id, payload);
        release(payload);
    }

    private boolean evict(long needed) {
        long replaceable = 0;
        for (Payload payload : entries.values()) {
            if (payload.references == 1) {
                replaceable += weight(payload.bytes.length);
                if (replaceable >= needed) {
                    break;
                }
            }
        }
        if (replaceable < needed) {
            return false;
        }
        var iterator = entries.values().iterator();
        while (needed > 0) {
            Payload eldest = iterator.next();
            if (eldest.references == 1) {
                needed -= weight(eldest.bytes.length);
                remove(iterator, eldest);
            }
        }
        return true;
    }

    private Payload allocate(byte[] bytes) {
        Payload payload = new Payload(bytes);
        allocatedBytes += weight(bytes.length);
        return payload;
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

    private record Key(CartStore store, UUID id) {}

    static final class Payload {
        byte[] bytes;
        private long lastAccess;
        private int references = 1;

        private Payload(byte[] bytes) {
            this.bytes = bytes;
        }

        InputStream open() {
            return new ByteArrayInputStream(bytes);
        }
    }
}
