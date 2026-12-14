package com.zeroagent.app;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;

/** Single-process admission covers measurement through close. Never queue a second write. */
final class ScreenshotStore {
    static final long LIMIT = 64L << 20;
    static final long RESERVE = 256L << 20;
    private static final AtomicBoolean writing = new AtomicBoolean();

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
        if (!writing.compareAndSet(false, true)) return Result.BUSY;
        try {
            if (!name.matches("page-[0-9-]+[.]png") || png.length == 0) return Result.ERROR;
            if (png.length > LIMIT) return Result.FULL;
            File root = pictures.get();
            if (root == null || !Files.isDirectory(root.toPath(), LinkOption.NOFOLLOW_LINKS))
                return Result.UNKNOWN;
            Path dir = root.toPath().resolve("ZeroAgent");
            if (Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(dir);
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return Result.UNKNOWN;
            long available = space.applyAsLong(dir.toFile());
            if (available <= 0) return Result.UNKNOWN;
            if (available < RESERVE + png.length) return Result.LOW;

            long remaining = LIMIT - png.length;
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "page-*.png")) {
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
                Files.write(dir.resolve(name), png, StandardOpenOption.CREATE_NEW);
                return Result.SAVED;
            } catch (IOException | RuntimeException ignored) {
                // Never unlink by name after failure. Any partial record counts next time.
                return Result.ERROR;
            }
        } catch (IOException | RuntimeException ignored) {
            return Result.UNKNOWN;
        } finally {
            writing.set(false);
        }
    }
}
