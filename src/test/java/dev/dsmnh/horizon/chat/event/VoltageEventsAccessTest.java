package dev.dsmnh.horizon.chat.event;

import static org.junit.Assert.assertTrue;

import java.lang.reflect.Modifier;

import org.junit.Test;

/** 事件监听类会被 Forge 生成的跨包代理直接调用，必须对 JVM 公开。 */
public class VoltageEventsAccessTest {

    @Test
    public void eventListenerClassIsPublicForGeneratedHandler() throws Exception {
        Class<?> listener = Class.forName("dev.dsmnh.horizon.chat.VoltageEvents");
        assertTrue("VoltageEvents 必须是 public，否则 Forge 生成的事件代理会抛 IllegalAccessError",
            Modifier.isPublic(listener.getModifiers()));
    }
}
