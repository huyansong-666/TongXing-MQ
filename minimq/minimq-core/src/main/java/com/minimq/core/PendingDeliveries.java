package com.minimq.core;

import com.minimq.common.model.Message;
import com.minimq.core.delay.DelayService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.file.*;
import java.util.Base64;
import java.util.Properties;
import java.util.UUID;
import com.minimq.core.store.TopicStore;

/** One durable record per pending timer. A crash after append can cause redelivery. */
final class PendingDeliveries {
    private static final Logger log = LoggerFactory.getLogger(PendingDeliveries.class);
    interface Delivery {
        void append(TopicStore store, Message message, int queue);
    }
    private final DelayService timer;
    private final Delivery deliver;

    PendingDeliveries(DelayService timer, Delivery deliver) {
        this.timer = timer;
        this.deliver = deliver;
    }

    void add(TopicStore store, Message msg, int queue, long delay) {
        long due = System.currentTimeMillis() + delay;
        String id = UUID.randomUUID().toString();
        Path directory = store.dir().resolve("pending-deliveries");
        Path temp = directory.resolve(id + ".tmp");
        Path record = directory.resolve(id + ".pending");
        Properties fields = new Properties();
        fields.setProperty("topic", msg.topic);
        fields.setProperty("queue", Integer.toString(queue));
        fields.setProperty("retry", Integer.toString(msg.retryCount));
        fields.setProperty("due", Long.toString(due));
        if (msg.key != null) fields.setProperty("key", msg.key);
        if (msg.body != null) fields.setProperty("body", Base64.getEncoder().encodeToString(msg.body));
        try {
            Files.createDirectories(directory);
            try (FileOutputStream output = new FileOutputStream(temp.toFile())) {
                fields.store(output, null);
                output.getFD().sync();
            }
            Files.move(temp, record, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot persist delayed delivery", e);
        }
        schedule(store, record, fields, due);
    }

    void restore(TopicStore store) throws IOException {
        Path directory = store.dir().resolve("pending-deliveries");
        if (!Files.isDirectory(directory)) return;
        try (DirectoryStream<Path> records = Files.newDirectoryStream(directory, "*.pending")) {
            for (Path record : records) {
                Properties fields = new Properties();
                try (InputStream input = Files.newInputStream(record)) {
                    fields.load(input);
                }
                schedule(store, record, fields, Long.parseLong(fields.getProperty("due")));
            }
        }
    }

    private void schedule(TopicStore store, Path record, Properties fields, long due) {
        String body = fields.getProperty("body");
        Message msg = new Message(fields.getProperty("topic"), fields.getProperty("key"),
                body == null ? null : Base64.getDecoder().decode(body));
        msg.retryCount = Integer.parseInt(fields.getProperty("retry"));
        int queue = Integer.parseInt(fields.getProperty("queue"));
        timer.schedule(Math.max(1, due - System.currentTimeMillis()), () -> {
            try {
                if (Files.notExists(record)) return; // Topic was removed while the timer was pending.
                deliver.append(store, msg, queue);
                Files.delete(record);
            } catch (RuntimeException | IOException e) {
                log.warn("Delayed delivery pending at {}", record, e);
                schedule(store, record, fields, System.currentTimeMillis() + 5000);
            }
        });
    }
}
