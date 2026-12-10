package com.github.ghmxr.apkextractor.tasks;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 只写入暂存档案。选中的源全部写完、关闭并复读核对后，才提交。 */
final class ZipBackup {
    static final String PENDING_PREFIX = ".apkkit-export-";
    private static final int BUFFER_SIZE = 32 * 1024;

    abstract static class Source {
        final String name;
        final boolean directory;
        final long size;

        Source(String name, boolean directory, long size) {
            this.name = name;
            this.directory = directory;
            this.size = size;
        }

        List<Source> children() throws IOException {
            throw new IOException("Not a backup directory");
        }

        InputStream open() throws IOException {
            throw new IOException("Not a backup file");
        }
    }

    interface Target<T> extends Closeable {
        OutputStream open() throws IOException;
        InputStream reopen() throws IOException;
        T commit(Progress progress) throws IOException;
    }

    interface Progress {
        void checkActive() throws IOException;
        void entry(String name);
        void copied(int bytes);
    }

    private ZipBackup() {
    }

    private static File[] listChildren(File directory) throws IOException {
        File[] files = directory.listFiles();
        if (files == null) throw new IOException("Cannot list backup directory: " + directory.getPath());
        return files;
    }

    static File findLocalDirectory(File parent, String name) throws IOException {
        for (File file : listChildren(parent)) {
            if (!name.equals(file.getName())) continue;
            if (!file.getAbsoluteFile().equals(file.getCanonicalFile()) || !file.isDirectory() || !file.canRead()) {
                throw new IOException("Cannot read backup directory: " + file.getPath());
            }
            return file;
        }
        return null;
    }

    static long estimateSize(Source source) throws IOException {
        return estimateSize(source, 0);
    }

    private static long estimateSize(Source source, int depth) throws IOException {
        if (depth > 128) throw new IOException("Backup directory is too deep");
        if (!source.directory) {
            if (source.size < 0) throw new IOException("Backup file size is unknown");
            return source.size;
        }
        long size = 0;
        for (Source child : source.children()) {
            long childSize = estimateSize(child, depth + 1);
            if (childSize > Long.MAX_VALUE - size) throw new IOException("Backup size exceeds supported range");
            size += childSize;
        }
        return size;
    }

    static Source fileSource(File file) throws IOException {
        if (!file.getAbsoluteFile().equals(file.getCanonicalFile()) || !file.canRead()) {
            throw new IOException("Cannot read backup source: " + file.getPath());
        }
        if (file.isDirectory()) {
            return new Source(file.getName(), true, -1) {
                @Override List<Source> children() throws IOException {
                    File[] files = listChildren(file);
                    List<Source> children = new ArrayList<>(files.length);
                    for (File child : files) children.add(fileSource(child));
                    return children;
                }
            };
        }
        if (!file.isFile()) throw new IOException("Backup source is missing or not a file: " + file.getPath());
        return new Source(file.getName(), false, file.length()) {
            @Override InputStream open() throws IOException {
                return new FileInputStream(file);
            }
        };
    }

    static <T> T export(Target<T> target, Source apk, Source data, Source obb, int level, Progress progress) throws IOException {
        try (Target<T> staged = target) {
            progress.checkActive();
            if (apk == null || apk.directory || apk.size == 0 || (data != null && !data.directory) || (obb != null && !obb.directory)) {
                throw new IOException("Invalid APK or Data/OBB backup source");
            }
            MessageDigest digest = sha256();
            byte[] buffer = new byte[BUFFER_SIZE];
            boolean archive = data != null || obb != null;
            // ZIP 收尾失败也必须关闭实际输出，供暂存清理使用。
            try (OutputStream raw = staged.open()) {
                if (raw == null) throw new IOException("Cannot open the temporary backup for writing");
                OutputStream hashing = new DigestOutputStream(new BufferedOutputStream(raw), digest) {
                    @Override public void close() throws IOException { flush(); }
                };
                if (archive) {
                    try (ZipOutputStream zip = new ZipOutputStream(hashing)) {
                        zip.setComment("Packaged by com.github.ghmxr.apkextractor \nhttps://github.com/ghmxr/apkextractor");
                        if (level >= 0 && level <= 9) zip.setLevel(level);
                        writeTree(apk, "", zip, level == 0, progress, buffer, 0);
                        if (data != null) writeTree(data, "Android/data/", zip, level == 0, progress, buffer, 0);
                        if (obb != null) writeTree(obb, "Android/obb/", zip, level == 0, progress, buffer, 0);
                    }
                } else {
                    progress.entry(apk.name);
                    copy(apk, hashing, null, buffer, progress);
                    hashing.flush();
                }
            }
            progress.checkActive();
            byte[] written = digest.digest();
            try (InputStream input = staged.reopen()) {
                if (input == null) throw new IOException("Cannot reopen temporary backup for verification");
                int length;
                while ((length = read(input, buffer, progress)) != -1) digest.update(buffer, 0, length);
            }
            if (!MessageDigest.isEqual(written, digest.digest())) throw new IOException("Temporary backup SHA-256 mismatch");
            progress.checkActive();
            return staged.commit(progress);
        }
    }

    private static void writeTree(Source source, String parent, ZipOutputStream zip, boolean stored,
                                  Progress progress, byte[] buffer, int depth) throws IOException {
        progress.checkActive();
        String path = parent + source.name;
        if (depth > 128 || !isEntryName(source.name) || source.name.startsWith(PENDING_PREFIX)) {
            throw new IOException("Invalid backup entry or export directory inside source: " + path);
        }
        if (source.directory) {
            List<Source> children;
            try {
                children = source.children();
                if (children == null) throw new IOException("Backup directory could not be listed");
                if (children.isEmpty()) {
                    zip.putNextEntry(new ZipEntry(path + "/"));
                    zip.closeEntry();
                }
            } catch (IOException e) {
                throw entryFailure(path, e);
            }
            for (Source child : children) writeTree(child, path + "/", zip, stored, progress, buffer, depth + 1);
            return;
        }
        progress.entry(path);
        try {
            ZipEntry entry = new ZipEntry(path);
            if (stored) {
                CRC32 crc = new CRC32();
                long size = copy(source, null, crc, buffer, progress);
                entry.setMethod(ZipOutputStream.STORED);
                entry.setSize(size);
                entry.setCompressedSize(size);
                entry.setCrc(crc.getValue());
            }
            zip.putNextEntry(entry);
            copy(source, zip, null, buffer, progress);
            zip.closeEntry();
        } catch (IOException | RuntimeException e) {
            throw entryFailure(path, e);
        }
    }

    private static long copy(Source source, OutputStream output, CRC32 crc, byte[] buffer, Progress progress) throws IOException {
        long size = 0;
        try (InputStream input = source.open()) {
            if (input == null) throw new IOException("Backup source could not be opened");
            int length;
            while ((length = read(input, buffer, progress)) != -1) {
                if (source.size >= 0 && length > source.size - size) throw new IOException("Backup source size changed");
                if (crc != null) crc.update(buffer, 0, length);
                if (output != null) {
                    output.write(buffer, 0, length);
                    progress.copied(length);
                }
                size += length;
            }
        }
        if (source.size >= 0 && size != source.size) throw new IOException("Backup source ended before its expected size");
        return size;
    }

    private static int read(InputStream input, byte[] buffer, Progress progress) throws IOException {
        progress.checkActive();
        int length = input.read(buffer);
        progress.checkActive();
        if (length == 0) throw new IOException("Backup source made no progress");
        return length;
    }

    static boolean isEntryName(String name) {
        if (name == null || name.trim().isEmpty() || ".".equals(name.trim()) || "..".equals(name.trim())) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '/' || c == '\\' || c == ':' || Character.isISOControl(c)) return false;
        }
        return true;
    }

    static String numberedName(String name, int number) {
        if (number == 0) return name;
        int dot = name.lastIndexOf('.');
        if (dot <= 0) dot = name.length();
        return name.substring(0, dot) + " (" + number + ")" + name.substring(dot);
    }

    private static IOException entryFailure(String path, Exception cause) {
        return new IOException(path + ": " + (cause.getMessage() == null ? "Backup I/O failed" : cause.getMessage()), cause);
    }

    private static MessageDigest sha256() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 is unavailable", e);
        }
    }
}
