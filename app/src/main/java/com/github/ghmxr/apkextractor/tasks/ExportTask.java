package com.github.ghmxr.apkextractor.tasks;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.PermissionChecker;
import androidx.documentfile.provider.DocumentFile;

import com.github.ghmxr.apkextractor.Constants;
import com.github.ghmxr.apkextractor.Global;
import com.github.ghmxr.apkextractor.items.AppItem;
import com.github.ghmxr.apkextractor.items.FileItem;
import com.github.ghmxr.apkextractor.items.ImportItem;
import com.github.ghmxr.apkextractor.utils.ApkSignatures;
import com.github.ghmxr.apkextractor.utils.DocumentFileUtil;
import com.github.ghmxr.apkextractor.utils.EnvironmentUtil;
import com.github.ghmxr.apkextractor.utils.OutputUtil;
import com.github.ghmxr.apkextractor.utils.SPUtil;
import com.github.ghmxr.apkextractor.utils.StorageUtil;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ExportTask extends Thread {

    private final Context context;
    private final List<AppItem> list;
    private ExportProgressListener listener;
    /**
     * 本次导出任务的目的存储路径是否为外置存储
     */
    private final boolean isExternal;
    private volatile boolean isInterrupted = false;
    private long progress = 0, total = 0;
    private long progressReported, speedBytes, speedTime;

    private final ArrayList<FileItem> write_paths = new ArrayList<>();
    private final StringBuilder error_message = new StringBuilder();

    /**
     * 导出任务构造方法
     *
     * @param list     要导出的AppItem集合
     * @param callback 任务进度回调，在主UI线程
     */
    public ExportTask(@NonNull Context context, @NonNull List<AppItem> list, @Nullable ExportProgressListener callback) {
        super();
        this.context = context;
        this.list = new ArrayList<>(list);
        this.listener = callback;
        isExternal = SPUtil.getIsSaved2ExternalStorage(context);
    }

    public void setExportProgressListener(ExportProgressListener listener) {
        this.listener = listener;
    }

    @Override
    public void run() {
        for (AppItem item : list) {
            total += item.getSize();
            GetDataObbTask.DataObbSizeInfo estimated = GetDataObbTask.cachedSize(item.getPackageName());
            if (estimated != null) {
                if (item.exportData) total += Math.max(0, estimated.data);
                if (item.exportObb) total += Math.max(0, estimated.obb);
            }
        }
        for (int i = 0; i < list.size() && !isInterrupted; i++) {
            AppItem item = list.get(i);
            try {
                write_paths.add(exportItem(item, i + 1));
            } catch (Exception e) {
                if (isInterrupted) break;
                if (error_message.length() != 0) error_message.append("\n\n");
                error_message.append(item.getPackageName()).append(": ").append(e);
                GetDataObbTask.removeDataObbSizeCache(item.getPackageName());
            }
        }
        if (progress > total) GetDataObbTask.clearDataObbSizeCache();

        //更新导出文件到媒体库
        EnvironmentUtil.requestUpdatingMediaDatabase(context);

        //向全局列表添加导出实例
        ArrayList<ImportItem> exported = new ArrayList<>();
        for (FileItem fileItem : write_paths) {
            exported.add(new ImportItem(fileItem));
        }

        //清除对应导出item的缓存(如果存在)
        for (ImportItem importItem : exported) {
            Global.clearZipInfoCacheOfImportItemByPath(importItem.getFileItem().getPath());
            GetPackageInfoViewTask.clearPackageInfoCacheOfPath(importItem.getFileItem().getPath());
            HashTask.clearResultCacheOfPath(importItem.getFileItem().getPath());
            GetApkLibraryTask.clearOutsidePackageCacheOfPath(importItem.getFileItem().getPath());
            GetSignatureInfoTask.clearCacheOfPath(importItem.getFileItem().getPath());
        }

        Global.item_list.addAll(exported);
        Collections.sort(Global.item_list);

        Global.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (listener != null)
                    listener.onExportTaskFinished(write_paths, error_message.toString(), isInterrupted);
//                context.sendBroadcast(new Intent(Constants.ACTION_REFRESH_IMPORT_ITEMS_LIST));
                context.sendBroadcast(new Intent(Constants.ACTION_REFRESH_AVAILIBLE_STORAGE));
                context.sendBroadcast(new Intent(Constants.ACTION_REFILL_IMPORT_LIST));
            }
        });

    }


    /**
     * 将本Runnable停止，删除当前正在导出而未完成的文件，使线程返回
     */
    public void setInterrupted() {
        this.isInterrupted = true;
        interrupt();
    }

    private FileItem exportItem(AppItem item, int order) throws Exception {
        checkActive();
        List<ZipBackup.Source> apks = new ArrayList<>();
        apks.add(ZipBackup.fileSource(new File(item.getSourcePath()).getCanonicalFile()));
        for (String split : item.getSplitSourceDirs()) apks.add(ZipBackup.fileSource(new File(split).getCanonicalFile()));
        // 拆分应用必须整体导出：base、已安装拆分包和清单写入同一个归档。
        ZipBackup.SetInfo setInfo = apks.size() > 1 ? new ZipBackup.SetInfo(item.getPackageName(), item.getVersionCode(),
                item.getVersionName() == null ? "" : item.getVersionName(),
                ApkSignatures.sha256OfInstalled(context, item.getPackageName())) : null;
        ZipBackup.Source data = item.exportData ? requireExtraSource(context, item, true) : null;
        ZipBackup.Source obb = item.exportObb ? requireExtraSource(context, item, false) : null;
        boolean archive = setInfo != null || data != null || obb != null;
        String extension = archive ? SPUtil.getCompressingExtensionName(context) : "apk";
        String name = OutputUtil.getWriteFileNameForAppItem(context, item, extension, order);
        String outputPath = SPUtil.getDisplayingExportPath(context) + "/" + name;
        Global.runOnUiThread(() -> {
            if (listener != null && !isInterrupted) listener.onExportAppItemStarted(order, item, list.size(), outputPath);
        });
        int level = SPUtil.getGlobalSharedPreferences(context).getInt(Constants.PREFERENCE_ZIP_COMPRESS_LEVEL,
                Constants.PREFERENCE_ZIP_COMPRESS_LEVEL_DEFAULT);
        ZipBackup.Progress updates = new ZipBackup.Progress() {
            private String path = outputPath;

            @Override public void checkActive() throws IOException {
                ExportTask.this.checkActive();
            }

            @Override public void entry(String entryName) {
                path = entryName;
                publishProgress(path);
            }

            @Override public void copied(int bytes) {
                progress += bytes;
                speedBytes += bytes;
                long now = SystemClock.elapsedRealtime();
                if (now - speedTime >= 1000) {
                    long speed = speedBytes;
                    speedTime = now;
                    speedBytes = 0;
                    Global.runOnUiThread(() -> {
                        if (listener != null && !isInterrupted) listener.onExportSpeedUpdated(speed);
                    });
                }
                if (progress - progressReported >= 100 * 1024) {
                    progressReported = progress;
                    publishProgress(path);
                }
            }
        };
        checkActive();
        if (isExternal) {
            if (Build.VERSION.SDK_INT < 21) throw new IOException("Document tree export is unavailable");
            DocumentFile directory = OutputUtil.getExportPathDocumentFile(context);
            DocumentFile file = ZipBackup.export(new BackupDocuments.Target(context.getContentResolver(), directory, name,
                    archive), apks, setInfo, data, obb, level, updates);
            return FileItem.createFileItemInstance(file);
        }
        File directory = new File(SPUtil.getInternalSavePath(context));
        if (!directory.isAbsolute()) throw new IOException("Invalid backup destination directory");
        File file = ZipBackup.export(new LocalBackupTarget(directory, name), apks, setInfo, data, obb, level, updates);
        return FileItem.createFileItemInstance(file);
    }

    private void publishProgress(String path) {
        long copied = progress;
        Global.runOnUiThread(() -> {
            if (listener != null && !isInterrupted) listener.onExportProgressUpdated(copied, total, path);
        });
    }

    private void checkActive() throws IOException {
        if (isInterrupted) throw new InterruptedIOException("Backup cancelled");
    }

    private static ZipBackup.Source requireExtraSource(Context context, AppItem item, boolean data) throws IOException {
        String label = (data ? "Data/" : "OBB/") + item.getPackageName();
        ZipBackup.Source source;
        try {
            source = findExtraSource(context, item.getPackageName(), data);
        } catch (IOException | RuntimeException e) {
            throw new IOException(label + ": " + (e.getMessage() == null ? "Cannot read selected backup folder" : e.getMessage()), e);
        }
        if (source == null) throw new IOException(label + ": Selected backup folder no longer exists");
        return source;
    }

    // null 仅表示已确认不存在，不表示缺权限或查询失败。
    static ZipBackup.Source findExtraSource(Context context, String packageName, boolean data) throws IOException {
        if (Build.VERSION.SDK_INT < Global.USE_DOCUMENT_FILE_SDK_VERSION
                && PermissionChecker.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PermissionChecker.PERMISSION_GRANTED) {
            File root = new File(StorageUtil.getMainExternalStoragePath());
            if (!root.isAbsolute() || !root.isDirectory()) throw new IOException("Backup storage is unavailable");
            File android = ZipBackup.findLocalDirectory(root.getCanonicalFile(), "Android");
            if (android == null) android = ZipBackup.findLocalDirectory(root.getCanonicalFile(), "android");
            if (android == null) return null;
            File category = ZipBackup.findLocalDirectory(android, data ? "data" : "obb");
            if (category == null) return null;
            File folder = ZipBackup.findLocalDirectory(category, packageName);
            return folder == null ? null : ZipBackup.fileSource(folder);
        }
        if (Build.VERSION.SDK_INT < 21) throw new IOException("Backup directory permission is unavailable");
        try {
            ContentResolver resolver = context.getContentResolver();
            if (Build.VERSION.SDK_INT < Global.USE_STANDALONE_DOCUMENT_FILE_PERMISSION) {
                DocumentFile root = data ? DocumentFileUtil.getDataDocumentFile() : DocumentFileUtil.getObbDocumentFile();
                if (root == null || !root.canRead() || !root.isDirectory()) throw new IOException("Backup tree is not readable");
                return BackupDocuments.findDirectory(resolver, root.getUri(), packageName);
            }
            DocumentFile folder = data ? DocumentFileUtil.getDataDocumentFileOf(packageName)
                    : DocumentFileUtil.getObbDocumentFileOf(packageName);
            if (folder == null || !folder.canRead() || !folder.isDirectory()) throw new IOException("Backup folder is not readable");
            ZipBackup.Source source = BackupDocuments.source(resolver, folder.getUri());
            if (!source.directory || !packageName.equals(source.name)) throw new IOException("Unexpected backup folder identity");
            return source;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Cannot access backup folder", e);
        }
    }

    public interface ExportProgressListener {
        void onExportAppItemStarted(int order, AppItem item, int total, String write_path);

        void onExportProgressUpdated(long current, long total, String write_path);

        void onExportSpeedUpdated(long speed);

        //void onAppItemFinished(int order,AppItem item,int total);
        void onExportTaskFinished(List<FileItem> write_paths, String error_message, boolean cancelled);
    }
}
