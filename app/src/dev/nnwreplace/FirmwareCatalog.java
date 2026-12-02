package dev.nnwreplace;

final class FirmwareCatalog {
    static final String ROM_INDEX = "https://new.c.mi.com/global/miuidownload/index";
    static final String FORUM = "https://4pda.to/forum/";
    static final Device[] DEVICES = {
        new Device("18", "Xiaomi 18 Pro Max", "https://www.mi.com/global/product/xiaomi-18-pro-max/"),
        new Device("18", "Xiaomi 18 Pro", "https://www.mi.com/prod/xiaomi-18-pro"),
        new Device("17", "Xiaomi 17 series", "https://www.mi.com/global/product/xiaomi-17/"),
        new Device("15", "Xiaomi 15 series", "https://www.mi.com/global/product/xiaomi-15/"),
        new Device("14", "Xiaomi 14 series", "https://www.mi.com/global/product/xiaomi-14/"),
        new Device("13", "Xiaomi 13 series", "https://www.mi.com/global/product/xiaomi-13/"),
        new Device("12", "Xiaomi 12 / 12S series", "https://www.mi.com/mi12s-ultra/specs"),
        new Device("11", "Mi 11 Ultra", "https://www.mi.com/es/product/mi-11-ultra/specs/")
    };

    static final class Device {
        final String series;
        final String name;
        final String details;

        Device(String series, String name, String details) {
            this.series = series;
            this.name = name;
            this.details = details;
        }
    }

    private FirmwareCatalog() {}
}
