package com.zapretmodif.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class AppPrefs {
    private static final String PREF_NAME = "zapret_modif_prefs";
    private static final String KEY_STRATEGY_IDX = "strategy_idx";
    private static final String KEY_TG_SECRET = "tg_secret_hex";
    private static final String KEY_TG_PORT = "tg_ws_port";
    private static final String KEY_VPN_RUNNING = "vpn_running";
    private static final String KEY_TG_RUNNING = "tg_running";
    private static final String KEY_AUTO_TG = "auto_tg_with_main";
    private static final String KEY_AUTO_CHECK = "auto_check_on_connect";
    private static final String KEY_AUTO_BOOT = "auto_boot_tg";
    private static final String KEY_AUTO_RECONNECT = "auto_reconnect_signal";
    private static final String KEY_AUTO_UPDATE = "auto_check_updates";
    private static final String KEY_VPN_STARTED_AT = "vpn_started_at";
    private static final String KEY_SCHEMA_VER = "config_schema_ver";
    private static final int CURRENT_SCHEMA_VER = 42;

    public static final int DOH_AUTO = 0;
    public static final int DOH_GOOGLE = 1;
    public static final int DOH_CLOUDFLARE = 2;
    public static final int DOH_ADGUARD = 3;

    private static final String KEY_TG_DISABLE_CF_TLS = "tg_disable_cf_tls";
    private static final String KEY_TG_CUSTOM_CF_DOMAIN = "tg_custom_cf_domain";
    private static final String KEY_AUTO_BOOT_VPN = "auto_boot_vpn";

    private static final String RUNTIME_FILE = "vpn_runtime.properties";
    private static final Object FILE_LOCK = new Object();
    private static final ExecutorService IO_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "AppPrefsIO");
        t.setDaemon(true);
        return t;
    });

    // The VPN service runs in another process. Isolate this opt-in setting
    // from writes of service status and read it once for each new tunnel.
    // Enabled by default on fresh installs so Russian banking/gosuslugi apps bypass VPN cleanly.
    public static boolean directApps(Context ctx) {
        return ctx.getSharedPreferences("routing", Context.MODE_PRIVATE).getBoolean("direct_apps", true);
    }

    public static boolean setDirectApps(Context ctx, boolean value) {
        return ctx.getSharedPreferences("routing", Context.MODE_PRIVATE).edit().putBoolean("direct_apps", value).commit();
    }

    public static java.util.Set<String> getCustomDirectApps(Context ctx) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        String raw = readRuntimeProps(ctx).getProperty("custom_direct_apps", "");
        if (raw != null && !raw.trim().isEmpty()) {
            for (String p : raw.split(",")) {
                String t = p.trim();
                if (!t.isEmpty()) out.add(t);
            }
        }
        return out;
    }

    public static void setCustomDirectApps(Context ctx, java.util.Set<String> pkgs) {
        StringBuilder sb = new StringBuilder();
        if (pkgs != null) {
            for (String p : pkgs) {
                if (p == null) continue;
                String t = p.trim();
                if (t.isEmpty()) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(t);
            }
        }
        writeRuntimeKey(ctx, "custom_direct_apps", sb.toString());
    }

    public static final String LOCAL_HOST = "127.0.0.1";
    public static final int SOCKS_PORT = 1080;
    public static final int DOH_BRIDGE_PORT = 1081;
    public static final int DEFAULT_TG_PORT = 1443;

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    private static Properties readRuntimeProps(Context ctx) {
        Properties props = new Properties();
        synchronized (FILE_LOCK) {
            File f = new File(ctx.getFilesDir(), RUNTIME_FILE);
            if (!f.isFile()) return props;
            try (FileInputStream in = new FileInputStream(f)) {
                props.load(in);
            } catch (Exception ignored) {}
        }
        return props;
    }

    private static void writeRuntimeKey(Context ctx, String key, String value) {
        synchronized (FILE_LOCK) {
            Properties props = readRuntimeProps(ctx);
            props.setProperty(key, value);
            File target = new File(ctx.getFilesDir(), RUNTIME_FILE);
            File tmp = new File(ctx.getFilesDir(), RUNTIME_FILE + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                StringBuilder sb = new StringBuilder();
                for (String k : props.stringPropertyNames()) {
                    sb.append(k).append('=').append(props.getProperty(k)).append('\n');
                }
                out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            } catch (Exception ignored) {
                return;
            }
            if (!tmp.renameTo(target)) {
                try (FileOutputStream out = new FileOutputStream(target)) {
                    StringBuilder sb = new StringBuilder();
                    for (String k : props.stringPropertyNames()) {
                        sb.append(k).append('=').append(props.getProperty(k)).append('\n');
                    }
                    out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
                } catch (Exception ignored) {}
                // noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }

    private static void writeRuntimeKeyAsync(Context ctx, String key, String value) {
        final Context appCtx = ctx.getApplicationContext();
        IO_EXEC.execute(() -> writeRuntimeKey(appCtx, key, value));
    }

    public static boolean isVpnUserWanted(Context ctx) {
        return "1".equals(readRuntimeProps(ctx).getProperty("vpn_wanted", "0"));
    }

    public static void setVpnUserWanted(Context ctx, boolean wanted) {
        writeRuntimeKey(ctx, "vpn_wanted", wanted ? "1" : "0");
    }

    public static void setVpnUserWantedAsync(Context ctx, boolean wanted) {
        writeRuntimeKeyAsync(ctx, "vpn_wanted", wanted ? "1" : "0");
    }

    public static int getConsecutiveStrategyFails(Context ctx) {
        String raw = readRuntimeProps(ctx).getProperty("consecutive_fails", "0");
        try {
            return Math.max(0, Integer.parseInt(raw.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static void setConsecutiveStrategyFails(Context ctx, int count) {
        writeRuntimeKey(ctx, "consecutive_fails", String.valueOf(Math.max(0, count)));
    }

    public static int getStrategyIndexCrossProcess(Context ctx) {
        String raw = readRuntimeProps(ctx).getProperty("strategy_idx", null);
        if (raw != null) {
            try {
                int idx = Integer.parseInt(raw.trim());
                if (idx >= 0 && idx < StrategyCatalog.STRATEGIES.length) return idx;
            } catch (NumberFormatException ignored) {}
        }
        return getStrategyIndex(ctx);
    }

    public static boolean isSeparateNetStrategies(Context ctx) {
        String raw = readRuntimeProps(ctx).getProperty("sep_net_strat", null);
        return raw == null || "1".equals(raw);
    }

    public static void setSeparateNetStrategies(Context ctx, boolean enabled) {
        writeRuntimeKey(ctx, "sep_net_strat", enabled ? "1" : "0");
    }

    public static int getStrategyIndexForTransport(Context ctx, boolean cellular) {
        if (!isSeparateNetStrategies(ctx)) {
            return getStrategyIndexCrossProcess(ctx);
        }
        String key = cellular ? "strategy_idx_cell" : "strategy_idx_wifi";
        String raw = readRuntimeProps(ctx).getProperty(key, null);
        if (raw != null) {
            try {
                int idx = Integer.parseInt(raw.trim());
                if (idx >= 0 && idx < StrategyCatalog.STRATEGIES.length) return idx;
            } catch (NumberFormatException ignored) {}
        }
        return getStrategyIndexCrossProcess(ctx);
    }

    public static void setStrategyIndexForTransport(Context ctx, boolean cellular, int idx) {
        int clamped = (idx >= 0 && idx < StrategyCatalog.STRATEGIES.length) ? idx : 0;
        String key = cellular ? "strategy_idx_cell" : "strategy_idx_wifi";
        writeRuntimeKey(ctx, key, String.valueOf(clamped));
        setStrategyIndex(ctx, clamped);
    }

    public static String getCustomStrategyArgs(Context ctx) {
        String raw = readRuntimeProps(ctx).getProperty("custom_args", "");
        return raw == null ? "" : raw.trim();
    }

    public static void setCustomStrategyArgs(Context ctx, String raw) {
        writeRuntimeKey(ctx, "custom_args", raw == null ? "" : raw.trim());
    }

    public static int getDohMode(Context ctx) {
        String raw = readRuntimeProps(ctx).getProperty("doh_mode", null);
        if (raw != null) {
            try {
                int v = Integer.parseInt(raw.trim());
                if (v >= DOH_AUTO && v <= DOH_ADGUARD) return v;
            } catch (NumberFormatException ignored) {}
        }
        return DOH_AUTO;
    }

    public static void setDohMode(Context ctx, int mode) {
        int v = (mode >= DOH_AUTO && mode <= DOH_ADGUARD) ? mode : DOH_AUTO;
        writeRuntimeKey(ctx, "doh_mode", String.valueOf(v));
    }

    public static boolean isBlockIpv6Leak(Context ctx) {
        String raw = readRuntimeProps(ctx).getProperty("block_ipv6", null);
        return raw == null || "1".equals(raw);
    }

    public static void setBlockIpv6Leak(Context ctx, boolean enabled) {
        writeRuntimeKey(ctx, "block_ipv6", enabled ? "1" : "0");
    }

    public static boolean isBlockQuic(Context ctx) {
        String raw = readRuntimeProps(ctx).getProperty("block_quic", null);
        return raw == null || "1".equals(raw);
    }

    public static void setBlockQuic(Context ctx, boolean enabled) {
        writeRuntimeKey(ctx, "block_quic", enabled ? "1" : "0");
    }

    public static boolean isAllRuTldDirect(Context ctx) {
        String raw = readRuntimeProps(ctx).getProperty("all_ru_tld", null);
        return raw == null || "1".equals(raw);
    }

    public static void setAllRuTldDirect(Context ctx, boolean enabled) {
        writeRuntimeKey(ctx, "all_ru_tld", enabled ? "1" : "0");
    }

    public static void migrateIfNeeded(Context ctx) {
        SharedPreferences p = prefs(ctx);
        int saved = p.getInt(KEY_SCHEMA_VER, 0);
        if (saved < 37) {
            p.edit()
                .putInt(KEY_STRATEGY_IDX, 0)
                .putBoolean(KEY_AUTO_CHECK, false)
                .apply();
            writeRuntimeKey(ctx, "strategy_idx", "0");
            writeRuntimeKey(ctx, "auto_check", "0");
        }
        if (saved < 40) {
            // v1.1.7+ 10-strategy catalog and separate Wi-Fi / 4G profiles:
            // default Wi-Fi -> #1 Zapret Ultimate, 4G/5G -> #2 Mobile Pro (DISOOB + OOB), IPv6 leak shield ON.
            p.edit()
                .putInt(KEY_STRATEGY_IDX, 0)
                .apply();
            writeRuntimeKey(ctx, "strategy_idx", "0");
            writeRuntimeKey(ctx, "strategy_idx_wifi", "0");
            writeRuntimeKey(ctx, "strategy_idx_cell", "1");
            writeRuntimeKey(ctx, "block_ipv6", "1");
            try {
                File[] files = ctx.getFilesDir().listFiles();
                if (files != null) {
                    for (File f : files) {
                        if (f.getName().startsWith("byedpi_") && f.getName().endsWith(".cache")) {
                            // noinspection ResultOfMethodCallIgnored
                            f.delete();
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        if (saved < 41) {
            // Remove obsolete custom LAN update server preferences while preserving user strategies & TG key
            p.edit()
                .remove("update_server_url")
                .remove("last_pc_bridge_host")
                .apply();
        }
        if (saved < CURRENT_SCHEMA_VER) {
            // v1.2.0: ensure Russian apps and .ru/.рф/.su domains always route directly by default,
            // and reset cached DPI groups for the upgraded 12-strategy multi-ISP catalog.
            setDirectApps(ctx, true);
            writeRuntimeKey(ctx, "all_ru_tld", "1");
            int wifiIdx = getStrategyIndexForTransport(ctx, false);
            int cellIdx = getStrategyIndexForTransport(ctx, true);
            if (wifiIdx == 9) writeRuntimeKey(ctx, "strategy_idx_wifi", String.valueOf(StrategyCatalog.CUSTOM_STRATEGY_IDX));
            if (cellIdx == 9) writeRuntimeKey(ctx, "strategy_idx_cell", String.valueOf(StrategyCatalog.CUSTOM_STRATEGY_IDX));
            try {
                File[] files = ctx.getFilesDir().listFiles();
                if (files != null) {
                    for (File f : files) {
                        if (f.getName().startsWith("byedpi_") && f.getName().endsWith(".cache")) {
                            // noinspection ResultOfMethodCallIgnored
                            f.delete();
                        }
                    }
                }
            } catch (Throwable ignored) {}
            p.edit()
                .putInt(KEY_SCHEMA_VER, CURRENT_SCHEMA_VER)
                .apply();
        }
    }

    public static int getStrategyIndex(Context ctx) {
        return prefs(ctx).getInt(KEY_STRATEGY_IDX, 0);
    }

    public static void setStrategyIndex(Context ctx, int idx) {
        prefs(ctx).edit().putInt(KEY_STRATEGY_IDX, idx).apply();
        writeRuntimeKey(ctx, "strategy_idx", String.valueOf(idx));
    }

    public static int getTgPort(Context ctx) {
        return prefs(ctx).getInt(KEY_TG_PORT, DEFAULT_TG_PORT);
    }

    public static String getOrCreateTgSecretHex(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String existing = p.getString(KEY_TG_SECRET, null);
        if (existing != null && existing.length() == 32) {
            return existing;
        }
        return regenerateTgSecretHex(ctx);
    }

    public static String regenerateTgSecretHex(Context ctx) {
        byte[] raw = new byte[16];
        new SecureRandom().nextBytes(raw);
        StringBuilder sb = new StringBuilder(32);
        for (byte b : raw) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        String hex = sb.toString();
        prefs(ctx).edit().putString(KEY_TG_SECRET, hex).apply();
        return hex;
    }

    public static String getTgProxyLink(Context ctx) {
        return "tg://proxy?server=127.0.0.1&port=" + getTgPort(ctx) + "&secret=dd" + getOrCreateTgSecretHex(ctx);
    }

    public static byte[] hexToBytes(String hex) {
        int len = hex.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            out[i / 2] = (byte) ((Character.digit(hex.charAt(i), 16) << 4)
                + Character.digit(hex.charAt(i + 1), 16));
        }
        return out;
    }

    public static boolean isVpnRunning(Context ctx) {
        String raw = readRuntimeProps(ctx).getProperty("vpn_running", null);
        if (raw != null) return "1".equals(raw);
        return prefs(ctx).getBoolean(KEY_VPN_RUNNING, false);
    }

    public static void setVpnRunning(Context ctx, boolean running) {
        writeRuntimeKey(ctx, "vpn_running", running ? "1" : "0");
        if (running) {
            if (getVpnStartedAt(ctx) == 0L) {
                writeRuntimeKey(ctx, "vpn_started_at", String.valueOf(System.currentTimeMillis()));
            }
        } else {
            writeRuntimeKey(ctx, "vpn_started_at", "0");
        }
        prefs(ctx).edit().putBoolean(KEY_VPN_RUNNING, running).apply();
    }

    public static void setVpnRunningAsync(Context ctx, boolean running) {
        final Context appCtx = ctx.getApplicationContext();
        IO_EXEC.execute(() -> setVpnRunning(appCtx, running));
    }

    public static long getVpnStartedAt(Context ctx) {
        String raw = readRuntimeProps(ctx).getProperty("vpn_started_at", null);
        if (raw != null) {
            try {
                return Math.max(0L, Long.parseLong(raw.trim()));
            } catch (NumberFormatException ignored) {}
        }
        return prefs(ctx).getLong(KEY_VPN_STARTED_AT, 0L);
    }

    public static boolean isTgRunning(Context ctx) {
        return prefs(ctx).getBoolean(KEY_TG_RUNNING, false);
    }

    public static void setTgRunning(Context ctx, boolean running) {
        prefs(ctx).edit().putBoolean(KEY_TG_RUNNING, running).apply();
    }

    public static boolean isAutoTgWithMain(Context ctx) {
        return prefs(ctx).getBoolean(KEY_AUTO_TG, true);
    }

    public static void setAutoTgWithMain(Context ctx, boolean v) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_TG, v).apply();
    }

    public static boolean isAutoCheckOnConnect(Context ctx) {
        String raw = readRuntimeProps(ctx).getProperty("auto_check", null);
        if (raw != null) return "1".equals(raw);
        return prefs(ctx).getBoolean(KEY_AUTO_CHECK, false);
    }

    public static void setAutoCheckOnConnect(Context ctx, boolean v) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_CHECK, v).apply();
        writeRuntimeKey(ctx, "auto_check", v ? "1" : "0");
    }

    public static boolean isAutoReconnectOnSignal(Context ctx) {
        String raw = readRuntimeProps(ctx).getProperty("auto_reconnect", null);
        if (raw != null) return "1".equals(raw);
        return prefs(ctx).getBoolean(KEY_AUTO_RECONNECT, true);
    }

    public static void setAutoReconnectOnSignal(Context ctx, boolean v) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_RECONNECT, v).apply();
        writeRuntimeKey(ctx, "auto_reconnect", v ? "1" : "0");
    }

    public static boolean isAutoCheckUpdates(Context ctx) {
        return prefs(ctx).getBoolean(KEY_AUTO_UPDATE, true);
    }

    public static void setAutoCheckUpdates(Context ctx, boolean v) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_UPDATE, v).apply();
    }

    public static boolean isAutoBootTg(Context ctx) {
        return prefs(ctx).getBoolean(KEY_AUTO_BOOT, true);
    }

    public static void setAutoBootTg(Context ctx, boolean v) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_BOOT, v).apply();
    }

    public static boolean isAutoBootVpn(Context ctx) {
        return prefs(ctx).getBoolean(KEY_AUTO_BOOT_VPN, false);
    }

    public static void setAutoBootVpn(Context ctx, boolean v) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_BOOT_VPN, v).apply();
    }

    public static boolean isTgDisableCfTls(Context ctx) {
        return prefs(ctx).getBoolean(KEY_TG_DISABLE_CF_TLS, false);
    }

    public static void setTgDisableCfTls(Context ctx, boolean v) {
        prefs(ctx).edit().putBoolean(KEY_TG_DISABLE_CF_TLS, v).apply();
    }

    public static String getTgCustomCfDomain(Context ctx) {
        return prefs(ctx).getString(KEY_TG_CUSTOM_CF_DOMAIN, "");
    }

    public static void setTgCustomCfDomain(Context ctx, String domain) {
        String clean = domain == null ? "" : domain.trim().toLowerCase(java.util.Locale.US)
            .replaceFirst("^https?://", "").replaceAll("/.*$", "");
        prefs(ctx).edit().putString(KEY_TG_CUSTOM_CF_DOMAIN, clean).apply();
    }
}
