package com.github.ghmxr.apkextractor.utils;

/** 文档树中可改名、可删除的单个文档；由适配器包装 DocumentFile。 */
public interface RestorableDocument {
    boolean renameTo(String displayName);

    boolean delete();
}
