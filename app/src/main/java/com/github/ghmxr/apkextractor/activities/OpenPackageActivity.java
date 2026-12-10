package com.github.ghmxr.apkextractor.activities;

/** 唯一公开的包查看入口，不接受内部列表定位参数。 */
public final class OpenPackageActivity extends PackageDetailActivity {
    @Override protected boolean opensExternalPackage() {
        return true;
    }
}
