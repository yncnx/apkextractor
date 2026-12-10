package com.github.ghmxr.apkextractor.utils;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.zip.ZipInputStream;

/** 文件类型和最小授权策略，不把任意二进制文件视为备份。 */
public final class PackageFilePolicy {
    public static final String APK = "application/vnd.android.package-archive";
    public static final String ZIP = "application/zip";
    public static final String ZIP_COMPAT = "application/x-zip-compressed";
    public static final String XAPK = "application/x-xapk";
    public static final String BINARY = "application/octet-stream";

    private PackageFilePolicy() { }

    public static String packageType(String name, String backupExtension) {
        if (name == null) return null;
        String normalized = name.trim().toLowerCase(Locale.ROOT);
        int dot = normalized.lastIndexOf('.');
        if (dot < 1 || dot == normalized.length() - 1) return null;
        String extension = normalized.substring(dot + 1);
        if ("apk".equals(extension)) return APK;
        if ("zip".equals(extension) || "xapk".equals(extension) || extension.equalsIgnoreCase(backupExtension)) return ZIP;
        return null;
    }

    public static boolean acceptsMime(String packageType, String mime) {
        if (!APK.equals(packageType) && !ZIP.equals(packageType)) return false;
        if (mime == null || BINARY.equalsIgnoreCase(mime)) return true;
        return packageType.equalsIgnoreCase(mime)
                || (ZIP.equals(packageType) && (ZIP_COMPAT.equalsIgnoreCase(mime) || XAPK.equalsIgnoreCase(mime)));
    }

    public static long knownLength(String length) {
        if (length == null) return -1;
        try {
            return Math.max(-1, Long.parseLong(length));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static boolean isContentReference(String scheme, String authority) {
        return "content".equals(scheme) && authority != null && !authority.isEmpty();
    }

    public static boolean acceptsIncoming(String scheme, String authority, String ownAuthority,
                                          boolean offeredReadGrant, boolean hasReadGrant) {
        if (!isContentReference(scheme, authority) || !offeredReadGrant || !hasReadGrant) return false;
        // Android 的跨用户 URI 可以在 authority 前加用户 ID。
        return !authority.substring(authority.lastIndexOf('@') + 1).equals(ownAuthority);
    }

    /** 读取首个 ZIP 条目头，不解压正文；APK 的完整校验由安装器执行。 */
    public static boolean hasArchiveHeader(InputStream source) throws IOException {
        try (ZipInputStream archive = new ZipInputStream(source)) {
            return archive.getNextEntry() != null;
        }
    }

    public static boolean isFileName(String name) {
        if (name == null || name.trim().isEmpty() || ".".equals(name.trim()) || "..".equals(name.trim())) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '/' || c == '\\' || Character.isISOControl(c)) return false;
        }
        return true;
    }

    public static String commonMime(String first, String second) {
        if (first == null || first.equals(second)) return second;
        int majorEnd = first.indexOf('/');
        if (majorEnd > 0 && second.startsWith(first.substring(0, majorEnd + 1))) {
            return first.substring(0, majorEnd + 1) + '*';
        }
        return "*/*";
    }
}
