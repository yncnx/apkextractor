package com.github.ghmxr.apkextractor.utils;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ZipRestorePathTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void preservesPackageAndFileNamesInOldArchives() throws IOException {
        ZipRestorePath path = ZipRestorePath.parse("android\\DATA\\com.Example_1\\Save Files\\存档.BIN");
        File root = temporaryFolder.newFolder();
        assertEquals(ZipRestorePath.Kind.DATA, path.getKind());
        assertEquals("com.Example_1", path.getPackageName());
        assertEquals("存档.BIN", path.getFileName());
        assertEquals(new File(root.getCanonicalFile(), "Android/data/com.Example_1/Save Files/存档.BIN"),
                path.resolveLegacyFile(root));
        assertEquals(0, root.list().length);
    }

    @Test
    public void resolvesObbAndDirectChildrenOfPackageTree() {
        ZipRestorePath path = ZipRestorePath.parse("Android/obb/android/Asset.obb");
        assertEquals(ZipRestorePath.Kind.OBB, path.getKind());
        assertEquals("primary:Android/obb", path.documentId(2));
        assertEquals("primary:Android/obb/android", path.documentId(3));
        assertEquals("primary:Android/obb/android/Asset.obb", path.documentId(path.size()));
    }

    @Test
    public void onlyAcceptsTopLevelApkAndExactRestoreDirectories() {
        ZipRestorePath apk = ZipRestorePath.parse("Sample.APK");
        assertEquals(ZipRestorePath.Kind.APK, apk.getKind());
        assertEquals("Sample.APK", apk.getFileName());
        assertNull(ZipRestorePath.parse("extra/Sample.apk"));
        assertNull(ZipRestorePath.parse("Android/database/com.example/sample.bin"));
        assertNull(ZipRestorePath.parse("Android/media/com.example/sample.bin"));
        assertNull(ZipRestorePath.parse("Android/data/com.example/"));
        assertNull(ZipRestorePath.parse("Android\\data\\com.example\\"));
    }

    @Test
    public void rejectsInvalidComponentsBeforeResolvingAFile() {
        for (String name : new String[]{null, "", " ", ".", "..", "Android//data", "sample\n.apk",
                "Android/data/com.example", "Android/obb/1package/data.bin", "summary:name.txt"}) {
            assertThrows(IllegalArgumentException.class, () -> ZipRestorePath.parse(name));
        }
    }

    @Test
    public void rejectsAnUnavailableOrRelativeStorageRoot() {
        ZipRestorePath path = ZipRestorePath.parse("Android/data/com.example/file.bin");
        assertThrows(IOException.class, () -> path.resolveLegacyFile(new File("")));
        assertThrows(IOException.class,
                () -> path.resolveLegacyFile(new File(temporaryFolder.getRoot(), "not-mounted")));
    }

    @Test
    public void refusesLinksEvenWhenBothFilesAreInTheSamePackage() throws IOException {
        File root = temporaryFolder.newFolder();
        ZipRestorePath path = ZipRestorePath.parse("Android/data/com.example/file.bin");
        File target = path.resolveLegacyFile(root);
        assertTrue(target.getParentFile().mkdirs());
        Path original = new File(target.getParentFile(), "original.bin").toPath();
        Files.write(original, new byte[]{1, 2});
        Files.createSymbolicLink(target.toPath(), original.getFileName());
        assertThrows(IOException.class, () -> path.resolveLegacyFile(root, file -> Files.isSymbolicLink(file.toPath())));
        assertArrayEquals(new byte[]{1, 2}, Files.readAllBytes(original));
    }

    @Test
    public void allowsStorageRootAliasButRejectsLinkedSubdirectory() throws IOException {
        File realRoot = temporaryFolder.newFolder("volume");
        Path alias = new File(temporaryFolder.getRoot(), "storage").toPath();
        Files.createSymbolicLink(alias, realRoot.toPath().getFileName());
        ZipRestorePath path = ZipRestorePath.parse("Android/data/com.example/Save/file.bin");
        File target = path.resolveLegacyFile(alias.toFile());
        assertEquals(new File(realRoot.getCanonicalFile(), "Android/data/com.example/Save/file.bin"), target);
        File sibling = new File(target.getParentFile().getParentFile(), "Other");
        assertTrue(sibling.mkdirs());
        Files.createSymbolicLink(target.getParentFile().toPath(), sibling.toPath().getFileName());
        assertThrows(IOException.class, () -> path.resolveLegacyFile(alias.toFile(), file -> Files.isSymbolicLink(file.toPath())));
        assertEquals(0, sibling.list().length);
    }

    @Test
    public void commitsFromSameDirectoryOnlyAndDoesNotModifyAnUnrelatedFile() throws IOException {
        File root = temporaryFolder.newFolder();
        ZipRestorePath path = ZipRestorePath.parse("Android/obb/com.example/Assets.obb");
        File target = path.resolveLegacyFile(root);
        assertTrue(target.getParentFile().mkdirs());
        File unrelated = temporaryFolder.newFile();
        byte[] previous = {1, 2};
        Files.write(unrelated.toPath(), previous);
        Files.write(target.toPath(), previous);
        assertThrows(IOException.class, () -> path.commitLegacyFile(root, unrelated.getCanonicalFile()));
        assertArrayEquals(previous, Files.readAllBytes(target.toPath()));
        File staged = File.createTempFile(".restore-", ".part", target.getParentFile());
        byte[] restored = {3, 4, 5};
        Files.write(staged.toPath(), restored);
        path.commitLegacyFile(root, staged);
        assertArrayEquals(restored, Files.readAllBytes(target.toPath()));
        assertArrayEquals(previous, Files.readAllBytes(unrelated.toPath()));
        assertFalse(staged.exists());
    }

    @Test
    public void preparesParentsAndCommitsANewFileInThePackage() throws IOException {
        File root = temporaryFolder.newFolder();
        ZipRestorePath path = ZipRestorePath.parse("Android/data/com.example/Save/New.dat");
        File target = path.resolveLegacyFile(root);
        assertFalse(target.getParentFile().exists());
        assertEquals(target, path.prepareLegacyFile(root));
        assertTrue(target.getParentFile().isDirectory());
        assertFalse(target.exists());
        File staged = File.createTempFile(".restore-", ".part", target.getParentFile());
        byte[] restored = {7, 8};
        Files.write(staged.toPath(), restored);
        path.commitLegacyFile(root, staged);
        assertArrayEquals(restored, Files.readAllBytes(target.toPath()));
        assertFalse(staged.exists());
    }

    @Test
    public void bothArchiveReadersAgreeOnSupportedFilesAndSizes() throws IOException {
        File file = temporaryFolder.newFile("backup.zip");
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            String[] names = {"Android/data/com.Example/存档.dat", "Android/obb/com.Example/Main.obb",
                    "Sample.apk", "notes/About.txt"};
            for (int i = 0; i < names.length; i++) {
                output.putNextEntry(new ZipEntry(names[i]));
                output.write(new byte[i + 1]);
                output.closeEntry();
            }
        }
        ZipFileUtil.ZipFileInfo indexed = ZipFileUtil.getZipFileInfoOfZipFile(new ZipFile(file));
        ZipFileUtil.ZipFileInfo streamed = ZipFileUtil.getZipFileInfoOfZipInputStream(Files.newInputStream(file.toPath()));
        for (ZipFileUtil.ZipFileInfo info : Arrays.asList(indexed, streamed)) {
            assertEquals(3, info.getEntries().size());
            assertEquals(1, info.getDataSize());
            assertEquals(2, info.getObbSize());
            assertEquals(3, info.getApkSize());
            assertEquals(Arrays.asList("com.Example"), info.getResolvedPackageNames());
        }
    }

    @Test
    public void refusesUnsupportedDocumentNamesBeforeCreatingAnyTargets() throws IOException {
        ZipRestorePath.parse("Android/data/com.Example/Save Files/存档.dat").checkDocumentNames();
        ZipRestorePath incompatible = ZipRestorePath.parse("Android/data/com.Example/Draft?/Save.dat");
        assertThrows(IOException.class, incompatible::checkDocumentNames);
        StringBuilder longName = new StringBuilder("Android/data/com.Example/");
        for (int i = 0; i < 86; i++) longName.append('档');
        ZipRestorePath tooLong = ZipRestorePath.parse(longName.toString());
        assertThrows(IOException.class, tooLong::checkDocumentNames);
    }

    @Test
    public void requiresExactDocumentTreeAndChildIdentity() throws IOException {
        ZipRestorePath path = ZipRestorePath.parse("Android/data/com.Example/Save.dat");
        String tree = path.documentId(3);
        String doc = path.documentId(4);
        String provider = "com.android.externalstorage.documents";
        ZipRestorePath.checkDocumentLocation(provider, tree, doc, tree, doc);
        assertThrows(IOException.class, () -> ZipRestorePath.checkDocumentLocation("other.provider", tree, doc, tree, doc));
        assertThrows(IOException.class,
                () -> ZipRestorePath.checkDocumentLocation(provider, path.documentId(2), doc, tree, doc));
        assertThrows(IOException.class,
                () -> ZipRestorePath.checkDocumentLocation(provider, tree, tree + "/Other.dat", tree, doc));
    }
}
