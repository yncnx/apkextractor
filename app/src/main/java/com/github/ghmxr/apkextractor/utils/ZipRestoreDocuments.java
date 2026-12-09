package com.github.ghmxr.apkextractor.utils;

import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;

import androidx.documentfile.provider.DocumentFile;

import com.github.ghmxr.apkextractor.Global;

import java.io.IOException;

/** 从既有授权树解析 Data/OBB 目标；只使用验证过的子路径和文档 ID。 */
public final class ZipRestoreDocuments {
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

    public DocumentFile createFile() throws IOException {
        DocumentFile output = parent.createFile("application/octet-stream", path.getFileName());
        checkLocation(output, treeId, path.documentId(path.size()));
        return output;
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
