package com.zapretmodif.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Properties;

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
    private static final String KEY_UPDATE_URL = "update_server_url";
    private static final String KEY_LAST_PC_HOST = "last_pc_bridge_host";
    private static final String KEY_VPN_STARTED_AT = "vpn_started_at";
    private static final String KEY_SCHEMA_VER = "config_schema_ver";
    private static final int CURRENT_SCHEMA_VER = 32;

    private static final String RUNTIME_FILE = "vpn_runtime.properties";
    private static final Object FILE_LOCK = new Object();

    // The VPN service runs in another process. Isolate this opt-in setting
    // from writes of service status and read it once for each new tunnel.
    public static boolean directApps(Context ctx) {
        return ctx.getSharedPreferences("routing", Context.MODE_PRIVATE).getBoolean("direct_apps", false);
    }

    public static boolean setDirectApps(Context ctx, boolean value) {
        return ctx.getSharedPreferences("routing", Context.MODE_PRIVATE).edit().putBoolean("direct_apps", value).commit();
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

    public static boolean isVpnUserWanted(Context ctx) {
        return "1".equals(readRuntimeProps(ctx).getProperty("vpn_wanted", "0"));
    }

    public static void setVpnUserWanted(Context ctx, boolean wanted) {
        writeRuntimeKey(ctx, "vpn_wanted", wanted ? "1" : "0");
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

    public static void migrateIfNeeded(Context ctx) {
        SharedPreferences p = prefs(ctx);
        int saved = p.getInt(KEY_SCHEMA_VER, 0);
        if (saved < CURRENT_SCHEMA_VER) {
            p.edit()
                .putInt(KEY_STRATEGY_IDX, 0)
                .putBoolean(KEY_AUTO_CHECK, false)
                .putInt(KEY_SCHEMA_VER, CURRENT_SCHEMA_VER)
                .apply();
            writeRuntimeKey(ctx, "strategy_idx", "0");
            writeRuntimeKey(ctx, "auto_check", "0");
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
        return prefs(ctx).getBoolean(KEY_VPN_RUNNING, false);
    }

    public static void setVpnRunning(Context ctx, boolean running) {
        SharedPreferences.Editor ed = prefs(ctx).edit().putBoolean(KEY_VPN_RUNNING, running);
        if (running) {
            if (prefs(ctx).getLong(KEY_VPN_STARTED_AT, 0L) == 0L) {
                ed.putLong(KEY_VPN_STARTED_AT, System.currentTimeMillis());
            }
        } else {
            ed.putLong(KEY_VPN_STARTED_AT, 0L);
        }
        ed.commit();
    }

    public static long getVpnStartedAt(Context ctx) {
        return prefs(ctx).getLong(KEY_VPN_STARTED_AT, 0L);
    }

    public static boolean isTgRunning(Context ctx) {
        return prefs(ctx).getBoolean(KEY_TG_RUNNING, false);
    }

    public static void setTgRunning(Context ctx, boolean running) {
        prefs(ctx).edit().putBoolean(KEY_TG_RUNNING, running).commit();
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

    public static String getUpdateServerUrl(Context ctx) {
        return prefs(ctx).getString(KEY_UPDATE_URL, "");
    }

    public static void setUpdateServerUrl(Context ctx, String url) {
        prefs(ctx).edit().putString(KEY_UPDATE_URL, url == null ? "" : url.trim()).apply();
    }

    public static String getLastPcBridgeHost(Context ctx) {
        return prefs(ctx).getString(KEY_LAST_PC_HOST, "");
    }

    public static void setLastPcBridgeHost(Context ctx, String host) {
        prefs(ctx).edit().putString(KEY_LAST_PC_HOST, host == null ? "" : host.trim()).apply();
    }

    public static boolean isAutoBootTg(Context ctx) {
        return prefs(ctx).getBoolean(KEY_AUTO_BOOT, true);
    }

    public static void setAutoBootTg(Context ctx, boolean v) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_BOOT, v).apply();
    }
}
