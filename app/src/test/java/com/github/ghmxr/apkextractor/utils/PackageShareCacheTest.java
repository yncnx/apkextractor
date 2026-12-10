package com.github.ghmxr.apkextractor.utils;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class PackageShareCacheTest {
    private static final byte[] DATA = {1, 2, 3};
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void keepsOriginalAndSharesOnlyItsOwnCacheCopy() throws IOException {
        File original = temporary.newFile("source.apk");
        Files.write(original.toPath(), DATA);
        File cache = temporary.newFolder();
        PackageShareCache batch = new PackageShareCache(cache);
        File copy = batch.copy(original, "备份.apk");
        assertEquals(new File(cache, PackageShareCache.DIRECTORY).getCanonicalFile(), copy.getParentFile().getParentFile());
        assertArrayEquals(DATA, Files.readAllBytes(copy.toPath()));
        batch.discard();
        assertFalse(copy.exists());
        assertArrayEquals(DATA, Files.readAllBytes(original.toPath()));
    }

    @Test public void duplicateNamesDoNotOverwritePreparedFiles() throws IOException {
        PackageShareCache cache = new PackageShareCache(temporary.newFolder());
        File first = cache.copy(new ByteArrayInputStream(DATA), "backup.zip", DATA.length);
        File second = cache.copy(new ByteArrayInputStream(new byte[]{2}), "backup.zip", -1);
        assertEquals("backup (1).zip", second.getName());
        assertArrayEquals(DATA, Files.readAllBytes(first.toPath()));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(second.toPath()));
    }

    @Test public void failedReadRemovesOnlyTheIncompleteCopy() throws IOException {
        PackageShareCache cache = new PackageShareCache(temporary.newFolder());
        File ready = cache.copy(new ByteArrayInputStream(DATA), "ready.zip", -1);
        InputStream unavailable = new InputStream() {
            @Override public int read() throws IOException { throw new IOException("Source unavailable"); }
        };
        assertThrows(IOException.class, () -> cache.copy(unavailable, "unavailable.zip", -1));
        assertArrayEquals(new String[]{"ready.zip"}, ready.getParentFile().list());
    }

    @Test public void requiresExactLengthWhenTheProviderSuppliesIt() throws IOException {
        PackageShareCache cache = new PackageShareCache(temporary.newFolder());
        File ready = cache.copy(new ByteArrayInputStream(DATA), "ready.zip", DATA.length);
        assertThrows(IOException.class, () -> cache.copy(new ByteArrayInputStream(DATA), "short.zip", 4));
        assertThrows(IOException.class, () -> cache.copy(new ByteArrayInputStream(DATA), "long.zip", 2));
        assertArrayEquals(new String[]{"ready.zip"}, ready.getParentFile().list());
    }

    @Test public void skipsUnrelatedAndStillFreshCacheEntries() throws IOException {
        File parent = temporary.newFolder();
        File old = new PackageShareCache(parent).copy(new ByteArrayInputStream(DATA), "old.zip", -1);
        File active = new PackageShareCache(parent).copy(new ByteArrayInputStream(DATA), "active.zip", -1);
        File root = active.getParentFile().getParentFile();
        File unrelated = new File(root, "other-cache");
        assertTrue(unrelated.mkdir());
        long now = System.currentTimeMillis();
        assertTrue(old.getParentFile().setLastModified(now - 48 * 60 * 60 * 1000L));
        assertTrue(unrelated.setLastModified(now - 48 * 60 * 60 * 1000L));
        PackageShareCache.prune(root, now);
        assertFalse(old.exists());
        assertTrue(active.isFile());
        assertTrue(unrelated.isDirectory());
    }
}
