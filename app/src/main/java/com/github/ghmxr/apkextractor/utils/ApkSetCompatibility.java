package com.github.ghmxr.apkextractor.utils;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import com.github.ghmxr.apkextractor.items.FileItem;

import java.io.File;
import java.io.IOException;
import java.util.List;

/** 整包提交前的兼容性检查；不满足时明确拒绝，不触碰已安装版本。 */
public final class ApkSetCompatibility {
    private ApkSetCompatibility() {
    }

    public static void check(Context context, ApkSetManifest manifest, List<FileItem> components) throws IOException {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            throw new IOException("Split APK installation requires Android 5.0 or later");
        }
        if (components == null || components.size() != manifest.entries().size()) {
            throw new IOException("The APK set is incomplete");
        }
        PackageManager manager = context.getPackageManager();
        // 只有通过上面的版本判断后才读取 API 21 才有的字段。
        final String[] supportedAbis = Build.SUPPORTED_ABIS;
        String baseSigner = null;
        for (int i = 0; i < components.size(); i++) {
            FileItem item = components.get(i);
            // 用清单里的组件名判断，忽略恢复时为避开重名加上的编号。
            String component = manifest.entries().get(i).name;
            File file = item == null ? null : item.getFile();
            // 文档来源无法交给包管理器解析，由系统安装会话判定。
            if (file == null) continue;
            PackageInfo info = manager.getPackageArchiveInfo(file.getPath(), 0);
            if (info == null || info.applicationInfo == null) {
                throw new IOException("Cannot read the APK component: " + component);
            }
            if (!manifest.getPackageName().equals(info.packageName)) {
                throw new IOException("APK component package differs: " + component);
            }
            if (i == 0) {
                if (info.versionCode != manifest.getVersionCode()) {
                    throw new IOException("APK version differs from the set manifest");
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                        && info.applicationInfo.minSdkVersion > Build.VERSION.SDK_INT) {
                    throw new IOException("This Android version is older than the app requires");
                }
                baseSigner = ApkSignatures.sha256OfArchive(context, file.getPath());
                if (manifest.getSignerSha256() != null && baseSigner != null
                        && !manifest.getSignerSha256().equals(baseSigner)) {
                    throw new IOException("APK signer differs from the set manifest");
                }
            } else {
                checkAbi(component, supportedAbis);
            }
        }
        if (baseSigner != null) {
            String installed = ApkSignatures.sha256OfInstalled(context, manifest.getPackageName());
            if (installed != null && !installed.equals(baseSigner)) {
                throw new IOException("The installed app with this package name is signed differently");
            }
        }
    }

    /** 已安装拆分包的文件名形如 split_<拆分名>.apk，ABI 配置拆分的名称为 config.<abi>。 */
    private static void checkAbi(String component, String[] supportedAbis) throws IOException {
        if (!component.startsWith("split_config.") || !component.endsWith(".apk")) return;
        String abi = component.substring("split_config.".length(), component.length() - 4).replace('_', '-');
        if (abi.isEmpty()) return;
        for (String supported : supportedAbis) {
            if (supported.equalsIgnoreCase(abi)) return;
        }
        throw new IOException("This device does not support the ABI split: " + component);
    }
}
