package com.github.ghmxr.apkextractor.tasks;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import androidx.annotation.RequiresApi;
import androidx.documentfile.provider.DocumentFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 不使用会把读取错误转换为空列表的 DocumentFile 列表接口。 */
@RequiresApi(21)
final class BackupDocuments {
    private static final String[] COLUMNS = {
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE
    };

    private BackupDocuments() {
    }

    static ZipBackup.Source source(ContentResolver resolver, Uri uri) throws IOException {
        List<ZipBackup.Source> sources = query(resolver, uri, uri);
        if (sources.size() != 1) throw new IOException("Backup document is missing");
        return sources.get(0);
    }

    static ZipBackup.Source findDirectory(ContentResolver resolver, Uri parent, String name) throws IOException {
        ZipBackup.Source found = null;
        for (ZipBackup.Source child : children(resolver, parent)) {
            if (!name.equals(child.name)) continue;
            if (!child.directory || found != null) throw new IOException("Invalid or ambiguous backup folder: " + name);
            found = child;
        }
        return found;
    }

    private static List<ZipBackup.Source> children(ContentResolver resolver, Uri directory) throws IOException {
        return query(resolver, directory,
                DocumentsContract.buildChildDocumentsUriUsingTree(directory, DocumentsContract.getDocumentId(directory)));
    }

    private static List<ZipBackup.Source> query(ContentResolver resolver, Uri tree, Uri queryUri) throws IOException {
        try (Cursor cursor = resolver.query(queryUri, COLUMNS, null, null, null)) {
            if (cursor == null) throw new IOException("The document provider did not return a listing");
            checkListing(cursor);
            List<ZipBackup.Source> entries = new ArrayList<>();
            while (cursor.moveToNext()) {
                String id = cursor.getString(0);
                String name = cursor.getString(1);
                String type = cursor.getString(2);
                if (id == null || id.isEmpty() || name == null || type == null || type.isEmpty()) {
                    throw new IOException("Incomplete backup document metadata");
                }
                if (queryUri.equals(tree) && !id.equals(DocumentsContract.getDocumentId(tree))) {
                    throw new IOException("Unexpected backup document identity");
                }
                Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                boolean directory = Document.MIME_TYPE_DIR.equals(type);
                long length = cursor.isNull(3) ? -1 : cursor.getLong(3);
                entries.add(new ZipBackup.Source(name, directory, length) {
                    @Override List<ZipBackup.Source> children() throws IOException {
                        return BackupDocuments.children(resolver, uri);
                    }

                    @Override InputStream open() throws IOException {
                        if (length < 0) throw new IOException("Backup document size is unknown");
                        return resolver.openInputStream(uri);
                    }
                });
            }
            checkListing(cursor);
            return entries;
        } catch (RuntimeException e) {
            throw new IOException("Cannot read the backup document or directory", e);
        }
    }

    private static void checkListing(Cursor cursor) throws IOException {
        Bundle extras = cursor.getExtras();
        if (extras != null && (extras.getBoolean(DocumentsContract.EXTRA_LOADING)
                || extras.getString(DocumentsContract.EXTRA_ERROR) != null)) {
            throw new IOException("Backup document listing is incomplete");
        }
    }

    static final class Target implements ZipBackup.Target<DocumentFile> {
        private final ContentResolver resolver;
        private final DocumentFile directory;
        private final DocumentFile pending;
        private final String name;
        private boolean committed;

        Target(ContentResolver resolver, DocumentFile directory, String name, boolean archive) throws IOException {
            if (!ZipBackup.isEntryName(name) || name.startsWith(ZipBackup.PENDING_PREFIX)
                    || directory == null || !directory.isDirectory() || !directory.canWrite()) {
                throw new IOException("Invalid or read-only backup destination");
            }
            for (int i = 0; i < name.length(); i++) {
                if ("\"*<>?|".indexOf(name.charAt(i)) >= 0) {
                    throw new IOException("The document provider may change this backup name");
                }
            }
            if (name.getBytes(java.nio.charset.Charset.forName("UTF-8")).length > 240) {
                throw new IOException("The backup document name is too long");
            }
            this.resolver = resolver;
            this.directory = directory;
            this.name = name;
            String mime = archive ? "application/zip" : "application/vnd.android.package-archive";
            pending = directory.createFile(mime, ZipBackup.PENDING_PREFIX + UUID.randomUUID() + ".part");
            if (pending == null) throw new IOException("Cannot create the temporary backup document");
        }

        @Override public OutputStream open() throws IOException {
            return resolver.openOutputStream(pending.getUri(), "wt");
        }

        @Override public InputStream reopen() throws IOException {
            return resolver.openInputStream(pending.getUri());
        }

        @Override public DocumentFile commit(ZipBackup.Progress progress) throws IOException {
            synchronized (Target.class) {
                List<ZipBackup.Source> existing = children(resolver, directory.getUri());
                for (int i = 0; i < 1000; i++) {
                    String candidate = ZipBackup.numberedName(name, i);
                    boolean occupied = false;
                    for (ZipBackup.Source item : existing) {
                        if (candidate.equalsIgnoreCase(item.name)) {
                            occupied = true;
                            break;
                        }
                    }
                    if (occupied) continue;
                    progress.checkActive();
                    if (!pending.renameTo(candidate)) throw new IOException("Cannot publish backup document");
                    committed = true;
                    return pending;
                }
            }
            throw new IOException("Cannot allocate a new backup document name");
        }

        @Override public void close() throws IOException {
            if (!committed && !pending.delete()) throw new IOException("Cannot remove temporary backup document");
        }
    }
}
