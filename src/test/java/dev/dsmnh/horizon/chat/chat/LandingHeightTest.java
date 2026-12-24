package dev.dsmnh.horizon.chat.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

public class LandingHeightTest {

    @Test
    public void nearestHeightWinsWithUpwardTieBreak() {
        assertEquals(64, LandingHeight.find(64, () -> 256, 2, y -> true).getAsInt());
        assertEquals(62, LandingHeight.find(64, () -> 256, 2, y -> y == 62).getAsInt());
        assertEquals(66, LandingHeight.find(64, () -> 256, 2, y -> y == 62 || y == 66).getAsInt());
        assertEquals(63, LandingHeight.find(64, () -> 256, 4, y -> y == 63 || y == 68).getAsInt());
    }

    @Test
    public void groundAndHeadMustFitWithinWorld() {
        assertEquals(1, LandingHeight.find(0, () -> 256, 2, y -> true).getAsInt());
        assertEquals(254, LandingHeight.find(255, () -> 256, 2, y -> true).getAsInt());
        assertFalse(LandingHeight.find(1, () -> 2, 2, y -> true).isPresent());
        assertFalse(LandingHeight.find(Integer.MAX_VALUE, () -> 256, 64, y -> true).isPresent());
    }

    @Test
    public void zeroDisablesAllTerrainChecks() {
        assertEquals(64, LandingHeight.find(64, () -> {
            throw new AssertionError("不应读取世界高度");
        }, 0, y -> {
            throw new AssertionError("不应检查方块");
        }).getAsInt());
    }

    @Test
    public void searchIsBoundedAndFailsWithoutSafeHeight() {
        assertFalse(LandingHeight.find(64, () -> 256, 2, y -> y == 61 || y == 67).isPresent());
        int[] probes = { 0 };
        assertFalse(LandingHeight.find(96, () -> 256, 64, y -> {
            probes[0]++;
            return false;
        }).isPresent());
        assertEquals(129, probes[0]);
    }
}
