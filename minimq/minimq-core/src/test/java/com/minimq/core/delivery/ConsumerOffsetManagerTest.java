package com.minimq.core.delivery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsumerOffsetManagerTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldCommitMonotonicallyAndPersist() throws IOException {
        ConsumerOffsetManager manager = new ConsumerOffsetManager(tempDir);
        assertEquals(0L, manager.getOffset("group-a", "topic-a", 0));

        assertEquals(5L, manager.commit("group-a", "topic-a", 0, 5));
        assertEquals(5L, manager.commit("group-a", "topic-a", 0, 3), "位点不允许回退");
        manager.commit("group-a", "topic-a", 1, 2);
        manager.commit("group-b", "topic-a", 0, 7);
        manager.flush();
        manager.close();

        ConsumerOffsetManager reopened = new ConsumerOffsetManager(tempDir);
        assertEquals(5L, reopened.getOffset("group-a", "topic-a", 0));
        assertEquals(2L, reopened.getOffset("group-a", "topic-a", 1));
        assertEquals(7L, reopened.getOffset("group-b", "topic-a", 0));
        assertTrue(reopened.groups().contains("group-a"));
        assertTrue(reopened.groups().contains("group-b"));

        Map<Integer, Long> offsets = reopened.offsetsOf("group-a", "topic-a");
        assertEquals(5L, offsets.get(0));
        assertEquals(2L, offsets.get(1));
        reopened.close();
    }

    @Test
    void shouldRemoveTopicOffsets() throws IOException {
        ConsumerOffsetManager manager = new ConsumerOffsetManager(tempDir);
        manager.commit("group-a", "topic-a", 0, 5);
        manager.commit("group-a", "topic-b", 0, 6);
        manager.removeTopic("topic-a");
        assertEquals(0L, manager.getOffset("group-a", "topic-a", 0));
        assertEquals(6L, manager.getOffset("group-a", "topic-b", 0));
        manager.close();
    }
}
