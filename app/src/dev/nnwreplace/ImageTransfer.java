package dev.nnwreplace;

import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.function.LongConsumer;
import java.util.function.Consumer;

final class ImageTransfer implements AutoCloseable {
    @FunctionalInterface
    interface Source {
        InputStream open() throws IOException;
    }
    private final ServerSocket server;
    private final byte[] token = new byte[24];
    private volatile Socket client;
    private volatile boolean closed;

    ImageTransfer() throws IOException {
        new SecureRandom().nextBytes(token);
        server = new ServerSocket();
        try {
            server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 2);
            server.setSoTimeout(1000);
        } catch (IOException error) {
            server.close();
            throw error;
        }
    }

    String token() {
        var hex = new StringBuilder();
        for (byte value : token) hex.append(String.format(Locale.ROOT, "%02x", value & 255));
        return hex.toString();
    }

    int port() {
        return server.getLocalPort();
    }

    void start(Source source, LongConsumer progress, Consumer<Exception> failure) {
        new Thread(() -> serve(source, progress, failure), "image-import").start();
    }

    private void serve(Source source, LongConsumer progress, Consumer<Exception> failure) {
        byte[] expected = token().getBytes(StandardCharsets.US_ASCII);
        long deadline = android.os.SystemClock.elapsedRealtime() + 30000;
        try {
            while (!closed && android.os.SystemClock.elapsedRealtime() < deadline) {
                try (Socket connection = server.accept()) {
                    client = connection;
                    if (closed) return;
                    connection.setSoTimeout(1000);
                    var input = new DataInputStream(connection.getInputStream());
                    if (!MessageDigest.isEqual(expected, input.readNBytes(expected.length))) continue;
                    try {
                        send(source, progress, connection);
                    } catch (IOException | SecurityException error) {
                        if (!closed) failure.accept(error);
                    }
                    return;
                } catch (SocketTimeoutException timeout) {
                    // Keep listening for Termux until the connection deadline.
                } finally {
                    client = null;
                }
            }
        } catch (IOException error) {
            if (!closed) failure.accept(error);
        } finally {
            close();
        }
    }

    private void send(Source source, LongConsumer progress, Socket connection) throws IOException {
        try (var file = source.open()) {
            if (file == null) throw new IOException("Cannot open the selected image.");
            var wire = new DataOutputStream(new BufferedOutputStream(connection.getOutputStream()));
            byte[] chunk = new byte[256 * 1024];
            long written = 0;
            long reported = 0;
            int count;
            while (!closed && (count = file.read(chunk)) >= 0) {
                if (count == 0) continue;
                wire.writeInt(count);
                wire.write(chunk, 0, count);
                written += count;
                if (written - reported >= 8 * 1024 * 1024) {
                    progress.accept(written);
                    reported = written;
                }
            }
            if (closed) return;
            progress.accept(written);
            wire.writeInt(0);
            wire.flush();
        }
    }

    @Override
    public void close() {
        closed = true;
        Socket active = client;
        try {
            if (active != null) active.close();
        } catch (IOException ignored) {
        }
        try {
            server.close();
        } catch (IOException ignored) {
        }
    }
}
