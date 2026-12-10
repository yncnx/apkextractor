package com.github.ghmxr.apkextractor.activities;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.ProgressDialog;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

import androidx.annotation.RequiresApi;

import com.github.ghmxr.apkextractor.R;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;

/**
 * 用系统安装会话一次提交同一包的 base 与拆分包。
 * 系统仍会显示确认界面；这里只负责写入会话、转发确认和报告结果。
 */
@RequiresApi(Build.VERSION_CODES.LOLLIPOP)
public class SplitInstallActivity extends Activity {
    public static final String EXTRA_PATHS = "apk_paths";
    public static final String EXTRA_PACKAGE = "package_name";
    public static final String EXTRA_DIGESTS = "apk_sha256";
    private static final String ACTION_SESSION = "com.github.ghmxr.apkextractor.SESSION_RESULT";
    private static final int REQUEST_UNKNOWN_SOURCES = 1;
    private static final String KEY_AWAITING_SOURCES = "awaiting_sources";

    private ArrayList<String> paths;
    private String packageName;
    private ArrayList<String> digests;
    private ProgressDialog progress;
    private int sessionId = -1;
    private boolean committed;
    private boolean finished;
    private boolean awaitingSources;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (ACTION_SESSION.equals(getIntent().getAction())) {
            handleSession(getIntent());
            return;
        }
        readRequest();
        if (savedInstanceState != null) {
            // 重建时不重复创建安装会话；只有正在等待“安装未知应用”设置结果时继续等待。
            awaitingSources = savedInstanceState.getBoolean(KEY_AWAITING_SOURCES);
            if (awaitingSources && requestIsValid()) showWaiting(); else finish();
            return;
        }
        if (!requestIsValid()) {
            fail(getString(R.string.split_install_invalid));
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setMessage(R.string.split_install_unknown_sources_message)
                    .setPositiveButton(R.string.dialog_button_confirm, (dialog, which) -> {
                        awaitingSources = true;
                        startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + getPackageName())), REQUEST_UNKNOWN_SOURCES);
                    })
                    .setNegativeButton(R.string.dialog_button_cancel, (dialog, which) -> finish())
                    .setOnCancelListener(dialog -> finish())
                    .show();
            return;
        }
        begin();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(KEY_AWAITING_SOURCES, awaitingSources);
    }

    private void readRequest() {
        paths = getIntent().getStringArrayListExtra(EXTRA_PATHS);
        packageName = getIntent().getStringExtra(EXTRA_PACKAGE);
        digests = getIntent().getStringArrayListExtra(EXTRA_DIGESTS);
    }

    private boolean requestIsValid() {
        return paths != null && !paths.isEmpty() && packageName != null && digests != null && digests.size() == paths.size();
    }

    private void showWaiting() {
        dismissProgress();
        progress = ProgressDialog.show(this, null, getString(R.string.split_install_preparing), true, false);
    }

    private void begin() {
        if (finished) return;
        if (!requestIsValid()) {
            fail(getString(R.string.split_install_invalid));
            return;
        }
        showWaiting();
        new Thread(this::install, "split-set-install").start();
    }

    private void install() {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        PackageInstaller.Session session = null;
        try {
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(packageName);
            sessionId = installer.createSession(params);
            session = installer.openSession(sessionId);
            byte[] buffer = new byte[64 * 1024];
            for (int i = 0; i < paths.size(); i++) {
                String source = paths.get(i);
                try (InputStream input = open(source);
                     OutputStream output = session.openWrite(entryName(source, i), 0, lengthOf(source))) {
                    if (input == null) throw new IOException("APK component could not be opened");
                    // 写入会话时再次核对摘要，避免校验之后文件被替换。
                    MessageDigest digest = sha256();
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        digest.update(buffer, 0, count);
                        output.write(buffer, 0, count);
                    }
                    session.fsync(output);
                    if (!hex(digest.digest()).equals(digests.get(i))) {
                        throw new IOException("APK component changed before submission");
                    }
                }
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags |= PendingIntent.FLAG_MUTABLE;
            Intent callback = new Intent(this, SplitInstallActivity.class)
                    .setAction(ACTION_SESSION).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            session.commit(PendingIntent.getActivity(this, 0, callback, flags).getIntentSender());
            committed = true;
        } catch (IOException | RuntimeException e) {
            abandon(installer);
            int reason = "APK component changed before submission".equals(e.getMessage())
                    ? R.string.split_install_reason_modified : R.string.split_install_reason_failed;
            runOnUiThread(() -> fail(getString(R.string.split_install_failed, getString(reason))));
        } finally {
            if (session != null) {
                try {
                    session.close();
                } catch (RuntimeException ignored) {
                    // 会话已由系统接管。
                }
            }
        }
    }

    private InputStream open(String source) throws IOException {
        if (source.startsWith("content://")) return getContentResolver().openInputStream(Uri.parse(source));
        return new FileInputStream(source);
    }

    private long lengthOf(String source) {
        return source.startsWith("content://") ? -1 : new File(source).length();
    }

    private static MessageDigest sha256() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 is unavailable", e);
        }
    }

    private static String hex(byte[] digest) {
        StringBuilder text = new StringBuilder(digest.length * 2);
        for (byte value : digest) text.append(String.format("%02x", value));
        return text.toString();
    }

    /** 会话内的条目名只作标签，不能包含路径分隔符。 */
    private static String entryName(String source, int index) {
        String name = source.startsWith("content://") ? "split" + index + ".apk" : new File(source).getName();
        StringBuilder safe = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            safe.append((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '-' ? c : '_');
        }
        return safe.length() == 0 ? "split" + index + ".apk" : safe.toString();
    }

    private void handleSession(Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirmation != null) {
                startActivity(confirmation);
                return;
            }
        }
        if (status == PackageInstaller.STATUS_SUCCESS) {
            finished = true;
            dismissProgress();
            Toast.makeText(this, R.string.split_install_success, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        fail(getString(R.string.split_install_failed, getString(reason(status))));
    }

    private static int reason(int status) {
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                return R.string.split_install_reason_blocked;
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                return R.string.split_install_reason_aborted;
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                return R.string.split_install_reason_conflict;
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                return R.string.split_install_reason_incompatible;
            case PackageInstaller.STATUS_FAILURE_INVALID:
                return R.string.split_install_reason_invalid;
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                return R.string.split_install_reason_storage;
            default:
                return R.string.split_install_reason_failed;
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (ACTION_SESSION.equals(intent.getAction())) handleSession(intent);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_UNKNOWN_SOURCES || finished) return;
        awaitingSources = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getPackageManager().canRequestPackageInstalls()) {
            fail(getString(R.string.split_install_unknown_sources));
        } else {
            begin();
        }
    }

    private void fail(String message) {
        finished = true;
        dismissProgress();
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        finish();
    }

    private void abandon(PackageInstaller installer) {
        if (sessionId == -1) return;
        try {
            installer.abandonSession(sessionId);
        } catch (RuntimeException ignored) {
            // 会话已不存在。
        }
        sessionId = -1;
    }

    private void dismissProgress() {
        if (progress == null) return;
        try {
            progress.dismiss();
        } catch (IllegalArgumentException ignored) {
            // 界面已销毁。
        }
        progress = null;
    }

    @Override
    protected void onDestroy() {
        dismissProgress();
        if (!committed) abandon(getPackageManager().getPackageInstaller());
        super.onDestroy();
    }
}
