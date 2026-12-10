package com.github.ghmxr.apkextractor.net;

import java.io.IOException;
import java.net.SocketTimeoutException;

/** 旧传输实现的本机接收预算；入口仍保持关闭。 */
final class TransferLimits {
    private static final long MIB = 1024L * 1024L;
    static final long MAX_FILE_BYTES = 4 * 1024 * MIB;
    static final long MAX_BATCH_BYTES = 8 * 1024 * MIB;
    static final int MAX_FILES = 64;
    static final long DISK_RESERVE_BYTES = 64 * MIB;
    static final long SPACE_CHECK_INTERVAL = 4 * MIB;
    static final int CONNECT_TIMEOUT_MS = 10_000;
    static final int READ_TIMEOUT_MS = 20_000;
    static final int BATCH_TIMEOUT_MS = 30 * 60 * 1000;

    private TransferLimits() {
    }

    static void checkCount(int count) {
        if (count < 1 || count > MAX_FILES) {
            throw new IllegalArgumentException("Invalid transfer file count");
        }
    }

    static long addFileLength(long alreadyPlanned, long length) {
        if (length < 0 || length > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("File size exceeds the transfer limit");
        }
        if (alreadyPlanned < 0 || length > MAX_BATCH_BYTES - alreadyPlanned) {
            throw new IllegalArgumentException("Batch size exceeds the transfer limit");
        }
        return alreadyPlanned + length;
    }

    static void checkSpace(long available, long remaining) throws IOException {
        if (remaining < 0 || available < DISK_RESERVE_BYTES || remaining > available - DISK_RESERVE_BYTES) {
            throw new IOException("Insufficient space for the transfer and disk reserve");
        }
    }

    static int timeoutWithin(long remainingMs, int maximum) throws SocketTimeoutException {
        if (remainingMs <= 0) throw new SocketTimeoutException("Receive batch timed out");
        return (int) Math.min(remainingMs, maximum);
    }
}
