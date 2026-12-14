package com.zeroagent.app;

import static com.zeroagent.app.ScreenshotStore.*;
import static com.zeroagent.app.ScreenshotStore.Result.*;
import static org.junit.Assert.*;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ScreenshotStoreTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private final byte[] data = {1, 2};

    private Result write(long free) {
        return save(temp::getRoot, "page-1.png", data, dir -> free);
    }

    @Test public void reserveAndUnknown() {
        assertEquals(UNKNOWN, save(() -> null, "page-1.png", data));
        assertEquals(UNKNOWN, write(0));
        assertEquals(UNKNOWN, save(temp::getRoot, "page-1.png", data,
                dir -> { throw new SecurityException("private"); }));
        assertEquals(LOW, write(RESERVE + 1));
        assertEquals(SAVED, write(RESERVE + 2));
    }

    @Test public void cumulativeBoundaryIncludesOldRecordsOnlyAtTopLevel() throws Exception {
        File dir = temp.newFolder("ZeroAgent");
        Path other = Files.write(dir.toPath().resolve("other.png"), data);
        Path nested = Files.createDirectory(dir.toPath().resolve("nested"));
        Files.write(nested.resolve("page-2.png"), data);
        File old = new File(dir, "page-0.png");
        try (RandomAccessFile file = new RandomAccessFile(old, "rw")) {
            file.setLength(LIMIT - data.length);
        }
        assertTrue(old.setLastModified(1000));
        assertEquals(SAVED, write(Long.MAX_VALUE));
        assertEquals(FULL, save(temp::getRoot, "page-3.png", new byte[1], d -> Long.MAX_VALUE));
        assertEquals(LIMIT - data.length, old.length());
        assertArrayEquals(data, Files.readAllBytes(other));
        assertFalse(Files.exists(dir.toPath().resolve("page-3.png")));
    }

    @Test public void collisionPreservesOriginalAndReleasesGuard() throws Exception {
        Path original = Files.write(temp.newFolder("ZeroAgent").toPath().resolve("page-1.png"),
                new byte[]{7});
        assertEquals(ERROR, write(Long.MAX_VALUE));
        assertArrayEquals(new byte[]{7}, Files.readAllBytes(original));
        assertEquals(SAVED, save(temp::getRoot, "page-2.png", data, d -> Long.MAX_VALUE));
    }

    @Test public void concurrentAttemptDoesNotEvenResolveStorage() {
        assertEquals(SAVED, save(temp::getRoot, "page-2.png", data, dir -> {
            assertEquals(BUSY, CompletableFuture.supplyAsync(() ->
                    save(() -> { throw new AssertionError(); }, "page-1.png", data)).join());
            return Long.MAX_VALUE;
        }));
    }

    @Test public void redirectedDirectoryCannotWriteOutside() throws Exception {
        Path target = temp.newFolder("shared").toPath();
        Files.createSymbolicLink(temp.getRoot().toPath().resolve("ZeroAgent"), target);
        assertEquals(UNKNOWN, write(Long.MAX_VALUE));
        assertFalse(Files.exists(target.resolve("page-1.png")));
    }

    private static final long DAY = 86_400_000L;
    private static final long CREATED = 1_700_000_000_000L;

    private Path record(Path dir, String name) throws Exception {
        Path path = Files.write(dir.resolve(name), data);
        return Files.setLastModifiedTime(path, java.nio.file.attribute.FileTime.fromMillis(CREATED));
    }

    @Test public void legacyClockBoundary() throws Exception {
        Path dir = temp.newFolder("ZeroAgent").toPath();
        Path capture = record(dir, "page-20231114-221320-000.png");
        expire(temp::getRoot, CREATED + DAY - 1);
        assertArrayEquals(data, Files.readAllBytes(capture));
        expire(temp::getRoot, CREATED + DAY);
        assertFalse(Files.exists(capture));
        Path later = record(dir, "page-legacy.png");
        expire(temp::getRoot, CREATED + DAY + 1);
        assertFalse(Files.exists(later));
    }

    @Test public void expiryNeverFollowsLinksOrDescends() throws Exception {
        Path dir = temp.newFolder("ZeroAgent").toPath();
        Path shared = temp.newFolder("shared").toPath();
        Path source = record(shared, "page-2.png");
        Path link = Files.createSymbolicLink(dir.resolve("page-link.png"), source);
        Path nested = record(Files.createDirectory(dir.resolve("page-dir.png")), "page-3.png");
        Path other = record(dir, "SeaArt.png");
        Path part = record(dir, ".capture-old.part");
        Path wrongSuffix = record(dir, "page-4.png.bak");
        expire(temp::getRoot, CREATED + DAY);
        assertTrue(Files.isSymbolicLink(link));
        for (Path path : new Path[]{source, nested, other, part, wrongSuffix})
            assertArrayEquals(data, Files.readAllBytes(path));
    }

    @Test public void redirectedCaptureRootCannotExpireSharedImages() throws Exception {
        Path shared = temp.newFolder("shared").toPath();
        Path source = record(shared, "page-1.png");
        Files.createSymbolicLink(temp.getRoot().toPath().resolve("ZeroAgent"), shared);
        expire(temp::getRoot, CREATED + DAY);
        assertArrayEquals(data, Files.readAllBytes(source));
    }

    @Test public void quotaAloneNeverEvicts() throws Exception {
        Path dir = temp.newFolder("ZeroAgent").toPath();
        Path record = record(dir, "page-2.png");
        try (RandomAccessFile file = new RandomAccessFile(record.toFile(), "rw")) {
            file.setLength(LIMIT);
        }
        Files.setLastModifiedTime(record, java.nio.file.attribute.FileTime.fromMillis(CREATED));
        expire(temp::getRoot, CREATED + DAY - 1);
        assertEquals(LOW, write(1));
        assertEquals(FULL, write(Long.MAX_VALUE));
        assertEquals(LIMIT, Files.size(record));
    }

    @Test public void failedOrShortWriteNeverPublishesPng() throws Exception {
        Path dir = temp.newFolder("ZeroAgent").toPath();
        Path existing = record(dir, ".capture-old.part");
        Path target = dir.resolve("page-1.png");
        assertEquals(ERROR, save(temp::getRoot, "page-1.png", data, d -> Long.MAX_VALUE, (out, bytes) -> {
            out.write(bytes[0]);
            assertFalse(Files.exists(target));
            throw new java.io.IOException();
        }));
        assertEquals(ERROR, save(temp::getRoot, "page-1.png", data, d -> Long.MAX_VALUE,
                (out, bytes) -> out.write(bytes[0])));
        assertFalse(Files.exists(target));
        assertArrayEquals(data, Files.readAllBytes(existing));
        try (java.util.stream.Stream<Path> files = Files.list(dir)) {
            assertEquals(1, files.count());
        }
        assertEquals(SAVED, write(Long.MAX_VALUE));
        assertArrayEquals(data, Files.readAllBytes(target));
    }

    @Test public void destinationAppearingDuringWriteIsPreserved() throws Exception {
        Path dir = temp.newFolder("ZeroAgent").toPath();
        Path target = dir.resolve("page-1.png");
        assertEquals(ERROR, save(temp::getRoot, "page-1.png", data, d -> Long.MAX_VALUE, (out, bytes) -> {
            out.write(bytes);
            Files.write(target, new byte[]{9}, java.nio.file.StandardOpenOption.CREATE_NEW);
        }));
        assertArrayEquals(new byte[]{9}, Files.readAllBytes(target));
    }

    @Test public void abandonedPartialCountsOnlyTowardSpace() throws Exception {
        Path dir = temp.newFolder("ZeroAgent").toPath();
        Path partial = dir.resolve(".capture-old.part");
        try (RandomAccessFile file = new RandomAccessFile(partial.toFile(), "rw")) {
            file.setLength(LIMIT);
        }
        assertEquals(FULL, write(Long.MAX_VALUE));
        assertEquals(LIMIT, Files.size(partial));
        assertFalse(Files.exists(dir.resolve("page-1.png")));
    }
}
