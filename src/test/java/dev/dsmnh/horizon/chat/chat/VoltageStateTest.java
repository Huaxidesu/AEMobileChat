package dev.dsmnh.horizon.chat.chat;

import static org.junit.Assert.assertEquals;

import java.util.UUID;

import org.junit.Test;

public class VoltageStateTest {

    private final VoltageState state = new VoltageState();
    private final UUID id = UUID.randomUUID();

    @Test
    public void tabRefreshDoesNotConsumeUpgrade() {
        state.prime(id, 1);
        state.display(id, 2);
        assertEquals(2, state.index(id));
        long revision = state.revision();
        assertEquals(2, state.detect(id, 2));
        assertEquals(-2, state.detect(id, 2));
        assertEquals(revision, state.revision());
    }

    @Test
    public void unknownCannotEstablishOrEraseBaseline() {
        state.prime(id, -2);
        assertEquals(-2, state.detect(id, -1));
        assertEquals(-2, state.detect(id, -2));
        assertEquals(-2, state.index(id));
        assertEquals(1, state.detect(id, 1));
    }

    @Test
    public void resetAndLogoutDoNotAnnounce() {
        state.prime(id, 3);
        assertEquals(-2, state.detect(id, 1));
        assertEquals(2, state.detect(id, 2));
        state.clear(id);
        assertEquals(-2, state.index(id));
        assertEquals(-2, state.detect(id, 4));
        state.clearAll();
        assertEquals(-2, state.detect(id, 5));
    }

    @Test
    public void revisionTracksVisibleChangesOnly() {
        long start = state.revision();
        state.prime(id, -2);
        assertEquals(start, state.revision());
        state.display(id, 1);
        state.display(id, 1);
        assertEquals(start + 1, state.revision());
        state.clear(id);
        assertEquals(start + 2, state.revision());
    }

    @Test
    public void baselineSurvivesTransientUnknownAndClearsOnLogout() {
        state.prime(id, 3);
        assertEquals(3, state.baseline(id));
        state.display(id, -2);
        assertEquals(-2, state.index(id));
        assertEquals(3, state.baseline(id));
        state.clear(id);
        assertEquals(-2, state.baseline(id));
    }
}
