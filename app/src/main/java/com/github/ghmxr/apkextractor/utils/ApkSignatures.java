package com.github.ghmxr.apkextractor.utils;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import androidx.annotation.RequiresApi;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** 读取已安装应用或 APK 文件的首个签名者证书摘要；读取不到时返回 null。 */
public final class ApkSignatures {
    private ApkSignatures() {
    }

    public static String sha256OfInstalled(Context context, String packageName) {
        try {
            PackageManager manager = context.getPackageManager();
            PackageInfo info = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? manager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    : manager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES);
            return firstSignerSha256(info);
        } catch (Exception e) {
            return null;
        }
    }

    public static String sha256OfArchive(Context context, String path) {
        try {
            PackageManager manager = context.getPackageManager();
            PackageInfo info = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? manager.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
                    : manager.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES);
            return firstSignerSha256(info);
        } catch (Exception e) {
            return null;
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private static final class Api28 {
        static Signature[] signers(PackageInfo info) {
            return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
        }
    }

    private static String firstSignerSha256(PackageInfo info) {
        if (info == null) return null;
        Signature[] signatures = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? Api28.signers(info) : null;
        if (signatures == null) signatures = info.signatures;
        if (signatures == null || signatures.length == 0 || signatures[0] == null) return null;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder hex = new StringBuilder();
            for (byte value : digest.digest(signatures[0].toByteArray())) hex.append(String.format("%02x", value));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }
}
