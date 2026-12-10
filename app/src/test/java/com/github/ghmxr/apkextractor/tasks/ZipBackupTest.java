package com.github.ghmxr.apkextractor.tasks;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ZipBackupTest {
    private static final byte[] APK = {1, 2, 3};
    private static final byte[] OLD = {9, 8, 7};
    private static final String NAME = "backup.zip";

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void copiesApkOnlyWithoutPuttingItInAZip() throws IOException {
        File dir = temporary.newFolder();
        File file = ZipBackup.export(new LocalBackupTarget(dir, "backup.apk"), bytes("base.apk", APK),
                null, null, -1, new Progress());
        assertEquals("backup.apk", file.getName());
        assertArrayEquals(APK, Files.readAllBytes(file.toPath()));
        assertEquals(1, dir.list().length);
    }

    @Test public void exportsSelectedFilesIncludingZeroBytesAndEmptyDirectories() throws IOException {
        for (int level : new int[]{-1, 0}) {
            File dir = temporary.newFolder();
            ZipBackup.Source data = directory("com.example", bytes("save.dat", new byte[]{4, 5}), bytes("zero", new byte[0]));
            ZipBackup.Source obb = directory("com.example");
            File file = ZipBackup.export(new LocalBackupTarget(dir, NAME), bytes("base.apk", APK), data, obb, level, new Progress());
            try (ZipFile zip = new ZipFile(file)) {
                assertEquals(4, zip.size());
                ZipEntry dataEntry = zip.getEntry("Android/data/com.example/save.dat");
                try (InputStream input = zip.getInputStream(dataEntry)) {
                    assertEquals(4, input.read());
                    assertEquals(5, input.read());
                    assertEquals(-1, input.read());
                }
                assertEquals(0, zip.getEntry("Android/data/com.example/zero").getSize());
                assertTrue(zip.getEntry("Android/obb/com.example/").isDirectory());
                assertEquals(level == 0 ? ZipEntry.STORED : ZipEntry.DEFLATED, dataEntry.getMethod());
            }
            assertEquals(1, dir.list().length);
        }
    }

    @Test public void successfulExportKeepsAnExistingBackupAndReturnsActualName() throws IOException {
        File dir = temporary.newFolder();
        File old = oldBackup(dir);
        File fresh = export(new LocalBackupTarget(dir, NAME), directory("com.example"), new Progress());
        assertEquals("backup (1).zip", fresh.getName());
        assertArrayEquals(OLD, Files.readAllBytes(old.toPath()));
        assertEquals(2, dir.list().length);
    }

    @Test public void readFailureAfterSomeBytesDoesNotPublishOrDamageOldBackup() throws IOException {
        File dir = temporary.newFolder();
        File old = oldBackup(dir);
        ZipBackup.Source broken = new ZipBackup.Source("save.dat", false, 2) {
            @Override InputStream open() {
                return new InputStream() {
                    boolean started;
                    @Override public int read() throws IOException {
                        if (started) throw new IOException("permission revoked");
                        started = true;
                        return 17;
                    }
                    @Override public int read(byte[] buffer, int off, int len) throws IOException {
                        buffer[off] = (byte) read();
                        return 1;
                    }
                };
            }
        };
        IOException error = assertThrows(IOException.class,
                () -> export(new LocalBackupTarget(dir, NAME), directory("com.example", broken), new Progress()));
        assertTrue(error.getMessage().contains("Android/data/com.example/save.dat"));
        assertOnlyOldFile(dir, old);
    }

    @Test public void failedDirectoryListingIsNotAnEmptyDirectory() throws IOException {
        ZipBackup.Source broken = new ZipBackup.Source("com.example", true, -1) {
            @Override List<ZipBackup.Source> children() throws IOException { throw new IOException("incomplete provider listing"); }
        };
        MemoryTarget target = new MemoryTarget();
        IOException error = assertThrows(IOException.class, () -> export(target, broken, new Progress()));
        assertTrue(error.getMessage().contains("Android/data/com.example"));
        assertTrue(target.closed);
        assertFalse(target.committed);
        assertThrows(IOException.class, () -> ZipBackup.estimateSize(broken));
    }

    @Test public void cancelledExportKeepsOldBackupAndCleansTemporaryFile() throws IOException {
        File dir = temporary.newFolder();
        File old = oldBackup(dir);
        Progress cancelling = new Progress() {
            @Override public void copied(int bytes) { cancelled = true; }
        };
        assertThrows(IOException.class, () -> export(new LocalBackupTarget(dir, NAME), directory("com.example"), cancelling));
        assertOnlyOldFile(dir, old);
    }

    @Test public void writeOrCloseExceptionCannotCommit() throws IOException {
        for (boolean failClose : new boolean[]{false, true}) {
            MemoryTarget target = new MemoryTarget() {
                @Override public OutputStream open() {
                    return new OutputStream() {
                        @Override public void write(int value) throws IOException {
                            if (!failClose) throw new IOException("disk full");
                        }
                        @Override public void close() throws IOException {
                            if (failClose) throw new IOException("provider close failed");
                        }
                    };
                }
            };
            assertThrows(IOException.class, () -> export(target, directory("com.example"), new Progress()));
            assertTrue(target.closed);
            assertFalse(target.committed);
        }
    }

    @Test public void alteredReadbackFailsEvenWhenArchiveLengthMatches() throws IOException {
        MemoryTarget target = new MemoryTarget() {
            @Override public InputStream reopen() {
                byte[] written = buffer.toByteArray();
                written[written.length - 1] ^= 1;
                return new ByteArrayInputStream(written);
            }
        };
        IOException error = assertThrows(IOException.class, () -> export(target, directory("com.example"), new Progress()));
        assertTrue(error.getMessage().contains("SHA-256"));
        assertFalse(target.committed);
        assertTrue(target.closed);
    }

    @Test public void detectsAFileThatShrinksAfterEnumeration() throws IOException {
        File dir = temporary.newFolder();
        File data = new File(dir, "save.dat");
        Files.write(data.toPath(), new byte[]{4, 5});
        ZipBackup.Source snapshot = ZipBackup.fileSource(data.getCanonicalFile());
        Files.write(data.toPath(), new byte[]{4});
        MemoryTarget target = new MemoryTarget();
        IOException error = assertThrows(IOException.class,
                () -> export(target, directory("com.example", snapshot), new Progress()));
        assertTrue(error.getMessage().contains("save.dat"));
        assertFalse(target.committed);
        assertTrue(target.closed);
    }

    @Test public void missingDirectoryIsNotConfusedWithFailedListing() throws IOException {
        File dir = temporary.newFolder();
        assertNull(ZipBackup.findLocalDirectory(dir, "absent"));
        File notDirectory = temporary.newFile();
        assertThrows(IOException.class, () -> ZipBackup.findLocalDirectory(notDirectory, "absent"));
        assertEquals(0, ZipBackup.estimateSize(directory("com.example", bytes("zero", new byte[0]))));
    }

    @Test public void cancellationDuringReadbackDoesNotCommit() {
        Progress cancelled = new Progress();
        MemoryTarget target = new MemoryTarget() {
            @Override public InputStream reopen() {
                cancelled.cancelled = true;
                return super.reopen();
            }
        };
        assertThrows(IOException.class, () -> export(target, directory("com.example"), cancelled));
        assertTrue(target.closed);
        assertFalse(target.committed);
    }

    private static <T> T export(ZipBackup.Target<T> target, ZipBackup.Source data, Progress progress) throws IOException {
        return ZipBackup.export(target, bytes("base.apk", APK), data, null, -1, progress);
    }

    private static ZipBackup.Source bytes(String name, byte[] content) {
        return new ZipBackup.Source(name, false, content.length) {
            @Override InputStream open() { return new ByteArrayInputStream(content); }
        };
    }

    private static ZipBackup.Source directory(String name, ZipBackup.Source... children) {
        return new ZipBackup.Source(name, true, -1) {
            @Override List<ZipBackup.Source> children() { return Arrays.asList(children); }
        };
    }

    private static File oldBackup(File directory) throws IOException {
        File old = new File(directory, NAME);
        Files.write(old.toPath(), OLD);
        return old;
    }

    private static void assertOnlyOldFile(File directory, File old) throws IOException {
        assertEquals(Collections.singletonList(NAME), Arrays.asList(directory.list()));
        assertArrayEquals(OLD, Files.readAllBytes(old.toPath()));
    }

    static class Progress implements ZipBackup.Progress {
        boolean cancelled;
        @Override public void checkActive() throws IOException {
            if (cancelled) throw new IOException("cancelled");
        }
        @Override public void entry(String name) { }
        @Override public void copied(int bytes) { }
    }

    static class MemoryTarget implements ZipBackup.Target<File> {
        final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        boolean committed, closed;
        @Override public OutputStream open() { return buffer; }
        @Override public InputStream reopen() { return new ByteArrayInputStream(buffer.toByteArray()); }
        @Override public File commit(ZipBackup.Progress progress) {
            committed = true;
            return new File(NAME);
        }
        @Override public void close() { closed = true; }
    }
}
