package com.zapretmodif.app;

final class DnsAdvice {
    static boolean offer(int sdk, boolean failed, boolean otherServicesOk, boolean alreadyOffered) {
        return sdk >= 28 && failed && otherServicesOk && !alreadyOffered;
    }

    static String[] settingsActions(int sdk) {
        if (sdk < 28) return new String[0];
        return new String[]{"android.settings.PRIVATE_DNS_SETTINGS",
            "android.settings.WIRELESS_SETTINGS", "android.settings.SETTINGS"};
    }
}
