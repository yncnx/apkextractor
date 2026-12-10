package com.github.ghmxr.apkextractor.utils;

import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;

import androidx.documentfile.provider.DocumentFile;

import com.github.ghmxr.apkextractor.Global;

import java.io.IOException;
import java.util.UUID;

/** 从既有授权树解析 Data/OBB 目标；只使用验证过的子路径和文档 ID。 */
public final class ZipRestoreDocuments {
    private static final String PENDING_PREFIX = ".apkkit-restore-";
    private static final String PREVIOUS_PREFIX = ".apkkit-previous-";
    private final ZipRestorePath path;
    private final String treeId;
    private final DocumentFile parent;

    private ZipRestoreDocuments(ZipRestorePath path, String treeId, DocumentFile parent) {
        this.path = path;
        this.treeId = treeId;
        this.parent = parent;
    }

    public static ZipRestoreDocuments resolve(ZipRestorePath path, boolean create) throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP || path.getKind() == ZipRestorePath.Kind.APK) {
            throw new IOException("Document tree unavailable for ZIP data restore");
        }
        path.checkDocumentNames();
        boolean packageTree = Build.VERSION.SDK_INT >= Global.USE_STANDALONE_DOCUMENT_FILE_PERMISSION;
        boolean data = path.getKind() == ZipRestorePath.Kind.DATA;
        int depth = packageTree ? 3 : 2;
        String treeId = path.documentId(depth);
        DocumentFile directory = packageTree
                ? (data ? DocumentFileUtil.getDataDocumentFileOf(path.getPackageName())
                        : DocumentFileUtil.getObbDocumentFileOf(path.getPackageName()))
                : (data ? DocumentFileUtil.getDataDocumentFile() : DocumentFileUtil.getObbDocumentFile());
        checkLocation(directory, treeId, treeId);
        if (create && !directory.canWrite()) throw new IOException("ZIP restore tree is not writable");
        while (depth < path.size() - 1) {
            if (!directory.isDirectory()) throw new IOException("ZIP restore parent is not a document directory");
            String name = path.segment(depth);
            DocumentFile child = directory.findFile(name);
            if (child == null) {
                if (!create) return null;
                child = directory.createDirectory(name);
            }
            checkLocation(child, treeId, path.documentId(++depth));
            directory = child;
        }
        if (!directory.isDirectory()) throw new IOException("ZIP restore parent is not a document directory");
        return new ZipRestoreDocuments(path, treeId, directory);
    }

    public DocumentFile findFile() throws IOException {
        DocumentFile existing = parent.findFile(path.getFileName());
        if (existing != null) checkLocation(existing, treeId, path.documentId(path.size()));
        return existing;
    }

    /** 在目标目录创建隐藏暂存文档；内容写完前不触碰既有文件。 */
    public DocumentFile createPending() throws IOException {
        DocumentFile pending = parent.createFile("application/octet-stream", PENDING_PREFIX + UUID.randomUUID() + ".part");
        checkChild(pending);
        if (!pending.isFile()) throw new IOException("Temporary ZIP restore document is not a file");
        return pending;
    }

    /**
     * 用暂存文档替换目标。任何一步失败都不截断或删除既有文件。
     *
     * @return 未能删除的旧件名称；旧件已删除或原本不存在时为 null
     */
    public String publish(DocumentFile pending, DocumentFile existing) throws IOException {
        if (pending == null || (existing != null && !existing.isFile())) {
            throw new IOException("Invalid ZIP restore document swap");
        }
        String previousName = PREVIOUS_PREFIX + UUID.randomUUID() + ".bak";
        String previous = DocumentSwap.publish(wrap(pending), existing == null ? null : wrap(existing),
                path.getFileName(), previousName);
        checkLocation(pending, treeId, path.documentId(path.size()));
        if (!pending.isFile()) throw new IOException("Published ZIP restore document is not a file");
        if (previous != null) checkChild(existing);
        return previous;
    }

    public String getDisplayPath() {
        return StorageUtil.getMainExternalStoragePath() + "/"
                + path.documentId(path.size()).substring("primary:".length());
    }

    private static RestorableDocument wrap(final DocumentFile document) {
        return new RestorableDocument() {
            @Override public boolean renameTo(String displayName) {
                return document.renameTo(displayName);
            }

            @Override public boolean delete() {
                return document.delete();
            }
        };
    }

    /** 文档必须是已校验父目录的直接子项，且仍属于同一授权树。 */
    private void checkChild(DocumentFile document) throws IOException {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP || document == null) {
            throw new IOException("ZIP restore document is unavailable");
        }
        try {
            Uri uri = document.getUri();
            if (!"content".equals(uri.getScheme())) throw new IOException("Invalid ZIP restore document URI");
            String parentId = path.documentId(path.size() - 1);
            String documentId = DocumentsContract.getDocumentId(uri);
            if (!documentId.startsWith(parentId + "/") || documentId.length() == parentId.length() + 1
                    || documentId.indexOf('/', parentId.length() + 1) >= 0) {
                throw new IOException("Unexpected ZIP restore document location");
            }
            ZipRestorePath.checkDocumentLocation(uri.getAuthority(), DocumentsContract.getTreeDocumentId(uri),
                    documentId, treeId, documentId);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid ZIP restore document URI", e);
        }
    }

    private static void checkLocation(DocumentFile document, String treeId, String documentId) throws IOException {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP || document == null) {
            throw new IOException("ZIP restore document is unavailable");
        }
        Uri uri = document.getUri();
        if (!"content".equals(uri.getScheme())) throw new IOException("Invalid ZIP restore document URI");
        try {
            ZipRestorePath.checkDocumentLocation(uri.getAuthority(), DocumentsContract.getTreeDocumentId(uri),
                    DocumentsContract.getDocumentId(uri), treeId, documentId);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid ZIP restore document URI", e);
        }
    }
}
