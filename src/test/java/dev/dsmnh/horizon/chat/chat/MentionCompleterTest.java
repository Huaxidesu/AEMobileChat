package dev.dsmnh.horizon.chat.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

public class MentionCompleterTest {

    private static final List<String> NAMES = Arrays.asList("Steve", "Steve2", "Alex");

    @Test
    public void singleMatchGetsPrefixAndTrailingSpace() {
        List<String> names = Arrays.asList("Steve", "Bob");
        assertEquals(Collections.singletonList("@Steve "), MentionCompleter.complete("@st", names, "Alex"));
        assertEquals(Collections.singletonList("@Steve "), MentionCompleter.complete("hello @ST", names, "Alex"));
    }

    @Test
    public void multipleMatchesKeepAtPrefixAndNoTrailingSpace() {
        assertEquals(Arrays.asList("@Steve", "@Steve2"), MentionCompleter.complete("@", NAMES, "Alex"));
    }

    @Test
    public void selfAndNonMatchingInputAreIgnored() {
        assertTrue(MentionCompleter.complete("@st", NAMES, "Steve").contains("@Steve2 "));
        assertEquals(Collections.singletonList("@Steve2 "), MentionCompleter.complete("@st", NAMES, "Steve"));
        assertTrue(MentionCompleter.complete("@zz", NAMES, "Alex").isEmpty());
    }

    @Test
    public void plainNamesAndCommandsAreLeftToVanillaCompletion() {
        assertTrue(MentionCompleter.complete("Ste", NAMES, "Alex").isEmpty());
        assertTrue(MentionCompleter.complete("/tell @St", NAMES, "Alex").isEmpty());
        assertTrue(MentionCompleter.complete("foo@St", NAMES, "Alex").isEmpty());
        assertTrue(MentionCompleter.complete("", NAMES, "Alex").isEmpty());
    }
}
