package com.github.ghmxr.apkextractor.tasks;

import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.documentfile.provider.DocumentFile;

import com.github.ghmxr.apkextractor.Constants;
import com.github.ghmxr.apkextractor.Global;
import com.github.ghmxr.apkextractor.R;
import com.github.ghmxr.apkextractor.items.FileItem;
import com.github.ghmxr.apkextractor.items.ImportItem;
import com.github.ghmxr.apkextractor.ui.ToastManager;
import com.github.ghmxr.apkextractor.utils.ApkSetCompatibility;
import com.github.ghmxr.apkextractor.utils.ApkSetManifest;
import com.github.ghmxr.apkextractor.utils.DataObbAccess;
import com.github.ghmxr.apkextractor.utils.DocumentFileUtil;
import com.github.ghmxr.apkextractor.utils.SplitSetInstaller;
import com.github.ghmxr.apkextractor.utils.OutputUtil;
import com.github.ghmxr.apkextractor.utils.PackageTransfer;
import com.github.ghmxr.apkextractor.utils.SPUtil;
import com.github.ghmxr.apkextractor.utils.StorageUtil;
import com.github.ghmxr.apkextractor.utils.ZipRestoreDocuments;
import com.github.ghmxr.apkextractor.utils.ZipRestorePath;
import com.github.ghmxr.apkextractor.utils.ZipStage;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.Map;
import java.util.Set;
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
    private final Set<String> approvedTrees;
    private final Map<String, DocumentFile> restoreRoots = new HashMap<>();
    private boolean legacyStorage;
    private final LinkedList<ImportItem> apkItems = new LinkedList<>();
    private final HashSet<String> restoredPackages = new HashSet<>();

    //    @Deprecated private final StringBuilder error_info = new StringBuilder();
    private final ArrayList<String> error_info_list = new ArrayList<>();

    private final ImportTaskCallback callback;
    private FileItem restoredApk;
    private int apk_num = 0;
    private final java.util.concurrent.atomic.AtomicBoolean progressPending = new java.util.concurrent.atomic.AtomicBoolean();
    private final LinkedHashMap<String, FileItem> restoredApkEntries = new LinkedHashMap<>();
    private ApkSetManifest setManifest;
    private boolean manifestSeen;
    private List<FileItem> restoredSet;
    private String restoredSetPackage;
    private List<String> restoredSetDigests;
    private int restoredApkCount;
    private volatile boolean overwriteConfirmed;

    public ImportTask(@NonNull Context context, @NonNull List<ImportItem> importItems,
                      @NonNull Set<String> approvedTrees, ImportTaskCallback callback) {
        super();
        this.context = context;
        importItemArrayList.addAll(importItems);
        this.callback = callback;
        this.approvedTrees = new HashSet<>(approvedTrees);
        isExternal = SPUtil.getIsSaved2ExternalStorage(context);
    }

    /** 仅在用户明确确认后允许替换既有文件；默认不覆盖预检未报告的同名文件。 */
    public void setOverwriteConfirmed(boolean confirmed) {
        this.overwriteConfirmed = confirmed;
    }

    @Override
    public void run() {
        super.run();
        try {
            restoreAll();
        } finally {
            ZipStage.release(importItemArrayList);
        }
    }

    private void restoreAll() {
        if (!prepareRestoreTrees()) {
            if (!isInterrupted && callback != null) Global.handler.post(() -> {
                if (!isInterrupted) callback.onImportTaskFinished(error_info_list);
            });
            return;
        }
        for (ImportItem importItem : importItemArrayList) {
            if (isInterrupted) break;
            if (importItem.getImportType() != ImportItem.ImportType.ZIP) continue;
            FileItem source = importItem.getRestoreSource();
            String archivePath = importItem.getFileItem().getPath();
            restoredApkEntries.clear();
            setManifest = null;
            manifestSeen = false;
            restoredApk = null;
            restoredApkCount = 0;
            restoredSet = null;
            restoredSetPackage = null;
            restoredSetDigests = null;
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
            if (setManifest != null && importItem.importApk && !isInterrupted) verifyRestoredSet(archivePath);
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
                    if (isInterrupted) return;
                    callback.onImportTaskFinished(error_info_list);
//                context.sendBroadcast(new Intent(Constants.ACTION_REFRESH_IMPORT_ITEMS_LIST));
                    context.sendBroadcast(new Intent(Constants.ACTION_REFRESH_AVAILIBLE_STORAGE));
                    context.sendBroadcast(new Intent(Constants.ACTION_REFILL_IMPORT_LIST));
                    if (!isInterrupted && importItemArrayList.size() == 1 && error_info_list.isEmpty()) {
                        if (restoredSet != null) {
                            SplitSetInstaller.start(context, restoredSetPackage, restoredSet, restoredSetDigests);
                        } else if (restoredApkCount == 1 && restoredApk != null) {
                            PackageTransfer.install(context, restoredApk);
                        } else if (restoredApkCount > 1) {
                            // 多个彼此独立的 APK 不默认挑最后一个安装，由用户逐个选择。
                            ToastManager.showToast(context, context.getString(R.string.split_restore_multiple_apks,
                                    restoredApkCount), Toast.LENGTH_LONG);
                        }
                    }
                }
            });
        }
    }

    private void dealWithZipEntry(ImportItem importItem, ZipEntry zipEntry, InputStream input) throws Exception {
        if (zipEntry.isDirectory()) return;
        if (ApkSetManifest.ENTRY_NAME.equals(zipEntry.getName())) {
            if (importItem.importApk) readSetManifest(input);
            return;
        }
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
            output = new FileOutputStream(file);
        }
        copyRestoredFile(input, output);
        if (!isInterrupted) {
            apkItems.add(new ImportItem(currentWrtingFileItem));
            restoredApk = currentWrtingFileItem;
            restoredApkEntries.put(fileName, restoredApk);
            restoredApkCount++;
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

    /** 权限可能在确认或跳过查重期间改变；任何恢复开始前重新验证。 */
    private boolean prepareRestoreTrees() {
        legacyStorage = approvedTrees.isEmpty() && DataObbAccess.usesLegacyStorage(context);
        if (legacyStorage) return !isInterrupted;
        for (ImportItem item : importItemArrayList) {
            if ((item.importData || item.importObb) && approvedTrees.isEmpty()) {
                error_info_list.add(context.getString(R.string.data_obb_grant_missing));
                return false;
            }
        }
        for (String tree : approvedTrees) {
            if (isInterrupted) return false;
            try {
                restoreRoots.put(tree, DataObbAccess.requireTree(context, tree, true));
            } catch (IOException e) {
                error_info_list.add(e.getMessage());
            }
        }
        return error_info_list.isEmpty() && !isInterrupted;
    }

    private void restoreDataObb(InputStream input, ZipRestorePath path) throws Exception {
        if (legacyStorage) {
            File root = new File(StorageUtil.getMainExternalStoragePath());
            File target = path.prepareLegacyFile(root);
            currentWritePath = target.getPath();
            requireConfirmedOverwrite(target.exists());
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
            String tree = DataObbAccess.restoreTreeId(path.getKind() == ZipRestorePath.Kind.DATA, path.getPackageName());
            DocumentFile root = restoreRoots.get(tree);
            if (root == null) throw new IOException(context.getString(R.string.data_obb_unverified_target, tree));
            ZipRestoreDocuments destination = ZipRestoreDocuments.resolve(path, root, true);
            DocumentFile existing = destination.findFile();
            requireConfirmedOverwrite(existing != null);
            DocumentFile pending = destination.createPending();
            currentWrtingFileItem = FileItem.createFileItemInstance(pending);
            currentWritePath = destination.getDisplayPath();
            copyRestoredFile(input, context.getContentResolver().openOutputStream(pending.getUri(), "wt"));
            if (!isInterrupted) {
                String previous = destination.publish(pending, existing);
                currentWrtingFileItem = null;
                if (previous != null) {
                    error_info_list.add(currentWritePath + ": previous file could not be removed (" + previous + ")");
                }
            }
        }
    }

    private void requireConfirmedOverwrite(boolean exists) throws IOException {
        if (exists && !overwriteConfirmed) {
            throw new IOException("ZIP restore target already exists; overwrite was not confirmed");
        }
    }

    private void readSetManifest(InputStream input) {
        if (manifestSeen) {
            setManifest = null;
            error_info_list.add(currentWritePath + ": Duplicate APK set manifest");
            return;
        }
        manifestSeen = true;
        try {
            setManifest = ApkSetManifest.read(input);
        } catch (IOException | RuntimeException e) {
            setManifest = null;
            error_info_list.add(currentWritePath + ": "
                    + (e.getMessage() == null ? "Invalid APK set manifest" : e.getMessage()));
        }
    }

    /** 清单中的组件全部恢复且校验通过才允许整包安装；任何缺口都明确拒绝。 */
    private void verifyRestoredSet(String archivePath) {
        try {
            Map<String, ApkSetManifest.Component> components = new LinkedHashMap<>();
            for (Map.Entry<String, FileItem> restored : restoredApkEntries.entrySet()) {
                final FileItem item = restored.getValue();
                components.put(restored.getKey(), new ApkSetManifest.Component() {
                    @Override public long length() {
                        // 文档来源不报告长度时返回 0；负数表示长度未知，只核对摘要。
                        long length = item.length();
                        return length > 0 ? length : -1;
                    }

                    @Override public InputStream open() throws IOException {
                        try {
                            return item.getInputStream();
                        } catch (IOException e) {
                            throw e;
                        } catch (Exception e) {
                            throw new IOException("APK component could not be opened", e);
                        }
                    }
                });
            }
            ApkSetManifest verified = setManifest;
            verified.verifyComponents(components);
            List<FileItem> ordered = new ArrayList<>(verified.entries().size());
            for (ApkSetManifest.Entry entry : verified.entries()) ordered.add(restoredApkEntries.get(entry.name));
            ApkSetCompatibility.check(context, verified, ordered);
            restoredSet = ordered;
            restoredSetPackage = verified.getPackageName();
            restoredSetDigests = new ArrayList<>(verified.entries().size());
            for (ApkSetManifest.Entry entry : verified.entries()) restoredSetDigests.add(entry.sha256);
        } catch (IOException | RuntimeException e) {
            restoredSet = null;
            error_info_list.add(archivePath + ": "
                    + (e.getMessage() == null ? "APK set verification failed" : e.getMessage()));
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
        if (callback == null) return;
        // 进度只投递最新值：已有待执行的更新时不再排队。
        if (!progressPending.compareAndSet(false, true)) return;
        Global.handler.post(new Runnable() {
            @Override
            public void run() {
                progressPending.set(false);
                if (!isInterrupted) callback.onImportTaskProgress(currentWritePath, progress);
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
