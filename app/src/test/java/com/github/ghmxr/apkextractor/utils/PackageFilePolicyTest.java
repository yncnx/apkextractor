package com.github.ghmxr.apkextractor.utils;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PackageFilePolicyTest {
    @Test public void onlyRecognizesPackageAndBackupExtensions() {
        assertEquals(PackageFilePolicy.APK, PackageFilePolicy.packageType("Demo.APK", "bak"));
        assertEquals(PackageFilePolicy.ZIP, PackageFilePolicy.packageType("备份.xApK", "bak"));
        assertEquals(PackageFilePolicy.ZIP, PackageFilePolicy.packageType("备份.BAK", "bak"));
        assertNull(PackageFilePolicy.packageType("notes.txt", "bak"));
        assertNull(PackageFilePolicy.packageType("backup.zip.txt", "bak"));
        assertNull(PackageFilePolicy.packageType(null, "bak"));
    }

    @Test public void doesNotConfuseApkAndArchiveMimeTypes() {
        assertTrue(PackageFilePolicy.acceptsMime(PackageFilePolicy.APK, PackageFilePolicy.APK));
        assertTrue(PackageFilePolicy.acceptsMime(PackageFilePolicy.ZIP, PackageFilePolicy.BINARY));
        assertTrue(PackageFilePolicy.acceptsMime(PackageFilePolicy.ZIP, PackageFilePolicy.ZIP_COMPAT));
        assertFalse(PackageFilePolicy.acceptsMime(PackageFilePolicy.APK, PackageFilePolicy.ZIP));
        assertFalse(PackageFilePolicy.acceptsMime(PackageFilePolicy.ZIP, "text/plain"));
        assertFalse(PackageFilePolicy.acceptsMime(null, PackageFilePolicy.BINARY));
    }

    @Test public void incomingContentNeedsARealReadGrant() {
        String app = "app.FileProvider";
        assertTrue(PackageFilePolicy.acceptsIncoming("content", "documents", app, true, true));
        assertFalse(PackageFilePolicy.acceptsIncoming("content", "documents", app, true, false));
        assertFalse(PackageFilePolicy.acceptsIncoming("content", "documents", app, false, true));
        assertFalse(PackageFilePolicy.acceptsIncoming("file", "documents", app, true, true));
        assertFalse(PackageFilePolicy.acceptsIncoming("content", "", app, true, true));
        assertFalse(PackageFilePolicy.acceptsIncoming("content", app, app, true, true));
        assertFalse(PackageFilePolicy.acceptsIncoming("content", "0@" + app, app, true, true));
    }

    @Test public void verifiesArchiveHeaderAndRejectsOrdinaryText() throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (ZipOutputStream archive = new ZipOutputStream(raw)) {
            archive.putNextEntry(new ZipEntry("backup.txt"));
            archive.write(42);
            archive.closeEntry();
        }
        assertTrue(PackageFilePolicy.hasArchiveHeader(new ByteArrayInputStream(raw.toByteArray())));
        assertFalse(PackageFilePolicy.hasArchiveHeader(new ByteArrayInputStream(new byte[]{'t', 'e', 'x', 't'})));
    }

    @Test public void keepsMimeSpecificUntilFormatsAreMixed() {
        assertEquals(PackageFilePolicy.APK, PackageFilePolicy.commonMime(null, PackageFilePolicy.APK));
        assertEquals(PackageFilePolicy.ZIP, PackageFilePolicy.commonMime(PackageFilePolicy.ZIP, PackageFilePolicy.ZIP));
        assertEquals("application/*", PackageFilePolicy.commonMime(PackageFilePolicy.APK, PackageFilePolicy.ZIP));
        assertEquals("application/*", PackageFilePolicy.commonMime("application/*", PackageFilePolicy.ZIP));
    }

    @Test public void unknownLengthsAreNotZeroLength() {
        assertEquals(-1L, PackageFilePolicy.knownLength(null));
        assertEquals(-1L, PackageFilePolicy.knownLength("unknown"));
        assertEquals(-1L, PackageFilePolicy.knownLength("-2"));
        assertEquals(0L, PackageFilePolicy.knownLength("0"));
        assertEquals(4294967296L, PackageFilePolicy.knownLength("4294967296"));
    }
}
