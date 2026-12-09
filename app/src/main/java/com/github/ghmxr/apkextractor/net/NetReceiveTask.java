package com.github.ghmxr.apkextractor.net;

import android.content.Context;
import android.content.Intent;
import android.text.format.Formatter;
import android.util.Log;

import androidx.annotation.NonNull;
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

    public void sendRefuseReceivingFilesUdp() {
        IpMessage ipMessage = new IpMessage();
        ipMessage.setCommand(IpMessageConstants.MSG_RECEIVE_FILE_REFUSE);
        try {
            new UdpThread.UdpSendTask(ipMessage.toProtocolString(), InetAddress.getByName(this.senderIp), port, null).start();
            postLogInfoToCallback(context.getResources().getString(R.string.receive_log_send_refuse_broadcast) + this.senderIp + ","
                    + context.getResources().getString(R.string.receive_log_port) + port);
        } catch (Exception e) {
            e.printStackTrace();
        }
        senderIp = null;
    }

    public void sendStopReceivingFilesCommand() {
        IpMessage ipMessage = new IpMessage();
        ipMessage.setCommand(IpMessageConstants.MSG_FILE_TRANSFERRING_INTERRUPT);
        try {
            new UdpThread.UdpSendTask(ipMessage.toProtocolString(), InetAddress.getByName(this.senderIp), port, null).start();
            postLogInfoToCallback(context.getResources().getString(R.string.receive_log_send_stop_broadcast) + this.senderIp + ","
                    + context.getResources().getString(R.string.receive_log_port) + port);
        } catch (Exception e) {
            e.printStackTrace();
        }
        try {
            if (netTcpFileReceiveTask != null) {
                netTcpFileReceiveTask.setInterrupted();
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        senderIp = null;
    }

    public void sendOfflineBroadcastUdp(UdpThread.UdpSendTask.UdpSendTaskCallback callback) {
        IpMessage ipMessage = new IpMessage();
        ipMessage.setCommand(IpMessageConstants.MSG_OFFLINE);
        try {
            new UdpThread.UdpSendTask(ipMessage.toProtocolString(), InetAddress.getByName(broadcastAddress), SPUtil.getPortNumber(context), callback).start();
            postLogInfoToCallback(context.getResources().getString(R.string.receive_log_send_offline_broadcast) + broadcastAddress);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void startReceiveTask() {
        if (netTcpFileReceiveTask != null) netTcpFileReceiveTask.setInterrupted();
        netTcpFileReceiveTask = new NetTcpFileReceiveTask(senderIp, receiveFileItems);
        netTcpFileReceiveTask.start();
    }

    public void stopTask() {
        sendOfflineBroadcastUdp(new UdpThread.UdpSendTask.UdpSendTaskCallback() {
            @Override
            public void onUdpSentCompleted(IpMessage ipMessage) {
                udpThread.stopUdp();
            }
        });
    }

    @Override
    public void onIpMessageReceived(@NonNull final String senderIp, final int port, @NonNull final IpMessage ipMessage) {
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
                postLogInfoToCallback(context.getResources().getString(R.string.receive_log_received_file_request)
                        + context.getResources().getString(R.string.receive_log_ip) + senderIp + ","
                        + context.getResources().getString(R.string.receive_log_port) + port);
                if (this.senderIp != null) return;
                final List<ReceiveFileItem> receiveFileItems = new ArrayList<>();
                final String deviceName = String.valueOf(ipMessage.getDeviceName());
                try {
                    String[] fileInfos = ipMessage.getAdditionalMessage().split(":", -1);
                    for (int i = 0; i < fileInfos.length; i++) {
                        String fileInfo = fileInfos[i];
                        String[] singleFileInfos = fileInfo.split(IpMessage.fileInfoSplit(), -1);
                        if (singleFileInfos.length != 2) {
                            throw new IllegalArgumentException("Invalid received file metadata");
                        }
                        receiveFileItems.add(new ReceiveFileItem(singleFileInfos[0], Long.parseLong(singleFileInfos[1])));
                    }
                    this.senderIp = senderIp;
                    this.port = port;
                    this.receiveFileItems.clear();
                    this.receiveFileItems.addAll(receiveFileItems);
                } catch (Exception e) {
                    e.printStackTrace();
                    return;
                }
                if (callback != null) {
                    Global.handler.post(new Runnable() {
                        @Override
                        public void run() {
                            callback.onFileReceiveRequest(NetReceiveTask.this, senderIp, deviceName, receiveFileItems);
                        }
                    });
                }
            }
            break;
            case IpMessageConstants.MSG_SEND_FILE_CANCELED: {
                postLogInfoToCallback(context.getResources().getString(R.string.receive_log_received_send_cancel)
                        + context.getResources().getString(R.string.receive_log_ip) + senderIp + ","
                        + context.getResources().getString(R.string.receive_log_port) + port);
                if (senderIp.equals(this.senderIp)) {
                    if (callback != null) Global.handler.post(new Runnable() {
                        @Override
                        public void run() {
                            callback.onSendSiteCanceled(senderIp);
                        }
                    });
                    this.senderIp = null;
                }

            }
            break;
            case IpMessageConstants.MSG_FILE_TRANSFERRING_INTERRUPT: {
                if (netTcpFileReceiveTask != null) netTcpFileReceiveTask.setInterrupted();
                this.senderIp = null;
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
        private volatile Socket socket;
        private long total = 0;
        private long progress = 0, progressCheck = 0;
        private long speedOfBytes = 0;
        private long checkTime = 0;

        private final StringBuilder error_info = new StringBuilder();

        private NetTcpFileReceiveTask(@NonNull String targetIp, List<ReceiveFileItem> receiveFileItems) {
            this.targetIp = targetIp;
            this.receiveFileItems.addAll(receiveFileItems);
        }

        @Override
        public void run() {
            super.run();
            for (ReceiveFileItem fileItem : receiveFileItems) {
                total += fileItem.length;
            }

            final boolean useDocumentTree = SPUtil.getIsSaved2ExternalStorage(context);
            final File directory = useDocumentTree ? null : new File(SPUtil.getInternalSavePath(context));
            for (int i = 0; i < receiveFileItems.size() && !isInterrupted; i++) {
                final ReceiveFileItem item = receiveFileItems.get(i);
                Socket connection = null;
                try {
                    connection = new Socket();
                    socket = connection;
                    checkActive();
                    connection.connect(new InetSocketAddress(targetIp, SPUtil.getPortNumber(context)));
                    checkActive();
                    if (callback != null) Global.handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!isInterrupted) callback.onFileReceiveStarted();
                        }
                    });
                    InputStream input = connection.getInputStream();
                    if (useDocumentTree) {
                        receiveDocument(input, item, i + 1);
                    } else {
                        try (ReceiveDestination target = new ReceiveDestination(directory)) {
                            try (OutputStream output = new BufferedOutputStream(target.open())) {
                                copyFile(input, output, target.getSavedName(), item, i + 1);
                            }
                            checkActive();
                            target.commit();
                        }
                    }
                } catch (Exception e) {
                    if (isInterrupted) break;
                    error_info.append(item.getFileName()).append(" : ").append(e).append("\n\n");
                    e.printStackTrace();
                    postLogInfoToCallback(context.getResources().getString(R.string.receive_log_receiving_file_exception)
                            .replace("#N", String.valueOf(i + 1)) + e);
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
            EnvironmentUtil.requestUpdatingMediaDatabase(context);
            context.sendBroadcast(new Intent(Constants.ACTION_REFRESH_AVAILIBLE_STORAGE));
            if (callback != null && !isInterrupted) {
                Global.handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!isInterrupted) callback.onFileReceivedCompleted(error_info.toString());
                    }
                });
            }
            senderIp = null;
            if (error_info.length() == 0 && !isInterrupted) {
                postLogInfoToCallback(context.getResources().getString(R.string.receive_log_receiving_files_completed));
            }
        }

        private void receiveDocument(InputStream input, ReceiveFileItem item, int order) throws Exception {
            DocumentFile directory = OutputUtil.getExportPathDocumentFile(context);
            if (!directory.isDirectory()) throw new IOException("Invalid receive document directory");
            checkActive();
            String savedName = ReceiveDestination.newSavedName();
            DocumentFile staged = directory.createFile("application/octet-stream", "." + savedName + ".part");
            if (staged == null) throw new IOException("Cannot create a temporary receive document");
            boolean committed = false;
            try {
                try (OutputStream output = OutputUtil.getOutputStreamForDocumentFile(context, staged)) {
                    if (output == null) throw new IOException("Cannot open the temporary receive document");
                    copyFile(input, output, savedName, item, order);
                }
                checkActive();
                if (directory.findFile(savedName) != null) {
                    throw new IOException("Receive destination already exists");
                }
                checkActive();
                if (!staged.renameTo(savedName)) throw new IOException("Cannot commit the received document");
                committed = true;
            } finally {
                if (!committed) {
                    try {
                        if (!staged.delete()) {
                            Log.w("NetReceiveTask", "Cannot clean up an incomplete received document");
                        }
                    } catch (RuntimeException e) {
                        Log.w("NetReceiveTask", "Cannot clean up an incomplete received document", e);
                    }
                }
            }
        }

        private void checkActive() throws IOException {
            if (isInterrupted) throw new IOException("Receive interrupted");
        }

        private void copyFile(InputStream input, OutputStream output, String savedName,
                              ReceiveFileItem item, int order) throws IOException {
            checkActive();
            final String displayPath = SPUtil.getDisplayingExportPath(context) + "/" + savedName;
            reportProgress(displayPath);
            postLogInfoToCallback(context.getResources().getString(R.string.receive_log_starting_receiving_files)
                    .replace("#N", String.valueOf(order)).replace("#P", displayPath)
                    .replace("#L", Formatter.formatFileSize(context, item.getLength())));
            byte[] buffer = new byte[1024];
            long received = 0;
            int length;
            while ((length = input.read(buffer)) != -1) {
                checkActive();
                if (length > item.getLength() - received) {
                    throw new IOException("Received file length does not match the request");
                }
                output.write(buffer, 0, length);
                received += length;
                progress += length;
                speedOfBytes += length;
                if (progress - progressCheck > 100 * 1024) {
                    progressCheck = progress;
                    reportProgress(displayPath);
                }
                long currentTime = System.currentTimeMillis();
                if (currentTime - checkTime > 1000) {
                    checkTime = currentTime;
                    final long speed = speedOfBytes;
                    speedOfBytes = 0;
                    if (callback != null) Global.handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!isInterrupted) callback.onSpeed(speed);
                        }
                    });
                }
            }
            if (received != item.getLength()) {
                throw new IOException("Received file length does not match the request");
            }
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
