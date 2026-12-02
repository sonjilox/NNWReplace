package dev.nnwreplace;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

enum GuestImage {
    ISO, QCOW2;

    private static final int SECTOR = 2048;
    static final int PROBE_BYTES = 32 * SECTOR;

    static GuestImage inspect(InputStream stream) throws IOException {
        byte[] bytes = new DataInputStream(stream).readNBytes(PROBE_BYTES);
        ByteBuffer header = ByteBuffer.wrap(bytes);
        if (has(bytes, 0, "QFI\u00fb")) {
            if (bytes.length < 72) throw new IOException("This QCOW2 header is incomplete.");
            int version = header.getInt(4);
            if ((version != 2 && version != 3)
                    || (version == 3 && bytes.length < 104)) {
                throw new IOException("This QCOW2 header version is unsupported or incomplete.");
            }
            if (header.getLong(8) != 0 || header.getInt(16) != 0
                    || (version == 3 && (header.getLong(72) & 4) != 0)) {
                throw new IOException("This QCOW2 references another file. Choose a standalone disk image.");
            }
            return QCOW2;
        }
        for (int sector = 16; sector < 32; sector++) {
            int offset = sector * SECTOR;
            if (has(bytes, offset + 1, "CD001") && (bytes[offset] & 255) == 0
                    && has(bytes, offset + 7, "EL TORITO SPECIFICATION")) return ISO;
        }
        if (has(bytes, 0, "PK\u0003\u0004") || has(bytes, 0, "PK\u0005\u0006")
                || has(bytes, 0, "\u001f\u008b") || has(bytes, 0, "\u00fd7zXZ\u0000")
                || has(bytes, 257, "ustar")) {
            throw new IOException("This is an archive. If it contains a complete x86-64 VM image, "
                    + "extract the ISO or QCOW2 first. Phone Recovery, OTA and Fastboot packages require their target device.");
        }
        if (has(bytes, 0, "ANDROID!") || has(bytes, 0, "VNDRBOOT") || has(bytes, 0, "AVB0")
                || has(bytes, 0, "CrAU") || has(bytes, 0, "\u003a\u00ff\u0026\u00ed")
                || has(bytes, 1080, "\u0053\u00ef") || has(bytes, 1024, "\u00e2\u00e1\u00f5\u00e0")) {
            throw new IOException("This looks like an Android partition or update payload. A GSI or "
                    + "phone system image needs a compatible kernel and vendor stack. Choose a complete VM image.");
        }
        if (bytes.length < 512) throw new IOException("This file is empty or too short to be a VM image.");
        if (has(bytes, 16 * SECTOR + 1, "CD001")) {
            throw new IOException("This ISO has no supported boot record. Choose an x86-64 BIOS bootable ISO.");
        }
        throw new IOException("Unrecognized image. Choose an x86-64 BIOS bootable ISO or standalone QCOW2.");
    }

    private static boolean has(byte[] data, int offset, String signature) {
        byte[] expected = signature.getBytes(StandardCharsets.ISO_8859_1);
        if (offset + expected.length > data.length) return false;
        for (int i = 0; i < expected.length; i++) {
            if (expected[i] != data[offset + i]) return false;
        }
        return true;
    }
}
