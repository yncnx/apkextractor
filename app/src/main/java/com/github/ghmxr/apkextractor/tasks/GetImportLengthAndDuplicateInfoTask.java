package com.github.ghmxr.apkextractor.tasks;


import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.documentfile.provider.DocumentFile;

import android.content.Context;

import com.github.ghmxr.apkextractor.Global;
import com.github.ghmxr.apkextractor.R;
import com.github.ghmxr.apkextractor.MyApplication;
import com.github.ghmxr.apkextractor.items.FileItem;
import com.github.ghmxr.apkextractor.items.ImportItem;
import com.github.ghmxr.apkextractor.utils.DataObbAccess;
import com.github.ghmxr.apkextractor.utils.StorageUtil;
import com.github.ghmxr.apkextractor.utils.ZipStage;
import com.github.ghmxr.apkextractor.utils.ZipFileUtil;
import com.github.ghmxr.apkextractor.utils.ZipRestoreDocuments;
import com.github.ghmxr.apkextractor.utils.ZipRestorePath;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class GetImportLengthAndDuplicateInfoTask extends Thread {

    //private Context context;
    private final List<ImportItem> importItems;
    private final GetImportLengthAndDuplicateInfoCallback callback;
    private volatile boolean isInterrupted = false;
    private volatile boolean handedOver;

    public GetImportLengthAndDuplicateInfoTask(@NonNull List<ImportItem> importItems
            , @Nullable GetImportLengthAndDuplicateInfoCallback callback) {
        super();
        //this.context=context;
        this.importItems = importItems;
        this.callback = callback;
    }

    @Override
    public void run() {
        super.run();
        try {
            runChecks();
        } finally {
            if (!handedOver) ZipStage.release(importItems);
        }
    }

    private void runChecks() {
        Context context = MyApplication.getApplication();
        boolean legacy = DataObbAccess.usesLegacyStorage(context);
        Set<String> trees = new LinkedHashSet<>();
        List<String> blocked = new ArrayList<>();
        Map<String, DocumentFile> roots = new HashMap<>();
        final ArrayList<String> duplication_infos = new ArrayList<>();
        long total = 0;
        int failures = 0;
        for (ImportItem importItem : importItems) {
            if (isInterrupted) return;
            try {
                ZipFileUtil.ZipFileInfo zipFileInfo = importItem.getZipFileInfo();
                if (zipFileInfo == null) {
                    // URI 来源先限额暂存，再按中央目录枚举；暂存不可用时退回顺序流扫描。
                    FileItem staged = ZipStage.ensure(importItem.getFileItem(), context.getCacheDir(), this::isInterrupted);
                    importItem.setRestoreSource(staged);
                    zipFileInfo = ZipFileUtil.scanAndCache(importItem, importItem.getRestoreSource(), this::isInterrupted);
                }
                if (!legacy && (importItem.importData || importItem.importObb)) {
                    DataObbAccess.addRestoreTrees(trees, zipFileInfo, importItem.importData, importItem.importObb);
                }
                if (importItem.importData) {
                    total += zipFileInfo.getDataSize();
                    //stringBuilder.append(zipFileInfos.get(i).getAlreadyExistingFilesInfoInMainStorage(context));
                }
                if (importItem.importObb) {
                    total += zipFileInfo.getObbSize();
                    //stringBuilder.append(zipFileInfos.get(i).getAlreadyExistingFilesInfoInMainStorage(context));
                }
                if (importItem.importApk) {
                    total += zipFileInfo.getApkSize();
                    //stringBuilder.append(zipFileInfos.get(i).getAlreadyExistingFilesInfoInMainStorage(context));
                }

            } catch (Exception e) {
                failures++;
                if (!legacy && (importItem.importData || importItem.importObb)) {
                    blocked.add(context.getString(R.string.data_obb_unverified_archive, importItem.getFileItem().getName()));
                }
            }
        }
        for (String tree : trees) {
            if (isInterrupted) return;
            try {
                roots.put(tree, DataObbAccess.requireTree(context, tree, true));
            } catch (IOException e) {
                blocked.add(e.getMessage());
            }
        }
        if (!blocked.isEmpty()) {
            if (callback != null) Global.handler.post(() -> {
                if (!isInterrupted) callback.onRestoreBlocked(blocked);
            });
            return;
        }

        final long totalLength = total;
        if (callback != null) Global.handler.post(() -> {
            if (!isInterrupted) callback.onPreflightReady(totalLength, trees);
        });

        for (int i = 0; i < importItems.size(); i++) {
            if (isInterrupted) return;
            try {
                ImportItem importItem = importItems.get(i);
                ZipFileUtil.ZipFileInfo zipFileInfo = importItem.getZipFileInfo();
                if (zipFileInfo == null) {
                    zipFileInfo = ZipFileUtil.scanAndCache(importItem, importItem.getRestoreSource(), this::isInterrupted);
                }
                for (ZipRestorePath path : zipFileInfo.getEntries()) {
                    if (isInterrupted) break;
                    if (path.getKind() == ZipRestorePath.Kind.APK
                            || (path.getKind() == ZipRestorePath.Kind.DATA && !importItem.importData)
                            || (path.getKind() == ZipRestorePath.Kind.OBB && !importItem.importObb)) {
                        continue;
                    }
                    try {
                        if (legacy) {
                            File target = path.resolveLegacyFile(new File(StorageUtil.getMainExternalStoragePath()));
                            if (target.exists()) duplication_infos.add(target.getPath());
                        } else {
                            String tree = DataObbAccess.restoreTreeId(path.getKind() == ZipRestorePath.Kind.DATA,
                                    path.getPackageName());
                            ZipRestoreDocuments destination = ZipRestoreDocuments.resolve(path, roots.get(tree), false);
                            DocumentFile existing = destination == null ? null : destination.findFile();
                            if (existing != null) duplication_infos.add(existing.getUri().getPath());
                        }
                    } catch (Exception e) {
                        // 查重不创建目录；失败项如实上报，写入时仍须重新校验目标。
                        failures++;
                    }
                }
            } catch (Exception e) {
                failures++;
            }
        }
        final int check_failures = failures;
        if (isInterrupted || callback == null) return;
        handedOver = true;
        Global.handler.post(new Runnable() {
            @Override
            public void run() {
                if (isInterrupted) {
                    ZipStage.release(importItems);
                    return;
                }
                callback.onCheckingFailed(check_failures);
                callback.onCheckingFinished(duplication_infos, false);
            }
        });
    }

    public void setInterrupted() {
        this.isInterrupted = true;
    }

    public boolean isInterrupted() {
        return isInterrupted;
    }

    /** 导入即将开始时保留暂存副本。 */
    public void keepStaged() {
        handedOver = true;
    }

    public void releaseStaged() {
        ZipStage.release(importItems);
    }

    public interface GetImportLengthAndDuplicateInfoCallback {
        void onPreflightReady(long total, @NonNull Set<String> trees);

        void onRestoreBlocked(@NonNull List<String> reasons);

        /** 未能完成检查的条目数；大于零时不能把结果当作“无重复”。 */
        void onCheckingFailed(int failures);

        void onCheckingFinished(@NonNull List<String> results, boolean skipped);
    }
}
