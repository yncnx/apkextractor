package com.github.ghmxr.apkextractor.net;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

public class ReceiveLimitsTest {
    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();

    private static final byte[] DATA = {1, 2, 3};
    private static final ReceivePayload.Checkpoint ACTIVE = processed -> { };
    private static final ReceivePayload.Progress NO_PROGRESS = count -> { };

    @Test
    public void limitsFileCountAndSizesBeforeAcceptingABatch() {
        TransferLimits.checkCount(1);
        TransferLimits.checkCount(TransferLimits.MAX_FILES);
        assertThrows(IllegalArgumentException.class, () -> TransferLimits.checkCount(0));
        assertThrows(IllegalArgumentException.class, () -> TransferLimits.checkCount(TransferLimits.MAX_FILES + 1));
        long fullBatch = TransferLimits.addFileLength(TransferLimits.MAX_FILE_BYTES, TransferLimits.MAX_FILE_BYTES);
        assertEquals(TransferLimits.MAX_BATCH_BYTES, fullBatch);
        assertThrows(IllegalArgumentException.class, () -> TransferLimits.addFileLength(fullBatch, 1));
        assertThrows(IllegalArgumentException.class, () -> TransferLimits.addFileLength(Long.MAX_VALUE, 1));
        assertThrows(IllegalArgumentException.class, () -> TransferLimits.addFileLength(0, Long.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> TransferLimits.addFileLength(0, -1));
    }

    @Test
    public void reservesDiskSpaceEvenForEmptyFiles() throws IOException {
        long reserve = TransferLimits.DISK_RESERVE_BYTES;
        TransferLimits.checkSpace(reserve, 0);
        TransferLimits.checkSpace(reserve + 3, 3);
        assertThrows(IOException.class, () -> TransferLimits.checkSpace(reserve - 1, 0));
        assertThrows(IOException.class, () -> TransferLimits.checkSpace(reserve + 2, 3));
        assertThrows(IOException.class, () -> TransferLimits.checkSpace(0, 0));
    }

    @Test
    public void boundsSocketWaitByRemainingBatchTime() throws IOException {
        assertEquals(20_000, TransferLimits.timeoutWithin(30_000, 20_000));
        assertEquals(3, TransferLimits.timeoutWithin(3, 20_000));
        assertThrows(SocketTimeoutException.class, () -> TransferLimits.timeoutWithin(0, 20_000));
    }

    @Test
    public void permitsAnEmptyFileWithMatchingDigest() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] digest = ReceivePayload.copy(input(new byte[0]), output, 0, ACTIVE, NO_PROGRESS);
        assertEquals(0, output.size());
        assertEquals(32, digest.length);
        ReceivePayload.verify(input(new byte[0]), 0, digest, ACTIVE);
    }

    @Test
    public void publishesOnlyAfterMatchingLengthAndDigest() throws IOException {
        File folder = temporary.newFolder();
        File finalFile;
        try (ReceiveDestination target = new ReceiveDestination(folder)) {
            finalFile = new File(folder, target.getSavedName());
            byte[] digest;
            try (OutputStream output = target.open()) {
                digest = ReceivePayload.copy(input(DATA), output, DATA.length, ACTIVE, NO_PROGRESS);
            }
            try (InputStream staged = target.openForVerification()) {
                ReceivePayload.verify(staged, DATA.length, digest, ACTIVE);
            }
            assertFalse(finalFile.exists());
            target.commit();
        }
        assertArrayEquals(DATA, Files.readAllBytes(finalFile.toPath()));
        assertEquals(1, folder.list().length);
    }

    @Test
    public void rejectsShortAndExtraInput() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertThrows(IOException.class, () -> ReceivePayload.copy(input(DATA), output, 4, ACTIVE, NO_PROGRESS));
        output.reset();
        assertThrows(IOException.class, () -> ReceivePayload.copy(input(DATA), output, 2, ACTIVE, NO_PROGRESS));
        assertEquals(0, output.size());
    }

    @Test
    public void rejectsChangedStagedBytesEvenAtTheSameLength() throws IOException {
        byte[] digest = ReceivePayload.copy(input(DATA), new ByteArrayOutputStream(), DATA.length, ACTIVE, NO_PROGRESS);
        assertThrows(IOException.class, () -> ReceivePayload.verify(input(new byte[]{3, 2, 1}), DATA.length, digest, ACTIVE));
    }

    @Test
    public void cancellationClosesAndDiscardsTheTemporaryFile() throws IOException {
        File folder = temporary.newFolder();
        assertThrows(IOException.class, () -> {
            try (ReceiveDestination target = new ReceiveDestination(folder); OutputStream output = target.open()) {
                ReceivePayload.copy(input(DATA), output, DATA.length, processed -> {
                    if (processed > 0) throw new IOException("Cancelled");
                }, NO_PROGRESS);
            }
        });
        assertEquals(0, folder.list().length);
    }

    @Test
    public void readTimeoutDiscardsPartialOutput() throws IOException {
        File folder = temporary.newFolder();
        InputStream stalled = new InputStream() {
            private boolean started;

            @Override
            public int read() throws IOException {
                if (started) throw new SocketTimeoutException("Read timed out");
                started = true;
                return 1;
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                bytes[offset] = (byte) read();
                return 1;
            }
        };
        assertThrows(SocketTimeoutException.class, () -> {
            try (ReceiveDestination target = new ReceiveDestination(folder); OutputStream output = target.open()) {
                ReceivePayload.copy(stalled, output, 2, ACTIVE, NO_PROGRESS);
            }
        });
        assertEquals(0, folder.list().length);
    }

    @Test
    public void failedSpaceCheckLeavesNoPublishedFile() throws IOException {
        File folder = temporary.newFolder();
        assertThrows(IOException.class, () -> {
            try (ReceiveDestination target = new ReceiveDestination(folder); OutputStream output = target.open()) {
                ReceivePayload.copy(input(DATA), output, DATA.length,
                        processed -> TransferLimits.checkSpace(0, DATA.length - processed), NO_PROGRESS);
            }
        });
        assertEquals(0, folder.list().length);
    }

    private static InputStream input(byte[] bytes) {
        return new ByteArrayInputStream(bytes);
    }
}
