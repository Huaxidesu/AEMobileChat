package dev.dsmnh.horizon.chat.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

public class MentionMatcherTest {

    @Test
    public void findsCaseInsensitiveMentionsAndKeepsDisplayNames() {
        List<String> found = MentionMatcher.findTargets("@steve 看一下 @Alex",
            Arrays.asList("Steve", "Alex", "Bob"), "Bob");
        assertEquals(Arrays.asList("Steve", "Alex"), found);
    }

    @Test
    public void prefersLongestOnlineName() {
        List<String> found = MentionMatcher.findTargets("@Steve2 hi",
            Arrays.asList("Steve", "Steve2"), "Bob");
        assertEquals(Collections.singletonList("Steve2"), found);
    }

    @Test
    public void requiresBoundaryAroundPrefixAndAsciiSuffix() {
        List<String> names = Collections.singletonList("Steve");
        assertTrue(MentionMatcher.findTargets("mail foo@Steve", names, "Bob").isEmpty());
        assertTrue(MentionMatcher.findTargets("@Steve_ hi", names, "Bob").isEmpty());
        assertEquals(Collections.singletonList("Steve"),
            MentionMatcher.findTargets("你好@Steve，请看", names, "Bob"));
    }

    @Test
    public void ignoresSelfAndDeduplicates() {
        List<String> found = MentionMatcher.findTargets("@Bob @steve @Steve",
            Arrays.asList("Bob", "Steve"), "bob");
        assertEquals(Collections.singletonList("Steve"), found);
    }

    @Test
    public void ignoresColorCodesBeforeTheAtSign() {
        List<String> names = Collections.singletonList("Steve");
        assertEquals(Collections.singletonList("Steve"),
            MentionMatcher.findTargets("&e@Steve &7看一下", names, "Bob"));
        assertEquals(Collections.singletonList("Steve"),
            MentionMatcher.findTargets("\u00a7e@Steve", names, "Bob"));
    }

    @Test
    public void handlesNullAndEmptyInput() {
        assertTrue(MentionMatcher.findTargets(null, Collections.singletonList("Steve"), "Bob").isEmpty());
        assertTrue(MentionMatcher.findTargets("@Steve", null, "Bob").isEmpty());
        assertTrue(MentionMatcher.findTargets("没有提及", Collections.singletonList("Steve"), "Bob").isEmpty());
    }
}
