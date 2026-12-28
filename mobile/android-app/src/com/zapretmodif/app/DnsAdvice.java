package com.zapretmodif.app;

import java.util.Locale;

final class DnsAdvice {
    static final String TRANSSION_CONNECTIONS_PKG = "com.android.settings";
    static final String TRANSSION_CONNECTIONS_CLS = "com.android.settings.Settings$ConnectedDeviceDashboardActivity";

    static boolean offer(int sdk, boolean failed, boolean otherServicesOk, boolean alreadyOffered) {
        return sdk >= 28 && failed && otherServicesOk && !alreadyOffered;
    }

    static String[] settingsActions(int sdk) {
        if (sdk < 28) return new String[0];
        return new String[]{"android.settings.PRIVATE_DNS_SETTINGS",
            "android.settings.WIRELESS_SETTINGS", "android.settings.SETTINGS"};
    }

    static boolean isTranssion(String manufacturer, String brand) {
        String m = manufacturer == null ? "" : manufacturer.toLowerCase(Locale.US);
        String b = brand == null ? "" : brand.toLowerCase(Locale.US);
        return m.contains("tecno") || b.contains("tecno")
            || m.contains("infinix") || b.contains("infinix")
            || m.contains("itel") || b.contains("itel")
            || m.contains("transsion") || b.contains("transsion");
    }

    static String oemDnsPathHint(String manufacturer, String brand) {
        String s = ((manufacturer == null ? "" : manufacturer) + " " + (brand == null ? "" : brand)).toLowerCase(Locale.US);
        if (isTranssion(manufacturer, brand)) {
            return "«Точка доступа и подключения» → «Частный DNS-сервер» → «Выключен»";
        }
        if (s.contains("samsung")) {
            return "«Подключения» → «Другие настройки» → «Персональный DNS-сервер» → «Выкл.»";
        }
        if (s.contains("xiaomi") || s.contains("redmi") || s.contains("poco")) {
            return "«Другие способы подключения» → «Частный DNS-сервер» → «Выключен»";
        }
        if (s.contains("oppo") || s.contains("realme") || s.contains("oneplus")) {
            return "«Подключение и общий доступ» → «Персональный DNS-сервер» → «Выкл.»";
        }
        if (s.contains("huawei") || s.contains("honor")) {
            return "«Другие соединения» → «Частный DNS» → «Выключен»";
        }
        return "«Сеть и интернет» → «Частный DNS» → «Отключён»";
    }
}
