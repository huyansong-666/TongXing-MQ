package com.minimq.core.store;

import com.minimq.common.constant.MQConstants;
import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/**
 * 消息二进制编码格式（定长头 + 变长 key/body）。
 *
 * <pre>
 * offset  field        type     说明
 * 0       totalSize    int      整条记录长度（含头）
 * 4       magic        int      0x4D51_0001
 * 8       crc32        int      从 offset 字段起算的 CRC32
 * 12      offset       long     逻辑位点
 * 20      timestamp    long     写入时间戳
 * 28      retryCount   int      重试次数
 * 32      keyLength    int      key 字节数
 * 36      key          bytes
 * 36+k    bodyLength   int      消息体字节数
 * 40+k    body         bytes
 * </pre>
 */
public final class RecordCodec {

    private RecordCodec() {
    }

    public static final int MAGIC = 0x4D51_0001; // 'MQ'
    public static final int FIXED_HEADER_SIZE = 40;
    public static final int TOTAL_SIZE_POS = 0;
    public static final int MAGIC_POS = 4;
    public static final int CRC_POS = 8;
    public static final int CRC_START = 12;

    public static final int MAX_KEY_BYTES = 4096;
    public static final int MAX_RECORD_BYTES = MQConstants.MAX_MESSAGE_BODY_BYTES + 64 * 1024;

    public static ByteBuffer encode(MessageRecord record) {
        byte[] keyBytes = record.key == null ? null : record.key.getBytes(StandardCharsets.UTF_8);
        int keyLen = keyBytes == null ? 0 : keyBytes.length;
        byte[] body = record.body;
        int bodyLen = body == null ? 0 : body.length;
        if (keyLen > MAX_KEY_BYTES) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "key too large: " + keyLen);
        }
        int totalSize = FIXED_HEADER_SIZE + keyLen + bodyLen;
        if (totalSize > MAX_RECORD_BYTES) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "message too large: " + totalSize);
        }
        ByteBuffer buffer = ByteBuffer.allocate(totalSize);
        buffer.putInt(totalSize);
        buffer.putInt(MAGIC);
        buffer.putInt(0); // crc 占位
        buffer.putLong(record.offset);
        buffer.putLong(record.timestamp);
        buffer.putInt(record.retryCount);
        buffer.putInt(keyLen);
        if (keyLen > 0) {
            buffer.put(keyBytes);
        }
        buffer.putInt(bodyLen);
        if (bodyLen > 0) {
            buffer.put(body);
        }
        byte[] array = buffer.array();
        CRC32 crc32 = new CRC32();
        crc32.update(array, CRC_START, totalSize - CRC_START);
        buffer.putInt(CRC_POS, (int) crc32.getValue());
        record.size = totalSize;
        buffer.flip();
        return buffer;
    }

    /**
     * 解码一条完整记录（buffer 的 position 指向记录起点，解码后 position 前进 totalSize）。
     */
    public static MessageRecord decode(ByteBuffer buffer) {
        int start = buffer.position();
        if (buffer.remaining() < FIXED_HEADER_SIZE) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "record too short, remaining=" + buffer.remaining());
        }
        int totalSize = buffer.getInt(start + TOTAL_SIZE_POS);
        int magic = buffer.getInt(start + MAGIC_POS);
        if (magic != MAGIC) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "bad magic: 0x" + Integer.toHexString(magic));
        }
        if (totalSize < FIXED_HEADER_SIZE || totalSize > MAX_RECORD_BYTES) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "bad record size: " + totalSize);
        }
        if (buffer.remaining() < totalSize) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "incomplete record, need=" + totalSize
                    + ", remaining=" + buffer.remaining());
        }
        int crc = buffer.getInt(start + CRC_POS);
        long offset = buffer.getLong(start + 12);
        long timestamp = buffer.getLong(start + 20);
        int retryCount = buffer.getInt(start + 28);
        int keyLen = buffer.getInt(start + 32);
        if (keyLen < 0 || keyLen > MAX_KEY_BYTES) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "bad key length: " + keyLen);
        }
        int bodyLenPosition = start + 36 + keyLen;
        if (bodyLenPosition + 4 > start + totalSize) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "bad key length, overflow: " + keyLen);
        }
        int bodyLen = buffer.getInt(bodyLenPosition);
        if (bodyLen < 0 || bodyLen > MAX_RECORD_BYTES) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "bad body length: " + bodyLen);
        }
        int expected = FIXED_HEADER_SIZE + keyLen + bodyLen;
        if (expected != totalSize) {
            throw new MiniMQException(ErrorCode.STORE_ERROR,
                    "record length mismatch, expected=" + expected + ", actual=" + totalSize);
        }

        ByteBuffer crcView = buffer.duplicate();
        crcView.position(start + CRC_START).limit(start + totalSize);
        CRC32 crc32 = new CRC32();
        if (crcView.hasArray()) {
            crc32.update(crcView.array(), crcView.arrayOffset() + crcView.position(), crcView.remaining());
        } else {
            byte[] tmp = new byte[crcView.remaining()];
            crcView.get(tmp);
            crc32.update(tmp);
        }
        if ((int) crc32.getValue() != crc) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "crc check failed at offset=" + offset);
        }

        String key = null;
        if (keyLen > 0) {
            byte[] keyBytes = new byte[keyLen];
            ByteBuffer keyView = buffer.duplicate();
            keyView.position(start + 36);
            keyView.get(keyBytes);
            key = new String(keyBytes, StandardCharsets.UTF_8);
        }
        byte[] body = new byte[bodyLen];
        if (bodyLen > 0) {
            ByteBuffer bodyView = buffer.duplicate();
            bodyView.position(bodyLenPosition + 4);
            bodyView.get(body);
        }

        MessageRecord record = new MessageRecord();
        record.offset = offset;
        record.timestamp = timestamp;
        record.retryCount = retryCount;
        record.key = key;
        record.body = body;
        record.size = totalSize;

        buffer.position(start + totalSize);
        return record;
    }
}
