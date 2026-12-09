package com.github.ghmxr.apkextractor.utils;

import android.os.Build;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import androidx.annotation.RequiresApi;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.util.regex.Pattern;

/** ZIP 中可恢复的文件及其受限目标，不把归档名称直接当作存储路径。 */
public final class ZipRestorePath {
    public enum Kind { DATA, OBB, APK }

    private static final Pattern PACKAGE_NAME =
            Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+");

    private final Kind kind;
    private final String[] segments;

    private ZipRestorePath(Kind kind, String[] segments) {
        this.kind = kind;
        this.segments = segments;
    }

    /** 无关文件及目录返回 null；不安全的文件路径不进入预检或写入流程。 */
    public static ZipRestorePath parse(String name) {
        if (name == null) throw new IllegalArgumentException("Invalid ZIP file path");
        String path = name.replace('\\', '/');
        if (path.endsWith("/")) return null;
        String[] parts = path.split("/", -1);
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty() || ".".equals(trimmed) || "..".equals(trimmed)) {
                throw new IllegalArgumentException("Invalid ZIP path component");
            }
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (c == ':' || Character.isISOControl(c)) {
                    throw new IllegalArgumentException("Invalid ZIP path character");
                }
            }
        }
        if (parts.length == 1 && name.length() > 4
                && name.regionMatches(true, name.length() - 4, ".apk", 0, 4)) {
            return new ZipRestorePath(Kind.APK, parts);
        }
        if (parts.length < 2 || !"Android".equalsIgnoreCase(parts[0])) return null;
        boolean isData = "data".equalsIgnoreCase(parts[1]);
        if (!isData && !"obb".equalsIgnoreCase(parts[1])) return null;
        if (parts.length < 4 || (!"android".equals(parts[2]) && !PACKAGE_NAME.matcher(parts[2]).matches())) {
            throw new IllegalArgumentException("ZIP entry has no valid package file path");
        }
        parts[0] = "Android";
        parts[1] = isData ? "data" : "obb";
        return new ZipRestorePath(isData ? Kind.DATA : Kind.OBB, parts);
    }

    public Kind getKind() {
        return kind;
    }

    public String getPackageName() {
        return kind == Kind.APK ? null : segments[2];
    }

    public String getFileName() {
        return segments[segments.length - 1];
    }

    int size() {
        return segments.length;
    }

    String segment(int index) {
        return segments[index];
    }

    String documentId(int depth) {
        StringBuilder id = new StringBuilder("primary:");
        for (int i = 0; i < depth; i++) {
            if (i != 0) id.append('/');
            id.append(segments[i]);
        }
        return id.toString();
    }

    /** 系统文档提供方可能改写不支持的名称，必须在创建任何子项前拒绝。 */
    void checkDocumentNames() throws IOException {
        Charset utf8 = Charset.forName("UTF-8");
        for (int i = 2; i < segments.length; i++) {
            String name = segments[i];
            if (name.getBytes(utf8).length > 255) {
                throw new IOException("ZIP restore document name is too long");
            }
            for (int j = 0; j < name.length(); j++) {
                if ("\"*<>?|".indexOf(name.charAt(j)) >= 0) {
                    throw new IOException("ZIP restore document name would be changed by the provider");
                }
            }
        }
    }

    static void checkDocumentLocation(String authority, String treeId, String documentId,
                                      String expectedTreeId, String expectedDocumentId) throws IOException {
        if (!"com.android.externalstorage.documents".equals(authority)
                || !expectedTreeId.equals(treeId) || !expectedDocumentId.equals(documentId)) {
            throw new IOException("Unexpected ZIP restore document location");
        }
    }

    interface LinkCheck {
        boolean isSymbolicLink(File file) throws IOException;
    }

    private static final LinkCheck SYSTEM_LINKS = file -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP
            && Api21.isSymbolicLink(file);

    public static void requireUnredirected(File file) throws IOException {
        requireUnredirected(file, SYSTEM_LINKS);
    }

    private static void requireUnredirected(File file, LinkCheck links) throws IOException {
        if (links.isSymbolicLink(file) || !file.equals(file.getCanonicalFile())) {
            throw new IOException("ZIP restore target must not be a symbolic link");
        }
    }

    @RequiresApi(21)
    private static final class Api21 {
        static boolean isSymbolicLink(File file) throws IOException {
            // lstat 检查链接本身，不依赖规范路径的缓存，也能识别悬空链接。
            try {
                return OsConstants.S_ISLNK(Os.lstat(file.getPath()).st_mode);
            } catch (ErrnoException e) {
                if (e.errno == OsConstants.ENOENT) return false;
                throw new IOException("Cannot check ZIP restore path component", e);
            }
        }
    }

    /** 仅规范化系统给出的存储根，逐段拒绝下级路径重定向。 */
    public File resolveLegacyFile(File storageRoot) throws IOException {
        return resolveLegacyFile(storageRoot, SYSTEM_LINKS);
    }

    public File prepareLegacyFile(File storageRoot) throws IOException {
        return resolveLegacyFile(storageRoot, SYSTEM_LINKS, true);
    }

    File resolveLegacyFile(File storageRoot, LinkCheck links) throws IOException {
        return resolveLegacyFile(storageRoot, links, false);
    }

    private File resolveLegacyFile(File storageRoot, LinkCheck links, boolean createParents) throws IOException {
        if (kind == Kind.APK || !storageRoot.isAbsolute() || !storageRoot.isDirectory()) {
            throw new IOException("Invalid storage root for ZIP data restore");
        }
        File target = storageRoot.getCanonicalFile();
        for (int i = 0; i < segments.length; i++) {
            target = new File(target, segments[i]);
            requireUnredirected(target, links);
            if (createParents && i < segments.length - 1 && !target.isDirectory()) {
                if (!target.mkdir() && !target.isDirectory()) {
                    throw new IOException("Cannot create the ZIP restore directory");
                }
                requireUnredirected(target, links);
            }
        }
        return target;
    }

    /** 用同目录的暂存文件替换目标，不直接打开可能被链接的旧文件。 */
    public void commitLegacyFile(File storageRoot, File staged) throws IOException {
        File target = resolveLegacyFile(storageRoot);
        if (target.equals(staged) || !target.getParentFile().equals(staged.getParentFile()) || !staged.isFile()) {
            throw new IOException("Invalid temporary ZIP restore file");
        }
        requireUnredirected(staged);
        boolean reserved = false;
        boolean committed = false;
        try {
            if (target.exists()) {
                if (!target.isFile()) throw new IOException("ZIP restore target is not a file");
            } else {
                // 某些系统不会解析悬空链接；独占创建可拒绝该名称，且不会跟随链接。
                reserved = target.createNewFile();
                if (!reserved) throw new IOException("ZIP restore target already exists");
            }
            if (!staged.renameTo(resolveLegacyFile(storageRoot))) {
                throw new IOException("Cannot commit ZIP restore file");
            }
            committed = true;
        } finally {
            if (reserved && !committed) target.delete();
        }
    }
}
