package com.github.ghmxr.apkextractor.net;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ReceiveDestinationTest {
    private static final byte[] PAYLOAD = {1, 2, 3};

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void acceptsNormalDisplayNames() {
        ReceiveDestination.checkDisplayName("模型资料.zip");
        ReceiveDestination.checkDisplayName("report 2026.txt");
    }

    @Test
    public void rejectsNamesThatAreNotSingleFileComponents() {
        for (String name : new String[]{null, "", " ", ".", "..", "docs/report.txt",
                "docs\\report.txt", "report:notes.txt", "line\nbreak.txt"}) {
            assertThrows(IllegalArgumentException.class, () -> ReceiveDestination.checkDisplayName(name));
        }
    }

    @Test
    public void allocatesDistinctLocalNames() throws IOException {
        File directory = temporaryFolder.newFolder();
        try (ReceiveDestination first = new ReceiveDestination(directory);
             ReceiveDestination second = new ReceiveDestination(directory)) {
            assertTrue(first.getSavedName().matches("received-[0-9a-f-]{36}\\.bin"));
            assertNotEquals(first.getSavedName(), second.getSavedName());
        }
        assertEquals(0, directory.list().length);
    }

    @Test
    public void keepsOutputInSelectedDirectoryAndPublishesOnlyOnCommit() throws IOException {
        File directory = new File(temporaryFolder.getRoot(), "selected");
        File finalFile;
        try (ReceiveDestination target = new ReceiveDestination(directory)) {
            finalFile = new File(directory, target.getSavedName());
            try (OutputStream stream = target.open()) {
                stream.write(PAYLOAD);
            }
            assertFalse(finalFile.exists());
            File staging = directory.listFiles()[0];
            assertEquals(directory.getCanonicalFile(), staging.getCanonicalFile().getParentFile());
            assertTrue(staging.getName().endsWith(".part"));
            target.commit();
        }
        assertArrayEquals(PAYLOAD, Files.readAllBytes(finalFile.toPath()));
        assertEquals(1, directory.list().length);
    }

    @Test
    public void abortDiscardsUncommittedContents() throws IOException {
        File directory = temporaryFolder.newFolder();
        try (ReceiveDestination target = new ReceiveDestination(directory);
             OutputStream stream = target.open()) {
            stream.write(PAYLOAD);
        }
        assertEquals(0, directory.list().length);
    }

    @Test
    public void refusesCommitRatherThanOverwriteExistingFile() throws IOException {
        File directory = temporaryFolder.newFolder();
        File existing;
        byte[] original = {4, 5, 6};
        try (ReceiveDestination target = new ReceiveDestination(directory)) {
            existing = new File(directory, target.getSavedName());
            Files.write(existing.toPath(), original);
            try (OutputStream stream = target.open()) {
                stream.write(PAYLOAD);
            }
            assertThrows(IOException.class, target::commit);
        }
        assertArrayEquals(original, Files.readAllBytes(existing.toPath()));
        assertEquals(1, directory.list().length);
    }
}
