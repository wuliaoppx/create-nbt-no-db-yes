package io.github.cartvault.storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class CartStoreTest {
    private CartStoreTest() {
    }

    public static void main(String[] args) throws Exception {
        Path sandbox = Files.createTempDirectory(Path.of(args[0]), "cart-store-test-");
        try {
            roundTripAndExpiry(sandbox.resolve("world"));
            capacityAndRollback(sandbox.resolve("capacity"));
            admissionUnderPressure(sandbox.resolve("admission"));
            coldAdmission(sandbox.resolve("cold"));
            duplicateAdmission(sandbox.resolve("duplicate"));
            stringLimits();
            concurrentClose(sandbox.resolve("concurrent"));
            largeRecordAdmission(sandbox.resolve("large"));
            bufferedWrites(sandbox.resolve("buffered"));
            System.out.println("Passed: persistence, zero opens on warm reads, expiry, LRU, non-destructive admission, UTF limits, rollback, and session isolation");
        } finally {
            try (var paths = Files.walk(sandbox)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }

    private static void roundTripAndExpiry(Path world) throws IOException {
        AtomicLong clock = new AtomicLong();
        long idle = TimeUnit.MINUTES.toNanos(10);
        CartCache cache = new CartCache(10 * 1024 * 1024, idle, clock::get);
        CartStore store = new CartStore(world, cache);
        byte[] original = "minecart data with no inventory-size constraint".repeat(80_000).getBytes(StandardCharsets.UTF_8);
        UUID id = store.write(stream -> {
            try (GZIPOutputStream gzip = new GZIPOutputStream(stream)) {
                gzip.write(original);
            }
        });
        Path entry = record(world, id);
        byte[] compressed = Files.readAllBytes(entry);
        Files.delete(entry);
        check(Arrays.equals(original, store.read(id, CartStoreTest::decompress)), "Fresh pickup opened the absent disk file");
        clock.set(idle - 1);
        check(Arrays.equals(original, store.read(id, CartStoreTest::decompress)), "A hit before expiry did not use the cache");
        clock.set(idle + 1);
        check(Arrays.equals(original, store.read(id, CartStoreTest::decompress)), "A read did not reset the idle timer");
        expectMissing(new CartStore(world.resolve("another-world"), cache), id);
        clock.addAndGet(idle);
        cache.sweep();
        check(cache.allocatedBytes() == 0, "Inactive entry was not swept");
        expectMissing(store, id);

        Files.write(entry, compressed);
        check(Arrays.equals(original, store.read(id, CartStoreTest::decompress)), "Cold read did not load the disk record");
        Files.delete(entry);
        check(Arrays.equals(original, store.read(id, CartStoreTest::decompress)), "Cold read did not warm a complete record");
        store.close();
        check(cache.allocatedBytes() == 0, "Closing the world kept cached bytes");
        CartStore reopened = new CartStore(world, cache);
        expectMissing(reopened, id);
        Files.write(entry, new byte[] {0, 1, 2});
        try {
            reopened.read(id, CartStoreTest::decompress);
            throw new AssertionError("Invalid GZIP was accepted");
        } catch (IOException expected) {
            check(cache.allocatedBytes() == 0, "A failed read was cached");
        }
        Files.write(entry, compressed);
        check(Arrays.equals(original, reopened.read(id, CartStoreTest::decompress)), "A restored file remained unusable");
        reopened.close();
    }

    private static void capacityAndRollback(Path world) throws IOException {
        CartCache cache = new CartCache(700, 1_000_000, () -> 0);
        CartStore first = new CartStore(world, cache);
        CartStore other = new CartStore(world.resolve("other"), cache);
        UUID oldest = first.write(stream -> stream.write(11));
        UUID accessed = other.write(stream -> stream.write(22));
        check(other.read(accessed, InputStream::read) == 22, "Second world could not read its data");
        check(first.read(oldest, InputStream::read) == 11, "LRU touch failed");
        UUID recent = first.write(stream -> stream.write(33));
        Files.delete(record(world, oldest));
        Files.delete(record(world.resolve("other"), accessed));
        check(first.read(oldest, InputStream::read) == 11, "Shared LRU lost the recently touched record");
        expectMissing(other, accessed);

        byte[] oversized = new byte[6000];
        Arrays.fill(oversized, (byte) 7);
        UUID big = first.write(stream -> {
            for (int offset = 0; offset < oversized.length; offset += 100) {
                stream.write(oversized, offset, 100);
                check(cache.allocatedBytes() <= 700, "Write and entries exceeded shared byte budget");
            }
        });
        check(Arrays.equals(oversized, first.read(big, InputStream::readAllBytes)), "Oversized record lost bytes");
        Files.delete(record(world, big));
        expectMissing(first, big);

        long allocated = cache.allocatedBytes();
        try {
            first.write(stream -> {
                stream.write(42);
                throw new IOException("Expected write failure");
            });
            throw new AssertionError("The failed write returned a UUID");
        } catch (IOException expected) {
            check("Expected write failure".equals(expected.getMessage()), "Unexpected write error: " + expected);
        }
        try (var entries = Files.list(world.resolve("data/cart_vault"))) {
            check(entries.map(path -> path.getFileName().toString()).toList().equals(List.of(recent + ".nbt")),
                "The failed write published an entry or left a temporary file");
        }
        check(cache.allocatedBytes() == allocated, "The failed write leaked its capture");
        first.close();
        other.close();
    }

    private static void admissionUnderPressure(Path world) throws IOException {
        CartCache cache = new CartCache(1024 * 1024, 1_000_000, () -> 0);
        CartStore store = new CartStore(world, cache);
        byte[] block = new byte[32 * 1024];
        var ids = new UUID[16];
        for (int i = 0; i < ids.length; i++) {
            Arrays.fill(block, (byte) i);
            ids[i] = store.write(stream -> stream.write(block));
            Files.delete(record(world, ids[i])); // Only a cache hit can succeed below.
        }
        long initial = cache.allocatedBytes();
        UUID big = store.write(stream -> {
            for (int i = 0; i < 36; i++) {
                stream.write(block);
            }
        });
        check(Files.size(record(world, big)) == 36L * block.length, "Oversized write was incomplete");
        check(cache.allocatedBytes() == initial, "Oversized write evicted the hot set");
        try {
            store.write(stream -> {
                for (int i = 0; i < 24; i++) {
                    stream.write(block);
                }
                throw new IOException("abort after streaming");
            });
            throw new AssertionError("An aborted write was published");
        } catch (IOException expected) {
            check("abort after streaming".equals(expected.getMessage()), "Unexpected I/O failure");
        }
        check(cache.allocatedBytes() == initial, "Aborted write evicted the hot set");
        for (int i = 0; i < ids.length; i++) {
            check(store.read(ids[i], InputStream::read) == i, "Hot entry lost or changed");
        }
        store.close();
        check(cache.allocatedBytes() == 0, "Admission leaked cache space");
    }

    private static void stringLimits() throws IOException {
        for (String unit : List.of("a", "\0", "\u07ff", "\u0800", "木", "\ud83d\ude82")) {
            var buffer = new java.io.ByteArrayOutputStream();
            new java.io.DataOutputStream(buffer).writeUTF(unit);
            int width = buffer.size() - 2;
            String exact = unit.repeat(65535 / width) + "a".repeat(65535 % width);
            NbtLimits.checkString(exact);
            try {
                NbtLimits.checkString(exact + "x");
                throw new AssertionError("Oversized NBT string accepted");
            } catch (IOException expected) {
                check(expected.getMessage().contains("65535"), "Unclear UTF error");
            }
        }
    }

    private static void coldAdmission(Path world) throws IOException {
        CartCache cache = new CartCache(256 * 1024, 1_000_000, () -> 0);
        CartStore store = new CartStore(world, cache);
        UUID[] hot = new UUID[6];
        for (int i = 0; i < hot.length; i++) {
            hot[i] = store.write(out -> out.write(new byte[32 * 1024]));
            Files.delete(record(world, hot[i]));
        }
        long initial = cache.allocatedBytes();
        byte[] data = new byte[220 * 1024];
        new java.util.Random(42).nextBytes(data);
        UUID bad = UUID.randomUUID();
        var gzip = new java.io.ByteArrayOutputStream();
        try (var out = new GZIPOutputStream(gzip)) {
            out.write(data);
        }
        byte[] corrupt = gzip.toByteArray();
        corrupt[corrupt.length - 8] ^= 1;
        Files.write(record(world, bad), corrupt);
        try {
            store.read(bad, CartStoreTest::decompress);
            throw new AssertionError("Bad CRC accepted");
        } catch (java.util.zip.ZipException expected) {
            check(cache.allocatedBytes() == initial, "Corrupt cold read evicted hot records");
        }
        UUID large = UUID.randomUUID();
        Files.write(record(world, large), data);
        check(Arrays.equals(store.read(large, InputStream::readAllBytes), data), "Streaming under pressure lost bytes");
        check(cache.allocatedBytes() == initial, "Speculative read displaced the working set");
        UUID small = UUID.randomUUID();
        byte[] smallData = Arrays.copyOf(data, 64 * 1024);
        Files.write(record(world, small), smallData);
        check(store.read(small, InputStream::read) == (data[0] & 255), "First byte mismatch");
        try {
            store.read(small, stream -> {
                stream.readAllBytes();
                throw new IOException("Invalid contents");
            });
            throw new AssertionError("Invalid payload accepted");
        } catch (IOException expected) {
            check("Invalid contents".equals(expected.getMessage()), "Unexpected file failure");
        }
        check(cache.allocatedBytes() == initial, "Incomplete or rejected small read displaced hot records");
        for (UUID id : hot) check(store.read(id, InputStream::read) == 0, "Lost hot record");
        check(Arrays.equals(smallData, store.read(small, InputStream::readAllBytes)), "Small cold read lost bytes");
        Files.delete(record(world, small));
        check(Arrays.equals(smallData, store.read(small, InputStream::readAllBytes)), "Verified small read did not enter LRU");
        expectMissing(store, hot[0]);
        store.close();
        check(cache.allocatedBytes() == 0, "Cold read leaked its buffer");
    }

    private static void duplicateAdmission(Path world) throws IOException {
        var cache = new CartCache(700, 1_000_000, () -> 0);
        var store = new CartStore(world, cache);
        store.write(out -> out.write(1));
        UUID hot = store.write(out -> out.write(2));
        Files.delete(record(world, hot));
        UUID cold = UUID.randomUUID();
        Files.write(record(world, cold), new byte[]{3});
        // Deterministically finish a second cold read before the first decoder returns.
        int first = store.read(cold, in -> {
            check(store.read(cold, InputStream::read) == 3, "Second cold read changed bytes");
            return in.read();
        });
        check(first == 3 && store.read(hot, InputStream::read) == 2, "Duplicate admission displaced another record");
        store.close();
        check(cache.allocatedBytes() == 0, "Duplicate admission leaked a buffer");
    }

    private static void concurrentClose(Path world) throws Exception {
        CartCache cache = new CartCache(700, 1_000_000, () -> 0);
        CartStore first = new CartStore(world, cache);
        UUID id = first.write(stream -> stream.write(17));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var pending = executor.submit(() -> first.read(id, stream -> {
                started.countDown();
                try {
                    check(finish.await(5, TimeUnit.SECONDS), "Timed out waiting to finish the read");
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IOException(failure);
                }
                return stream.read();
            }));
            check(started.await(5, TimeUnit.SECONDS), "Concurrent read did not start");
            first.close();
            check(cache.allocatedBytes() > 0, "Active read buffer stopped counting against the budget");
            CartStore second = new CartStore(world, cache);
            Files.write(record(world, id), new byte[] {28});
            check(second.read(id, InputStream::read) == 28, "Reopened world reused the previous world cache");
            finish.countDown();
            check(pending.get(5, TimeUnit.SECONDS) == 17, "Closing the cache invalidated the active read");
            second.close();
            check(cache.allocatedBytes() == 0, "Closed cache retained an active read after release");

            CartStore third = new CartStore(world, cache);
            check(third.read(id, stream -> {
                int value = stream.read();
                third.close();
                return value;
            }) == 28, "Cold read did not complete during shutdown");
            check(cache.allocatedBytes() == 0, "An in-flight read repopulated the closed cache");

            CartStore writer = new CartStore(world, cache);
            byte[] body = new byte[400];
            CountDownLatch buffering = new CountDownLatch(1);
            CountDownLatch publish = new CountDownLatch(1);
            var writing = executor.submit(() -> writer.write(stream -> {
                stream.write(body);
                buffering.countDown();
                try {
                    check(publish.await(5, TimeUnit.SECONDS), "Timed out waiting to publish the write");
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IOException(failure);
                }
            }));
            try {
                check(buffering.await(5, TimeUnit.SECONDS), "Concurrent capture did not start");
                CartStore contender = new CartStore(world.resolve("contender"), cache);
                UUID written = contender.write(stream -> stream.write(99));
                check(cache.allocatedBytes() <= 700, "Concurrent operations exceeded the budget");
                check(Files.readAllBytes(record(world.resolve("contender"), written))[0] == 99,
                    "An unavailable cache buffer interrupted a successful disk write");
                contender.close();
                writer.close();
            } finally {
                publish.countDown();
            }
            check(Files.size(record(world, writing.get(5, TimeUnit.SECONDS))) == body.length,
                "A pending write failed when caching was closed");
            check(cache.allocatedBytes() == 0, "An in-flight write repopulated the closed cache");
        } finally {
            finish.countDown();
            executor.shutdownNow();
        }
    }

    private static void bufferedWrites(Path world) throws IOException {
        var cache = new CartCache(256 * 1024, 1_000_000, () -> 0);
        var store = new CartStore(world, cache);
        UUID split = store.write(stream -> {
            stream.write(1);
            stream.flush();
            stream.write(2);
        });
        byte[] full = new byte[65536];
        new java.util.Random(17).nextBytes(full);
        UUID direct = store.write(stream -> stream.write(full));
        Files.delete(record(world, split));
        Files.delete(record(world, direct));
        check(Arrays.equals(store.read(split, InputStream::readAllBytes), new byte[]{1, 2}), "Split write was not warm");
        check(Arrays.equals(store.read(direct, InputStream::readAllBytes), full), "Direct write was not warm");
        store.close();
    }

    private static void largeRecordAdmission(Path world) throws IOException {
        var cache = new CartCache(256 * 1024, 1_000_000, () -> 0);
        var store = new CartStore(world, cache);
        byte[] bytes = new byte[70 * 1024];
        new java.util.Random(42).nextBytes(bytes);
        UUID id = store.write(stream -> {
            stream.write(bytes, 0, 17);
            stream.flush();
            stream.write(bytes, 17, bytes.length - 17);
        });
        Path file = record(world, id);
        Files.delete(file);
        check(Arrays.equals(store.read(id, InputStream::readAllBytes), bytes), "Large successful write was not warm");
        store.close();
        Files.write(file, bytes);
        var reopened = new CartStore(world, cache);
        check(reopened.read(id, InputStream::read) == (bytes[0] & 255), "Partial read changed record bytes");
        check(cache.allocatedBytes() == 0, "Partial large read populated the cache");
        try {
            reopened.read(id, stream -> {
                stream.readAllBytes();
                throw new IOException("rejected large record");
            });
            throw new AssertionError("Large decode failure did not propagate");
        } catch (IOException expected) {
            check("rejected large record".equals(expected.getMessage()), "Unexpected large record failure");
        }
        check(cache.allocatedBytes() == 0, "Failed large decode retained its reservation");
        check(Arrays.equals(reopened.read(id, InputStream::readAllBytes), bytes), "Complete large read changed bytes");
        Files.delete(file);
        check(Arrays.equals(reopened.read(id, InputStream::readAllBytes), bytes), "Complete large read was not warm");
        reopened.close();
        check(cache.allocatedBytes() == 0, "Closing a large record retained cache space");
    }

    private static byte[] decompress(InputStream stream) throws IOException {
        try (GZIPInputStream gzip = new GZIPInputStream(stream)) {
            return gzip.readAllBytes();
        }
    }

    private static Path record(Path world, UUID id) {
        return world.resolve("data/cart_vault").resolve(id + ".nbt");
    }

    private static void expectMissing(CartStore store, UUID id) throws IOException {
        try {
            store.read(id, InputStream::readAllBytes);
            throw new AssertionError("A missing disk file unexpectedly resolved");
        } catch (NoSuchFileException expected) {
            // An evicted or unrelated session must use the original path.
        }
    }

    private static void check(boolean result, String message) {
        if (!result) {
            throw new AssertionError(message);
        }
    }
}
