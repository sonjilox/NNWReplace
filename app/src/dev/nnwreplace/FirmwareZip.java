package dev.nnwreplace;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

final class FirmwareZip {
    private static final Set<String> IMAGES = Set.of("boot", "init_boot", "vendor_boot",
            "recovery", "dtbo", "vbmeta", "vbmeta_system", "vbmeta_vendor", "super",
            "system", "system_ext", "vendor", "product", "odm");

    static String inspect(ContentResolver resolver, Uri uri, String hostDevice) throws IOException {
        var descriptor = resolver.openFileDescriptor(uri, "r");
        if (descriptor == null) throw new IOException("Could not open the selected file.");
        var components = new LinkedHashSet<String>();
        String metadata;
        try (var input = new ParcelFileDescriptor.AutoCloseInputStream(descriptor)) {
            metadata = new ZipDirectory(input.getChannel()).scan(path -> addComponent(components, path));
        } catch (IOException error) {
            throw new IOException("Could not read the ZIP directory. Choose an intact local ZIP in Downloads."
                    + (error.getMessage() == null ? "" : "\n\n" + error.getMessage()), error);
        }

        var report = new StringBuilder();
        if (components.isEmpty()) {
            report.append("No recognized Android partition images or OTA payload were found.");
        } else {
            report.append("Found in ZIP\n").append(String.join("\n", components));
        }
        if (components.contains("payload.bin")) {
            report.append("\n\nAn OTA payload may contain partitions that are not listed separately in the ZIP.");
        }
        for (String line : metadata.split("\r?\n")) {
            if (line.startsWith("pre-device=")) {
                appendTarget(report, line.substring("pre-device=".length()).trim(), hostDevice);
                break;
            }
        }
        if (report.indexOf("\n\nDeclared target") < 0) {
            report.append("\n\nNo readable target device was declared in OTA text metadata.");
        }
        return report.append("\n\nZIP inspection only. This does not verify the package signature "
                + "or install firmware.").toString();
    }

    private static void addComponent(Set<String> components, String path) {
        String name = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        if (name.equals("payload.bin")) components.add("payload.bin");
        if (!name.endsWith(".img")) return;
        String partition = name.substring(0, name.length() - 4);
        if (partition.endsWith("_a") || partition.endsWith("_b")) {
            partition = partition.substring(0, partition.length() - 2);
        }
        if (IMAGES.contains(partition)) components.add(partition + ".img");
    }

    private static void appendTarget(StringBuilder report, String target, String host) {
        if (!target.matches("[a-zA-Z0-9_,|.-]{1,256}")) return;
        if (!host.matches("[a-zA-Z0-9_.-]{1,128}")) host = "";
        report.append("\n\nDeclared target: ").append(target);
        if (host.isEmpty()) return;
        report.append("\nThis phone: ").append(host);
        boolean match = java.util.Arrays.stream(target.split("[,|]"))
                .anyMatch(host::equalsIgnoreCase);
        report.append(match
                ? "\nThe declared device code matches. Region and build compatibility still require verification."
                : "\nThe declared device code differs from this phone.");
    }

    private FirmwareZip() {}
}
