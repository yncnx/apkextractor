package com.github.ghmxr.apkextractor.utils;

import java.io.IOException;

/** 用已写完的暂存文档替换目标；任何一步失败都不截断或删除既有文件。 */
public final class DocumentSwap {
    private DocumentSwap() { }

    /**
     * @param pending    已写完的暂存文档
     * @param existing   目标位置上的既有文档；不存在时为 null
     * @param name       发布后的文档名
     * @param backupName 替换时暂存旧件使用的名称
     * @return 未能删除的旧件名称；旧件已删除或原本不存在时为 null
     */
    public static String publish(RestorableDocument pending, RestorableDocument existing,
                                 String name, String backupName) throws IOException {
        if (pending == null || name == null || backupName == null || name.equals(backupName)) {
            throw new IOException("Invalid ZIP restore document swap");
        }
        if (existing == null) {
            if (!pending.renameTo(name)) throw new IOException("Cannot publish the restored document");
            return null;
        }
        // 先移开旧件；这一步失败时目标完全未变。
        if (!existing.renameTo(backupName)) throw new IOException("Cannot set aside the existing document");
        if (!pending.renameTo(name)) {
            boolean restored = existing.renameTo(name);
            throw new IOException(restored ? "Cannot publish the restored document"
                    : "Cannot publish the restored document; the previous file is kept as " + backupName);
        }
        return existing.delete() ? null : backupName;
    }
}
