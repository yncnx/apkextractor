package com.github.ghmxr.apkextractor.utils;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.Toast;

import com.github.ghmxr.apkextractor.R;
import com.github.ghmxr.apkextractor.activities.SplitInstallActivity;
import com.github.ghmxr.apkextractor.items.FileItem;
import com.github.ghmxr.apkextractor.ui.ToastManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 启动系统安装会话，把一个包的 base 与拆分包一次提交。 */
public final class SplitSetInstaller {
    private SplitSetInstaller() {
    }

    public static boolean start(Context context, String packageName, List<FileItem> components,
                               List<String> sha256) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            ToastManager.showToast(context, context.getString(R.string.split_install_unsupported), Toast.LENGTH_LONG);
            return false;
        }
        ArrayList<String> sources = new ArrayList<>(components.size());
        for (FileItem item : components) {
            File file = item.getFile();
            if (file != null) {
                sources.add(file.getAbsolutePath());
            } else if (item.isDocumentFile()) {
                sources.add(item.getDocumentFile().getUri().toString());
            } else if (item.isShareUriInstance()) {
                sources.add(item.getContentUri().toString());
            } else {
                ToastManager.showToast(context, context.getString(R.string.split_install_invalid), Toast.LENGTH_LONG);
                return false;
            }
        }
        Intent intent = new Intent(context, SplitInstallActivity.class);
        intent.putStringArrayListExtra(SplitInstallActivity.EXTRA_PATHS, sources);
        intent.putExtra(SplitInstallActivity.EXTRA_PACKAGE, packageName);
        intent.putStringArrayListExtra(SplitInstallActivity.EXTRA_DIGESTS, new ArrayList<>(sha256));
        if (!(context instanceof android.app.Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
        return true;
    }
}
