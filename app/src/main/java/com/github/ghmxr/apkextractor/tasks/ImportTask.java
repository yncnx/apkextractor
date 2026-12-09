package com.github.ghmxr.apkextractor.tasks;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.content.PermissionChecker;
import androidx.documentfile.provider.DocumentFile;

import com.github.ghmxr.apkextractor.Constants;
import com.github.ghmxr.apkextractor.Global;
import com.github.ghmxr.apkextractor.items.FileItem;
import com.github.ghmxr.apkextractor.items.ImportItem;
import com.github.ghmxr.apkextractor.ui.ToastManager;
import com.github.ghmxr.apkextractor.utils.DocumentFileUtil;
import com.github.ghmxr.apkextractor.utils.EnvironmentUtil;
import com.github.ghmxr.apkextractor.utils.OutputUtil;
import com.github.ghmxr.apkextractor.utils.SPUtil;
import com.github.ghmxr.apkextractor.utils.StorageUtil;
import com.github.ghmxr.apkextractor.utils.ZipRestoreDocuments;
import com.github.ghmxr.apkextractor.utils.ZipRestorePath;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

public class ImportTask extends Thread {

    private final ArrayList<ImportItem> importItemArrayList = new ArrayList<>();
    private final Context context;
    private volatile boolean isInterrupted = false;
    //private ArrayList<String>write_paths=new ArrayList<>();
    private String currentWritePath;
    private FileItem currentWrtingFileItem;
    private long progress = 0;
    private long progress_check_length = 0;
    private long speed_bytes = 0;
    private long speed_check_time = 0;
    private final boolean isExternal;
    private final LinkedList<ImportItem> apkItems = new LinkedList<>();
    private final HashSet<String> restoredPackages = new HashSet<>();

    //    @Deprecated private final StringBuilder error_info = new StringBuilder();
    private final ArrayList<String> error_info_list = new ArrayList<>();

    private final ImportTaskCallback callback;
    private Uri apkUri;
    private int apk_num = 0;

    public ImportTask(@NonNull Context context, @NonNull List<ImportItem> importItems, ImportTaskCallback callback) {
        super();
        this.context = context;
        importItemArrayList.addAll(importItems);
        this.callback = callback;
        isExternal = SPUtil.getIsSaved2ExternalStorage(context);
    }

    @Override
    public void run() {
        super.run();
        for (ImportItem importItem : importItemArrayList) {
            if (isInterrupted) break;
            if (importItem.getImportType() != ImportItem.ImportType.ZIP) continue;
            FileItem source = importItem.getFileItem();
            String archivePath = source.getPath();
            try {
                if (source.isFileInstance()) {
                    ZipFile archive = new ZipFile(source.getFile());
                    try {
                        Enumeration<? extends ZipEntry> entries = archive.entries();
                        while (!isInterrupted && entries.hasMoreElements()) {
                            ZipEntry entry = entries.nextElement();
                            currentWritePath = archivePath;
                            try (InputStream input = archive.getInputStream(entry)) {
                                dealWithZipEntry(importItem, entry, input);
                            } catch (Exception e) {
                                putErrorLogsAndClear(e);
                            }
                        }
                    } finally {
                        // ZipFile 在 API 19 前没有实现 Closeable。
                        archive.close();
                    }
                } else {
                    try (ZipInputStream archive = new ZipInputStream(source.getInputStream())) {
                        ZipEntry entry;
                        while (!isInterrupted && (entry = archive.getNextEntry()) != null) {
                            currentWritePath = archivePath;
                            try {
                                dealWithZipEntry(importItem, entry, archive);
                            } catch (Exception e) {
                                putErrorLogsAndClear(e);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                currentWritePath = archivePath;
                putErrorLogsAndClear(e);
            }
        }
        if (isInterrupted) {
            discardIncompleteFile();
        } else {
            //向全局列表添加本次导出的apk的引用内容，以避免重新刷新递归扫描
            Global.item_list.addAll(apkItems);
            Collections.sort(Global.item_list);

            if (callback != null) Global.handler.post(new Runnable() {
                @Override
                public void run() {
                    callback.onImportTaskFinished(error_info_list);
//                context.sendBroadcast(new Intent(Constants.ACTION_REFRESH_IMPORT_ITEMS_LIST));
                    context.sendBroadcast(new Intent(Constants.ACTION_REFRESH_AVAILIBLE_STORAGE));
                    context.sendBroadcast(new Intent(Constants.ACTION_REFILL_IMPORT_LIST));
                    try {
                        if (importItemArrayList.size() == 1 && apkUri != null && error_info_list.size() == 0) {
                            Intent intent = new Intent(Intent.ACTION_VIEW);
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
                            context.startActivity(intent);
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                        ToastManager.showToast(context, e.toString(), Toast.LENGTH_SHORT);
                    }
                }
            });
        }
    }

    private void dealWithZipEntry(ImportItem importItem, ZipEntry zipEntry, InputStream input) throws Exception {
        if (zipEntry.isDirectory()) return;
        ZipRestorePath path = ZipRestorePath.parse(zipEntry.getName());
        if (path == null) return;
        switch (path.getKind()) {
            case DATA:
                if (!importItem.importData) return;
                break;
            case OBB:
                if (!importItem.importObb) return;
                break;
            case APK:
                if (importItem.importApk) restoreApk(input, path.getFileName());
                return;
        }
        restoreDataObb(input, path);
        if (!isInterrupted && restoredPackages.add(path.getPackageName())) {
            GetDataObbTask.removeDataObbSizeCache(path.getPackageName());
        }
    }

    private void restoreApk(InputStream input, String fileName) throws Exception {
        OutputStream output;
        Uri restoredUri;
        if (isExternal) {
            DocumentFile parent = OutputUtil.getExportPathDocumentFile(context);
            String writeFileName = getApkFileNameWithNum(fileName);
            while (DocumentFileUtil.findDocumentFile(parent, writeFileName) != null) {
                if (isInterrupted) return;
                apk_num++;
                writeFileName = getApkFileNameWithNum(fileName);
            }
            DocumentFile document = parent.createFile("application/vnd.android.package-archive", writeFileName);
            if (document == null) throw new IOException("Cannot create the restored APK");
            currentWrtingFileItem = FileItem.createFileItemInstance(document);
            currentWritePath = SPUtil.getDisplayingExportPath(context) + "/" + writeFileName;
            restoredUri = document.getUri();
            output = OutputUtil.getOutputStreamForDocumentFile(context, document);
        } else {
            File directory = new File(SPUtil.getInternalSavePath(context));
            if (!directory.isAbsolute()) throw new IOException("Invalid APK restore directory");
            directory = directory.getCanonicalFile();
            ensureDirectory(directory);
            File file = new File(directory, getApkFileNameWithNum(fileName));
            while (!file.createNewFile()) {
                if (isInterrupted) return;
                apk_num++;
                file = new File(directory, getApkFileNameWithNum(fileName));
            }
            currentWrtingFileItem = FileItem.createFileItemInstance(file);
            currentWritePath = file.getPath();
            ZipRestorePath.requireUnredirected(file);
            restoredUri = Build.VERSION.SDK_INT <= 23 ? Uri.fromFile(file)
                    : EnvironmentUtil.getUriForFileByFileProvider(context, file);
            output = new FileOutputStream(file);
        }
        copyRestoredFile(input, output);
        if (!isInterrupted) {
            apkItems.add(new ImportItem(currentWrtingFileItem));
            apkUri = restoredUri;
            currentWrtingFileItem = null;
        }
    }

    private void discardIncompleteFile() {
        FileItem pending = currentWrtingFileItem;
        currentWrtingFileItem = null;
        if (pending == null) return;
        try {
            File file = pending.getFile();
            if (file != null) ZipRestorePath.requireUnredirected(file);
            if (!pending.delete()) Log.w("ImportTask", "Cannot clean up the incomplete restore file");
        } catch (Exception e) {
            Log.w("ImportTask", "Cannot clean up the incomplete restore file", e);
        }
    }

    private void putErrorLogsAndClear(Exception e) {
        error_info_list.add(currentWritePath + ":" + e);
        discardIncompleteFile();
    }

    private void restoreDataObb(InputStream input, ZipRestorePath path) throws Exception {
        if (Build.VERSION.SDK_INT < Global.USE_DOCUMENT_FILE_SDK_VERSION
                && PermissionChecker.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PermissionChecker.PERMISSION_GRANTED) {
            File root = new File(StorageUtil.getMainExternalStoragePath());
            File target = path.prepareLegacyFile(root);
            currentWritePath = target.getPath();
            File staged = File.createTempFile(".apkkit-restore-", ".part", target.getParentFile());
            currentWrtingFileItem = FileItem.createFileItemInstance(staged);
            if (!staged.getParentFile().equals(path.resolveLegacyFile(root).getParentFile())) {
                throw new IOException("ZIP restore directory changed");
            }
            ZipRestorePath.requireUnredirected(staged);
            copyRestoredFile(input, new FileOutputStream(staged));
            if (!isInterrupted) {
                path.commitLegacyFile(root, staged);
                currentWrtingFileItem = null;
            }
        } else {
            ZipRestoreDocuments destination = ZipRestoreDocuments.resolve(path, true);
            DocumentFile document = destination.findFile();
            if (document == null) {
                document = destination.createFile();
                currentWrtingFileItem = FileItem.createFileItemInstance(document);
            }
            if (!document.isFile() || !document.canWrite()) {
                throw new IOException("ZIP restore target is not a writable document file");
            }
            currentWritePath = DocumentFileUtil.getDisplayPathForDataObbDocumentFile(document);
            copyRestoredFile(input, context.getContentResolver().openOutputStream(document.getUri(), "wt"));
            if (!isInterrupted) currentWrtingFileItem = null;
        }
    }

    private static void ensureDirectory(File directory) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Cannot create the ZIP restore directory");
        }
    }

    private void copyRestoredFile(InputStream input, OutputStream outputStream) throws IOException {
        if (outputStream == null) throw new IOException("Cannot open ZIP restore output");
        try (BufferedOutputStream output = new BufferedOutputStream(outputStream)) {
            postProgressToCallback();
            byte[] buffer = new byte[1024];
            int len;
            while (!isInterrupted && (len = input.read(buffer)) != -1) {
                output.write(buffer, 0, len);
                progress += len;
                checkSpeedAndPostToCallback(len);
                checkProgressAndPostToCallback();
            }
        }
    }

    private void checkProgressAndPostToCallback() {
        if (progress - progress_check_length > 100 * 1024) {
            progress_check_length = progress;
            postProgressToCallback();
        }
    }

    private void postProgressToCallback() {
        if (callback != null) Global.handler.post(new Runnable() {
            @Override
            public void run() {
                callback.onImportTaskProgress(currentWritePath, progress);
            }
        });
    }

    private void checkSpeedAndPostToCallback(long speed_plus_value) {
        speed_bytes += speed_plus_value;
        long current = System.currentTimeMillis();
        if (current - speed_check_time > 1000) {
            speed_check_time = current;
            final long speed_post = speed_bytes;
            speed_bytes = 0;
            if (callback != null) Global.handler.post(new Runnable() {
                @Override
                public void run() {
                    callback.onRefreshSpeed(speed_post);
                }
            });
        }
    }

    public void setInterrupted() {
        this.isInterrupted = true;
    }

    private String getApkFileNameWithNum(String originName) {
        return originName.substring(0, originName.lastIndexOf(".")) + (apk_num > 0 ? apk_num : "") + ".apk";
    }

    public interface ImportTaskCallback {
        void onImportTaskStarted();

        void onRefreshSpeed(long speed);

        void onImportTaskProgress(@NonNull String writePath, long progress);

        void onImportTaskFinished(@NonNull List<String> errorMessages);
    }
}
