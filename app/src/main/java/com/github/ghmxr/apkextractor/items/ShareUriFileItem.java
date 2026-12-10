package com.github.ghmxr.apkextractor.items;

import android.net.Uri;

import com.github.ghmxr.apkextractor.MyApplication;
import com.github.ghmxr.apkextractor.utils.EnvironmentUtil;
import com.github.ghmxr.apkextractor.utils.PackageFilePolicy;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.List;

/** 外部来源只有 content URI；不信任提供方返回的真实路径。 */
public final class ShareUriFileItem extends FileItem {
    private final Uri uri;
    private final String displayName;
    private final long size;

    public ShareUriFileItem(Uri uri) {
        this(uri, null, -1);
    }

    public ShareUriFileItem(Uri uri, String displayName, long size) {
        if (uri == null || !PackageFilePolicy.isContentReference(uri.getScheme(), uri.getAuthority())) {
            throw new IllegalArgumentException("Invalid package content URI");
        }
        this.uri = uri;
        this.displayName = displayName;
        this.size = size;
    }

    @Override public String getName() {
        if (displayName != null) return displayName;
        String name = EnvironmentUtil.getFileNameFromContentUri(MyApplication.getApplication(), uri);
        return PackageFilePolicy.isFileName(name) ? name : "unknown.file";
    }

    @Override public boolean isFile() { return false; }
    @Override public boolean isDirectory() { return false; }
    @Override public boolean exists() { return length() > 0L; }
    @Override public boolean renameTo(String name) { return false; }
    @Override public boolean canGetRealPath() { return false; }
    @Override public String getPath() { return uri.toString(); }
    @Override public boolean delete() { return false; }
    @Override public List<FileItem> listFileItems() { return Collections.emptyList(); }

    public long knownLength() {
        if (displayName != null) return size;
        return PackageFilePolicy.knownLength(EnvironmentUtil.getFileLengthFromContentUri(MyApplication.getApplication(), uri));
    }

    @Override public long length() { return Math.max(0, knownLength()); }
    @Override public long lastModified() { return 0; }
    @Override public FileItem getParent() { return null; }

    @Override public InputStream getInputStream() throws IOException {
        InputStream input = MyApplication.getApplication().getContentResolver().openInputStream(uri);
        if (input == null) throw new IOException("Cannot open package content");
        return input;
    }

    @Override public OutputStream getOutputStream() throws IOException {
        throw new IOException("An external package is read-only");
    }

    @Override public boolean isShareUriInstance() { return true; }
    @Override public Uri getContentUri() { return uri; }
    @Override public String toString() { return uri.toString(); }
}
