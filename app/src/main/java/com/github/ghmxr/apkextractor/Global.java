package com.github.ghmxr.apkextractor;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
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
import com.github.ghmxr.apkextractor.ui.ExportingDialog;
import com.github.ghmxr.apkextractor.ui.ImportingDataObbDialog;
import com.github.ghmxr.apkextractor.ui.ImportingDialog;
import com.github.ghmxr.apkextractor.ui.ShareSelectionDialog;
import com.github.ghmxr.apkextractor.ui.ToastManager;
import com.github.ghmxr.apkextractor.utils.EnvironmentUtil;
import com.github.ghmxr.apkextractor.utils.SPUtil;
import com.google.android.material.snackbar.Snackbar;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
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

    public static final String URI_DATA = "content://com.android.externalstorage.documents/tree/primary%3AAndroid%2Fdata";
    public static final String URI_OBB = "content://com.android.externalstorage.documents/tree/primary%3AAndroid%2Fobb";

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
        final ExportingDialog dialog = new ExportingDialog(activity);
        final ExportTask task = new ExportTask(activity, items, null);
        dialog.setButton(AlertDialog.BUTTON_NEGATIVE, activity.getString(R.string.dialog_export_stop), (d, which) -> {
            task.setInterrupted();
            d.cancel();
        });
        task.setExportProgressListener(new ExportTask.ExportProgressListener() {
            @Override public void onExportAppItemStarted(int order, AppItem item, int total, String path) {
                dialog.setProgressOfApp(order, total, item, path);
            }

            @Override public void onExportProgressUpdated(long current, long total, String path) {
                dialog.setProgress(current, total);
                dialog.setProgressOfCurrentZipFile(path);
            }

            @Override public void onExportSpeedUpdated(long speed) {
                dialog.setSpeed(speed);
            }

            @Override public void onExportTaskFinished(List<FileItem> files, String errors, boolean cancelled) {
                dialog.cancel();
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
            }
        });
        dialog.show();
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
        EnvironmentUtil.checkAndShowGrantDialog(activity, null);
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
        final GetImportLengthAndDuplicateInfoTask.GetImportLengthAndDuplicateInfoCallback getImportLengthAndDuplicateInfoCallback = new GetImportLengthAndDuplicateInfoTask.GetImportLengthAndDuplicateInfoCallback() {
            long total = 0L;
            boolean canCallImport = false;

            @Override
            public void onTotalLengthChecked(long total) {
                this.total = total;
                canCallImport = true;
                dialog_duplication_wait.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
            }

            @Override
            public void onCheckingFinished(@NonNull List<String> duplication_infos) {
                if (!canCallImport) return;
                canCallImport = false;
                dialog_duplication_wait.cancel();
                final ImportingDialog importingDialog = new ImportingDialog(activity, total);
                final ImportTask.ImportTaskCallback importTaskCallback = new ImportTask.ImportTaskCallback() {
                    @Override
                    public void onImportTaskStarted() {
                    }

                    @Override
                    public void onRefreshSpeed(long speed) {
                        importingDialog.setSpeed(speed);
                    }

                    @Override
                    public void onImportTaskProgress(@NonNull String writePath, long progress) {
                        importingDialog.setProgress(progress);
                        importingDialog.setCurrentWritingName(writePath);
                    }

                    @Override
                    public void onImportTaskFinished(@NonNull List<String> errorMessages) {
                        importingDialog.cancel();
                        if (callback != null) {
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
                            callback.onImportFinished(stringBuilder.toString());
                        }
                    }
                };
                final ImportTask importTask = new ImportTask(activity, importItems, importTaskCallback);
                importingDialog.setButton(AlertDialog.BUTTON_NEGATIVE, activity.getResources().getString(R.string.word_stop), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        importTask.setInterrupted();
                        importingDialog.cancel();
                    }
                });
                if (duplication_infos.size() == 0) {
                    importingDialog.show();
                    importTask.start();
                } else {
                    StringBuilder stringBuilder = new StringBuilder();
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
                    new AlertDialog.Builder(activity)
                            .setTitle(activity.getResources().getString(R.string.dialog_import_duplicate_title))
                            .setMessage(activity.getResources().getString(R.string.dialog_import_duplicate_message) + stringBuilder.toString())
                            .setPositiveButton(activity.getResources().getString(R.string.dialog_button_confirm), new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialog, int which) {
                                    importingDialog.show();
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
            }
        };
        final GetImportLengthAndDuplicateInfoTask infoTask = new GetImportLengthAndDuplicateInfoTask(importItems, getImportLengthAndDuplicateInfoCallback);
        dialog_duplication_wait.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog_duplication_wait.cancel();
                infoTask.setInterrupted();
            }
        });
        dialog_duplication_wait.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                infoTask.setInterrupted();
                final long current = System.currentTimeMillis();
                if (current - checkDuplicateTimeStamp > 3000L) {
                    checkDuplicateTimeStamp = current;
                    ToastManager.showToast(activity, activity.getResources().getString(R.string.toast_import_check_duplication_continue), Toast.LENGTH_SHORT);
                } else {
                    getImportLengthAndDuplicateInfoCallback.onCheckingFinished(new ArrayList<String>());
                }
            }
        });
        dialog_duplication_wait.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        infoTask.start();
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
     * 执行分享应用操作
     */
    public static void shareCertainFiles(@NonNull Context context, @NonNull List<Uri> uris, @NonNull String title) {
        if (uris.size() == 0) return;
        Intent intent = new Intent();
        //intent.setType("application/vnd.android.package-archive");
        intent.setType("application/x-zip-compressed");
        if (uris.size() > 1) {
            intent.setAction(Intent.ACTION_SEND_MULTIPLE);
            //ArrayList<Uri> uris=new ArrayList<>();
            //for(String path:paths) uris.add(Uri.fromFile(new File(path)));
            intent.putExtra(Intent.EXTRA_STREAM, new ArrayList<>(uris));
        } else {
            intent.setAction(Intent.ACTION_SEND);
            intent.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        }
        intent.putExtra(Intent.EXTRA_SUBJECT, title);
        intent.putExtra(Intent.EXTRA_TEXT, title);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            context.startActivity(Intent.createChooser(intent, title));
        } catch (Exception e) {
            e.printStackTrace();
            ToastManager.showToast(context, e.toString(), Toast.LENGTH_SHORT);
        }
    }

    /**
     * 通过系统分享接口分享本应用
     */
    public static void shareThisApp(@NonNull Context context) {
        try {
            ApplicationInfo applicationInfo = context.getPackageManager().getApplicationInfo(context.getPackageName(), 0);
            final String title = context.getResources().getString(R.string.share_title);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("application/vnd.android.package-archive");
            intent.putExtra(Intent.EXTRA_STREAM, Uri.fromFile(new File(applicationInfo.sourceDir)));
            intent.putExtra(Intent.EXTRA_SUBJECT, title);
            intent.putExtra(Intent.EXTRA_TEXT, title);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            context.startActivity(Intent.createChooser(intent, title));
        } catch (Exception e) {
            e.printStackTrace();
            ToastManager.showToast(context, e.toString(), Toast.LENGTH_SHORT);
        }
    }


}
