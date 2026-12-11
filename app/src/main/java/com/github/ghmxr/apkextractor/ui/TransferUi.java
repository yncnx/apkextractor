package com.github.ghmxr.apkextractor.ui;

import android.app.Activity;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;

import com.github.ghmxr.apkextractor.Global;
import com.github.ghmxr.apkextractor.R;
import com.github.ghmxr.apkextractor.items.FileItem;
import com.github.ghmxr.apkextractor.utils.SPUtil;
import com.github.ghmxr.apkextractor.utils.TransferCenter;

import java.util.List;
import java.util.WeakHashMap;

/** 把登记处的任务状态显示到当前界面：运行中显示进度，结束后展示结果。 */
public final class TransferUi {
    private static volatile TransferCenter center;
    private static final WeakHashMap<Activity, TransferDialog> dialogs = new WeakHashMap<>();

    private TransferUi() { }

    public static TransferCenter center() {
        TransferCenter local = center;
        if (local == null) {
            synchronized (TransferUi.class) {
                local = center;
                if (local == null) {
                    local = TransferCenter.get(Global.handler::post);
                    center = local;
                }
            }
        }
        return local;
    }

    /** 界面可见时订阅当前操作；离开时在 onStop 解除。 */
    public static void attach(@NonNull Activity activity, @NonNull TransferCenter.Owner liveness) {
        center().observe(activity, liveness, snapshot -> show(activity, snapshot));
    }

    public static void detach(@NonNull Activity activity) {
        center().unobserve(activity);
        dismiss(activity);
    }

    private static void show(Activity activity, TransferCenter.Snapshot snapshot) {
        if (snapshot.state == TransferCenter.State.RUNNING) {
            TransferDialog dialog = dialogs.get(activity);
            if (dialog == null) {
                dialog = new TransferDialog(activity);
                dialogs.put(activity, dialog);
            }
            dialog.bind(snapshot.id);
            dialog.setTitle(snapshot.title);
            dialog.setProgressText(snapshot.text);
            dialog.setProgress(snapshot.progress, snapshot.total);
            if (snapshot.speed >= 0) dialog.setSpeed(snapshot.speed);
            if (!dialog.isShowing()) dialog.show();
            return;
        }
        dismiss(activity);
        TransferCenter.Outcome outcome = snapshot.outcome;
        if (outcome == null) return;
        if (snapshot.starter == activity && outcome.finishAction != null) {
            outcome.finishAction.run();
        } else {
            // 发起任务的界面已重建：只按结果数据展示，不再回调旧界面。
            present(activity, snapshot.kind, outcome);
        }
    }

    private static void present(Activity activity, TransferCenter.Kind kind, TransferCenter.Outcome outcome) {
        if (kind == TransferCenter.Kind.IMPORT) {
            if (outcome.cancelled) {
                ToastManager.showToast(activity, activity.getString(R.string.import_cancelled), Toast.LENGTH_SHORT);
            } else if (outcome.errorText.trim().isEmpty()) {
                ToastManager.showToast(activity, activity.getString(R.string.toast_import_complete), Toast.LENGTH_SHORT);
            } else {
                errorDialog(activity, activity.getString(R.string.dialog_import_finished_error_title),
                        activity.getString(R.string.dialog_import_finished_error_message) + outcome.errorText);
            }
            return;
        }
        List<FileItem> files = outcome.files instanceof List ? (List<FileItem>) outcome.files : null;
        int completed = files == null ? outcome.completed : files.size();
        if (outcome.cancelled) {
            ToastManager.showToast(activity, activity.getString(completed == 0 ? R.string.export_cancelled : R.string.export_cancelled_kept), Toast.LENGTH_SHORT);
        } else if (completed == 0 || completed != outcome.requested || !outcome.errorText.isEmpty()) {
            String summary = activity.getString(completed == 0 ? R.string.export_failed : R.string.export_partial);
            errorDialog(activity, activity.getString(R.string.exception_title),
                    outcome.errorText.isEmpty() ? summary : summary + "\n\n" + outcome.errorText);
        } else {
            FileItem file = files.get(0);
            String path = completed > 1 ? SPUtil.getDisplayingExportPath(activity)
                    : file.isDocumentFile() ? SPUtil.getDisplayingExportPath(activity) + "/" + file.getName()
                    : file.getPath();
            ToastManager.showToast(activity, activity.getString(R.string.toast_export_complete) + " " + path, Toast.LENGTH_SHORT);
        }
    }

    private static void errorDialog(Activity activity, String title, String message) {
        new AlertDialog.Builder(activity).setTitle(title).setMessage(message)
                .setPositiveButton(R.string.dialog_button_confirm, null).show();
    }

    private static void dismiss(Activity activity) {
        TransferDialog dialog = dialogs.remove(activity);
        if (dialog == null) return;
        try {
            if (dialog.isShowing()) dialog.dismiss();
        } catch (RuntimeException ignored) {
            // 窗口已随界面销毁。
        }
    }

    private static final class TransferDialog extends ProgressDialog {
        private long id;

        TransferDialog(@NonNull Activity activity) {
            super(activity, activity.getString(R.string.dialog_wait));
            setCancelable(false);
            setCanceledOnTouchOutside(false);
        }

        void bind(long id) {
            this.id = id;
            setButton(BUTTON_NEGATIVE, getContext().getString(R.string.word_stop), (dialog, which) -> center().cancel(this.id));
        }
    }
}
