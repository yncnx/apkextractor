package com.github.ghmxr.apkextractor.utils;

import android.net.Uri;
import android.os.ParcelFileDescriptor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import java.io.FileNotFoundException;

/** 分享和安装都只能读取专用缓存，不接受写入或删除。 */
public final class ReadOnlyPackageProvider extends FileProvider {
    @Override
    public ParcelFileDescriptor openFile(@NonNull Uri uri, @NonNull String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("Package shares are read-only");
        return super.openFile(uri, mode);
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String selection, @Nullable String[] args) {
        throw new SecurityException("Package shares are read-only");
    }
}
