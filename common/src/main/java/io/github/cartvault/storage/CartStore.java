package io.github.cartvault.storage;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class CartStore {
    private static final int IO_BUFFER = 64 * 1024;
    private static final Map<Object, CartStore> SERVERS = new IdentityHashMap<>();
    private static final CartCache CACHE = new CartCache(
        Math.max(0, Integer.getInteger("cart_vault.cacheMiB", 10)) * 1024L * 1024L,
        TimeUnit.MINUTES.toNanos(10), System::nanoTime);

    private final Path worldRoot;
    private final CartCache cache;
    private final boolean syncDirectories;
    private volatile boolean parentsSynced;
    boolean cacheClosed; // Guarded by the cache monitor.

    CartStore(Path worldRoot, CartCache cache) {
        this.worldRoot = worldRoot.toAbsolutePath().normalize();
        this.cache = cache;
        // The Windows JDK cannot open directory handles with FileChannel.
        syncDirectories = worldRoot.getFileSystem().supportedFileAttributeViews().contains("posix");
    }

    public static synchronized CartStore forServer(Object server, Path worldRoot) {
        return SERVERS.computeIfAbsent(server, ignored -> new CartStore(worldRoot, CACHE));
    }

    public static synchronized void closeServer(Object server) {
        CartStore store = SERVERS.remove(server);
        if (store != null) {
            store.close();
        }
    }

    public static void expireIdleEntries() {
        CACHE.sweep();
    }

    void close() {
        cache.close(this);
    }

    public UUID write(PayloadWriter writer) throws IOException {
        Path directory = worldRoot.resolve("data").resolve("cart_vault");
        if (!Files.isDirectory(directory)) {
            parentsSynced = false;
            Files.createDirectories(directory);
        }
        if (syncDirectories && !parentsSynced) {
            // Persist the path to the store before it is used for the first time.
            syncDirectory(directory.getParent());
            syncDirectory(worldRoot);
            parentsSynced = true;
        }

        UUID id;
        Path entry;
        do {
            id = UUID.randomUUID();
            entry = entryPath(id);
        } while (Files.exists(entry));

        // A failed publication must not return a UUID or evict committed cache entries.
        Path temporaryFile = Files.createTempFile(directory, id.toString(), ".tmp");
        CartCache.Payload reserved = null;
        try {
            RecordOutput stream;
            long length;
            try (FileChannel channel = FileChannel.open(temporaryFile, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
                stream = new RecordOutput(channel);
                writer.write(stream);
                stream.flush();
                length = channel.position();
                channel.force(true);
                if (!stream.hasCompleteBuffer(length)) {
                    reserved = reserveWrittenRecord(channel, length);
                }
            }
            Files.move(temporaryFile, entry, StandardCopyOption.ATOMIC_MOVE);
            if (syncDirectories) {
                // A file force alone does not persist a rename. On failure leave the
                // complete, unreferenced file in place, but do not deliver its UUID.
                syncDirectory(directory);
            }
            if (reserved != null) {
                cache.publish(this, id, reserved);
            } else if (stream.hasCompleteBuffer(length)) {
                stream.admit(cache, this, id);
            }
            return id;
        } catch (IOException | RuntimeException failure) {
            try {
                Files.deleteIfExists(temporaryFile);
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        } finally {
            if (reserved != null) {
                cache.release(reserved);
            }
        }
    }

    private static void syncDirectory(Path directory) throws IOException {
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        }
    }

    private static final class RecordOutput extends BufferedOutputStream {
        private int lastBatch;

        RecordOutput(FileChannel channel) {
            super(Channels.newOutputStream(channel), IO_BUFFER);
        }

        @Override
        public void flush() throws IOException {
            if (count > 0) {
                lastBatch = count;
            }
            super.flush();
        }

        @Override
        public void close() throws IOException {
            // NbtIo closes its compression stream. The caller still owns the channel for force().
            flush();
        }

        boolean hasCompleteBuffer(long length) {
            return length == lastBatch;
        }

        void admit(CartCache cache, CartStore store, UUID id) {
            cache.admit(store, id, buf, lastBatch);
        }
    }

    public <T> T read(UUID id, PayloadReader<T> reader) throws IOException {
        CartCache.Payload cached = cache.acquire(this, id);
        if (cached != null) {
            try (InputStream stream = cached.open()) {
                return reader.read(stream);
            } catch (IOException | RuntimeException failure) {
                cache.forget(this, id, cached);
                throw failure;
            } finally {
                cache.release(cached);
            }
        }

        try (FileChannel file = FileChannel.open(entryPath(id), StandardOpenOption.READ)) {
            long length = file.size();
            if (length <= IO_BUFFER && cache.mightFit(length)) {
                byte[] bytes = new byte[(int) length];
                readRecord(file, bytes);
                var input = new ByteArrayInputStream(bytes);
                T result = reader.read(input);
                if (input.available() == 0) {
                    cache.admit(this, id, bytes);
                }
                return result;
            }
            CartCache.Payload reserved = cache.reserve(this, length);
            if (reserved == null) {
                try (var stream = new BufferedInputStream(Channels.newInputStream(file),
                        (int) Math.min(IO_BUFFER, Math.max(1, length)))) {
                    return reader.read(stream);
                }
            }
            try {
                readRecord(file, reserved.bytes);
                try (InputStream stream = reserved.open()) {
                    T result = reader.read(stream);
                    if (stream.available() == 0) {
                        cache.publish(this, id, reserved);
                    }
                    return result;
                }
            } finally {
                cache.release(reserved);
            }
        }
    }

    private CartCache.Payload reserveWrittenRecord(FileChannel channel, long length) {
        CartCache.Payload reserved = cache.reserve(this, length);
        if (reserved == null) {
            return null;
        }
        try {
            channel.position(0);
            readRecord(channel, reserved.bytes);
            return reserved;
        } catch (IOException | RuntimeException failure) {
            cache.release(reserved);
            return null;
        }
    }

    private static void readRecord(FileChannel file, byte[] bytes) throws IOException {
        InputStream source = Channels.newInputStream(file);
        if (source.readNBytes(bytes, 0, bytes.length) != bytes.length || file.size() != bytes.length) {
            throw new EOFException("Minecart record changed while reading");
        }
    }

    private Path entryPath(UUID id) {
        return worldRoot.resolve("data").resolve("cart_vault").resolve(id + ".nbt");
    }

    @FunctionalInterface
    public interface PayloadWriter {
        void write(OutputStream stream) throws IOException;
    }

    @FunctionalInterface
    public interface PayloadReader<T> {
        T read(InputStream stream) throws IOException;
    }
}
