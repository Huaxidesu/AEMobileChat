package dev.dsmnh.horizon.chat.command;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.Test;

public class MaintenanceReporterTest {

    @Test public void payloadIsVersionedUpdateWithUtf8Reason() {
        byte[] packet = MaintenanceReporter.encode("更新 整合包");
        byte[] text = "更新 整合包".getBytes(StandardCharsets.UTF_8);
        byte[] expected = new byte[text.length + 4];
        expected[0] = MaintenanceReporter.VERSION;
        expected[1] = MaintenanceReporter.OP_UPDATE_REASON;
        expected[2] = (byte) (text.length >>> 8);
        expected[3] = (byte) text.length;
        System.arraycopy(text, 0, expected, 4, text.length);
        assertArrayEquals(expected, packet);
        assertEquals("aemobile:maintenance".length(), 20);
        assertEquals("aemobile:maintenance".getBytes(StandardCharsets.US_ASCII).length, 20);
    }

    @Test public void reasonFitsSharedLimit() {
        String reason = ServerToolText.chooseReason(new String[]{"a"}, 1, "默认更新维护语音播报测试理由");
        assertEquals("默认更新维护语音播报测试理由", reason);
        assertEquals("r", ServerToolText.chooseReason(new String[0], 0, "r"));
        assertEquals("r", ServerToolText.chooseReason(new String[]{" ", ""}, 0, "r"));
    }
}
