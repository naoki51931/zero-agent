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
}
