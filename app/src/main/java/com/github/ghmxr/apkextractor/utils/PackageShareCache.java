package com.github.ghmxr.apkextractor.utils;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

/** 只在应用私有缓存中创建和清除本应用的分享副本。 */
final class PackageShareCache {
    static final String DIRECTORY = "package-shares";
    private static final long RETENTION_MS = 24 * 60 * 60 * 1000L;
    private static final long RESERVE = 32 * 1024 * 1024L;
    private final File session;

    PackageShareCache(File cacheDirectory) throws IOException {
        File root = new File(cacheDirectory.getCanonicalFile(), DIRECTORY);
        if (!root.isDirectory() && !root.mkdir() && !root.isDirectory()) throw new IOException("Cannot create share cache");
        if (!root.equals(root.getCanonicalFile())) throw new IOException("Invalid share cache");
        prune(root, System.currentTimeMillis());
        session = new File(root, UUID.randomUUID().toString());
        if (!session.mkdir()) throw new IOException("Cannot create share batch directory");
    }

    File copy(File source, String name) throws IOException {
        File input = source.getCanonicalFile();
        if (!input.isFile() || !input.canRead()) throw new IOException("The selected file is not readable");
        long size = input.length();
        try (InputStream stream = new FileInputStream(input)) {
            return copy(stream, name, size);
        }
    }

    File copy(InputStream input, String name, long expected) throws IOException {
        if (input == null || !PackageFilePolicy.isFileName(name) || name.getBytes("UTF-8").length > 240) {
            throw new IOException("Unsupported share file name or input");
        }
        long usable = session.getUsableSpace();
        if (usable < RESERVE || expected > usable - RESERVE) throw new IOException("Insufficient space for share copy");
        File target = new File(session, name);
        int dot = name.lastIndexOf('.');
        if (dot < 1) dot = name.length();
        for (int i = 1; !target.createNewFile(); i++) {
            if (i > 1000) throw new IOException("Too many share copies with the same name");
            target = new File(session, name.substring(0, dot) + " (" + i + ")" + name.substring(dot));
        }
        boolean complete = false;
        try {
            try (OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[64 * 1024];
                long copied = 0;
                long nextSpaceCheck = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (count == 0 || (expected >= 0 && count > expected - copied)) {
                        throw new IOException("Share source changed during copy");
                    }
                    if (copied >= nextSpaceCheck) {
                        if (session.getUsableSpace() < RESERVE) throw new IOException("Insufficient space for share copy");
                        nextSpaceCheck = copied + 4 * 1024 * 1024L;
                    }
                    out.write(buffer, 0, count);
                    copied += count;
                }
                if (expected >= 0 && copied != expected) throw new IOException("Share source ended before it was copied");
            }
            complete = true;
            return target;
        } finally {
            if (!complete) target.delete();
        }
    }

    void discard() {
        clearSession(session);
    }

    // 仅清理由 UUID 命名的临时目录，现用副本留给异步接收方。
    static void prune(File root, long now) {
        File[] batches = root.listFiles();
        if (batches == null) return;
        for (File batch : batches) {
            if (now - batch.lastModified() >= RETENTION_MS) clearSession(batch);
        }
    }

    private static void clearSession(File batch) {
        try {
            if (!batch.getName().equals(UUID.fromString(batch.getName()).toString())
                    || !batch.equals(batch.getCanonicalFile())) return;
            File[] files = batch.listFiles();
            if (files == null) return;
            for (File file : files) if (!file.isDirectory()) file.delete();
            batch.delete();
        } catch (IOException | IllegalArgumentException e) {
            // 缓存可能已由 Android 清除，或不是本应用的分享目录。
        }
    }
}
