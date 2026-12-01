package dev.nnwreplace;

final class FirmwareCatalog {
    static final String ROM_INDEX = "https://new.c.mi.com/global/miuidownload/index";
    static final Device[] DEVICES = {
        new Device("17", "Xiaomi HyperOS 3", "https://www.mi.com/global/product/xiaomi-17/", 0xff285975),
        new Device("15", "Xiaomi HyperOS 2", "https://www.mi.com/global/product/xiaomi-15/specs/", 0xff3d527b),
        new Device("14", "Xiaomi HyperOS", "https://www.mi.com/global/product/xiaomi-14/specs/", 0xff345f66),
        new Device("13", "MIUI 14 · Android 13", "https://www.mi.com/global/product/xiaomi-13/specs/", 0xff605480)
    };

    static final class Device {
        final String model;
        final String system;
        final String details;
        final int color;

        Device(String model, String system, String details, int color) {
            this.model = model;
            this.system = system;
            this.details = details;
            this.color = color;
        }
    }

    private FirmwareCatalog() {}
}
