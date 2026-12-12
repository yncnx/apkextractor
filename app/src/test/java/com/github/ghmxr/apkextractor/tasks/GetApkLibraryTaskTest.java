package com.github.ghmxr.apkextractor.tasks;

import org.junit.Test;

import java.util.Collection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class GetApkLibraryTaskTest {

    private static GetApkLibraryTask.LibraryItemInfo only(GetApkLibraryTask.LibraryInfo info,
                                                         GetApkLibraryTask.LibraryType type) {
        Collection<GetApkLibraryTask.LibraryItemInfo> items = info.libraries.get(type);
        assertEquals(1, items.size());
        return items.iterator().next();
    }

    @Test
    public void matchesOnlyCompleteAbiDirectorySegments() {
        GetApkLibraryTask.LibraryInfo info = new GetApkLibraryTask.LibraryInfo();
        GetApkLibraryTask.addEntry("lib/x86_64/libfoo.so", 10, info);
        GetApkLibraryTask.addEntry("lib/x86/libbar.so", 20, info);
        GetApkLibraryTask.addEntry("lib/armeabi-v7a/libfoo.so", 30, info);
        GetApkLibraryTask.addEntry("lib/armeabi/libfoo.so", 40, info);
        GetApkLibraryTask.addEntry("lib/arm64-v8a/libfoo.so", 50, info);
        GetApkLibraryTask.addEntry("lib/mips64/libfoo.so", 60, info);
        assertEquals(6, info.libraries.size());
        assertEquals("libfoo.so", only(info, GetApkLibraryTask.LibraryType.X86_64).fileName);
        assertEquals(10, only(info, GetApkLibraryTask.LibraryType.X86_64).length);
        assertEquals("libbar.so", only(info, GetApkLibraryTask.LibraryType.X86).fileName);
        assertEquals("libfoo.so", only(info, GetApkLibraryTask.LibraryType.ARM_V7A).fileName);
        assertEquals("libfoo.so", only(info, GetApkLibraryTask.LibraryType.ARM).fileName);
        assertEquals("libfoo.so", only(info, GetApkLibraryTask.LibraryType.ARM64_V8A).fileName);
        assertEquals("libfoo.so", only(info, GetApkLibraryTask.LibraryType.MIPS_64).fileName);
        assertNull(info.libraries.get(GetApkLibraryTask.LibraryType.MIPS));
    }

    @Test
    public void normalizesSeparatorsAndIgnoresOtherEntries() {
        GetApkLibraryTask.LibraryInfo info = new GetApkLibraryTask.LibraryInfo();
        GetApkLibraryTask.addEntry("lib\\arm64-v8a\\lib\\libfoo.so", 7, info);
        GetApkLibraryTask.addEntry("assets/lib/x86/libfoo.so", 8, info);
        GetApkLibraryTask.addEntry("lib/x86/", 0, info);
        GetApkLibraryTask.addEntry("lib/x86", 0, info);
        GetApkLibraryTask.addEntry("classes.dex", 9, info);
        GetApkLibraryTask.addEntry(null, 0, info);
        assertEquals(1, info.libraries.size());
        GetApkLibraryTask.LibraryItemInfo item = only(info, GetApkLibraryTask.LibraryType.ARM64_V8A);
        assertEquals("libfoo.so", item.fileName);
        assertEquals(7, item.length);
    }

    @Test
    public void keepsEveryAbiThatContainsTheSameLibrary() {
        GetApkLibraryTask.LibraryInfo info = new GetApkLibraryTask.LibraryInfo();
        GetApkLibraryTask.addEntry("lib/armeabi-v7a/libfoo.so", 11, info);
        GetApkLibraryTask.addEntry("lib/arm64-v8a/libfoo.so", 12, info);
        assertEquals(2, info.getLibraryTypes("libfoo.so").size());
        assertTrue(info.getAllLibraryNames().contains("libfoo.so"));
        assertEquals(12, info.getLibraryItemSize(GetApkLibraryTask.LibraryType.ARM64_V8A, "libfoo.so"));
        assertEquals(0, info.getLibraryItemSize(GetApkLibraryTask.LibraryType.X86, "libfoo.so"));
    }
}
