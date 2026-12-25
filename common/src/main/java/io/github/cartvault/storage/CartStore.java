package io.github.cartvault.storage;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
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
        try (var capture = cache.new Capture(this)) {
            RecordOutput stream;
            long length;
            try (FileChannel channel = FileChannel.open(temporaryFile, StandardOpenOption.WRITE)) {
                stream = new RecordOutput(channel, capture);
                writer.write(stream);
                stream.flush();
                length = channel.position();
                channel.force(true);
            }
            Files.move(temporaryFile, entry, StandardCopyOption.ATOMIC_MOVE);
            if (syncDirectories) {
                // A file force alone does not persist a rename. On failure leave the
                // complete, unreferenced file in place, but do not deliver its UUID.
                syncDirectory(directory);
            }
            if (capture.length() == length) {
                capture.publish(id, length);
            } else if (cache.mightFit(length) && stream.hasCompleteBuffer(length)) {
                // Under pressure a small write can still enter the LRU after the move,
                // without opening the file again. Larger writes warm on a later read.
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
        }
    }

    private static void syncDirectory(Path directory) throws IOException {
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        }
    }

    private static final class RecordOutput extends BufferedOutputStream {
        private final CartCache.Capture capture;
        private int lastBatch;

        RecordOutput(FileChannel channel, CartCache.Capture capture) {
            super(Channels.newOutputStream(channel), IO_BUFFER);
            this.capture = capture;
        }

        @Override
        public void write(int value) throws IOException {
            super.write(value);
            capture.append(value);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            super.write(bytes, offset, length);
            capture.append(bytes, offset, length);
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
            InputStream source = Channels.newInputStream(file);
            // Reuse the space normally taken by the I/O buffer. Do not allocate
            // a second record-sized array or evict anything before validation.
            if (length <= IO_BUFFER && cache.mightFit(length)) {
                byte[] bytes = new byte[(int) length];
                if (source.readNBytes(bytes, 0, bytes.length) != length || file.size() != length) {
                    throw new EOFException("Minecart record changed while reading " + id);
                }
                var input = new ByteArrayInputStream(bytes);
                T result = reader.read(input);
                if (input.available() == 0) cache.admit(this, id, bytes, bytes.length);
                return result;
            }
            InputStream stream = new BufferedInputStream(source, (int) Math.min(IO_BUFFER, Math.max(1, length)));
            if (!cache.hasSpareSpace(length)) {
                return reader.read(stream);
            }

            try (var capture = cache.new Capture(this)) {
                T result = reader.read(new FilterInputStream(stream) {
                    @Override
                    public boolean markSupported() {
                        return false;
                    }

                    @Override
                    public void reset() throws IOException {
                        // Re-reading bytes would make the capture differ from the file.
                        throw new IOException("mark/reset not supported");
                    }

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
