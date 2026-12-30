package com.zapretmodif.app;

import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public final class ZapretTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTileState(AppPrefs.isVpnUserWanted(this));
        new Thread(() -> {
            boolean alive = DiagnosticsRunner.getActiveSocksPort() == AppPrefs.DOH_BRIDGE_PORT;
            AppPrefs.setVpnRunning(this, alive);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> updateTileState(alive));
        }, "TileSync").start();
    }

    @Override
    public void onClick() {
        super.onClick();
        boolean running = AppPrefs.isVpnUserWanted(this);
        if (running) {
            AppPrefs.setVpnUserWanted(this, false);
            Intent stop = new Intent(this, ZapretVpnService.class).setAction(ZapretVpnService.ACTION_STOP);
            startService(stop);
            if (AppPrefs.isAutoTgWithMain(this) && TgWsProxyService.isRunningNow()) {
                startService(new Intent(this, TgWsProxyService.class).setAction(TgWsProxyService.ACTION_STOP));
            }
            AppPrefs.setVpnRunning(this, false);
            updateTileState(false);
        } else {
            Intent prep = VpnService.prepare(this);
            if (prep != null) {
                Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (Build.VERSION.SDK_INT >= 34) {
                    startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 0, open,
                        android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT));
                } else {
                    startActivityAndCollapse(open);
                }
                return;
            }
            AppPrefs.setVpnUserWanted(this, true);
            Intent start = new Intent(this, ZapretVpnService.class)
                .setAction(ZapretVpnService.ACTION_START);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(start);
            } else {
                startService(start);
            }
            if (AppPrefs.isAutoTgWithMain(this) && !TgWsProxyService.isRunningNow()) {
                Intent tgStart = new Intent(this, TgWsProxyService.class).setAction(TgWsProxyService.ACTION_START);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(tgStart);
                } else {
                    startService(tgStart);
                }
            }
            updateTileState(true);
        }
    }

    private boolean isCellularActive() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            boolean hasWifi = false, hasCell = false;
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null) continue;
                if (!nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
                if (!nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue;
                if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) hasWifi = true;
                else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) hasCell = true;
            }
            return hasCell && !hasWifi;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void updateTileState(boolean running) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(running ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel("Zapret MODIF");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (running) {
                boolean cell = isCellularActive();
                int idx = AppPrefs.getStrategyIndexForTransport(this, cell);
                String tag = StrategyCatalog.getByIndex(idx).tag;
                tile.setSubtitle((cell ? "4G · " : "Wi-Fi · ") + tag);
            } else {
                tile.setSubtitle("Выкл");
            }
        }
        tile.updateTile();
    }
}
