package dev.nnwreplace;

import android.content.Context;
import android.net.Uri;
import android.system.ErrnoException;
import android.system.Os;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

final class NativeVm {
    private final Context context;
    private final File directory;
    private volatile Process process;

    NativeVm(Context context) {
        this.context = context;
        directory = new File(context.getFilesDir(), "vm");
    }

    String socketPath() {
        return new File(directory, "display").getPath();
    }

    File image() {
        return new File(directory, "guest.img");
    }

    void importImage(Uri uri) throws IOException {
        Files.createDirectories(directory.toPath());
        File staging = File.createTempFile("import-", ".tmp", directory);
        try {
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Could not open the selected file.");
                Files.copy(in, staging.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            format(staging);
            Files.move(staging.toPath(), image().toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staging.toPath());
        }
    }

    private String format(File file) throws IOException {
        try (var in = new RandomAccessFile(file, "r")) {
            if (in.length() >= 72 && in.readInt() == 0x514649fb) {
                int version = in.readInt();
                if ((version != 2 && version != 3) || in.readLong() != 0 || in.readInt() != 0
                        || (version == 3 && (in.length() < 104 || externalData(in)))) {
                    throw new IOException("This QCOW2 image needs an external file or uses an unsupported header.");
                }
                return "qcow2";
            }
            byte[] descriptor = new byte[5];
            for (int sector = 16; sector < 32 && in.length() > sector * 2048L + 6; sector++) {
                in.seek(sector * 2048L + 1);
                in.readFully(descriptor);
                if (Arrays.equals(descriptor, new byte[]{'C', 'D', '0', '0', '1'})) return "iso";
            }
        }
        throw new IOException("Choose a bootable x86-64 ISO or standalone QCOW2. Phone ROM archives use a different format.");
    }

    private boolean externalData(RandomAccessFile in) throws IOException {
        in.seek(72);
        return (in.readLong() & 4) != 0;
    }

    void start(int ram, int cpus) throws Exception {
        File source = image();
        String kind = format(source);
        if (isRunning()) throw new IOException("Stop the current VM first.");
        Files.createDirectories(directory.toPath());
        Files.deleteIfExists(new File(socketPath()).toPath());
        File bios = new File(directory, "bios");
        File libs = new File(directory, "libraries");
        Files.createDirectories(bios.toPath());
        Files.createDirectories(libs.toPath());
        JSONObject libraries;
        try (InputStream manifest = context.getAssets().open("engine/libraries.json")) {
            libraries = new JSONObject(new String(manifest.readAllBytes(), StandardCharsets.UTF_8));
        }
        File nativeDir = new File(context.getApplicationInfo().nativeLibraryDir);
        var keys = libraries.keys();
        while (keys.hasNext()) {
            String name = keys.next();
            if (name.equals("qemu-system-x86_64")) continue;
            File link = new File(libs, name);
            try {
                Files.deleteIfExists(link.toPath());
                Os.symlink(new File(nativeDir, libraries.getString(name)).getPath(), link.getPath());
            } catch (ErrnoException error) {
                throw new IOException("Could not prepare the VM libraries.", error);
            }
        }
        copyAssets("engine/bios", bios);
        String executable = new File(nativeDir, libraries.getString("qemu-system-x86_64")).getPath();
        var args = new java.util.ArrayList<>(Arrays.asList(executable, "-L", bios.getPath(),
                "-machine", "pc,accel=tcg", "-cpu", "max", "-m", String.valueOf(ram), "-smp", String.valueOf(cpus),
                "-display", "none", "-vga", "std", "-nic", "none", "-monitor", "none",
                "-serial", "none", "-parallel", "none", "-no-reboot",
                "-device", "qemu-xhci", "-device", "usb-tablet", "-vnc", "unix:" + socketPath()));
        if (kind.equals("iso")) {
            args.addAll(Arrays.asList("-cdrom", source.getPath(), "-boot", "order=d"));
        } else {
            args.addAll(Arrays.asList("-drive", "file=" + source.getPath() + ",if=ide,format=qcow2,snapshot=on"));
        }
        var builder = new ProcessBuilder(args).directory(directory).redirectErrorStream(true);
        builder.environment().put("LD_LIBRARY_PATH", libs.getPath());
        builder.environment().put("TMPDIR", directory.getPath());
        builder.environment().put("HOME", directory.getPath());
        Process active = builder.redirectOutput(log()).start();
        process = active;
        if (active.waitFor(350, TimeUnit.MILLISECONDS)) throw new IOException(diagnostics());
        Thread limit = new Thread(() -> {
            try {
                if (!active.waitFor(2, TimeUnit.HOURS)) active.destroyForcibly();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                active.destroyForcibly();
            }
        }, "vm-session-limit");
        limit.start();
    }

    private void copyAssets(String path, File target) throws IOException {
        String[] children = context.getAssets().list(path);
        if (children.length == 0) {
            try (InputStream data = context.getAssets().open(path)) {
                Files.copy(data, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return;
        }
        Files.createDirectories(target.toPath());
        for (String name : children) copyAssets(path + "/" + name, new File(target, name));
    }

    boolean isRunning() {
        Process active = process;
        return active != null && active.isAlive();
    }

    void stop() {
        Process active = process;
        if (active != null && active.isAlive()) active.destroyForcibly();
    }

    void stopAndWait() throws IOException, InterruptedException {
        Process active = process;
        stop();
        if (active != null && !active.waitFor(5, TimeUnit.SECONDS)) {
            throw new IOException("QEMU did not stop in time.");
        }
    }

    private File log() {
        return new File(directory, "qemu.log");
    }

    String diagnostics() {
        try (var file = new RandomAccessFile(log(), "r")) {
            file.seek(Math.max(0, file.length() - 4096));
            byte[] tail = new byte[(int) (file.length() - file.getFilePointer())];
            file.readFully(tail);
            String text = new String(tail, StandardCharsets.UTF_8).strip();
            if (!text.isEmpty()) return text;
        } catch (IOException ignored) {
            // The engine may not have started.
        }
        return isRunning() ? "QEMU is running. Guest boot status is unknown." : "QEMU is stopped.";
    }
}
