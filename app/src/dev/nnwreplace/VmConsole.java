package dev.nnwreplace;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.EOFException;
import java.net.InetSocketAddress;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

final class VmConsole extends View {
    private static final byte[] RFB_VERSION = "RFB 003.008\n".getBytes(StandardCharsets.US_ASCII);
    private static final int PORT = 15991;
    private static final int RAW = 0;
    private static final int DESKTOP_SIZE = -223;
    private static final int ROW_BATCH = 16;
    private static final int FRAME_INTERVAL_MS = 33;
    private static final int INPUT_QUEUE_CAPACITY = 512;
    private static final int INPUT_MOVE_LIMIT = INPUT_QUEUE_CAPACITY / 2;

    private final String password;
    private final Runnable onFrame;
    private final Consumer<String> onStage;
    private final Consumer<String> onFailure;
    private final Object frameLock = new Object();
    private final Object sendLock = new Object();
    private final ThreadPoolExecutor inputWriter = new ThreadPoolExecutor(1, 1, 0,
            TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(INPUT_QUEUE_CAPACITY),
            task -> new Thread(task, "local-vnc-input"));
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds = new RectF();
    private final Map<Integer, Integer> pressed = new HashMap<>();

    private volatile boolean closed;
    private volatile Socket socket;
    private volatile DataOutputStream output;
    private Bitmap bitmap;
    private int width, height;
    private int pointerId = -1;
    private boolean frameReceived;
    private long lastFrameRequest;
    private byte[] pixels = new byte[0];
    private int[] colors = new int[0];

    VmConsole(Context context, String password, Runnable onFrame, Consumer<String> onStage,
              Consumer<String> onFailure) {
        super(context);
        this.password = password;
        this.onFrame = onFrame;
        this.onStage = onStage;
        this.onFailure = onFailure;
        setContentDescription("Interactive guest display");
        setFocusable(true);
    }

    void connect() {
        new Thread(this::readConsole, "local-vnc").start();
    }

    void close() {
        closed = true;
        inputWriter.shutdownNow();
        disconnect();
        synchronized (frameLock) {
            bitmap = null;
        }
    }

    private void disconnect() {
        Socket current = socket;
        if (current != null) {
            try {
                current.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void stage(String message) {
        post(() -> {
            if (!closed) onStage.accept(message);
        });
    }

    private void readConsole() {
        String reason = "";
        for (int attempt = 1; attempt <= 2 && !closed; attempt++) {
            String phase = "The local display port";
            boolean retryable = false;
            try (Socket connection = new Socket()) {
                socket = connection;
                if (closed) return;
                stage(attempt == 1 ? "Connecting to the local display…"
                        : "Trying the local display again…");
                connection.connect(new InetSocketAddress("127.0.0.1", PORT), 3000);
                connection.setTcpNoDelay(true);
                connection.setSoTimeout(15000);
                var input = new DataInputStream(new BufferedInputStream(connection.getInputStream()));
                var wire = new DataOutputStream(connection.getOutputStream());
                phase = "QEMU's display greeting";
                stage("Local port connected. Waiting for QEMU to respond…");
                readBanner(input, wire);
                phase = "VNC authentication or display setup";
                handshake(input, wire);
                phase = "The first display frame";
                stage("Display authenticated. Waiting for the first frame…");
                connection.setSoTimeout(25000);
                output = wire;
                requestFrame(false);
                while (!closed) {
                    boolean hasPixels = readMessage(input);
                    if (hasPixels && !frameReceived) {
                        frameReceived = true;
                        connection.setSoTimeout(0);
                        post(() -> {
                            if (!closed) onFrame.run();
                        });
                    }
                }
                return;
            } catch (IOException | GeneralSecurityException | RuntimeException error) {
                retryable = !frameReceived && (error instanceof ConnectException
                        || error instanceof SocketTimeoutException || error instanceof EOFException);
                if (error instanceof ConnectException) {
                    reason = "QEMU's local display port refused the connection.";
                } else if (error instanceof SocketTimeoutException) {
                    reason = phase + " timed out.";
                } else if (frameReceived) {
                    reason = "The guest display connection closed.";
                } else if (error instanceof EOFException) {
                    reason = "QEMU closed the connection during " + phase.toLowerCase(
                            java.util.Locale.ROOT) + ".";
                } else {
                    reason = "Could not open the guest display"
                            + (error.getMessage() == null ? "." : ": " + error.getMessage());
                }
            } catch (OutOfMemoryError error) {
                synchronized (frameLock) {
                    bitmap = null;
                }
                reason = "Phone memory ran low while displaying the guest. Close other apps and retry.";
            } finally {
                pixels = new byte[0];
                colors = new int[0];
                output = null;
                socket = null;
            }
            if (closed || !retryable || attempt == 2) break;
            stage(reason + " Retrying…");
            android.os.SystemClock.sleep(1500);
        }
        String failure = reason;
        post(() -> {
            if (!closed) onFailure.accept(failure);
        });
    }

    private void readBanner(DataInputStream input, DataOutputStream wire) throws IOException {
        byte[] banner = new byte[12];
        input.readFully(banner);
        if (!Arrays.equals(banner, RFB_VERSION)) throw new IOException("Unsupported RFB version");
        wire.write(RFB_VERSION);
    }

    private void handshake(DataInputStream input, DataOutputStream wire)
            throws IOException, GeneralSecurityException {
        int types = input.readUnsignedByte();
        boolean authenticated = false;
        for (int i = 0; i < types; i++) authenticated |= input.readUnsignedByte() == 2;
        if (!authenticated) throw new IOException("VNC password authentication required");

        wire.writeByte(2);
        byte[] challenge = new byte[16];
        input.readFully(challenge);
        byte[] key = password.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < key.length; i++) {
            key[i] = (byte) (Integer.reverse(key[i] & 0xff) >>> 24);
        }
        Cipher des = Cipher.getInstance("DES/ECB/NoPadding");
        des.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "DES"));
        wire.write(des.doFinal(challenge));
        if (input.readInt() != 0) throw new IOException("VNC authentication failed");

        wire.writeByte(1);
        resize(input.readUnsignedShort(), input.readUnsignedShort());
        input.readFully(new byte[16]);
        int nameLength = input.readInt();
        if (nameLength < 0 || nameLength > 4096) throw new IOException("Invalid desktop name");
        input.readFully(new byte[nameLength]);
        // Request little-endian RGB565 to halve raw framebuffer traffic.
        wire.write(new byte[]{0, 0, 0, 0, 16, 16, 0, 1, 0, 31,
                0, 63, 0, 31, 11, 5, 0, 0, 0, 0});
        wire.writeByte(2);
        wire.writeByte(0);
        wire.writeShort(2);
        wire.writeInt(DESKTOP_SIZE);
        wire.writeInt(RAW);
    }

    private void resize(int newWidth, int newHeight) throws IOException {
        if (newWidth < 1 || newHeight < 1 || newWidth > 2560 || newHeight > 1600) {
            throw new IOException("Unsupported display size");
        }
        synchronized (frameLock) {
            if (closed || (bitmap != null && width == newWidth && height == newHeight)) return;
            width = newWidth;
            height = newHeight;
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565);
        }
        postInvalidateOnAnimation();
    }

    private boolean readMessage(DataInputStream input) throws IOException {
        switch (input.readUnsignedByte()) {
            case 0:
                input.readUnsignedByte();
                int count = input.readUnsignedShort();
                boolean resized = false;
                boolean hasPixels = false;
                for (int i = 0; i < count; i++) {
                    int x = input.readUnsignedShort();
                    int y = input.readUnsignedShort();
                    int w = input.readUnsignedShort();
                    int h = input.readUnsignedShort();
                    int encoding = input.readInt();
                    if (encoding == DESKTOP_SIZE) {
                        resize(w, h);
                        resized = true;
                    } else if (encoding == RAW) {
                        readPixels(input, x, y, w, h);
                        hasPixels = true;
                    } else {
                        throw new IOException("Unsupported framebuffer encoding");
                    }
                }
                postInvalidateOnAnimation();
                requestFrame(!resized && (frameReceived || hasPixels));
                return hasPixels;
            case 2:
                return false; // Bell
            case 3:
                input.readFully(new byte[3]);
                int length = input.readInt();
                if (length < 0 || length > 1048576) throw new IOException("Invalid clipboard data");
                input.readFully(new byte[length]);
                return false;
            default:
                throw new IOException("Unsupported VNC message");
        }
    }

    private void readPixels(DataInputStream input, int x, int y, int w, int h)
            throws IOException {
        if (x + w > width || y + h > height || w == 0 || h == 0) {
            throw new IOException("Invalid framebuffer rectangle");
        }
        int batch = Math.min(ROW_BATCH, h);
        int capacity = width * ROW_BATCH;
        if (colors.length < capacity) {
            pixels = new byte[capacity * 2];
            colors = new int[capacity];
        }
        for (int row = 0; row < h && !closed; row += batch) {
            int rows = Math.min(batch, h - row);
            input.readFully(pixels, 0, rows * w * 2);
            for (int i = 0; i < rows * w; i++) {
                int j = i * 2;
                int rgb = (pixels[j] & 255) | (pixels[j + 1] & 255) << 8;
                colors[i] = 0xff000000 | (rgb & 0xf800) << 8
                        | (rgb & 0x07e0) << 5 | (rgb & 0x001f) << 3;
            }
            synchronized (frameLock) {
                if (bitmap != null) bitmap.setPixels(colors, 0, w, x, y + row, w, rows);
            }
        }
    }

    private void requestFrame(boolean incremental) throws IOException {
        if (incremental) {
            long remaining = FRAME_INTERVAL_MS
                    - (android.os.SystemClock.elapsedRealtime() - lastFrameRequest);
            if (remaining > 0) android.os.SystemClock.sleep(remaining);
        }
        if (closed) return;
        lastFrameRequest = android.os.SystemClock.elapsedRealtime();
        synchronized (sendLock) {
            DataOutputStream wire = output;
            if (wire == null) return;
            wire.writeByte(3);
            wire.writeBoolean(incremental);
            wire.writeShort(0);
            wire.writeShort(0);
            wire.writeShort(width);
            wire.writeShort(height);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Color.BLACK);
        synchronized (frameLock) {
            if (bitmap == null) return;
            float scale = Math.min((float) getWidth() / width, (float) getHeight() / height);
            float x = (getWidth() - width * scale) / 2;
            float y = (getHeight() - height * scale) / 2;
            bounds.set(x, y, x + width * scale, y + height * scale);
            canvas.drawBitmap(bitmap, null, bounds, paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (!bounds.contains(event.getX(), event.getY())) return false;
            pointerId = event.getPointerId(0);
        }
        int index = event.findPointerIndex(pointerId);
        if (index < 0) return true;
        boolean released = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                || (action == MotionEvent.ACTION_POINTER_UP && index == event.getActionIndex());
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_DOWN || released) {
            int x, y;
            synchronized (frameLock) {
                x = Math.max(0, Math.min(width - 1,
                        (int) ((event.getX(index) - bounds.left) / bounds.width() * width)));
                y = Math.max(0, Math.min(height - 1,
                        (int) ((event.getY(index) - bounds.top) / bounds.height() * height)));
            }
            send(new byte[]{5, (byte) (released ? 0 : 1), (byte) (x >>> 8), (byte) x,
                    (byte) (y >>> 8), (byte) y}, action == MotionEvent.ACTION_MOVE);
        }
        if (released) pointerId = -1;
        if (action == MotionEvent.ACTION_UP) performClick();
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    void key(int symbol) {
        sendKey(symbol, true);
        sendKey(symbol, false);
    }

    void type(String text) {
        text.codePoints().limit(128).filter(code -> code >= 32 && code < 127).forEach(this::key);
    }

    private void sendKey(int symbol, boolean down) {
        send(new byte[]{4, (byte) (down ? 1 : 0), 0, 0, (byte) (symbol >>> 24),
                (byte) (symbol >>> 16), (byte) (symbol >>> 8), (byte) symbol}, false);
    }

    private void send(byte[] event, boolean pointerMove) {
        DataOutputStream wire = output;
        if (closed || wire == null) return;
        // Leave room for releases and keyboard events when pointer updates back up.
        if (pointerMove && inputWriter.getQueue().size() >= INPUT_MOVE_LIMIT) return;
        try {
            inputWriter.execute(() -> writeInput(wire, event));
        } catch (RejectedExecutionException error) {
            // A stalled connection cannot safely skip key or button transitions.
            if (!closed && wire == output) disconnect();
        }
    }

    private void writeInput(DataOutputStream wire, byte[] event) {
        try {
            synchronized (sendLock) {
                if (!closed && wire == output) wire.write(event);
            }
        } catch (IOException error) {
            try {
                wire.close();
            } catch (IOException ignored) {
            }
        }
    }

    boolean keyboard(KeyEvent event) {
        int code = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_UP) {
            Integer symbol = pressed.remove(code);
            if (symbol == null) return false;
            sendKey(symbol, false);
            return true;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        int symbol;
        switch (code) {
            case KeyEvent.KEYCODE_ESCAPE: symbol = 0xff1b; break;
            case KeyEvent.KEYCODE_DEL: symbol = 0xff08; break;
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER: symbol = 0xff0d; break;
            case KeyEvent.KEYCODE_TAB: symbol = 0xff09; break;
            case KeyEvent.KEYCODE_DPAD_LEFT: symbol = 0xff51; break;
            case KeyEvent.KEYCODE_DPAD_UP: symbol = 0xff52; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: symbol = 0xff53; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: symbol = 0xff54; break;
            default:
                int character = event.getUnicodeChar();
                if (!Character.isValidCodePoint(character) || Character.isISOControl(character)) {
                    return false;
                }
                symbol = character < 256 ? character : 0x01000000 | character;
        }
        pressed.put(code, symbol);
        sendKey(symbol, true);
        return true;
    }
}
