package com.github.ghmxr.apkextractor.tasks;

import androidx.annotation.Nullable;

import com.github.ghmxr.apkextractor.Global;
import com.github.ghmxr.apkextractor.items.AppItem;
import com.github.ghmxr.apkextractor.items.FileItem;
import com.github.ghmxr.apkextractor.utils.CommonUtil;

import java.io.File;
import java.io.InputStream;
import java.util.Collection;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

public class GetApkLibraryTask extends Thread {

    private static final ConcurrentHashMap<String, LibraryInfo> caches_installed = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, LibraryInfo> caches_outside_package = new ConcurrentHashMap<>();

    public static boolean is64BitAbi(LibraryType type) {
        return type == LibraryType.ARM64_V8A || type == LibraryType.X86_64 || type == LibraryType.MIPS_64;
    }

    public enum LibraryType {
        ARM("armeabi"),
        ARM_V7A("armeabi-v7a"),
        ARM64_V8A("arm64-v8a"),
        X86("x86"),
        X86_64("x86_64"),
        MIPS("mips"),
        MIPS_64("mips64");
        String name;

        LibraryType(String s) {
            name = s;
        }

        public String getName() {
            return name;
        }
    }

    public static class LibraryInfo {

        public final HashMap<LibraryType, Collection<LibraryItemInfo>> libraries = new HashMap<>();

        public Collection<LibraryType> getLibraryTypes(String libraryName) {
            final HashSet<LibraryType> libraryTypes = new HashSet<>();
            for (LibraryType type : LibraryType.values()) {
                final Collection<LibraryItemInfo> collection = libraries.get(type);
                if (collection != null) {
                    for (LibraryItemInfo libraryItemInfo : collection) {
                        try {
                            if (libraryItemInfo.fileName.equalsIgnoreCase(libraryName)) {
                                libraryTypes.add(type);
                            }
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                    }
                }
            }

            return libraryTypes;
        }

        public Collection<String> getAllLibraryNames() {
            HashSet<String> hashSet = new HashSet<>();
            for (Collection<LibraryItemInfo> libraryItemInfos : libraries.values()) {
                for (LibraryItemInfo libraryItemInfo : libraryItemInfos) {
                    hashSet.add(libraryItemInfo.fileName);
                }
            }
            return hashSet;
        }

        public long getLibraryItemSize(LibraryType type, String fileName) {
            Collection<LibraryItemInfo> collection = libraries.get(type);
            if (collection != null) {
                for (LibraryItemInfo info : collection) {
                    try {
                        if (fileName.equalsIgnoreCase(info.fileName)) {
                            return info.length;
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            }
            return 0L;
        }

    }

    public interface GetApkLibraryCallback {
        void onApkLibraryGet(LibraryInfo libraryInfo);
    }

    AppItem appItem;
    FileItem apkFile;
    final GetApkLibraryCallback callback;

    public GetApkLibraryTask(AppItem appItem, GetApkLibraryCallback callback) {
        this.appItem = appItem;
        this.callback = callback;
    }

    public GetApkLibraryTask(FileItem apkFile, GetApkLibraryCallback callback) {
        this.apkFile = apkFile;
        this.callback = callback;
    }

    @Override
    public void run() {
        super.run();
        LibraryInfo libraryInfo = null;
        if (appItem != null) {
            libraryInfo = caches_installed.get(appItem.getSourcePath());
            if (libraryInfo == null) {
                try {
                    libraryInfo = getLibraryInfoOfInstalledApp(appItem);
                    caches_installed.put(appItem.getSourcePath(), libraryInfo);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        } else if (apkFile != null) {
            libraryInfo = caches_outside_package.get(apkFile.getPath());
            if (libraryInfo == null) {
                try {
                    libraryInfo = getLibraryInfo(apkFile);
                    caches_outside_package.put(apkFile.getPath(), libraryInfo);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
        final LibraryInfo libraryInfo1 = libraryInfo;
        Global.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (callback != null) {
                    callback.onApkLibraryGet(libraryInfo1);
                }
            }
        });
    }

    public static void clearAppLibraryCache() {
        caches_installed.clear();
    }

    public static void clearOutsidePackageCache() {
        caches_outside_package.clear();
    }

    public static void clearOutsidePackageCacheOfPath(String path) {
        CommonUtil.removeKeyFromMapIgnoreCase(caches_installed, path);
        CommonUtil.removeKeyFromMapIgnoreCase(caches_outside_package, path);
    }

    private LibraryInfo getLibraryInfo(FileItem file) throws Exception {
        if (file.isFileInstance()) return getLibraryInfoOfFile(file.getFile());
        LibraryInfo libraryInfo = new LibraryInfo();
        InputStream input = file.getInputStream();
        if (input == null) return libraryInfo;
        ZipInputStream zipInputStream = new ZipInputStream(input);
        try {
            ZipEntry zipEntry;
            // 每个条目都必须推进一次，目录条目也不例外。
            while ((zipEntry = zipInputStream.getNextEntry()) != null) {
                if (!zipEntry.isDirectory()) addEntry(zipEntry.getName(), zipEntry.getSize(), libraryInfo);
            }
        } finally {
            try {
                zipInputStream.close();
            } finally {
                input.close();
            }
        }
        return libraryInfo;
    }

    private static LibraryInfo getLibraryInfoOfFile(File file) throws Exception {
        LibraryInfo libraryInfo = new LibraryInfo();
        ZipFile zipFile = new ZipFile(file);
        try {
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                ZipEntry zipEntry = entries.nextElement();
                if (!zipEntry.isDirectory()) addEntry(zipEntry.getName(), zipEntry.getSize(), libraryInfo);
            }
        } finally {
            // ZipFile 在 API 19 前没有实现 Closeable。
            zipFile.close();
        }
        return libraryInfo;
    }

    private static LibraryInfo getLibraryInfoOfInstalledApp(AppItem appItem) throws Exception {
        LibraryInfo libraryInfo = getLibraryInfoOfFile(new File(appItem.getSourcePath()));
        for (String split : appItem.getSplitSourceDirs()) {
            try {
                for (Map.Entry<LibraryType, Collection<LibraryItemInfo>> entry
                        : getLibraryInfoOfFile(new File(split)).libraries.entrySet()) {
                    Collection<LibraryItemInfo> target = libraryInfo.libraries.get(entry.getKey());
                    if (target == null) {
                        libraryInfo.libraries.put(entry.getKey(), entry.getValue());
                    } else {
                        target.addAll(entry.getValue());
                    }
                }
            } catch (Exception e) {
                // 单个拆分包读不到不影响基础包的结果。
                e.printStackTrace();
            }
        }
        return libraryInfo;
    }

    /** 只有完整的 lib/<abi>/ 目录段才算该架构，x86_64 不会被算成 x86。 */
    static void addEntry(String entryName, long size, LibraryInfo libraryInfo) {
        if (entryName == null || libraryInfo == null) return;
        final String name = entryName.replace('\\', '/');
        if (name.endsWith("/") || !name.regionMatches(true, 0, "lib/", 0, 4)) return;
        for (LibraryType type : LibraryType.values()) {
            final String prefix = "lib/" + type.getName() + "/";
            if (!name.regionMatches(true, 0, prefix, 0, prefix.length())) continue;
            Collection<LibraryItemInfo> libraryItemInfos = libraryInfo.libraries.get(type);
            if (libraryItemInfos == null) {
                libraryItemInfos = new HashSet<>();
                libraryInfo.libraries.put(type, libraryItemInfos);
            }
            libraryItemInfos.add(new LibraryItemInfo(type, name.substring(name.lastIndexOf('/') + 1), size));
        }
    }

    public static class LibraryItemInfo {
        public final LibraryType libraryType;
        public final String fileName;
        public final long length;

        public LibraryItemInfo(LibraryType libraryType, String fileName, long length) {
            this.libraryType = libraryType;
            this.fileName = fileName;
            this.length = length;
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (obj instanceof LibraryItemInfo) {
                try {
                    return fileName.equalsIgnoreCase(((LibraryItemInfo) obj).fileName) && libraryType == ((LibraryItemInfo) obj).libraryType;
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            return super.equals(obj);
        }
    }
}
