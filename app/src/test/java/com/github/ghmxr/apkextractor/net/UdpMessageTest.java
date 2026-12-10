package com.github.ghmxr.apkextractor.net;

import com.github.ghmxr.apkextractor.items.IpMessage;

import org.junit.Test;

import java.net.DatagramPacket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertNotNull;

/** 只用内存报文检查解码，不启动或发送 UDP。 */
public class UdpMessageTest {
    @Test
    public void validMessageStillDecodesAfterAnInvalidOne() {
        byte[] buffer = new byte[128];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        packet.setLength(1);
        assertNull(UdpThread.decode(packet));
        IpMessage expected = new IpMessage();
        expected.setCommand(IpMessageConstants.MSG_ONLINE_ANSWER);
        expected.setDeviceName("测试设备");
        byte[] reply = expected.toProtocolString().getBytes(StandardCharsets.UTF_8);
        System.arraycopy(reply, 0, buffer, 0, reply.length);
        packet.setLength(reply.length);
        IpMessage parsed = UdpThread.decode(packet);
        assertNotNull(parsed);
        assertEquals(expected.getDeviceName(), parsed.getDeviceName());
        assertEquals(expected.getCommand(), parsed.getCommand());
    }

    @Test
    public void rejectsEmptyOversizeAndInvalidUtf8() {
        assertNull(UdpThread.decode(new DatagramPacket(new byte[0], 0)));
        byte[] large = new byte[IpMessageConstants.MAX_DATAGRAM_BYTES + 1];
        assertNull(UdpThread.decode(new DatagramPacket(large, large.length)));
        byte[] malformed = {(byte) 0xc3};
        assertNull(UdpThread.decode(new DatagramPacket(malformed, malformed.length)));
    }

    @Test
    public void rejectsUnsupportedHeaderFields() {
        IpMessage message = new IpMessage();
        message.setCommand(IpMessageConstants.MSG_REQUEST_ONLINE_DEVICES);
        message.setVersion("0");
        assertNull(UdpThread.decode(packet(message)));
        message.setVersion(String.valueOf(IpMessageConstants.VERSION));
        message.setDeviceName("");
        assertNull(UdpThread.decode(packet(message)));
        message.setDeviceName("App");
        message.setCommand(-1);
        assertNull(UdpThread.decode(packet(message)));
    }

    @Test
    public void preservesTheOptionalBodyAndPacketOffset() {
        IpMessage message = new IpMessage();
        message.setCommand(IpMessageConstants.MSG_SEND_FILE_REQUEST);
        message.setAdditionalMessage("one" + IpMessage.fileInfoSplit() + "3:two" + IpMessage.fileInfoSplit() + "0");
        byte[] bytes = message.toProtocolString().getBytes(StandardCharsets.UTF_8);
        byte[] padded = Arrays.copyOf(bytes, bytes.length + 2);
        System.arraycopy(bytes, 0, padded, 1, bytes.length);
        IpMessage result = UdpThread.decode(new DatagramPacket(padded, 1, bytes.length));
        assertNotNull(result);
        assertEquals(message.getAdditionalMessage(), result.getAdditionalMessage());
    }

    private static DatagramPacket packet(IpMessage message) {
        byte[] encoded = message.toProtocolString().getBytes(StandardCharsets.UTF_8);
        return new DatagramPacket(encoded, encoded.length);
    }
}
