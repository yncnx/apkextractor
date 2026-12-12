package com.github.ghmxr.apkextractor.tasks;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import com.github.ghmxr.apkextractor.Global;
import com.github.ghmxr.apkextractor.R;
import com.github.ghmxr.apkextractor.ui.SignatureView;
import com.github.ghmxr.apkextractor.utils.ApkCertificates;
import com.github.ghmxr.apkextractor.utils.CommonUtil;
import com.google.android.material.snackbar.Snackbar;

import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** 读取并展示 APK 的签名信息；只做展示，不等同于完整验签。 */
public class GetSignatureInfoTask extends Thread {

    private static final ConcurrentHashMap<String, SignatureResult> cache = new ConcurrentHashMap<>();

    private final Activity activity;
    private final PackageInfo packageInfo;
    private final SignatureView signatureView;
    private final CompletedCallback callback;

    public GetSignatureInfoTask(@NonNull Activity activity, @NonNull PackageInfo packageInfo, @NonNull SignatureView signatureView
            , @NonNull CompletedCallback callback) {
        super();
        this.activity = activity;
        this.packageInfo = packageInfo;
        this.signatureView = signatureView;
        this.callback = callback;
    }

    static final class SignatureResult {
        String[] details;
        String md5;
        String sha1;
        String sha256;
        int current;
        int history;
    }

    @Override
    public void run() {
        super.run();
        final String path = packageInfo.applicationInfo == null ? null : packageInfo.applicationInfo.sourceDir;
        SignatureResult result = path == null ? null : cache.get(path);
        if (result == null) {
            result = read(activity.getPackageManager(), path);
            if (path != null) cache.put(path, result);
        }
        final SignatureResult shown = result;
        Global.handler.post(() -> {
            if (activity.isFinishing() || (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed())) return;
            show(signatureView, shown);
            signatureView.getRoot().setVisibility(View.VISIBLE);
            callback.onCompleted();
        });
    }

    static SignatureResult read(PackageManager manager, String path) {
        SignatureResult result = new SignatureResult();
        final List<byte[]> current = new ArrayList<>();
        final List<byte[]> history = new ArrayList<>();
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                PackageInfo info = Api28.archiveInfo(manager, path);
                if (info != null) Api28.collect(info, current, history);
            } else {
                PackageInfo info = manager.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES);
                if (info != null && info.signatures != null) {
                    for (Signature signature : info.signatures) current.add(signature.toByteArray());
                }
            }
        } catch (RuntimeException e) {
            e.printStackTrace();
        }
        result.current = current.size();
        result.history = history.size();
        if (current.isEmpty()) return result;

        StringBuilder md5 = new StringBuilder();
        StringBuilder sha1 = new StringBuilder();
        StringBuilder sha256 = new StringBuilder();
        for (int i = 0; i < current.size(); i++) {
            final byte[] der = current.get(i);
            if (i > 0) {
                md5.append('\n');
                sha1.append('\n');
                sha256.append('\n');
            }
            try {
                md5.append(ApkCertificates.fingerprint(der, "MD5"));
                sha1.append(ApkCertificates.fingerprint(der, "SHA-1"));
                sha256.append(ApkCertificates.fingerprint(der, "SHA-256"));
            } catch (Exception e) {
                e.printStackTrace();
            }
            if (i == 0) {
                try {
                    X509Certificate certificate = ApkCertificates.parse(der);
                    result.details = ApkCertificates.describe(certificate);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
        result.md5 = md5.length() == 0 ? null : md5.toString();
        result.sha1 = sha1.length() == 0 ? null : sha1.toString();
        result.sha256 = sha256.length() == 0 ? null : sha256.toString();
        return result;
    }

    @RequiresApi(28)
    private static final class Api28 {
        static PackageInfo archiveInfo(PackageManager manager, String path) {
            return manager.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES);
        }

        static void collect(PackageInfo info, List<byte[]> current, List<byte[]> history) {
            SigningInfo signing = info.signingInfo;
            if (signing == null) return;
            for (Signature signature : signing.getApkContentsSigners()) current.add(signature.toByteArray());
            for (Signature signature : signing.getSigningCertificateHistory()) history.add(signature.toByteArray());
        }
    }

    private void show(SignatureView view, SignatureResult result) {
        final String unknown = activity.getString(R.string.activity_detail_signature_undetermined);
        final String[] details = result.details;
        setValue(view.getTv_sub_value(), details == null ? unknown : details[0]);
        setValue(view.getTv_iss_value(), details == null ? unknown : details[1]);
        setValue(view.getTv_serial_value(), details == null ? unknown : details[2]);
        setValue(view.getTv_start(), details == null ? unknown : details[3]);
        setValue(view.getTv_end(), details == null ? unknown : details[4]);
        setValue(view.getTv_md5(), result.md5 == null ? unknown : result.md5);
        setValue(view.getTv_sha1(), result.sha1 == null ? unknown : result.sha1);
        setValue(view.getTv_sha256(), result.sha256 == null ? unknown : result.sha256);
        setValue(view.getTv_signers_value(), signersText(result));
        bindCopy(view.getLinearLayout_sub(), view.getTv_sub_value());
        bindCopy(view.getLinearLayout_iss(), view.getTv_iss_value());
        bindCopy(view.getLinearLayout_serial(), view.getTv_serial_value());
        bindCopy(view.getLinearLayout_start(), view.getTv_start());
        bindCopy(view.getLinearLayout_end(), view.getTv_end());
        bindCopy(view.getLinearLayout_md5(), view.getTv_md5());
        bindCopy(view.getLinearLayout_sha1(), view.getTv_sha1());
        bindCopy(view.getLinearLayout_sha256(), view.getTv_sha256());
    }

    private static void setValue(TextView view, String value) {
        view.setText(value);
    }

    private String signersText(SignatureResult result) {
        if (result.current == 0) {
            return activity.getString(R.string.activity_detail_signature_signers_unknown);
        }
        String text = activity.getString(R.string.activity_detail_signature_signers_current, result.current);
        if (result.history > result.current) {
            text += activity.getString(R.string.activity_detail_signature_signers_history, result.history);
        }
        return text;
    }

    private void bindCopy(View area, TextView value) {
        area.setOnClickListener(v -> clip2ClipboardAndShowSnackbar(value.getText().toString()));
    }

    private void clip2ClipboardAndShowSnackbar(String s) {
        try {
            ClipboardManager manager = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            manager.setPrimaryClip(ClipData.newPlainText("message", s));
            Snackbar.make(activity.findViewById(android.R.id.content), activity.getResources().getString(R.string.snack_bar_clipboard), Snackbar.LENGTH_SHORT).show();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static void clearCache() {
        cache.clear();
    }

    public static void clearCacheOfPath(String path) {
        CommonUtil.removeKeyFromMapIgnoreCase(cache, path);
    }

    public interface CompletedCallback {
        void onCompleted();
    }
}
