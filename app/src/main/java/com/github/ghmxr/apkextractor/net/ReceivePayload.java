package com.github.ghmxr.apkextractor.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** 校验接收长度，并在提交前对暂存内容复读核验。 */
final class ReceivePayload {
    interface Checkpoint {
        void check(long processed) throws IOException;
    }

    interface Progress {
        void onWrite(int length);
    }

    private ReceivePayload() {
    }

    static byte[] copy(InputStream input, OutputStream output, long length,
                       Checkpoint checkpoint, Progress progress) throws IOException {
        return readExact(input, output, length, checkpoint, progress);
    }

    static void verify(InputStream staged, long length, byte[] expected, Checkpoint checkpoint) throws IOException {
        byte[] actual = readExact(staged, null, length, checkpoint, null);
        // 旧协议没有对端摘要。这里核验实际暂存内容，不提供通信身份认证。
        if (!MessageDigest.isEqual(expected, actual)) throw new IOException("Received file digest mismatch");
    }

    private static byte[] readExact(InputStream input, OutputStream output, long length,
                                    Checkpoint checkpoint, Progress progress) throws IOException {
        TransferLimits.addFileLength(0, length);
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 is unavailable", e);
        }
        byte[] buffer = new byte[32 * 1024];
        long processed = 0;
        while (true) {
            checkpoint.check(processed);
            long remaining = length - processed;
            int count = input.read(buffer, 0, (int) Math.min(buffer.length, remaining + 1));
            if (count == -1) break;
            checkpoint.check(processed);
            if (count <= 0 || count > remaining) throw new IOException("Unexpected received file length");
            if (output != null) output.write(buffer, 0, count);
            digest.update(buffer, 0, count);
            processed += count;
            if (progress != null) progress.onWrite(count);
        }
        if (processed != length) throw new IOException("Received file ended before its declared length");
        checkpoint.check(processed);
        return digest.digest();
    }
}
