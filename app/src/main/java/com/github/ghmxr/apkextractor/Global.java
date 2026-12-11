package com.github.ghmxr.apkextractor;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.github.ghmxr.apkextractor.items.AppItem;
import com.github.ghmxr.apkextractor.items.FileItem;
import com.github.ghmxr.apkextractor.items.ImportItem;
import com.github.ghmxr.apkextractor.tasks.ExportTask;
import com.github.ghmxr.apkextractor.tasks.GetImportLengthAndDuplicateInfoTask;
import com.github.ghmxr.apkextractor.tasks.ImportTask;
import com.github.ghmxr.apkextractor.ui.DataObbDialog;
import com.github.ghmxr.apkextractor.ui.ImportingDataObbDialog;
import com.github.ghmxr.apkextractor.ui.ShareSelectionDialog;
import com.github.ghmxr.apkextractor.ui.ToastManager;
import com.github.ghmxr.apkextractor.ui.TransferUi;
import com.github.ghmxr.apkextractor.utils.PackageTransfer;
import com.github.ghmxr.apkextractor.utils.SPUtil;
import com.github.ghmxr.apkextractor.utils.TransferCenter;
import com.google.android.material.snackbar.Snackbar;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.Vector;

public class Global {

    /**
     * 全局Handler，用于向主UI线程发送消息
     */
    public static final Handler handler = new Handler(Looper.getMainLooper());

    /**
     * 用于持有对读取出的list的引用
     */
    public static final List<AppItem> app_list = new Vector<>();

    /**
     * 导出目录下的文件list引用
     */
    public static final List<ImportItem> item_list = new ImportItemVector();

    private static class ImportItemVector extends Vector<ImportItem> {

        @Override
        public synchronized boolean add(ImportItem importItem) {
            if (contains(importItem)) {
                return false;
            }
            return super.add(importItem);
        }

        /**
         * 重写此集合实现类addAll方法来去除重复添加的同path的元素
         */
        @Override
        public synchronized boolean addAll(@NonNull Collection<? extends ImportItem> c) {
            HashSet<ImportItem> hashSet = new HashSet<>(c);
            Iterator<ImportItem> iterator = hashSet.iterator();
            ImportItem importItem;
            while (iterator.hasNext()) {
                importItem = iterator.next();
                if (contains(importItem)) {
                    iterator.remove();
                }
            }
            return super.addAll(hashSet);
        }
    }


    /**
     * 从API30开始，外置data和obb路径不能直接使用File访问，使用documentFile访问data和obb的版本
     */
    public static final int USE_DOCUMENT_FILE_SDK_VERSION = Build.VERSION_CODES.R;

    /**
     * 从API33开始，对data和obb使用单独的文件夹进行访问
     */
    public static final int USE_STANDALONE_DOCUMENT_FILE_PERMISSION = 33;

    /**
     * 从API29开始，所有targetAPI>=29的app无法获取写入外置存储权限
     */
    public static final int NO_MORE_GRANT_EXTERNAL_WRITE_PERMISSION_SDK_VERSION = Build.VERSION_CODES.Q;

    public static void showRequestingWritePermissionSnackBar(@NonNull final Activity activity) {
        Snackbar snackbar = Snackbar.make(activity.findViewById(android.R.id.content), activity.getResources().getString(R.string.permission_write), Snackbar.LENGTH_SHORT);
        snackbar.setAction(activity.getResources().getString(R.string.permission_grant), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                intent.setData(Uri.fromParts("package", activity.getPackageName(), null));
                activity.startActivity(intent);
            }
        });
        snackbar.show();
    }

    public interface ExportTaskFinishedListener {
        void onFinished();
    }

    /** 检查可选的 Data/OBB，再开始导出。已有同名备份始终保留。 */
    public static void checkAndExportCertainAppItemsToSetPathWithoutShare(@NonNull final Activity activity,
            @NonNull final List<AppItem> list, boolean checkDataObb, @Nullable final ExportTaskFinishedListener listener) {
        if (list.isEmpty()) return;
        if (checkDataObb) {
            new DataObbDialog(activity, list, items -> exportCertainAppItemsToSetPathAndShare(activity, items, false, listener)).show();
        } else {
            exportCertainAppItemsToSetPathAndShare(activity, list, false, listener);
        }
    }

    private static void exportCertainAppItemsToSetPathAndShare(@NonNull final Activity activity,
            @NonNull List<AppItem> items, boolean share, @Nullable final ExportTaskFinishedListener listener) {
        final ExportTask task = new ExportTask(activity, items, null);
        final long id = TransferUi.center().begin(TransferCenter.Kind.EXPORT,
                activity.getString(R.string.dialog_export_title), activity, task::setInterrupted);
        final int requested = items.size();
        task.setExportProgressListener(new ExportTask.ExportProgressListener() {
            @Override public void onExportAppItemStarted(int order, AppItem item, int total, String path) {
                TransferUi.center().update(id, -1, -1,
                        activity.getString(R.string.dialog_export_title) + "(" + order + "/" + total + "):" + item.getAppName(),
                        activity.getString(R.string.dialog_export_msg_apk) + path, -1);
            }

            @Override public void onExportProgressUpdated(long current, long total, String path) {
                TransferUi.center().update(id, current, total, null, activity.getString(R.string.dialog_export_zip) + path, -1);
            }

            @Override public void onExportSpeedUpdated(long speed) {
                TransferUi.center().update(id, -1, -1, null, null, speed);
            }

            @Override public void onExportTaskFinished(List<FileItem> files, String errors, boolean cancelled) {
                TransferUi.center().finish(id, new TransferCenter.Outcome(cancelled, errors, files.size(), requested, files,
                        () -> {
                            if (activity.isFinishing() || (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed())) return;
                            if (cancelled) {
                                ToastManager.showToast(activity, activity.getString(files.isEmpty()
                                        ? R.string.export_cancelled : R.string.export_cancelled_kept), Toast.LENGTH_SHORT);
                                return;
                            }
                            if (files.isEmpty() || files.size() != items.size() || !errors.isEmpty()) {
                                String summary = activity.getString(files.isEmpty() ? R.string.export_failed : R.string.export_partial);
                                new AlertDialog.Builder(activity).setTitle(R.string.exception_title)
                                        .setMessage(errors.isEmpty() ? summary : summary + "\n\n" + errors)
                                        .setPositiveButton(R.string.dialog_button_confirm, null).show();
                            } else {
                                FileItem file = files.get(0);
                                String path = files.size() > 1 ? SPUtil.getDisplayingExportPath(activity)
                                        : file.isDocumentFile() ? SPUtil.getDisplayingExportPath(activity) + "/" + file.getName()
                                        : file.getPath();
                                ToastManager.showToast(activity, activity.getString(R.string.toast_export_complete) + " " + path, Toast.LENGTH_SHORT);
                                if (share) new ShareSelectionDialog(activity, files).show();
                            }
                            if (listener != null) listener.onFinished();
                        }));
            }
        });
        task.start();
    }

    /**
     * 通过包名获取指定list中的item
     *
     * @param list         要遍历的list
     * @param package_name 要定位的包名
     * @return 查询到的AppItem
     */
    @Deprecated
    public static @Nullable
    AppItem getAppItemByPackageNameFromList(@NonNull List<AppItem> list, @NonNull String package_name) {
        for (AppItem item : list) {
            try {
                if (item.getPackageName().trim().toLowerCase().equals(package_name.trim().toLowerCase()))
                    return item;
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return null;
    }

    /**
     * 使用主线程执行操作
     */
    public static void runOnUiThread(@NonNull Runnable action) {
        if (Thread.currentThread() == Looper.getMainLooper().getThread()) {
            action.run();
        } else {
            handler.post(action);
        }
    }

    /**
     * 通过FileItem的path从指定list中取出ImportItem
     *
     * @param list 要遍历的list
     * @param path FileItem的path，参考{@link FileItem#getPath()}
     * @return 指定的ImportItem
     */
    public static @Nullable
    ImportItem getImportItemByFileItemPath(@NonNull List<ImportItem> list, @NonNull String path) {
        for (ImportItem importItem : list) {
            try {
                if (importItem.getFileItem().getPath().equalsIgnoreCase(path)) return importItem;
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return null;
    }

    /**
     * 清除导出列表对应的zipinfo缓存
     *
     * @param path 导出列表对应item的path
     */
    public static void clearZipInfoCacheOfImportItemByPath(String path) {
        ImportItem importItem = getImportItemByFileItemPath(Global.item_list, path);
        if (importItem != null) {
            importItem.setZipFileInfo(null);
        }
    }

    /**
     * 分享指定item应用
     *
     * @param items 传入AppItem的副本，data obb为false
     */
    public static void shareCertainAppsByItems(@NonNull final Activity activity, @NonNull final List<AppItem> items) {
        if (items.size() == 0) return;
        boolean ifNeedExport = SPUtil.getGlobalSharedPreferences(activity)
                .getInt(Constants.PREFERENCE_SHAREMODE, Constants.PREFERENCE_SHAREMODE_DEFAULT) == Constants.SHARE_MODE_AFTER_EXTRACT;
        for (AppItem item : items) {
            // 拆分应用不能只分享 base，先导出完整集合。
            if (!item.getSplitSourceDirs().isEmpty()) ifNeedExport = true;
        }
        if (ifNeedExport) {
            new DataObbDialog(activity, items, selected -> exportCertainAppItemsToSetPathAndShare(activity, selected, true, null)).show();
        } else {
            ArrayList<FileItem> arrayList = new ArrayList<>();
            for (AppItem item : items) {
                arrayList.add(FileItem.createFileItemInstance(new File(item.getSourcePath())));
            }
            new ShareSelectionDialog(activity, arrayList).show();
        }
    }

    public static void showImportingDataObbDialog(@NonNull final Activity activity, @NonNull List<ImportItem> importItems, @Nullable final ImportTaskFinishedCallback callback) {
        new ImportingDataObbDialog(activity, importItems, new ImportingDataObbDialog.ImportDialogDataObbConfirmedCallback() {
            @Override
            public void onImportingDataObbConfirmed(@NonNull final List<ImportItem> importItems2) {
                showCheckingDuplicationDialogAndStartImporting(activity, importItems2, callback);
            }
        }).show();
    }

    private static long checkDuplicateTimeStamp = 0L;

    /**
     * 展示查重对话框，启动导入流程
     */
    public static void showCheckingDuplicationDialogAndStartImporting(@NonNull final Activity activity,
                                                                      @NonNull final List<ImportItem> importItems,
                                                                      @Nullable final ImportTaskFinishedCallback callback) {
        final AlertDialog dialog_duplication_wait = new AlertDialog.Builder(activity)
                .setTitle(activity.getResources().getString(R.string.dialog_wait))
                .setView(LayoutInflater.from(activity).inflate(R.layout.dialog_duplication_file, null))
                .setNegativeButton(activity.getResources().getString(R.string.dialog_button_cancel), null)
                .setPositiveButton(activity.getResources().getString(R.string.action_continue), null)
                .setCancelable(false)
                .show();
        final boolean[] cancelledByUser = {false};
        final GetImportLengthAndDuplicateInfoTask[] infoTaskRef = new GetImportLengthAndDuplicateInfoTask[1];
        final GetImportLengthAndDuplicateInfoTask.GetImportLengthAndDuplicateInfoCallback getImportLengthAndDuplicateInfoCallback = new GetImportLengthAndDuplicateInfoTask.GetImportLengthAndDuplicateInfoCallback() {
            long total = 0L;
            boolean canCallImport = false;
            int checkFailures = 0;
            Set<String> approvedTrees = Collections.emptySet();

            @Override
            public void onPreflightReady(long total, @NonNull Set<String> trees) {
                if (cancelledByUser[0] || !dialog_duplication_wait.isShowing()) return;
                approvedTrees = trees;
                this.total = total;
                canCallImport = true;
                dialog_duplication_wait.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
            }

            @Override
            public void onRestoreBlocked(@NonNull List<String> reasons) {
                if (cancelledByUser[0] || !dialog_duplication_wait.isShowing()) return;
                dialog_duplication_wait.dismiss();
                if (infoTaskRef[0] != null) infoTaskRef[0].releaseStaged();
                if (activity.isFinishing() || (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed())) return;
                StringBuilder message = new StringBuilder(activity.getString(R.string.data_obb_restore_blocked));
                for (int i = 0; i < Math.min(20, reasons.size()); i++) message.append("\n\n").append(reasons.get(i));
                if (reasons.size() > 20) message.append("\n…");
                ArrayList<ImportItem> apkOnly = new ArrayList<>();
                for (ImportItem item : importItems) {
                    if (item.importApk) apkOnly.add(new ImportItem(item, false, false, true));
                }
                AlertDialog.Builder warning = new AlertDialog.Builder(activity)
                        .setTitle(R.string.data_obb_restore_blocked_title)
                        .setMessage(message)
                        .setNegativeButton(R.string.dialog_button_cancel, null);
                if (!apkOnly.isEmpty()) warning.setPositiveButton(R.string.data_obb_restore_apk_only,
                        (dialog, which) -> showCheckingDuplicationDialogAndStartImporting(activity, apkOnly, callback));
                warning.show();
            }

            @Override
            public void onCheckingFinished(@NonNull List<String> duplication_infos, boolean skipped) {
                if (cancelledByUser[0] || !canCallImport || !dialog_duplication_wait.isShowing()
                        || activity.isFinishing() || (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed())) {
                    if (infoTaskRef[0] != null) infoTaskRef[0].releaseStaged();
                    return;
                }
                canCallImport = false;
                dialog_duplication_wait.cancel();
                final ImportTask importTask = new ImportTask(activity, importItems, approvedTrees, null);
                final long id = TransferUi.center().begin(TransferCenter.Kind.IMPORT,
                        activity.getString(R.string.dialog_import_title), activity, importTask::setInterrupted);
                final String importText = activity.getString(R.string.dialog_import_msg);
                importTask.setCallback(new ImportTask.ImportTaskCallback() {
                    @Override
                    public void onImportTaskStarted() {
                    }

                    @Override
                    public void onRefreshSpeed(long speed) {
                        TransferUi.center().update(id, -1, -1, null, null, speed);
                    }

                    @Override
                    public void onImportTaskProgress(@NonNull String writePath, long progress) {
                        TransferUi.center().update(id, progress, total, null, importText + writePath, -1);
                    }

                    @Override
                    public void onImportTaskFinished(@NonNull List<String> errorMessages, boolean cancelled) {
                        final String message = joinImportErrors(activity, errorMessages);
                        TransferUi.center().finish(id, new TransferCenter.Outcome(cancelled, message, 0, 0, null,
                                () -> {
                                    if (callback != null) callback.onImportFinished(message);
                                }));
                    }
                });
                if (skipped || (duplication_infos.isEmpty() && checkFailures == 0)) {
                    // 仅用户明确跳过检查时允许覆盖；检查完整且无重复时仍不覆盖写入时才发现的同名文件。
                    importTask.setOverwriteConfirmed(skipped);
                    importTask.start();
                    return;
                }
                StringBuilder stringBuilder = new StringBuilder();
                if (!duplication_infos.isEmpty()) {
                    int checkingIndex = duplication_infos.size();
                    int unListed = 0;
                    if (checkingIndex > 100) {
                        unListed = checkingIndex - 100;
                        checkingIndex = 100;
                    }
                    for (int i = 0; i < checkingIndex; i++) {
                        stringBuilder.append(duplication_infos.get(i));
                        stringBuilder.append("\n\n");
                    }
                    if (unListed > 0) {
                        stringBuilder.append("+");
                        stringBuilder.append(unListed);
                        stringBuilder.append(activity.getResources().getString(R.string.dialog_import_duplicate_more));
                    }
                }
                if (checkFailures > 0) {
                    stringBuilder.append(activity.getString(R.string.dialog_import_check_incomplete, checkFailures));
                }
                String message = duplication_infos.isEmpty() ? stringBuilder.toString()
                        : activity.getResources().getString(R.string.dialog_import_duplicate_message) + stringBuilder.toString();
                new AlertDialog.Builder(activity)
                        .setTitle(activity.getResources().getString(R.string.dialog_import_duplicate_title))
                        .setMessage(message)
                        .setPositiveButton(activity.getResources().getString(R.string.dialog_button_confirm), new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                importTask.setOverwriteConfirmed(true);
                                importTask.start();
                            }
                        })
                        .setNegativeButton(activity.getResources().getString(R.string.dialog_button_cancel), new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                            }
                        })
                        .show();
            }

            @Override
            public void onCheckingFailed(int failures) {
                checkFailures = failures;
            }
        };
        final GetImportLengthAndDuplicateInfoTask infoTask = new GetImportLengthAndDuplicateInfoTask(importItems, getImportLengthAndDuplicateInfoCallback);
        infoTaskRef[0] = infoTask;
        dialog_duplication_wait.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelledByUser[0] = true;
                dialog_duplication_wait.cancel();
                infoTask.setInterrupted();
                infoTask.releaseStaged();
            }
        });
        dialog_duplication_wait.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final long current = System.currentTimeMillis();
                if (current - checkDuplicateTimeStamp > 3000L) {
                    checkDuplicateTimeStamp = current;
                    ToastManager.showToast(activity, activity.getResources().getString(R.string.toast_import_check_duplication_continue), Toast.LENGTH_SHORT);
                } else {
                    infoTask.setInterrupted();
                    infoTask.keepStaged();
                    getImportLengthAndDuplicateInfoCallback.onCheckingFinished(new ArrayList<String>(), true);
                }
            }
        });
        dialog_duplication_wait.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        infoTask.start();
    }

    private static String joinImportErrors(@NonNull Activity activity, @NonNull List<String> errorMessages) {
        StringBuilder stringBuilder = new StringBuilder();
        int i = 0;
        int unListed = Math.max(0, errorMessages.size() - 200);
        for (String s : errorMessages) {
            stringBuilder.append(s);
            stringBuilder.append("\n\n");
            i++;
            if (i >= 200 && unListed > 0) {
                stringBuilder.append("+");
                stringBuilder.append(unListed);
                stringBuilder.append(activity.getResources().getString(R.string.dialog_import_duplicate_more));
                break;
            }
        }
        return stringBuilder.toString();
    }

    public interface ImportTaskFinishedCallback {
        void onImportFinished(String error_message);
    }

    public static void shareImportItems(@NonNull Activity activity, @NonNull List<ImportItem> importItems) {
        ArrayList<FileItem> arrayList = new ArrayList<>();
        for (ImportItem importItem : importItems) {
            arrayList.add(importItem.getFileItem());
        }
        new ShareSelectionDialog(activity, arrayList).show();
    }

    /**
     * 通过系统分享接口分享本应用
     */
    public static void shareThisApp(@NonNull Context context) {
        File apk = new File(context.getApplicationInfo().sourceDir);
        PackageTransfer.share(context, Collections.singletonList(FileItem.createFileItemInstance(apk)));
    }
}
