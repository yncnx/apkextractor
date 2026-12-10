package com.github.ghmxr.apkextractor.tasks;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** 将完整备份从同目录暂存文件提交；永不打开已有备份作写入。 */
final class LocalBackupTarget implements ZipBackup.Target<File> {
    private final File directory;
    private final File pending;
    private final String name;
    private boolean committed;

    LocalBackupTarget(File directory, String name) throws IOException {
        if (!ZipBackup.isEntryName(name) || name.startsWith(ZipBackup.PENDING_PREFIX)) {
            throw new IOException("Invalid backup file name");
        }
        this.directory = directory.getCanonicalFile();
        this.name = name;
        if (!this.directory.isDirectory() && !this.directory.mkdirs() && !this.directory.isDirectory()) {
            throw new IOException("Cannot create backup directory");
        }
        pending = File.createTempFile(ZipBackup.PENDING_PREFIX, ".part", this.directory);
    }

    @Override public OutputStream open() throws IOException {
        return new FileOutputStream(checkedChild(pending));
    }

    @Override public InputStream reopen() throws IOException {
        return new FileInputStream(checkedChild(pending));
    }

    @Override public File commit(ZipBackup.Progress progress) throws IOException {
        for (int i = 0; i < 1000; i++) {
            progress.checkActive();
            File target = new File(directory, ZipBackup.numberedName(name, i));
            // 独占占位拒绝同名目标，也不会跟随悬空链接。
            if (!target.createNewFile()) continue;
            try {
                progress.checkActive();
                if (!checkedChild(pending).renameTo(checkedChild(target))) throw new IOException("Cannot publish backup file");
                committed = true;
                return target;
            } finally {
                if (!committed) deleteOwnedFile(target);
            }
        }
        throw new IOException("Cannot allocate a new backup file name");
    }

    @Override public void close() throws IOException {
        if (!committed) deleteOwnedFile(pending);
    }

    private File checkedChild(File file) throws IOException {
        if (!directory.equals(file.getParentFile()) || !file.equals(file.getCanonicalFile())) {
            throw new IOException("Backup path changed");
        }
        return file;
    }

    private void deleteOwnedFile(File file) throws IOException {
        if (!checkedChild(file).delete()) throw new IOException("Cannot remove temporary backup: " + file.getName());
    }
}
