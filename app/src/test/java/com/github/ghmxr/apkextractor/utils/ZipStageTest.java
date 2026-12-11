package com.github.ghmxr.apkextractor.utils;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ZipStageTest {
    @Rule
    public TemporaryFolder temporary = new TemporaryFolder();

    private static final ZipFileUtil.Cancellation ACTIVE = () -> false;

    private File directory() throws IOException {
        return temporary.newFolder("zip-stage");
    }

    private static InputStream slow(byte[] content, AtomicInteger reads) {
        return new ByteArrayInputStream(content) {
            @Override
            public synchronized int read(byte[] bytes, int offset, int length) {
                reads.incrementAndGet();
                return super.read(bytes, offset, length);
            }
        };
    }

    @Test
    public void stagesTheWholeStreamOnceAndKeepsEveryByte() throws IOException {
        byte[] content = new byte[200_000];
        for (int i = 0; i < content.length; i++) content[i] = (byte) (i * 31);
        AtomicInteger reads = new AtomicInteger();
        File dir = directory();
        File staged = ZipStage.stage(slow(content, reads), content.length, dir, "a.zip", 1L << 40, ACTIVE, ZipStage.MAX_BYTES);
        assertEquals(content.length, staged.length());
        assertArrayEquals(content, Files.readAllBytes(staged.toPath()));
        assertEquals(1, dir.list().length);
    }

    @Test
    public void cancellationDeletesThePartialCopy() throws IOException {
        File dir = directory();
        AtomicInteger reads = new AtomicInteger();
        ZipFileUtil.Cancellation cancelAfterFirstChunk = () -> reads.get() > 0;
        assertThrows(InterruptedIOException.class, () -> ZipStage.stage(slow(new byte[200_000], reads), 200_000, dir,
                "a.zip", 1L << 40, cancelAfterFirstChunk, ZipStage.MAX_BYTES));
        assertEquals(0, dir.list().length);
    }

    @Test
    public void refusesArchivesOverTheLimitOrWithoutFreeSpace() throws IOException {
        File dir = directory();
        assertNull(ZipStage.stage(new ByteArrayInputStream(new byte[64]), 64, dir, "a.zip", 1L << 40, ACTIVE, 32));
        assertNull(ZipStage.stage(new ByteArrayInputStream(new byte[64]), 64, dir, "b.zip", ZipStage.RESERVE_BYTES, ACTIVE, ZipStage.MAX_BYTES));
        assertNull(ZipStage.stage(new ByteArrayInputStream(new byte[64]), 64, dir, "c.zip", 1L << 40, ACTIVE, 32));
        assertEquals(0, dir.list().length);
    }

    @Test
    public void detectsASourceThatChangedLength() throws IOException {
        File dir = directory();
        assertThrows(IOException.class, () -> ZipStage.stage(new ByteArrayInputStream(new byte[10]), 20, dir,
                "a.zip", 1L << 40, ACTIVE, ZipStage.MAX_BYTES));
        assertEquals(0, dir.list().length);
    }

    @Test
    public void prunesOnlyStaleCopiesAndDiscardsOnlyFilesInsideTheDirectory() throws IOException {
        File dir = directory();
        File fresh = new File(dir, "fresh.zip");
        File stale = new File(dir, "stale.zip");
        File outside = temporary.newFile("outside.zip");
        Files.write(fresh.toPath(), new byte[]{1});
        Files.write(stale.toPath(), new byte[]{2});
        Files.write(outside.toPath(), new byte[]{3});
        long now = System.currentTimeMillis();
        assertTrue(stale.setLastModified(now - ZipStage.STALE_MILLIS - 1000));
        ZipStage.prune(dir, now);
        assertTrue(fresh.exists());
        assertFalse(stale.exists());
        assertFalse(ZipStage.discard(outside, dir));
        assertTrue(outside.exists());
        assertTrue(ZipStage.discard(fresh, dir));
        assertFalse(fresh.exists());
    }
}
