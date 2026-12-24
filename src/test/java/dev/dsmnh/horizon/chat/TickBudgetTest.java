package dev.dsmnh.horizon.chat;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import dev.dsmnh.horizon.chat.chat.WorldNames;
import dev.dsmnh.horizon.chat.config.Config;
import dev.dsmnh.horizon.chat.util.MainThread;

public class TickBudgetTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @After public void clear() {
        MainThread.clear();
    }

    @Test public void slowTaskDefersNextWithoutReordering() {
        StringBuilder seen = new StringBuilder();
        MainThread.submit(() -> {
            seen.append('a');
            long start = System.nanoTime();
            while (System.nanoTime() - start < 2000000L) { /* 模拟耗时任务 */ }
        });
        MainThread.submit(() -> seen.append('b'));
        MainThread.drain();
        assertEquals("a", seen.toString());
        MainThread.submit(() -> seen.append('c'));
        MainThread.drain();
        MainThread.drain();
        assertEquals("abc", seen.toString());
    }

    @Test public void boundedQueueRetainsAcceptedTasks() {
        AtomicInteger count = new AtomicInteger();
        for (int i = 0; i < 513; i++) MainThread.submit(count::incrementAndGet);
        MainThread.drain();
        assertTrue(count.get() > 0 && count.get() <= 256);
        for (int i = 0; i < 512; i++) MainThread.drain();
        assertEquals(512, count.get());
        assertTrue(MainThread.summary().contains("0/512，峰值 512，丢弃 1"));
        MainThread.clear();
        assertTrue(MainThread.summary().contains("0/512，峰值 0，丢弃 0"));
    }

    private void editWorld() throws Exception {
        WorldNames.init(temp.getRoot());
        File file = new File(temp.getRoot(), WorldNames.FILE_NAME);
        long stamp = file.lastModified();
        Files.write(file.toPath(), "worlds:\n  '184': '巢都'\n".getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(file.toPath(), FileTime.fromMillis(stamp + 10000));
    }

    @Test public void manualEditVisibleAfterHundredTicks() throws Exception {
        editWorld();
        for (int i = 1; i < 100; i++) WorldNames.reloadIfChanged();
        assertNull(WorldNames.worldNameOf(184));
        WorldNames.reloadIfChanged();
        assertEquals("巢都", WorldNames.worldNameOf(184));
    }

    @Test public void commandBeforeNextPollPreservesExternalEdit() throws Exception {
        editWorld();
        assertTrue(WorldNames.setWorld(7, "森林"));
        assertEquals("森林", WorldNames.worldNameOf(7));
        WorldNames.init(temp.getRoot());
        assertEquals("巢都", WorldNames.worldNameOf(184));
    }

    @Test public void deletingTeleportOptionsRestoresDefaults() throws Exception {
        Config.init(temp.getRoot());
        File cfg = new File(temp.getRoot(), "config.yml");
        Files.write(cfg.toPath(), "teleport:\n  spawn-search: 0\n  load-dimension: false\n".getBytes(StandardCharsets.UTF_8));
        Config.reload();
        assertEquals(0, Config.teleportSpawnSearch);
        assertFalse(Config.teleportLoadDimension);
        Files.write(cfg.toPath(), "teleport:\n".getBytes(StandardCharsets.UTF_8));
        Config.reload();
        assertNull(Config.lastError);
        assertEquals(16, Config.teleportSpawnSearch);
        assertTrue(Config.teleportLoadDimension);
    }
}
