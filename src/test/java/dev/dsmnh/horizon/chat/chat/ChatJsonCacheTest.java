package dev.dsmnh.horizon.chat.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

public class ChatJsonCacheTest {

    @Before
    public void resetCounters() {
        ChatJsonCache.reset();
    }

    @Test
    public void countsGeneratedAndReusedJson() {
        ChatJsonCache.recordGenerated("abcdef");
        ChatJsonCache.recordReused();
        ChatJsonCache.recordReused();

        assertEquals(1L, ChatJsonCache.generated());
        assertEquals(2L, ChatJsonCache.reused());
        assertEquals(6, ChatJsonCache.lastLength());
        assertTrue(ChatJsonCache.summary().contains("6"));
    }
}