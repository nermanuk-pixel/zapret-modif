package com.zapretmodif.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.util.Log;

public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "ZapretBootReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }
        if (AppPrefs.isAutoBootTg(context)) {
            try {
                Intent tgStart = new Intent(context, TgWsProxyService.class).setAction(TgWsProxyService.ACTION_START);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(tgStart);
                } else {
                    context.startService(tgStart);
                }
            } catch (Throwable t) {
                Log.w(TAG, "TG auto-start on boot skipped by OS restriction: " + t.getMessage());
            }
        }
        if (AppPrefs.isAutoBootVpn(context) && VpnService.prepare(context) == null) {
            try {
                AppPrefs.setVpnUserWanted(context, true);
                Intent vpnStart = new Intent(context, ZapretVpnService.class).setAction(ZapretVpnService.ACTION_START);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(vpnStart);
                } else {
                    context.startService(vpnStart);
                }
            } catch (Throwable t) {
                Log.w(TAG, "VPN auto-start on boot skipped by OS restriction: " + t.getMessage());
            }
        }
    }
}
