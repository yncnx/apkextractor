package com.github.ghmxr.apkextractor.tasks;

import com.github.ghmxr.apkextractor.utils.ApkSetManifest;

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
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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

    /** 写入 APK 集合清单所需的应用信息。 */
    static final class SetInfo {
        final String packageName;
        final long versionCode;
        final String versionName;
        final String signerSha256;

        SetInfo(String packageName, long versionCode, String versionName, String signerSha256) {
            this.packageName = packageName;
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.signerSha256 = signerSha256;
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

    /** 单个 APK（可选 Data/OBB）的导出；行为与集合导出之外的历史格式一致。 */
    static <T> T export(Target<T> target, Source apk, Source data, Source obb, int level, Progress progress) throws IOException {
        return export(target, Collections.singletonList(apk), null, data, obb, level, progress);
    }

    /**
     * 导出备份。apks 只有一个元素时保持原有格式；带 SetInfo 时写出 base、拆分包和版本化清单。
     */
    static <T> T export(Target<T> target, List<Source> apks, SetInfo info, Source data, Source obb,
                        int level, Progress progress) throws IOException {
        try (Target<T> staged = target) {
            progress.checkActive();
            checkSources(apks, info, data, obb);
            MessageDigest digest = sha256();
            byte[] buffer = new byte[BUFFER_SIZE];
            boolean archive = data != null || obb != null || info != null;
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
                        List<ApkSetManifest.Entry> entries = new ArrayList<>(apks.size());
                        for (Source apk : apks) {
                            MessageDigest entryDigest = sha256();
                            long size = writeEntry(apk, apk.name, zip, level == 0, progress, buffer, entryDigest);
                            entries.add(new ApkSetManifest.Entry(apk.name, hex(entryDigest.digest()), size));
                        }
                        if (info != null) {
                            ApkSetManifest manifest = new ApkSetManifest(info.packageName, info.versionCode,
                                    info.versionName, info.signerSha256, entries.get(0),
                                    entries.subList(1, entries.size()));
                            zip.putNextEntry(new ZipEntry(ApkSetManifest.ENTRY_NAME));
                            zip.write(manifest.toText().getBytes("UTF-8"));
                            zip.closeEntry();
                        }
                        if (data != null) writeTree(data, "Android/data/", zip, level == 0, progress, buffer, 0);
                        if (obb != null) writeTree(obb, "Android/obb/", zip, level == 0, progress, buffer, 0);
                    }
                } else {
                    Source apk = apks.get(0);
                    progress.entry(apk.name);
                    copy(apk, hashing, null, null, buffer, progress);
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

    private static void checkSources(List<Source> apks, SetInfo info, Source data, Source obb) throws IOException {
        if (apks == null || apks.isEmpty()) throw new IOException("Invalid APK backup source");
        Set<String> names = new HashSet<>();
        for (Source apk : apks) {
            if (apk == null || apk.directory || apk.size == 0) throw new IOException("Invalid APK backup source");
            if (!isEntryName(apk.name) || apk.name.startsWith(PENDING_PREFIX) || !names.add(apk.name)) {
                throw new IOException("Invalid or duplicate APK entry name: " + apk.name);
            }
        }
        if ((info == null) != (apks.size() == 1)) {
            throw new IOException("An APK set needs a base APK, at least one split and a set manifest");
        }
        if ((data != null && !data.directory) || (obb != null && !obb.directory)) {
            throw new IOException("Invalid Data/OBB backup source");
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
        writeEntry(source, path, zip, stored, progress, buffer, null);
    }

    /** 写入一个文件条目并返回写入的字节数；digest 不为空时同步计算摘要。 */
    private static long writeEntry(Source source, String path, ZipOutputStream zip, boolean stored,
                                   Progress progress, byte[] buffer, MessageDigest digest) throws IOException {
        progress.entry(path);
        try {
            ZipEntry entry = new ZipEntry(path);
            CRC32 declared = null;
            long declaredSize = -1;
            if (stored) {
                declared = new CRC32();
                declaredSize = copy(source, null, declared, null, buffer, progress);
                entry.setMethod(ZipOutputStream.STORED);
                entry.setSize(declaredSize);
                entry.setCompressedSize(declaredSize);
                entry.setCrc(declared.getValue());
            }
            zip.putNextEntry(entry);
            CRC32 written = stored ? new CRC32() : null;
            long size = copy(source, zip, written, digest, buffer, progress);
            zip.closeEntry();
            // 不压缩条目分两遍读取；两遍之间源被替换会让条目头与正文不一致。
            if (stored && (size != declaredSize || written.getValue() != declared.getValue())) {
                throw new IOException("Backup source changed while writing");
            }
            return size;
        } catch (IOException | RuntimeException e) {
            throw entryFailure(path, e);
        }
    }

    private static long copy(Source source, OutputStream output, CRC32 crc, MessageDigest digest,
                             byte[] buffer, Progress progress) throws IOException {
        long size = 0;
        try (InputStream input = source.open()) {
            if (input == null) throw new IOException("Backup source could not be opened");
            int length;
            while ((length = read(input, buffer, progress)) != -1) {
                if (source.size >= 0 && length > source.size - size) throw new IOException("Backup source size changed");
                if (crc != null) crc.update(buffer, 0, length);
                if (digest != null) digest.update(buffer, 0, length);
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

    private static String hex(byte[] digest) {
        StringBuilder text = new StringBuilder(digest.length * 2);
        for (byte value : digest) text.append(String.format("%02x", value));
        return text.toString();
    }

    private static MessageDigest sha256() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 is unavailable", e);
        }
    }
}
