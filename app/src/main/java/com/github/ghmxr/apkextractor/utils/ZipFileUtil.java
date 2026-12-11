package com.github.ghmxr.apkextractor.utils;

import androidx.annotation.NonNull;

import com.github.ghmxr.apkextractor.items.FileItem;
import com.github.ghmxr.apkextractor.items.ImportItem;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

public class ZipFileUtil {

    /** 扫描归档时的协作取消；实现方只需返回当前是否已取消。 */
    public interface Cancellation {
        boolean isCancelled();
    }

    private static final Cancellation NEVER = () -> false;

    /** 失败时不写入缓存，也不返回部分统计。 */
    @NonNull
    public static ZipFileInfo scanAndCache(@NonNull ImportItem importItem, @NonNull FileItem source,
                                           @NonNull Cancellation cancellation) throws IOException {
        ZipFileInfo info = scan(source, cancellation);
        importItem.setZipFileInfo(info);
        return info;
    }

    @NonNull
    public static ZipFileInfo scan(@NonNull FileItem source, @NonNull Cancellation cancellation) throws IOException {
        if (source.isFileInstance()) {
            ZipFile zipFile = new ZipFile(source.getFile());
            try {
                return getZipFileInfoOfZipFile(zipFile, cancellation);
            } finally {
                // ZipFile 在 API 19 前没有实现 Closeable。
                zipFile.close();
            }
        }
        if (!source.isDocumentFile() && !source.isShareUriInstance()) {
            throw new IOException("Unsupported ZIP source");
        }
        InputStream input;
        try {
            input = source.getInputStream();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Cannot open the ZIP archive", e);
        }
        try {
            return getZipFileInfoOfZipInputStream(input, cancellation);
        } finally {
            try {
                input.close();
            } catch (IOException ignored) {
                // 扫描结果已经生成，关闭失败不影响结果。
            }
        }
    }

    static @NonNull
    ZipFileInfo getZipFileInfoOfZipFile(ZipFile zipFile) throws IOException {
        return getZipFileInfoOfZipFile(zipFile, NEVER);
    }

    static @NonNull
    ZipFileInfo getZipFileInfoOfZipFile(ZipFile zipFile, Cancellation cancellation) throws IOException {
        ZipFileInfo info = new ZipFileInfo();
        Enumeration<? extends ZipEntry> entries = zipFile.entries();
        while (entries.hasMoreElements()) {
            checkCancelled(cancellation);
            ZipEntry entry = entries.nextElement();
            ZipRestorePath path = parseRestorableFile(entry);
            if (path != null) info.addEntry(path, entry.getSize());
        }
        return info;
    }

    static @NonNull
    ZipFileInfo getZipFileInfoOfZipInputStream(@NonNull InputStream inputStream) throws IOException {
        return getZipFileInfoOfZipInputStream(inputStream, NEVER);
    }

    static @NonNull
    ZipFileInfo getZipFileInfoOfZipInputStream(@NonNull InputStream inputStream, Cancellation cancellation) throws IOException {
        ZipFileInfo info = new ZipFileInfo();
        try (ZipInputStream zip = new ZipInputStream(inputStream)) {
            byte[] buffer = new byte[64 * 1024];
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                checkCancelled(cancellation);
                ZipRestorePath path = parseRestorableFile(entry);
                long size = 0;
                int length;
                while ((length = zip.read(buffer)) != -1) {
                    checkCancelled(cancellation);
                    size += length;
                }
                if (path != null) info.addEntry(path, size);
            }
        }
        return info;
    }

    private static void checkCancelled(Cancellation cancellation) throws InterruptedIOException {
        if (cancellation.isCancelled()) throw new InterruptedIOException("ZIP scan cancelled");
    }

    private static ZipRestorePath parseRestorableFile(ZipEntry entry) {
        if (entry.isDirectory()) return null;
        try {
            return ZipRestorePath.parse(entry.getName());
        } catch (IllegalArgumentException e) {
            // 无效条目不参与预览；执行仍会拒绝并报告，不从缓存信任路径。
            return null;
        }
    }

    /**
     * 包含此zip包中的data,obb,apk信息
     */
    public static class ZipFileInfo {
        private final ArrayList<ZipRestorePath> entries = new ArrayList<>();
        long dataSize = 0;
        long obbSize = 0;
        long apkSize = 0;

        private ZipFileInfo() {
        }

        private void addEntry(ZipRestorePath path, long size) {
            entries.add(path);
            switch (path.getKind()) {
                case DATA:
                    dataSize += size;
                    break;
                case OBB:
                    obbSize += size;
                    break;
                case APK:
                    apkSize += size;
                    break;
            }
        }

        public long getDataSize() {
            return dataSize;
        }

        public long getObbSize() {
            return obbSize;
        }

        public long getApkSize() {
            return apkSize;
        }

        public @NonNull
        List<ZipRestorePath> getEntries() {
            return Collections.unmodifiableList(entries);
        }

        public @NonNull
        ArrayList<String> getResolvedPackageNames() {
            return new ArrayList<>(getResolvedPackageNames(null));
        }

        public List<String> getResolvedPackageNames(ZipRestorePath.Kind kind) {
            HashSet<String> hashSet = new HashSet<>();
            for (ZipRestorePath entry : entries) {
                if (kind != null && entry.getKind() != kind) continue;
                String packageName = entry.getPackageName();
                if (packageName != null) {
                    hashSet.add(packageName);
                }
            }
            return new ArrayList<>(hashSet);
        }
    }
}
