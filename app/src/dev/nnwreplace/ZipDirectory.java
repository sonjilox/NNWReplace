package dev.nnwreplace;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

final class ZipDirectory {
    private static final long UINT_MAX = 0xffffffffL;
    private final FileChannel channel;
    private final long size;

    ZipDirectory(FileChannel channel) throws IOException {
        this.channel = channel;
        size = channel.size();
    }

    String scan(Consumer<String> names) throws IOException {
        int length = (int) Math.min(size, 65557);
        ByteBuffer tail = read(size - length, length);
        int end = length - 22;
        while (end >= 0 && (tail.getInt(end) != 0x06054b50
                || end + 22 + u16(tail, end + 20) != length)) end--;
        if (end < 0) throw new IOException("ZIP directory was not found.");
        if (u16(tail, end + 4) != 0 || u16(tail, end + 6) != 0) {
            throw new IOException("Multi-volume ZIPs are unsupported.");
        }
        long count = u16(tail, end + 10);
        long directorySize = u32(tail, end + 12);
        long offset = u32(tail, end + 16);
        if (count == 65535 || directorySize == UINT_MAX || offset == UINT_MAX) {
            ByteBuffer locator = read(size - length + end - 20, 20);
            if (locator.getInt(0) != 0x07064b50 || locator.getInt(4) != 0 || locator.getInt(16) != 1) {
                throw new IOException("Invalid ZIP64 locator.");
            }
            ByteBuffer record = read(locator.getLong(8), 56);
            if (record.getInt(0) != 0x06064b50 || record.getInt(16) != 0 || record.getInt(20) != 0) {
                throw new IOException("Invalid ZIP64 directory.");
            }
            count = record.getLong(32);
            directorySize = record.getLong(40);
            offset = record.getLong(48);
        }
        if (count < 0 || count > 100000 || offset < 0 || directorySize < 0
                || offset > size || directorySize > size - offset) {
            throw new IOException("Invalid or oversized ZIP directory.");
        }
        long limit = offset + directorySize;
        String metadata = "";
        for (long index = 0; index < count; index++) {
            ByteBuffer entry = read(offset, 46);
            if (entry.getInt(0) != 0x02014b50) throw new IOException("Invalid ZIP directory entry.");
            int nameLength = u16(entry, 28);
            int extraLength = u16(entry, 30);
            long next = offset + 46L + nameLength + extraLength + u16(entry, 32);
            if (next > limit) throw new IOException("Truncated ZIP directory entry.");
            if (nameLength <= 1024) {
                String name = new String(read(offset + 46, nameLength).array(), StandardCharsets.UTF_8);
                if (!name.endsWith("/")) names.accept(name);
                if (name.equals("META-INF/com/android/metadata") && metadata.isEmpty()
                        && u32(entry, 42) != UINT_MAX && (u16(entry, 8) & 1) == 0) {
                    metadata = metadata(u32(entry, 42), u32(entry, 20), u32(entry, 24), u16(entry, 10));
                }
            }
            offset = next;
        }
        return metadata;
    }

    private String metadata(long offset, long compressed, long uncompressed, int method)
            throws IOException {
        if (compressed > 32768 || uncompressed > 16384 || (method != 0 && method != 8)) return "";
        ByteBuffer header = read(offset, 30);
        if (header.getInt(0) != 0x04034b50) return "";
        long start = offset + 30L + u16(header, 26) + u16(header, 28);
        byte[] bytes = read(start, (int) compressed).array();
        if (method == 8) {
            var inflater = new Inflater(true);
            try (var stream = new InflaterInputStream(new ByteArrayInputStream(bytes), inflater)) {
                bytes = stream.readNBytes(16385);
            } finally {
                inflater.end();
            }
        }
        return bytes.length == uncompressed ? new String(bytes, StandardCharsets.UTF_8) : "";
    }

    private ByteBuffer read(long offset, int length) throws IOException {
        if (offset < 0 || offset > size || length > size - offset) throw new EOFException("Truncated ZIP.");
        ByteBuffer buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        while (buffer.hasRemaining()) {
            int bytes = channel.read(buffer, offset + buffer.position());
            if (bytes <= 0) throw new EOFException("Truncated ZIP.");
        }
        return buffer;
    }

    private static int u16(ByteBuffer buffer, int offset) {
        return Short.toUnsignedInt(buffer.getShort(offset));
    }

    private static long u32(ByteBuffer buffer, int offset) {
        return Integer.toUnsignedLong(buffer.getInt(offset));
    }
}
