package dev.dsmnh.horizon.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VoltageRotationTest {

    @Test
    public void stableRosterIsVisitedOncePerHundredTicks() {
        for (int size : new int[] { 1, 37, 100, 148 }) {
            VoltageRotation rotation = new VoltageRotation();
            int[] visits = new int[size];
            for (int tick = 0; tick < 100; tick++) {
                int count = rotation.budget(size);
                assertTrue(count <= (size <= 100 ? 1 : 2));
                for (int i = 0; i < count; i++) visits[rotation.next(size)]++;
            }
            for (int n : visits) assertEquals(1, n);
        }
    }

    @Test
    public void cursorSurvivesPlayersLeaving() {
        VoltageRotation rotation = new VoltageRotation();
        rotation.next(100);
        rotation.next(100);
        assertEquals(0, rotation.next(1));
        assertEquals(0, rotation.budget(0));
        assertEquals(0, rotation.next(100));
    }

    @Test
    public void sixtySecondPeriodVisitsSeventyPlayersOnce() {
        VoltageRotation rotation = new VoltageRotation(20 * 60);
        int visits = 0;
        for (int tick = 0; tick < 20 * 60; tick++) visits += rotation.budget(70);
        assertEquals(70, visits);
    }
}
