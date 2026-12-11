package com.github.ghmxr.apkextractor.utils;

import com.github.ghmxr.apkextractor.items.FileItem;
import com.github.ghmxr.apkextractor.items.ImportItem;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.Collection;
import java.util.UUID;

/**
 * SAF 与分享 URI 的归档先限额暂存到应用私有缓存，再按中央目录枚举；恢复直接读取暂存副本。
 * 暂存失败或空间不足时返回 null，由调用方退回顺序流扫描；任何未完成的暂存文件都会被删除。
 */
public final class ZipStage {
    public static final long MAX_BYTES = 4L * 1024 * 1024 * 1024;
    public static final long RESERVE_BYTES = 256L * 1024 * 1024;
    public static final long STALE_MILLIS = 6L * 60 * 60 * 1000L;
    static final String DIRECTORY = "zip-stage";
    private static final String SUFFIX = ".zip";

    private ZipStage() { }

    /** 本地文件直接返回；URI 来源可暂存时返回暂存副本，否则返回 null。 */
    public static FileItem ensure(FileItem source, File cacheDir, ZipFileUtil.Cancellation cancellation) throws IOException {
        if (source.isFileInstance()) return source;
        if (!source.isDocumentFile() && !source.isShareUriInstance()) return null;
        File directory = new File(cacheDir, DIRECTORY);
        if (!directory.isDirectory() && !directory.mkdirs()) return null;
        prune(directory, System.currentTimeMillis());
        long expected = source.length();
        File staged = stage(open(source), expected, directory, UUID.randomUUID().toString() + SUFFIX,
                directory.getUsableSpace(), cancellation, MAX_BYTES);
        return staged == null ? null : FileItem.createFileItemInstance(staged);
    }

    private static InputStream open(FileItem source) throws IOException {
        try {
            return source.getInputStream();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Cannot open the ZIP archive", e);
        }
    }

    /** 成功返回完整的暂存文件；空间或大小不允许时返回 null。 */
    static File stage(InputStream input, long expected, File directory, String name, long usable,
                      ZipFileUtil.Cancellation cancellation, long maxBytes) throws IOException {
        if (expected > maxBytes || usable < RESERVE_BYTES || (expected >= 0 && expected > usable - RESERVE_BYTES)) {
            closeQuietly(input);
            return null;
        }
        File target = new File(directory, name);
        boolean complete = false;
        try {
            InputStream in = input;
            OutputStream out = new FileOutputStream(target);
            try {
                byte[] buffer = new byte[64 * 1024];
                long copied = 0;
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (cancellation.isCancelled()) throw new InterruptedIOException("ZIP staging cancelled");
                    copied += count;
                    if (copied > maxBytes || copied > usable - RESERVE_BYTES) return null;
                    out.write(buffer, 0, count);
                }
                if (expected >= 0 && copied != expected) throw new IOException("ZIP archive changed while staging");
                out.flush();
                complete = true;
                return target;
            } finally {
                closeQuietly(out);
                closeQuietly(in);
            }
        } finally {
            if (!complete) discard(target, directory);
        }
    }

    /** 只删除暂存目录内的普通文件。 */
    static boolean discard(File staged, File directory) {
        if (staged == null || directory == null) return false;
        try {
            File parent = staged.getParentFile();
            if (parent == null || !parent.getCanonicalFile().equals(directory.getCanonicalFile())) return false;
            return !staged.exists() || staged.delete();
        } catch (IOException e) {
            return false;
        }
    }

    static void prune(File directory, long now) {
        File[] files = directory.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isFile() && now - file.lastModified() > STALE_MILLIS) discard(file, directory);
        }
    }

    /** 任务结束、取消或不再继续时删除本次暂存副本；可重复调用。 */
    public static void release(Collection<ImportItem> items) {
        for (ImportItem item : items) {
            FileItem staged = item.getRestoreSource();
            if (!item.hasStagedSource()) continue;
            File file = staged.getFile();
            if (file != null) discard(file, file.getParentFile());
            item.setRestoreSource(null);
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (IOException ignored) {
            // 关闭失败不影响已完成的写入。
        }
    }
}
