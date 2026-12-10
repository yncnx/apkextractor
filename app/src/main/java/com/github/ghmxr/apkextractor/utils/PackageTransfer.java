package com.github.ghmxr.apkextractor.utils;

import android.app.Activity;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.provider.OpenableColumns;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import com.github.ghmxr.apkextractor.Global;
import com.github.ghmxr.apkextractor.R;
import com.github.ghmxr.apkextractor.items.FileItem;
import com.github.ghmxr.apkextractor.items.ShareUriFileItem;
import com.github.ghmxr.apkextractor.ui.ToastManager;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** 统一管理出入站文件的授权。分享和安装不向接收方开放原始保存目录。 */
public final class PackageTransfer {
    private static final AtomicBoolean PREPARING = new AtomicBoolean();
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;

    private PackageTransfer() { }

    public static void share(Context context, List<FileItem> files) {
        if (files.isEmpty()) return;
        if (Build.VERSION.SDK_INT < 16 && files.size() != 1) {
            showMessage(context, R.string.share_legacy_single);
            return;
        }
        prepare(context, new ArrayList<>(files), false);
    }

    public static void install(Context context, FileItem apk) {
        if (!isActive(context)) return;
        if (Build.VERSION.SDK_INT < 24) {
            try {
                // 旧系统安装器不支持 content:// APK。这不是系统分享入口。
                File file = apk.getFile();
                if (file == null || !file.isFile() || !file.canRead()) {
                    showMessage(context, R.string.install_legacy_local_only);
                    return;
                }
                startInstaller(context, Uri.fromFile(file));
            } catch (RuntimeException e) {
                showMessage(context, R.string.install_open_failed);
            }
            return;
        }
        prepare(context, Collections.singletonList(apk), true);
    }

    private static void prepare(Context context, List<FileItem> items, boolean install) {
        if (!PREPARING.compareAndSet(false, true)) {
            showMessage(context, R.string.share_preparing);
            return;
        }
        showMessage(context, R.string.share_preparing);
        new Thread(() -> {
            PackageShareCache cache = null;
            try {
                cache = new PackageShareCache(context.getCacheDir());
                ArrayList<Uri> uris = new ArrayList<>(items.size());
                String mime = null;
                String extension = SPUtil.getCompressingExtensionName(context);
                for (FileItem item : items) {
                    if (!isActive(context)) throw new IOException("Package transfer was closed");
                    File source = item.getFile();
                    String name = item.getName();
                    String type = PackageFilePolicy.packageType(name, extension);
                    if (type == null || (install && !PackageFilePolicy.APK.equals(type))) {
                        throw new IOException("Unsupported package file type");
                    }
                    File copy;
                    if (source != null) {
                        copy = cache.copy(source, name);
                    } else {
                        Uri uri = item.isDocumentFile() ? item.getDocumentFile().getUri() : item.getContentUri();
                        if (!isContentReference(uri)) throw new IOException("Invalid package content URI");
                        long size = item instanceof ShareUriFileItem ? ((ShareUriFileItem) item).knownLength()
                                : PackageFilePolicy.knownLength(EnvironmentUtil.getFileLengthFromContentUri(context, uri));
                        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
                            copy = cache.copy(input, name, size);
                        }
                    }
                    uris.add(FileProvider.getUriForFile(context, authority(context), copy));
                    mime = PackageFilePolicy.commonMime(mime, type);
                }
                PackageShareCache prepared = cache;
                String shareMime = mime;
                Global.runOnUiThread(() -> {
                    try {
                        if (!isActive(context)) {
                            prepared.discard();
                        } else if (install) {
                            startInstaller(context, uris.get(0));
                        } else {
                            startShare(context, uris, shareMime, prepared);
                        }
                    } catch (RuntimeException e) {
                        prepared.discard();
                        showMessage(context, install ? R.string.install_open_failed : R.string.share_failed);
                    } finally {
                        PREPARING.set(false);
                    }
                });
            } catch (IOException | RuntimeException e) {
                if (cache != null) cache.discard();
                PREPARING.set(false);
                Global.runOnUiThread(() -> showMessage(context, install ? R.string.install_open_failed : R.string.share_failed));
            }
        }, "package-transfer").start();
    }

    private static void startShare(Context context, ArrayList<Uri> uris, String mime, PackageShareCache cache) {
        String title = context.getString(R.string.share_title);
        Intent target = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
        target.setType(mime);
        if (uris.size() == 1) target.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        else target.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        target.addFlags(READ);
        if (Build.VERSION.SDK_INT >= 16) {
            ClipData clips = new ClipData(title, new String[]{mime}, new ClipData.Item(uris.get(0)));
            for (int i = 1; i < uris.size(); i++) clips.addItem(new ClipData.Item(uris.get(i)));
            target.setClipData(clips);
            Intent chooser = Intent.createChooser(target, title);
            chooser.setClipData(clips);
            chooser.addFlags(READ);
            start(context, chooser);
        } else {
            chooseLegacyRecipient(context, target, uris.get(0), cache);
        }
    }

    private static void chooseLegacyRecipient(Context context, Intent target, Uri uri, PackageShareCache cache) {
        if (!(context instanceof Activity)) throw new IllegalStateException("An activity is needed to share this file");
        PackageManager manager = context.getPackageManager();
        List<ResolveInfo> apps = manager.queryIntentActivities(target, PackageManager.MATCH_DEFAULT_ONLY);
        if (apps.isEmpty()) throw new IllegalStateException("No compatible share recipient");
        CharSequence[] labels = new CharSequence[apps.size()];
        for (int i = 0; i < apps.size(); i++) labels[i] = apps.get(i).loadLabel(manager);
        boolean[] handedOff = {false};
        AlertDialog picker = new AlertDialog.Builder(context).setTitle(R.string.share_title)
                .setItems(labels, (dialog, selected) -> {
                    ResolveInfo app = apps.get(selected);
                    // API 14–15 从 data 传递精确授权，且只启动用户选中的组件。
                    Intent delivery = new Intent(target).setDataAndType(uri, target.getType());
                    delivery.setComponent(new ComponentName(app.activityInfo.packageName, app.activityInfo.name));
                    try {
                        start(context, delivery);
                        handedOff[0] = true;
                    } catch (RuntimeException e) {
                        showMessage(context, R.string.share_failed);
                    }
                }).setNegativeButton(R.string.dialog_button_cancel, null).create();
        picker.setOnDismissListener(dialog -> {
            if (!handedOff[0]) cache.discard();
        });
        picker.show();
    }

    private static void startInstaller(Context context, Uri uri) {
        Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri, PackageFilePolicy.APK);
        if (isContentReference(uri)) intent.addFlags(READ);
        for (ResolveInfo app : context.getPackageManager().queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)) {
            if (app.activityInfo == null || !app.activityInfo.exported || app.activityInfo.applicationInfo == null) continue;
            int flags = app.activityInfo.applicationInfo.flags;
            if ((flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0) {
                intent.setComponent(new ComponentName(app.activityInfo.packageName, app.activityInfo.name));
                start(context, intent);
                return;
            }
        }
        throw new IllegalStateException("No system package installer");
    }

    private static boolean hasIncomingReadGrant(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) return false;
        Uri uri = intent.getData();
        return isContentReference(uri) && PackageFilePolicy.acceptsIncoming(uri.getScheme(), uri.getAuthority(),
                authority(context), (intent.getFlags() & READ) != 0,
                context.checkUriPermission(uri, Process.myPid(), Process.myUid(), READ) == PackageManager.PERMISSION_GRANTED);
    }

    public static FileItem openIncoming(Context context, Intent intent) throws IOException {
        if (!hasIncomingReadGrant(context, intent)) throw new IOException("No read grant for this package");
        Uri uri = intent.getData();
        ContentResolver resolver = context.getContentResolver();
        Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null);
        if (cursor == null) throw new IOException("Package metadata is not available");
        String name;
        long size;
        try {
            if (!cursor.moveToFirst()) throw new IOException("Package metadata is empty");
            int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
            int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
            name = nameIndex < 0 ? null : cursor.getString(nameIndex);
            size = sizeIndex < 0 || cursor.isNull(sizeIndex) ? -1 : cursor.getLong(sizeIndex);
        } finally {
            cursor.close();
        }
        if (!PackageFilePolicy.isFileName(name)) throw new IOException("Invalid package display name");
        String type = PackageFilePolicy.packageType(name, SPUtil.getCompressingExtensionName(context));
        if (!PackageFilePolicy.acceptsMime(type, intent.getType()) || !PackageFilePolicy.acceptsMime(type, resolver.getType(uri))) {
            throw new IOException("Unsupported package file type");
        }
        InputStream input = resolver.openInputStream(uri);
        if (input == null || !PackageFilePolicy.hasArchiveHeader(input)) throw new IOException("Cannot read package archive");
        return new ShareUriFileItem(uri, name, Math.max(-1, size));
    }

    private static boolean isContentReference(Uri uri) {
        return uri != null && PackageFilePolicy.isContentReference(uri.getScheme(), uri.getAuthority());
    }

    private static String authority(Context context) {
        return context.getPackageName() + ".FileProvider";
    }

    private static boolean isActive(Context context) {
        if (!(context instanceof Activity)) return true;
        Activity activity = (Activity) context;
        return !activity.isFinishing() && (Build.VERSION.SDK_INT < 17 || !activity.isDestroyed());
    }

    private static void start(Context context, Intent intent) {
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    private static void showMessage(Context context, int message) {
        if (isActive(context)) ToastManager.showToast(context, context.getString(message), Toast.LENGTH_SHORT);
    }
}
