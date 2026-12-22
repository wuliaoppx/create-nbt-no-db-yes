package io.github.cartvault.storage;

import java.io.FilterInputStream;
import java.io.FilterOutputStream;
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
    private static final Map<Object, CartStore> SERVERS = new IdentityHashMap<>();
    private static final CartCache CACHE = new CartCache(
        Math.max(0, Integer.getInteger("cart_vault.cacheMiB", 10)) * 1024L * 1024L,
        TimeUnit.MINUTES.toNanos(10), System::nanoTime);

    private final Path worldRoot;
    private final CartCache cache;
    boolean cacheClosed; // Guarded by the cache monitor.

    CartStore(Path worldRoot, CartCache cache) {
        this.worldRoot = worldRoot.toAbsolutePath().normalize();
        this.cache = cache;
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
        Files.createDirectories(directory);

        UUID id;
        Path entry;
        do {
            id = UUID.randomUUID();
            entry = entryPath(id);
        } while (Files.exists(entry));

        // Publish only complete entries. A failed publication leaves the upstream item intact.
        Path temporaryFile = Files.createTempFile(directory, id.toString(), ".tmp");
        try (var capture = cache.new Capture(this)) {
            try (OutputStream stream = Files.newOutputStream(temporaryFile)) {
                writer.write(new FilterOutputStream(stream) {
                    @Override
                    public void write(int value) throws IOException {
                        out.write(value);
                        capture.append(value);
                    }

                    @Override
                    public void write(byte[] bytes, int offset, int length) throws IOException {
                        out.write(bytes, offset, length);
                        capture.append(bytes, offset, length);
                    }
                });
            }
            try (FileChannel channel = FileChannel.open(temporaryFile, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Files.move(temporaryFile, entry, StandardCopyOption.ATOMIC_MOVE);
            capture.publish(id, capture.length());
            return id;
        } catch (IOException | RuntimeException failure) {
            try {
                Files.deleteIfExists(temporaryFile);
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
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
            InputStream stream = Channels.newInputStream(file);
            long length = file.size();
            if (!cache.mightFit(length)) {
                return reader.read(stream);
            }

            try (var capture = cache.new Capture(this)) {
                T result = reader.read(new FilterInputStream(stream) {
                    @Override
                    public int read() throws IOException {
                        int value = in.read();
                        if (value != -1) {
                            capture.append(value);
                        }
                        return value;
                    }

                    @Override
                    public int read(byte[] bytes, int offset, int length) throws IOException {
                        int read = in.read(bytes, offset, length);
                        if (read > 0) {
                            capture.append(bytes, offset, read);
                        }
                        return read;
                    }
                });
                capture.publish(id, length);
                return result;
            }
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
