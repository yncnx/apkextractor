package com.github.ghmxr.apkextractor.net;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.github.ghmxr.apkextractor.items.IpMessage;
import com.github.ghmxr.apkextractor.utils.SPUtil;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;

public class UdpThread extends Thread {
    private static final String TAG = "UdpThread";
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static volatile DatagramSocket datagramSocket;

    private final DatagramSocket receiveSocket;
    private final UdpThreadCallback callback;
    private long lastWarning = -1;

    public UdpThread(@NonNull Context context, @Nullable UdpThreadCallback callback) throws Exception {
        this.callback = callback;
        receiveSocket = openUdpSocket(SPUtil.getPortNumber(context));
    }

    @Override
    public void run() {
        // 多留一个字节，以便拒绝超出限制后被截断的报文。
        byte[] buffer = new byte[IpMessageConstants.MAX_DATAGRAM_BYTES + 1];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        try {
            while (!receiveSocket.isClosed()) {
                packet.setLength(buffer.length);
                receiveSocket.receive(packet);
                if (receiveSocket.isClosed()) break;
                IpMessage message = decode(packet);
                if (message == null) {
                    warnInvalidMessage();
                    continue;
                }
                if (callback != null) {
                    try {
                        callback.onIpMessageReceived(packet.getAddress().getHostAddress(), packet.getPort(), message);
                    } catch (IllegalArgumentException e) {
                        // 例如清单超限或字段无效；此错误仅属于当前报文。
                        warnInvalidMessage();
                    }
                }
            }
        } catch (IOException e) {
            if (!receiveSocket.isClosed()) Log.w(TAG, "LAN receive socket failed");
        } finally {
            stopUdp();
        }
    }

    static IpMessage decode(DatagramPacket packet) {
        if (packet.getLength() == 0 || packet.getLength() > IpMessageConstants.MAX_DATAGRAM_BYTES) return null;
        try {
            String text = UTF8.newDecoder().decode(ByteBuffer.wrap(packet.getData(), packet.getOffset(), packet.getLength())).toString();
            return new IpMessage(text);
        } catch (CharacterCodingException | IllegalArgumentException e) {
            return null;
        }
    }

    private void warnInvalidMessage() {
        long now = SystemClock.elapsedRealtime();
        if (lastWarning < 0 || now - lastWarning >= 1000) {
            lastWarning = now;
            Log.w(TAG, "Ignored malformed or over-limit LAN message");
        }
    }

    public void stopUdp() {
        synchronized (UdpThread.class) {
            receiveSocket.close();
            if (datagramSocket == receiveSocket) datagramSocket = null;
        }
    }

    private static synchronized DatagramSocket openUdpSocket(int portNumber) throws IOException {
        if (datagramSocket != null) datagramSocket.close();
        datagramSocket = null;
        datagramSocket = new DatagramSocket(portNumber);
        return datagramSocket;
    }

    public interface UdpThreadCallback {
        void onIpMessageReceived(@NonNull String ip, int port, @NonNull IpMessage ipMessage);
    }

    public static class UdpSendTask extends Thread {
        private final DatagramSocket socket = datagramSocket;
        private final String ipMsgStr;
        private final InetAddress targetInetAddress;
        private final int targetPort;
        private final UdpSendTaskCallback callback;

        public UdpSendTask(@NonNull String ipMsgStr, @NonNull InetAddress targetAddress, int targetPort, @Nullable UdpSendTaskCallback callback) {
            this.ipMsgStr = ipMsgStr;
            this.targetInetAddress = targetAddress;
            this.targetPort = targetPort;
            this.callback = callback;
        }

        @Override
        public void run() {
            try {
                if (socket == null || socket.isClosed()) return;
                byte[] bytes = ipMsgStr.getBytes(UTF8);
                if (bytes.length == 0 || bytes.length > IpMessageConstants.MAX_DATAGRAM_BYTES) return;
                socket.send(new DatagramPacket(bytes, bytes.length, targetInetAddress, targetPort));
                if (callback != null) callback.onUdpSentCompleted(new IpMessage(ipMsgStr));
            } catch (IOException | IllegalArgumentException e) {
                if (socket != null && !socket.isClosed()) Log.w(TAG, "LAN control message was not sent");
            }
        }

        public interface UdpSendTaskCallback {
            void onUdpSentCompleted(IpMessage ipMessage);
        }
    }
}
