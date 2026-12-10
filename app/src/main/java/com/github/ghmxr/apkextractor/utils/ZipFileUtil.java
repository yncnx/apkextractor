package com.github.ghmxr.apkextractor.utils;

import androidx.annotation.NonNull;

import com.github.ghmxr.apkextractor.items.FileItem;
import com.github.ghmxr.apkextractor.items.ImportItem;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

public class ZipFileUtil {

    @NonNull
    public static ZipFileInfo getZipFileInfoOfImportItem(@NonNull ImportItem importItem) {
        FileItem fileItem = importItem.getFileItem();
        ZipFileInfo zipFileInfo = null;
        try {
            if (fileItem.isDocumentFile() || fileItem.isShareUriInstance()) {
                zipFileInfo = getZipFileInfoOfZipInputStream(fileItem.getInputStream());
            } else if (fileItem.isFileInstance()) {
                zipFileInfo = getZipFileInfoOfZipFile(new ZipFile(fileItem.getFile()));
            }
            importItem.setZipFileInfo(zipFileInfo);
        } catch (Exception e) {
            e.printStackTrace();
        }
        return zipFileInfo != null ? zipFileInfo : new ZipFileInfo();
    }

    static @NonNull
    ZipFileInfo getZipFileInfoOfZipFile(ZipFile zipFile) throws IOException {
        ZipFileInfo info = new ZipFileInfo();
        try {
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                ZipRestorePath path = parseRestorableFile(entry);
                if (path != null) info.addEntry(path, entry.getSize());
            }
        } finally {
            // ZipFile 在 API 19 前没有实现 Closeable。
            zipFile.close();
        }
        return info;
    }

    static @NonNull
    ZipFileInfo getZipFileInfoOfZipInputStream(@NonNull InputStream inputStream) throws IOException {
        ZipFileInfo info = new ZipFileInfo();
        try (ZipInputStream zip = new ZipInputStream(inputStream)) {
            byte[] buffer = new byte[1024];
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                ZipRestorePath path = parseRestorableFile(entry);
                if (path == null) continue;
                long size = 0;
                int length;
                while ((length = zip.read(buffer)) != -1) size += length;
                info.addEntry(path, size);
            }
        }
        return info;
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
