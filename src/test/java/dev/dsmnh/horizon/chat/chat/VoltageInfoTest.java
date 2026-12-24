package dev.dsmnh.horizon.chat.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntPredicate;

import org.junit.Test;

public class VoltageInfoTest {

    @Test
    public void recognizesOnlyMilestoneQuestIds() {
        Set<UUID> ids = new HashSet<UUID>();
        ids.add(new UUID(0L, 88L));
        assertTrue(VoltageInfo.hasMilestone(ids));
        assertTrue(VoltageInfo.hasMilestone(Collections.singleton(new UUID(0L, 44L))));
        assertFalse(VoltageInfo.hasMilestone(Collections.singleton(UUID.randomUUID())));
        assertFalse(VoltageInfo.hasMilestone(Collections.<UUID>emptySet()));
        assertFalse(VoltageInfo.hasMilestone(null));
    }

    @Test
    public void incrementalProbeStartsAtNextTierAndStopsAtFirstGap() {
        final List<Integer> asked = new ArrayList<Integer>();
        int reached = VoltageInfo.probeFrom(1, new IntPredicate() {
            @Override
            public boolean test(int tier) {
                asked.add(Integer.valueOf(tier));
                return tier <= 3;
            }
        });
        assertEquals(3, reached);
        assertEquals(Arrays.asList(2, 3, 4), asked);
    }

    @Test
    public void incrementalProbeFromSteamChecksFirstTier() {
        final List<Integer> asked = new ArrayList<Integer>();
        int reached = VoltageInfo.probeFrom(-1, new IntPredicate() {
            @Override
            public boolean test(int tier) {
                asked.add(Integer.valueOf(tier));
                return tier == 1;
            }
        });
        assertEquals(1, reached);
        assertEquals(Arrays.asList(1, 2), asked);
    }

    @Test
    public void fullProbeReturnsHighestCompletedTier() {
        final List<Integer> asked = new ArrayList<Integer>();
        int reached = VoltageInfo.probeAll(new IntPredicate() {
            @Override
            public boolean test(int tier) {
                asked.add(Integer.valueOf(tier));
                return tier == 5 || tier == 2;
            }
        });
        assertEquals(5, reached);
        assertEquals(Arrays.asList(12, 11, 10, 9, 8, 7, 6, 5), asked);
        assertEquals(-2, VoltageInfo.probeAll(new IntPredicate() {
            @Override
            public boolean test(int tier) {
                return false;
            }
        }));
    }
}
