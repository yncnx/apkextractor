package com.github.ghmxr.apkextractor.net;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStatVfs;
import android.text.format.Formatter;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.documentfile.provider.DocumentFile;

import com.github.ghmxr.apkextractor.Constants;
import com.github.ghmxr.apkextractor.Global;
import com.github.ghmxr.apkextractor.R;
import com.github.ghmxr.apkextractor.items.IpMessage;
import com.github.ghmxr.apkextractor.utils.EnvironmentUtil;
import com.github.ghmxr.apkextractor.utils.OutputUtil;
import com.github.ghmxr.apkextractor.utils.SPUtil;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

public class NetReceiveTask implements UdpThread.UdpThreadCallback {

    private final Context context;
    private final UdpThread udpThread;
    private final String deviceName;

    private String senderIp = null;
    private int port = 0;
    private final ArrayList<ReceiveFileItem> receiveFileItems = new ArrayList<>();

    private final NetReceiveTaskCallback callback;

    private NetTcpFileReceiveTask netTcpFileReceiveTask;
    private volatile boolean stopped;

    private String broadcastAddress = "255.255.255.255";

    public NetReceiveTask(@NonNull Context context, NetReceiveTaskCallback callback) throws Exception {
        this.context = context;
        this.callback = callback;
        deviceName = SPUtil.getDeviceName(context);
        udpThread = new UdpThread(context, this);
        udpThread.start();
        postLogInfoToCallback(context.getResources().getString(R.string.receive_log_self_ip) + EnvironmentUtil.getSelfIp(context));
        sendOnlineBroadcastUdp();
    }

    public void sendOnlineBroadcastUdp() {
        IpMessage ipMessage = new IpMessage();
        ipMessage.setDeviceName(deviceName);
        ipMessage.setCommand(IpMessageConstants.MSG_ONLINE_ANSWER);
        try {
            final int portNumber = SPUtil.getPortNumber(context);
            new UdpThread.UdpSendTask(ipMessage.toProtocolString(), InetAddress.getByName(broadcastAddress),
                    portNumber, null).start();
            postLogInfoToCallback(context.getResources().getString(R.string.receive_log_send_online_broadcast) + broadcastAddress + "," + context.getResources().getString(R.string.receive_log_port) + portNumber);
        } catch (UnknownHostException e) {
            e.printStackTrace();
        }
    }

    /**
     * 热点模式，如果连接的是对方手机热点，则尝试将上线报文发送至routerIp(对方手机地址)
     *
     * @param isApMode true 将发送上线报文至router地址
     */
    public void switchApMode(boolean isApMode) {
        this.broadcastAddress = isApMode ? EnvironmentUtil.getRouterIpAddress(context) : "255.255.255.255";
        sendOnlineBroadcastUdp();
    }

    public synchronized void sendRefuseReceivingFilesUdp() {
        if (stopped || senderIp == null || netTcpFileReceiveTask != null) return;
        sendControl(IpMessageConstants.MSG_RECEIVE_FILE_REFUSE, senderIp, port);
        senderIp = null;
        receiveFileItems.clear();
    }

    public synchronized void sendStopReceivingFilesCommand() {
        String peer = senderIp;
        if (netTcpFileReceiveTask != null) netTcpFileReceiveTask.setInterrupted();
        senderIp = null;
        receiveFileItems.clear();
        if (!stopped && peer != null) sendControl(IpMessageConstants.MSG_FILE_TRANSFERRING_INTERRUPT, peer, port);
    }

    private void sendControl(int command, String peer, int peerPort) {
        IpMessage message = new IpMessage();
        message.setCommand(command);
        try {
            new UdpThread.UdpSendTask(message.toProtocolString(), InetAddress.getByName(peer), peerPort, null).start();
        } catch (UnknownHostException e) {
            Log.w("NetReceiveTask", "Cannot send LAN control message");
        }
    }

    public synchronized void startReceiveTask() {
        if (stopped || senderIp == null || receiveFileItems.isEmpty() || netTcpFileReceiveTask != null) return;
        netTcpFileReceiveTask = new NetTcpFileReceiveTask(senderIp, receiveFileItems);
        netTcpFileReceiveTask.start();
    }

    public synchronized void stopTask() {
        // 本机资源不依赖通知对端成功才释放。
        stopped = true;
        senderIp = null;
        receiveFileItems.clear();
        if (netTcpFileReceiveTask != null) netTcpFileReceiveTask.setInterrupted();
        udpThread.stopUdp();
    }

    private synchronized void clearSender(NetTcpFileReceiveTask task) {
        if (netTcpFileReceiveTask != task) return;
        netTcpFileReceiveTask = null;
        senderIp = null;
        receiveFileItems.clear();
    }

    @Override
    public synchronized void onIpMessageReceived(@NonNull final String senderIp, final int port, @NonNull final IpMessage ipMessage) {
        if (stopped) return;
        switch (ipMessage.getCommand()) {
            default:
                break;
            case IpMessageConstants.MSG_REQUEST_ONLINE_DEVICES: {
                postLogInfoToCallback(context.getResources().getString(R.string.receive_log_received_answer_request)
                        + context.getResources().getString(R.string.receive_log_ip) + senderIp + "," + context.getResources().getString(R.string.receive_log_port)
                        + port);
                IpMessage ipMessage_answer = new IpMessage();
                ipMessage_answer.setDeviceName(deviceName);
                ipMessage_answer.setCommand(IpMessageConstants.MSG_ONLINE_ANSWER);
                try {
                    new UdpThread.UdpSendTask(ipMessage_answer.toProtocolString(), InetAddress.getByName(senderIp), port, null).start();
                    postLogInfoToCallback(context.getResources().getString(R.string.receive_log_send_online_broadcast) + senderIp
                            + "," + context.getResources().getString(R.string.receive_log_port) + port);
                } catch (UnknownHostException e) {
                    e.printStackTrace();
                }
            }
            break;
            case IpMessageConstants.MSG_SEND_FILE_REQUEST: {
                if (this.senderIp != null || netTcpFileReceiveTask != null) return;
                String[] entries = ipMessage.getAdditionalMessage().split(":", TransferLimits.MAX_FILES + 1);
                TransferLimits.checkCount(entries.length);
                final List<ReceiveFileItem> offered = new ArrayList<>(entries.length);
                long planned = 0;
                for (String entry : entries) {
                    String[] fields = entry.split(IpMessage.fileInfoSplit(), 3);
                    if (fields.length != 2 || fields[0].length() > 255 || fields[1].isEmpty() || fields[1].length() > 19) {
                        throw new IllegalArgumentException("Invalid received file metadata");
                    }
                    long length = Long.parseLong(fields[1]);
                    planned = TransferLimits.addFileLength(planned, length);
                    offered.add(new ReceiveFileItem(fields[0], length));
                }
                this.senderIp = senderIp;
                this.port = port;
                this.receiveFileItems.clear();
                this.receiveFileItems.addAll(offered);
                if (callback != null) Global.handler.post(() -> {
                    synchronized (NetReceiveTask.this) {
                        if (!stopped && senderIp.equals(this.senderIp) && port == this.port
                                && !receiveFileItems.isEmpty() && receiveFileItems.get(0) == offered.get(0)) {
                            callback.onFileReceiveRequest(this, senderIp, ipMessage.getDeviceName(), offered);
                        }
                    }
                });
            }
            break;
            case IpMessageConstants.MSG_SEND_FILE_CANCELED: {
                postLogInfoToCallback(context.getResources().getString(R.string.receive_log_received_send_cancel)
                        + context.getResources().getString(R.string.receive_log_ip) + senderIp + ","
                        + context.getResources().getString(R.string.receive_log_port) + port);
                if (senderIp.equals(this.senderIp) && port == this.port && netTcpFileReceiveTask == null) {
                    if (callback != null) Global.handler.post(new Runnable() {
                        @Override
                        public void run() {
                            callback.onSendSiteCanceled(senderIp);
                        }
                    });
                    this.senderIp = null;
                    receiveFileItems.clear();
                }

            }
            break;
            case IpMessageConstants.MSG_FILE_TRANSFERRING_INTERRUPT: {
                if (!senderIp.equals(this.senderIp) || port != this.port || netTcpFileReceiveTask == null) return;
                netTcpFileReceiveTask.setInterrupted();
                this.senderIp = null;
                receiveFileItems.clear();
                if (callback != null) Global.handler.post(new Runnable() {
                    @Override
                    public void run() {
                        callback.onFileReceiveInterrupted();
                    }
                });
                postLogInfoToCallback(context.getResources().getString(R.string.receive_log_received_transfer_interrupt)
                        + context.getResources().getString(R.string.receive_log_ip) + senderIp + ","
                        + context.getResources().getString(R.string.receive_log_port) + port);
            }
            break;
        }
    }

    private static final String LOCAL_DOCUMENTS = "com.android.externalstorage.documents";

    private interface AvailableSpace {
        long get() throws IOException;
    }

    private static long usableSpace(File destination) throws IOException {
        File existing = destination;
        while (existing != null && !existing.exists()) existing = existing.getParentFile();
        if (existing == null || !existing.isDirectory()) {
            throw new IOException("Cannot check the receive storage volume");
        }
        return existing.getUsableSpace();
    }

    private static boolean isLocalDocument(Uri uri) {
        return "content".equals(uri.getScheme()) && LOCAL_DOCUMENTS.equals(uri.getAuthority());
    }

    private static String receiveError(Exception e) {
        String message = e.getMessage();
        return message == null || message.trim().isEmpty() ? "Receive failed" : message;
    }

    @RequiresApi(21)
    private static final class Api21 {
        static long usableSpace(ParcelFileDescriptor handle) throws IOException {
            try {
                if (!OsConstants.S_ISREG(Os.fstat(handle.getFileDescriptor()).st_mode)) {
                    throw new IOException("Receive document is not a local file");
                }
                StructStatVfs stat = Os.fstatvfs(handle.getFileDescriptor());
                long blockSize = stat.f_frsize > 0 ? stat.f_frsize : stat.f_bsize;
                if (blockSize <= 0 || stat.f_bavail < 0 || stat.f_bavail > Long.MAX_VALUE / blockSize) {
                    throw new IOException("Invalid receive volume space");
                }
                return stat.f_bavail * blockSize;
            } catch (ErrnoException e) {
                throw new IOException("Cannot check the receive document volume", e);
            }
        }
    }

    private void postLogInfoToCallback(final String logInfo) {
        if (callback != null) {
            Global.handler.post(new Runnable() {
                @Override
                public void run() {
                    callback.onLog(logInfo);
                }
            });
        }
    }

    public interface NetReceiveTaskCallback {
        void onFileReceiveRequest(@NonNull NetReceiveTask task, @NonNull String ip, @NonNull String deviceName, @NonNull List<ReceiveFileItem> fileItems);

        void onSendSiteCanceled(@NonNull String ip);

        void onFileReceiveStarted();

        void onFileReceiveInterrupted();

        void onFileReceiveProgress(long progress, long total, @NonNull String currentWritePath);

        void onSpeed(long speedOfBytes);

        void onFileReceivedCompleted(@NonNull String error_info);

        void onLog(String logInfo);
    }

    public static class ReceiveFileItem {
        private final String displayName;
        private final long length;

        private ReceiveFileItem(String displayName, long length) {
            ReceiveDestination.checkDisplayName(displayName);
            if (length < 0) throw new IllegalArgumentException("Invalid received file length");
            this.displayName = displayName;
            this.length = length;
        }

        public String getFileName() {
            return displayName;
        }

        public long getLength() {
            return length;
        }
    }

    private class NetTcpFileReceiveTask extends Thread {
        private volatile boolean isInterrupted = false;
        private final ArrayList<ReceiveFileItem> receiveFileItems = new ArrayList<>();
        private final String targetIp;
        private final int targetPort;
        private long deadline;
        private volatile Socket socket;
        private long total = 0;
        private long progress = 0, progressCheck = 0;
        private long speedOfBytes = 0;
        private long checkTime = 0;

        private final StringBuilder error_info = new StringBuilder();

        private NetTcpFileReceiveTask(@NonNull String targetIp, List<ReceiveFileItem> receiveFileItems) {
            this.targetIp = targetIp;
            this.targetPort = SPUtil.getPortNumber(context);
            this.receiveFileItems.addAll(receiveFileItems);
        }

        @Override
        public void run() {
            deadline = SystemClock.elapsedRealtime() + TransferLimits.BATCH_TIMEOUT_MS;
            try {
                receiveFiles();
            } catch (Exception e) {
                if (!isInterrupted) error_info.append(receiveError(e));
            } finally {
                synchronized (NetReceiveTask.this) {
                    // 先投递旧批次的结果，再允许下个批次进入确认流程。
                    if (callback != null && !stopped && !isInterrupted) Global.handler.post(() -> {
                        if (!stopped && !isInterrupted) callback.onFileReceivedCompleted(error_info.toString());
                    });
                    if (error_info.length() == 0 && !isInterrupted) {
                        postLogInfoToCallback(context.getResources().getString(R.string.receive_log_receiving_files_completed));
                    }
                    clearSender(this);
                }
            }
            EnvironmentUtil.requestUpdatingMediaDatabase(context);
            context.sendBroadcast(new Intent(Constants.ACTION_REFRESH_AVAILIBLE_STORAGE));
        }

        private void receiveFiles() throws Exception {
            checkActive();
            TransferLimits.checkCount(receiveFileItems.size());
            for (ReceiveFileItem item : receiveFileItems) total = TransferLimits.addFileLength(total, item.length);
            final File directory;
            final DocumentFile documents;
            if (SPUtil.getIsSaved2ExternalStorage(context)) {
                if (Build.VERSION.SDK_INT < 21 || !isLocalDocument(Uri.parse(SPUtil.getExternalStorageUri(context)))) {
                    throw new IOException("Receive document volume cannot be verified");
                }
                documents = OutputUtil.getExportPathDocumentFile(context);
                if (!isLocalDocument(documents.getUri()) || !documents.isDirectory() || !documents.canWrite()) {
                    throw new IOException("Invalid receive document directory");
                }
                directory = null;
            } else {
                File selected = new File(SPUtil.getInternalSavePath(context));
                if (!selected.isAbsolute()) throw new IOException("Invalid receive directory");
                directory = selected.getCanonicalFile();
                TransferLimits.checkSpace(usableSpace(directory), total);
                documents = null;
            }
            long remaining = total;
            for (int i = 0; i < receiveFileItems.size(); i++) {
                ReceiveFileItem item = receiveFileItems.get(i);
                Socket connection = null;
                try {
                    checkActive();
                    if (directory != null) TransferLimits.checkSpace(usableSpace(directory), remaining);
                    connection = new Socket();
                    socket = connection;
                    connection.connect(new InetSocketAddress(targetIp, targetPort), timeout(TransferLimits.CONNECT_TIMEOUT_MS));
                    checkActive();
                    if (callback != null) Global.handler.post(() -> {
                        if (!isInterrupted) callback.onFileReceiveStarted();
                    });
                    if (documents != null) {
                        receiveDocument(connection, documents, item, i + 1, remaining);
                    } else {
                        receiveLocalFile(connection, directory, item, i + 1, remaining);
                    }
                    remaining -= item.length;
                } catch (Exception e) {
                    if (!isInterrupted) {
                        error_info.append(item.getFileName()).append(" : ").append(receiveError(e));
                    }
                    // 每个连接对应一个文件。失败后停止剩余接收，避免后续连接错配文件。
                    break;
                } finally {
                    socket = null;
                    if (connection != null) {
                        try {
                            connection.close();
                        } catch (IOException e) {
                            Log.w("NetReceiveTask", "Cannot close the receive connection", e);
                        }
                    }
                }
            }
        }

        private void receiveLocalFile(Socket connection, File directory, ReceiveFileItem item, int order,
                                      long remainingBatch) throws IOException {
            try (ReceiveDestination target = new ReceiveDestination(directory)) {
                byte[] digest;
                try (OutputStream output = new BufferedOutputStream(target.open())) {
                    digest = copyFile(connection, output, target.getSavedName(), item, order,
                            remainingBatch, directory::getUsableSpace);
                }
                try (InputStream staged = target.openForVerification()) {
                    ReceivePayload.verify(staged, item.length, digest, processed -> checkActive());
                }
                TransferLimits.checkSpace(directory.getUsableSpace(), remainingBatch - item.length);
                checkActive();
                target.commit();
            }
        }

        private void receiveDocument(Socket connection, DocumentFile directory, ReceiveFileItem item, int order,
                                     long remainingBatch) throws Exception {
            if (Build.VERSION.SDK_INT < 21) throw new IOException("Receive document volume cannot be verified");
            checkActive();
            String savedName = ReceiveDestination.newSavedName();
            DocumentFile staged = directory.createFile("application/octet-stream", "." + savedName + ".part");
            if (staged == null) throw new IOException("Cannot create a temporary receive document");
            boolean committed = false;
            try {
                Uri uri = staged.getUri();
                if (!isLocalDocument(uri)) throw new IOException("Unexpected receive document provider");
                ParcelFileDescriptor descriptor = context.getContentResolver().openFileDescriptor(uri, "rw");
                if (descriptor == null) throw new IOException("Cannot open the temporary receive document");
                byte[] digest;
                try (OutputStream output = new BufferedOutputStream(new ParcelFileDescriptor.AutoCloseOutputStream(descriptor))) {
                    digest = copyFile(connection, output, savedName, item, order,
                            remainingBatch, () -> Api21.usableSpace(descriptor));
                }
                checkActive();
                ParcelFileDescriptor verification = context.getContentResolver().openFileDescriptor(uri, "r");
                if (verification == null) throw new IOException("Cannot verify the temporary receive document");
                try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(verification)) {
                    Api21.usableSpace(verification); // 确认是本地普通文件，不从管道阻塞读取。
                    ReceivePayload.verify(input, item.length, digest, processed -> checkActive());
                    TransferLimits.checkSpace(Api21.usableSpace(verification), remainingBatch - item.length);
                }
                if (directory.findFile(savedName) != null) throw new IOException("Receive destination already exists");
                checkActive();
                if (!staged.renameTo(savedName)) throw new IOException("Cannot commit the received document");
                committed = true;
            } finally {
                if (!committed) {
                    try {
                        if (!staged.delete()) Log.w("NetReceiveTask", "Cannot clean up an incomplete received document");
                    } catch (RuntimeException e) {
                        Log.w("NetReceiveTask", "Cannot clean up an incomplete received document", e);
                    }
                }
            }
        }

        private void checkActive() throws IOException {
            if (isInterrupted) throw new IOException("Receive interrupted");
            if (SystemClock.elapsedRealtime() >= deadline) throw new SocketTimeoutException("Receive batch timed out");
        }

        private int timeout(int maximum) throws IOException {
            checkActive();
            return TransferLimits.timeoutWithin(deadline - SystemClock.elapsedRealtime(), maximum);
        }

        private byte[] copyFile(Socket connection, OutputStream output, String savedName, ReceiveFileItem item,
                                int order, long remainingBatch, AvailableSpace space) throws IOException {
            checkActive();
            final String displayPath = SPUtil.getDisplayingExportPath(context) + "/" + savedName;
            reportProgress(displayPath);
            postLogInfoToCallback(context.getResources().getString(R.string.receive_log_starting_receiving_files)
                    .replace("#N", String.valueOf(order)).replace("#P", displayPath)
                    .replace("#L", Formatter.formatFileSize(context, item.length)));
            return ReceivePayload.copy(connection.getInputStream(), output, item.length, new ReceivePayload.Checkpoint() {
                private long nextSpaceCheck;
                private int previousTimeout;

                @Override
                public void check(long processed) throws IOException {
                    checkActive();
                    if (processed >= nextSpaceCheck) {
                        output.flush();
                        TransferLimits.checkSpace(space.get(), remainingBatch - processed);
                        nextSpaceCheck = processed + TransferLimits.SPACE_CHECK_INTERVAL;
                    }
                    int currentTimeout = timeout(TransferLimits.READ_TIMEOUT_MS);
                    if (currentTimeout != previousTimeout) {
                        connection.setSoTimeout(currentTimeout);
                        previousTimeout = currentTimeout;
                    }
                }
            }, length -> {
                progress += length;
                speedOfBytes += length;
                if (progress - progressCheck > 100 * 1024) {
                    progressCheck = progress;
                    reportProgress(displayPath);
                }
                long now = SystemClock.elapsedRealtime();
                if (now - checkTime > 1000) {
                    checkTime = now;
                    final long speed = speedOfBytes;
                    speedOfBytes = 0;
                    if (callback != null) Global.handler.post(() -> {
                        if (!isInterrupted) callback.onSpeed(speed);
                    });
                }
            });
        }

        private void reportProgress(final String displayPath) {
            if (callback != null) Global.handler.post(new Runnable() {
                @Override
                public void run() {
                    if (!isInterrupted) callback.onFileReceiveProgress(progress, total, displayPath);
                }
            });
        }

        void setInterrupted() {
            isInterrupted = true;
            interrupt();
            Socket connection = socket;
            if (connection != null) {
                try {
                    connection.close();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
        }
    }

}
