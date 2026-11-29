package dev.nnwreplace;

import android.content.ContentResolver;
import android.net.Uri;

import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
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

final class ImageTransfer implements AutoCloseable {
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

    void start(ContentResolver resolver, Uri uri, LongConsumer progress) {
        new Thread(() -> serve(resolver, uri, progress), "image-import").start();
    }

    private void serve(ContentResolver resolver, Uri uri, LongConsumer progress) {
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
                    send(resolver, uri, progress, connection);
                    return;
                } catch (SocketTimeoutException timeout) {
                    // Continue listening for Termux until the connection deadline.
                } finally {
                    client = null;
                }
            }
        } catch (IOException | SecurityException error) {
            // A truncated stream makes the Termux importer reject the file.
        } finally {
            close();
        }
    }

    private void send(ContentResolver resolver, Uri uri, LongConsumer progress, Socket connection)
            throws IOException {
        try (var file = resolver.openInputStream(uri);
             var wire = new DataOutputStream(new BufferedOutputStream(connection.getOutputStream()))) {
            if (file == null) throw new IOException("Cannot open selected image.");
            byte[] chunk = new byte[256 * 1024];
            long written = 0;
            long reported = 0;
            int count;
            while ((count = file.read(chunk)) >= 0) {
                if (count == 0) continue;
                wire.writeInt(count);
                wire.write(chunk, 0, count);
                written += count;
                if (written - reported >= 8 * 1024 * 1024) {
                    progress.accept(written);
                    reported = written;
                }
            }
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
