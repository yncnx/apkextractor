package com.github.ghmxr.apkextractor.net;

import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

/** 普通文件接收的暂存和提交，不使用对端名称构造路径。 */
final class ReceiveDestination implements Closeable {
    private final File directory;
    private final File pending;
    private final String savedName = newSavedName();
    private boolean committed;

    ReceiveDestination(File directory) throws IOException {
        this.directory = directory.getCanonicalFile();
        if (!this.directory.isDirectory() && !this.directory.mkdirs() && !this.directory.isDirectory()) {
            throw new IOException("Cannot create the receive directory");
        }
        pending = File.createTempFile(".apkkit-receive-", ".part", this.directory);
    }

    static void checkDisplayName(String name) {
        if (name == null || name.trim().isEmpty() || ".".equals(name) || "..".equals(name)) {
            throw new IllegalArgumentException("Invalid received file name");
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '/' || c == '\\' || c == ':' || Character.isISOControl(c)) {
                throw new IllegalArgumentException("Invalid received file name");
            }
        }
    }

    static String newSavedName() {
        return "received-" + UUID.randomUUID() + ".bin";
    }

    String getSavedName() {
        return savedName;
    }

    OutputStream open() throws IOException {
        return new FileOutputStream(checkedChild(pending));
    }

    InputStream openForVerification() throws IOException {
        return new FileInputStream(checkedChild(pending));
    }

    void commit() throws IOException {
        File destination = checkedChild(new File(directory, savedName));
        // 只替换本任务独占创建的占位文件，不覆盖已有文件。
        if (!destination.createNewFile()) {
            throw new IOException("Receive destination already exists");
        }
        try {
            if (!checkedChild(pending).renameTo(checkedChild(destination))) {
                throw new IOException("Cannot commit the received file");
            }
            committed = true;
        } finally {
            if (!committed) deleteOwnedFile(destination);
        }
    }

    @Override
    public void close() throws IOException {
        if (!committed) deleteOwnedFile(pending);
    }

    private File checkedChild(File file) throws IOException {
        File canonical = file.getCanonicalFile();
        if (!directory.equals(canonical.getParentFile()) || !file.equals(canonical)) {
            throw new IOException("Receive destination is not a direct child of the selected directory");
        }
        return canonical;
    }

    private void deleteOwnedFile(File file) throws IOException {
        File child = checkedChild(file);
        if (!child.delete() && child.exists()) {
            throw new IOException("Cannot clean up an incomplete received file");
        }
    }
}
