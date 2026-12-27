package com.zapretmodif.app;

import android.content.Intent;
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
                .setAction(ZapretVpnService.ACTION_START)
                .putExtra(ZapretVpnService.EXTRA_STRATEGY_IDX, AppPrefs.getStrategyIndexCrossProcess(this));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(start);
            } else {
                startService(start);
            }
            updateTileState(true);
        }
    }

    private void updateTileState(boolean running) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(running ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel("Zapret MODIF");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(running ? "Активен" : "Выкл");
        }
        tile.updateTile();
    }
}
