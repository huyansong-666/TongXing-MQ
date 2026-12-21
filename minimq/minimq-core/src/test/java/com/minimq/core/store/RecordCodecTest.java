package com.minimq.core.store;

import com.minimq.common.exception.MiniMQException;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RecordCodecTest {

    @Test
    void shouldEncodeAndDecodeAllFields() {
        byte[] body = "hello-minimq".getBytes(StandardCharsets.UTF_8);
        MessageRecord record = new MessageRecord(42, 1700000000000L, 2, "order-123", body);
        ByteBuffer buffer = RecordCodec.encode(record);

        assertEquals(RecordCodec.FIXED_HEADER_SIZE + "order-123".length() + body.length, record.size);
        MessageRecord decoded = RecordCodec.decode(buffer);

        assertEquals(42, decoded.offset);
        assertEquals(1700000000000L, decoded.timestamp);
        assertEquals(2, decoded.retryCount);
        assertEquals("order-123", decoded.key);
        assertArrayEquals(body, decoded.body);
        assertEquals(record.size, decoded.size);
    }

    @Test
    void shouldSupportEmptyKeyAndEmptyBody() {
        MessageRecord record = new MessageRecord(7, System.currentTimeMillis(), 0, null, new byte[0]);
        MessageRecord decoded = RecordCodec.decode(RecordCodec.encode(record));
        assertEquals(7, decoded.offset);
        assertNull(decoded.key);
        assertEquals(0, decoded.body.length);
    }

    @Test
    void shouldRejectCorruptedCrc() {
        ByteBuffer encoded = RecordCodec.encode(new MessageRecord(1, System.currentTimeMillis(), 0, "k",
                "crc-check".getBytes(StandardCharsets.UTF_8)));
        byte[] bytes = new byte[encoded.remaining()];
        encoded.get(bytes);
        bytes[RecordCodec.CRC_START] ^= 0x7F;
        assertThrows(MiniMQException.class, () -> RecordCodec.decode(ByteBuffer.wrap(bytes)));
    }

    @Test
    void shouldRejectBadMagic() {
        ByteBuffer encoded = RecordCodec.encode(new MessageRecord(1, System.currentTimeMillis(), 0, "k",
                "magic-check".getBytes(StandardCharsets.UTF_8)));
        byte[] bytes = new byte[encoded.remaining()];
        encoded.get(bytes);
        bytes[RecordCodec.MAGIC_POS] = 0;
        assertThrows(MiniMQException.class, () -> RecordCodec.decode(ByteBuffer.wrap(bytes)));
    }

    @Test
    void shouldRejectTruncatedRecord() {
        ByteBuffer encoded = RecordCodec.encode(new MessageRecord(1, System.currentTimeMillis(), 0, "k",
                "truncated".getBytes(StandardCharsets.UTF_8)));
        byte[] bytes = new byte[encoded.remaining()];
        encoded.get(bytes);
        ByteBuffer truncated = ByteBuffer.wrap(bytes, 0, bytes.length - 2);
        assertThrows(MiniMQException.class, () -> RecordCodec.decode(truncated));
    }
}
