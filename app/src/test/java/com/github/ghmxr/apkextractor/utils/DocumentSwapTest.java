package com.github.ghmxr.apkextractor.utils;

import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class DocumentSwapTest {
    private static final byte[] OLD = {1, 2};
    private static final byte[] NEW = {3, 4, 5};
    private static final String NAME = "save.dat";
    private static final String BACKUP = ".apkkit-previous-1.bak";
    private static final String PENDING = ".apkkit-restore-1.part";

    private final Map<String, Document> folder = new LinkedHashMap<>();

    private final class Document implements RestorableDocument {
        String name;
        final byte[] content;
        boolean refuseRename;
        boolean refuseDelete;
        int allowedRenames = Integer.MAX_VALUE;

        Document(String name, byte[] content) {
            this.name = name;
            this.content = content;
        }

        @Override public boolean renameTo(String displayName) {
            if (refuseRename || allowedRenames-- <= 0) return false;
            folder.remove(name);
            name = displayName;
            folder.put(name, this);
            return true;
        }

        @Override public boolean delete() {
            if (refuseDelete) return false;
            return folder.remove(name) != null;
        }
    }

    @Before public void resetFolder() {
        folder.clear();
    }

    @Test public void publishesWhenTheTargetDoesNotExist() throws IOException {
        Document pending = new Document(PENDING, NEW);
        folder.put(PENDING, pending);
        assertNull(DocumentSwap.publish(pending, null, NAME, BACKUP));
        assertEquals(1, folder.size());
        assertArrayEquals(NEW, folder.get(NAME).content);
    }

    @Test public void replacesTheExistingDocumentAndRemovesTheOldCopy() throws IOException {
        Document existing = new Document(NAME, OLD);
        Document pending = new Document(PENDING, NEW);
        folder.put(NAME, existing);
        folder.put(PENDING, pending);
        assertNull(DocumentSwap.publish(pending, existing, NAME, BACKUP));
        assertEquals(1, folder.size());
        assertArrayEquals(NEW, folder.get(NAME).content);
        assertEquals(NAME, pending.name);
    }

    @Test public void keepsTheExistingDocumentWhenItCannotBeSetAside() {
        Document existing = new Document(NAME, OLD);
        existing.refuseRename = true;
        Document pending = new Document(PENDING, NEW);
        folder.put(NAME, existing);
        folder.put(PENDING, pending);
        assertThrows(IOException.class, () -> DocumentSwap.publish(pending, existing, NAME, BACKUP));
        assertEquals(2, folder.size());
        assertArrayEquals(OLD, folder.get(NAME).content);
        assertEquals(PENDING, pending.name);
    }

    @Test public void restoresTheExistingDocumentWhenTheNewOneCannotBePublished() {
        Document existing = new Document(NAME, OLD);
        Document pending = new Document(PENDING, NEW);
        pending.refuseRename = true;
        folder.put(NAME, existing);
        folder.put(PENDING, pending);
        assertThrows(IOException.class, () -> DocumentSwap.publish(pending, existing, NAME, BACKUP));
        assertEquals(2, folder.size());
        assertArrayEquals(OLD, folder.get(NAME).content);
        assertEquals(NAME, existing.name);
    }

    @Test public void keepsTheSetAsideCopyWhenRollbackAlsoFails() {
        Document existing = new Document(NAME, OLD);
        // 移开旧件成功，回滚改名失败。
        existing.allowedRenames = 1;
        Document pending = new Document(PENDING, NEW);
        pending.refuseRename = true;
        folder.put(NAME, existing);
        folder.put(PENDING, pending);
        IOException failure = assertThrows(IOException.class,
                () -> DocumentSwap.publish(pending, existing, NAME, BACKUP));
        assertTrue(failure.getMessage().contains(BACKUP));
        assertEquals(2, folder.size());
        assertArrayEquals(OLD, folder.get(BACKUP).content);
        assertFalse(folder.containsKey(NAME));
    }

    @Test public void reportsTheOldCopyThatCouldNotBeDeleted() throws IOException {
        Document existing = new Document(NAME, OLD);
        existing.refuseDelete = true;
        Document pending = new Document(PENDING, NEW);
        folder.put(NAME, existing);
        folder.put(PENDING, pending);
        assertEquals(BACKUP, DocumentSwap.publish(pending, existing, NAME, BACKUP));
        assertEquals(2, folder.size());
        assertArrayEquals(NEW, folder.get(NAME).content);
        assertArrayEquals(OLD, folder.get(BACKUP).content);
    }

    @Test public void refusesInvalidSwapsWithoutTouchingDocuments() {
        Document pending = new Document(PENDING, NEW);
        folder.put(PENDING, pending);
        assertThrows(IOException.class, () -> DocumentSwap.publish(null, null, NAME, BACKUP));
        assertThrows(IOException.class, () -> DocumentSwap.publish(pending, null, null, BACKUP));
        assertThrows(IOException.class, () -> DocumentSwap.publish(pending, null, NAME, NAME));
        assertEquals(1, folder.size());
        assertEquals(PENDING, pending.name);
    }
}
