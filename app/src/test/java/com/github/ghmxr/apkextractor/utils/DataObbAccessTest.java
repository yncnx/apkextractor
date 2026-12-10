package com.github.ghmxr.apkextractor.utils;

import org.junit.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class DataObbAccessTest {
    private static final String AUTHORITY = "com.android.externalstorage.documents";
    private static final String DATA = "primary:Android/data/com.Example";

    @Test public void usesSharedRootsThroughApi32AndExactPackageTreesFrom33() {
        assertEquals("primary:Android/data", DataObbAccess.treeId(true, "com.Example", 32));
        assertEquals(DATA, DataObbAccess.treeId(true, "com.Example", 33));
        assertEquals("primary:Android/obb/com.Example", DataObbAccess.treeId(false, "com.Example", 36));
    }

    @Test public void requiresTheExpectedSchemeAuthorityAndExactTree() {
        assertTrue(DataObbAccess.matchesTree("content", AUTHORITY, Arrays.asList("tree", DATA), DATA));
        assertFalse(DataObbAccess.matchesTree("file", AUTHORITY, Arrays.asList("tree", DATA), DATA));
        assertFalse(DataObbAccess.matchesTree("content", "other.example.documents", Arrays.asList("tree", DATA), DATA));
        assertFalse(DataObbAccess.matchesTree("content", AUTHORITY, Arrays.asList("tree", "primary:Android/data"), DATA));
        assertFalse(DataObbAccess.matchesTree("content", AUTHORITY, Arrays.asList("tree", "primary:Android/obb/com.Example"), DATA));
        assertFalse(DataObbAccess.matchesTree("content", AUTHORITY, Arrays.asList("tree", "volume:Android/data/com.Example"), DATA));
        assertFalse(DataObbAccess.matchesTree("content", AUTHORITY, Arrays.asList("tree", "primary:Android/data/com.example"), DATA));
        assertFalse(DataObbAccess.matchesTree("content", AUTHORITY, Arrays.asList("tree", DATA, "document", DATA), DATA));
    }

    @Test public void persistsOnlyRequiredOfferedModes() {
        assertEquals(0, DataObbAccess.modesToPersist(0, false));
        assertEquals(1, DataObbAccess.modesToPersist(1, false));
        assertEquals(1, DataObbAccess.modesToPersist(3 | 64 | 128, false));
        assertEquals(0, DataObbAccess.modesToPersist(1, true));
        assertEquals(0, DataObbAccess.modesToPersist(2, true));
        assertEquals(3, DataObbAccess.modesToPersist(3 | 64 | 128, true));
    }

    @Test public void plansOnlySelectedKindsAndDeduplicatesTrees() throws IOException {
        Set<String> trees = new LinkedHashSet<>();
        ZipRestorePath data = ZipRestorePath.parse("Android/data/com.Example/save.dat");
        ZipRestorePath obb = ZipRestorePath.parse("Android/obb/com.Other/asset.obb");
        ZipRestorePath apk = ZipRestorePath.parse("base.apk");
        DataObbAccess.addRestoreTrees(trees, Arrays.asList(apk, data, obb, data), false, false, 36);
        assertTrue(trees.isEmpty());
        DataObbAccess.addRestoreTrees(trees, Arrays.asList(apk, data, obb, data), true, false, 36);
        assertEquals(Collections.singleton(DATA), trees);
        DataObbAccess.addRestoreTrees(trees, Arrays.asList(apk, data, obb), false, true, 36);
        assertEquals(new LinkedHashSet<>(Arrays.asList(DATA, "primary:Android/obb/com.Other")), trees);
    }

    @Test public void refusesASelectionThatCouldNotBeVerified() {
        Set<String> trees = new LinkedHashSet<>();
        ZipRestorePath data = ZipRestorePath.parse("Android/data/com.Example/save.dat");
        assertThrows(IOException.class, () -> DataObbAccess.addRestoreTrees(trees, Collections.singletonList(data), true, true, 36));
        assertTrue(trees.isEmpty());
    }
}
