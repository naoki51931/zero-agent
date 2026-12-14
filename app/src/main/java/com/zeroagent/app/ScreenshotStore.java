package com.zeroagent.app;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;

/** Single-process admission covers measurement through close. Never queue a second write. */
final class ScreenshotStore {
    static final long LIMIT = 64L << 20;
    static final long RESERVE = 256L << 20;
    private static final AtomicBoolean writing = new AtomicBoolean();

    private static Path captureDir(Supplier<File> pictures, boolean create) throws IOException {
        File root = pictures.get();
        if (root == null || !Files.isDirectory(root.toPath(), LinkOption.NOFOLLOW_LINKS))
            return null;
        Path dir = root.toPath().resolve("ZeroAgent");
        if (create && Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(dir);
        return Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) ? dir : null;
    }

    // Only the two legacy lifecycle hooks call this. Quota decisions never expire files.
    static void expire(Supplier<File> pictures, long now) {
        try {
            Path dir = captureDir(pictures, false);
            if (dir == null) return;
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
                for (Path file : files) {
                    String name = file.getFileName().toString();
                    if (!name.startsWith("page-") || !name.endsWith(".png")) continue;
                    try {
                        BasicFileAttributes info = Files.readAttributes(file,
                                BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                        if (info.isRegularFile() && now - info.lastModifiedTime().toMillis() >= 86_400_000L)
                            Files.delete(file);
                    } catch (IOException | SecurityException ignored) {
                        // An inaccessible entry must not prevent checks of other captures.
                    }
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // No fallback to shared storage or logging of paths.
        }
    }

    private static Object identity(Path path) throws IOException {
        BasicFileAttributes info = Files.readAttributes(path, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        return info.isRegularFile() ? info.fileKey() : null;
    }

    interface Writer {
        void write(OutputStream out, byte[] png) throws IOException;
    }

    enum Result {
        SAVED("スクリーンショットを保存しました"),
        BUSY("保存保留（別の画像を保存中）"),
        UNKNOWN("保存保留（保存先または容量を確認できません）"),
        LOW("保存保留（保存後の空き容量が256 MiB未満）"),
        FULL("保存保留（画像の合計が64 MiBを超えます）"),
        ERROR("保存保留（同名ファイルまたは書き込みエラー）");

        final String message;
        Result(String message) { this.message = message; }
    }

    static Result save(Supplier<File> pictures, String name, byte[] png) {
        return save(pictures, name, png, File::getUsableSpace);
    }

    static Result save(Supplier<File> pictures, String name, byte[] png, ToLongFunction<File> space) {
        return save(pictures, name, png, space, OutputStream::write);
    }

    static Result save(Supplier<File> pictures, String name, byte[] png, ToLongFunction<File> space,
                       Writer writer) {
        if (!writing.compareAndSet(false, true)) return Result.BUSY;
        try {
            if (!name.matches("page-[0-9-]+[.]png") || png.length == 0) return Result.ERROR;
            if (png.length > LIMIT) return Result.FULL;
            Path dir = captureDir(pictures, true);
            if (dir == null) return Result.UNKNOWN;
            long available = space.applyAsLong(dir.toFile());
            if (available <= 0) return Result.UNKNOWN;
            if (available < RESERVE + png.length) return Result.LOW;

            long remaining = LIMIT - png.length;
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "{page-*.png,.capture-*.part}")) {
                for (Path file : files) {
                    BasicFileAttributes info = Files.readAttributes(file, BasicFileAttributes.class,
                            LinkOption.NOFOLLOW_LINKS);
                    if (!info.isRegularFile()) continue;
                    if (info.size() < 0) return Result.UNKNOWN;
                    if (info.size() > remaining) return Result.FULL;
                    remaining -= info.size();
                }
            }
            try {
                return publish(dir, name, png, writer);
            } catch (IOException | RuntimeException ignored) {
                return Result.ERROR;
            }
        } catch (IOException | RuntimeException ignored) {
            return Result.UNKNOWN;
        } finally {
            writing.set(false);
        }
    }

    private static Result publish(Path dir, String name, byte[] png, Writer writer) throws IOException {
        Path target = dir.resolve(name);
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) return Result.ERROR;
        Path partial = dir.resolve(".capture-" + UUID.randomUUID() + ".part");
        Object key = null;
        boolean published = false;
        try {
            try (OutputStream out = Files.newOutputStream(partial, StandardOpenOption.CREATE_NEW)) {
                key = identity(partial);
                if (key == null) return Result.ERROR;
                writer.write(out, png);
            }
            if (!key.equals(identity(partial)) || Files.size(partial) != png.length) return Result.ERROR;
            // Same directory, no REPLACE_EXISTING. Only closed images get a capture name.
            Files.move(partial, target);
            published = true;
        } finally {
            if (!published && key != null && key.equals(identity(partial))) Files.delete(partial);
        }
        return Result.SAVED;
    }
}
