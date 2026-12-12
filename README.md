# APK Kit (Scroll down for English)
这是一个Android平台快速查询、导出(提取)或者分享本地已安装APP的小工具，支持将对应APP外置存储中的Data，Obb数据一并打包成zip格式压缩文件(主要针对部分含有Data，Obb数据的游戏应用)。同时支持将包含Data，Obb数据的zip格式压缩包导入到设备。本应用支持导出和导入的包含data,obb数据的压缩包内容为：

        Android/data/
        Android/obb/
        *.apk

可以通过 Android 系统分享发送应用或安装包。此 fork 的源码已停用旧版内置局域网直传和接收；历史发布的 APK 不包含此改动。

其他功能特点：

+ 应用、安装包信息自定义排序，模糊搜索功能；

+ 自定义导出路径，同时支持大多数Android设备的外置存储；

+ 自定义导出文件名规则；

+ 应用签名信息，文件哈希值信息；

<br>
    <b><font color="#f63422">注意：如果对data和obb功能有硬性需求，不推荐更新Android系统到API33及以上版本，因为此版本开始对DocumentFile访问data和obb也做了限制</font></b>
</br>

*********************
The English contents are translated by machine:

This is a small tool for Android platform to quickly query, export (extract) or share locally installed apps. It supports to package the data and OBB data in the external storage of the corresponding app into a ZIP format compressed file (mainly for some game applications containing data and OBB data). At the same time, it supports the import of ZIP format compression package containing data and OBB data to the device. The application supports the export and import of data, and the contents of OBB data compression package are:

		Android/data/
		Android/obb/
		*.apk

Apps and APK files can be shared through the Android system share sheet. This fork disables built-in legacy LAN sending and receiving; previously released APKs do not include this change.



Other features:

+ Application and installation package information self defining sorting, fuzzy search function;

+ Customize the export path, and support the external storage of most Android devices;

+ Custom export file name rules;

+ Application signature information, file hash value information;

<br>
    <b><font color="#f63422">Note: If there are hard requirements for data and obb functions, it is not recommended to update the Android system to API33 or above, because this version also restricts the access of data and obb by using DocumentFile</font></b>
</br>

*********************
酷安市场：<a href="https://www.coolapk.com/apk/com.github.ghmxr.apkextractor">https://www.coolapk.com/apk/com.github.ghmxr.apkextractor</a>

<div align="center">
    <img src="https://github.com/ghmxr/apkextractor/raw/master/preview/apkextractor_1.png" alt="avator" title="" width="200"/>
	<img src="https://github.com/ghmxr/apkextractor/raw/master/preview/apkextractor_2.png" alt="avator" title="" width="200"/>
	<img src="https://github.com/ghmxr/apkextractor/raw/master/preview/apkextractor_3.png" alt="avator" title="" width="200"/>
	<img src="https://github.com/ghmxr/apkextractor/raw/master/preview/apkextractor_4.png" alt="avator" title="" width="200"/>
</div>

## Fork 的构建与发布

- 推送 `master` 或在 [Actions](https://github.com/yncnx/apkextractor/actions) 手动运行「安卓构建与发布」时，先以严格模式编译资源、运行 Debug/Release Lint 并确认实际执行了单测，再上传通用 Debug APK（`apk-kit-debug`）。Lint 的 Error 或 Fatal 会阻断构建。调试版使用独立的 `.debug` 包名；不同 Runner 生成的调试签名可能不同，不能用来覆盖正式版。
- 正式版包名为 `io.github.yncnx.apkextractor`，可与上游版本并存，不迁移上游设置。发布新版本时递增 `app/build.gradle` 的 `versionCode`，更新 `versionName`，并为同名标签补充 `docs/releases/vX.Y.Z.md` 中文说明。确认 `master` 的构建通过后，将该提交打上 `vX.Y.Z` 标签并推送标签；工作流会构建、签名、验签，并将通用 APK、软件物料清单（`APK-Kit-vX.Y.Z.sbom.cdx.json`）、发行记录（`BUILD-INFO.txt`）和覆盖三者的 `SHA256SUMS.txt` 上传到 [Releases](https://github.com/yncnx/apkextractor/releases)。
- 首次发布前，在 [仓库 Actions Secrets](https://github.com/yncnx/apkextractor/settings/secrets/actions) 配置 `APK_RELEASE_KEYSTORE_B64`（PKCS#12 密钥库的 Base64，别名 `apk-kit-fork`）和 `APK_RELEASE_KEYSTORE_PASSWORD`（密钥库密码）。密钥不进入仓库或构建产物；请在受控位置备份密钥库和密码，后续更新使用同一签名。缺少 Secrets 时不会发布未签名 APK。

- 构建使用仓库内与 Gradle 7.2 发行一致的 Wrapper：`gradlew` 可直接执行，`distributionSha256Sum` 固定分发包，CI 先核对 Wrapper JAR 指纹再构建。依赖版本固定在 `app/gradle.lockfile`，校验和在 `gradle/verification-metadata.xml`；二者变化须在同一提交中更新并重新验证。`app/libs/` 下的本地 JAR 不在 Gradle 校验范围内。
- 新的 APK 只发布到 Releases，不再提交到仓库；`signedAPKs/` 是继承自上游的历史文件。

遗留 Lint 警告由 fork 维护者跟踪：每次正式发版前复核新增警告，升级 AGP 前评估并处理 `NonConstantResourceId` 等兼容警告。不全局压制警告。
