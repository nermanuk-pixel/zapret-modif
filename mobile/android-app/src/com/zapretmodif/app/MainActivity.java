package com.zapretmodif.app;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity {

    private static final int REQ_VPN_CONSENT = 1001;
    private static final int REQ_VPN_FOR_AUTOPICK = 1002;
    private static final int REQ_NOTIF_PERM = 1003;

    // Refined obsidian-glass design tokens
    private static final int COL_BG = 0xFF090D19;
    private static final int COL_CARD = 0xFF131C2D;
    private static final int COL_CARD_HI = 0xFF14223B;
    private static final int COL_BORDER = 0xFF233047;
    private static final int COL_DIVIDER = 0xFF1A253B;
    private static final int COL_TEXT = 0xFFF8FAFC;
    private static final int COL_SUB = 0xFFA4B3CB;
    private static final int COL_BLUE = 0xFF395FDB;
    private static final int COL_CYAN = 0xFF96BAFF;
    private static final int COL_GREEN = 0xFF56DFC2;
    private static final int COL_GREEN_BG = 0xFF0A271F;
    private static final int COL_RED = 0xFFFF8194;
    private static final int COL_RED_BG = 0xFF2B1019;
    private static final int COL_WARN = 0xFFF59E0B;
    private static final int COL_WARN_BG = 0xFF2A200A;
    private static final int COL_BTN_DARK = 0xFF172236;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean autoPickRunning = new AtomicBoolean(false);
    private final AtomicBoolean autoPickCancel = new AtomicBoolean(false);
    private final AtomicBoolean strategySwitching = new AtomicBoolean(false);
    private Boolean lastDotActive = null;

    private volatile boolean vpnActive = false;
    private int connectionGeneration;
    private int checkingGeneration = -1;
    private String dnsResult;
    private boolean dnsOk;
    private String privateDnsServerHost;
    private boolean dnsOffered;
    private boolean returningFromDns;
    private boolean pendingDnsHelp;
    private TextView dnsStatus;
    private TextView batteryStatus;
    private Button batteryBtn;
    private int currentTab = 0;
    private volatile long cachedVpnStartedAt = 0L;
    private boolean vpnTransitioning = false;
    private final Runnable clearTransitionTask = () -> {
        if (vpnTransitioning) {
            vpnTransitioning = false;
            updateHeroUi(null);
        }
    };
    private String vpnNetStatus = ZapretVpnService.NET_OK;
    private boolean tgActive = false;
    private boolean initialDiagRan = false;
    private volatile long suppressAutoHealUntil = 0L;

    // Auto-updater state
    private final AtomicBoolean updateBusy = new AtomicBoolean(false);
    private final AtomicBoolean updateCancel = new AtomicBoolean(false);
    private volatile AppUpdater.UpdateInfo availableUpdate;
    private volatile java.io.File downloadedUpdateApk;
    private volatile java.io.File pendingInstallApk;
    private boolean autoUpdateCheckedOnce = false;
    private long lastUpdateCheckOkAt = 0L;

    // Top bar
    private View headerStatusDot;
    private TextView uptimeText;

    // 3 Tabs & floating bottom capsule nav
    private final View[] tabViews = new View[3];
    private final LinearLayout[] navTabs = new LinearLayout[3];
    private final ImageView[] navIcons = new ImageView[3];
    private final TextView[] navLabels = new TextView[3];

    // Home Tab
    private SignalPanel signal;
    private TextView resultCount;
    private FrameLayout orbOuterGlow;
    private LinearLayout orbCore;
    private TextView orbMainLabel;
    private TextView orbSubLabel;
    private TextView homeStrategyChip;
    private LinearLayout homeAutoPickBar;
    private TextView homeAutoPickStatus;
    private ProgressBar homeAutoPickProgress;
    private LinearLayout updateBannerCard;
    private TextView updateBannerTitle;
    private TextView updateBannerSub;
    private TextView updateBannerBtn;
    private ProgressBar updateBannerProgress;
    private TextView homeDnsBanner;

    private static final class MetricTile {
        final LinearLayout box;
        final TextView title;
        final TextView value;
        MetricTile(LinearLayout box, TextView title, TextView value) {
            this.box = box; this.title = title; this.value = value;
        }
    }
    private final Map<String, MetricTile> metricTiles = new HashMap<>();

    // Strategies Tab
    private final LinearLayout[] strategyCards = new LinearLayout[StrategyCatalog.STRATEGIES.length];
    private final TextView[] strategyRadios = new TextView[StrategyCatalog.STRATEGIES.length];
    private final TextView[] strategyScoreBadges = new TextView[StrategyCatalog.STRATEGIES.length];
    private Button stratAutoPickBtn;
    private ProgressBar stratProgressBar;
    private TextView stratProgressText;

    // Settings / Tools Tab
    private TextView toolsUpdateStatus;
    private ProgressBar toolsUpdateProgress;
    private Button toolsUpdateActionBtn;
    private Button toolsUpdateSourceBtn;
    private Button toolsDohModeBtn;
    private Button toolsCustomAppsBtn;
    private TextView toolsTgBadge;
    private TextView toolsTgStats;
    private Button toolsTgToggleBtn;
    private TextView toolsDiagLog;
    private Button toolsDiagBtn;

    private final Runnable uptimeTicker = new Runnable() {
        @Override
        public void run() {
            if (currentTab == 0) {
                updateUptimeDisplay();
            }
            uiHandler.postDelayed(this, 1000);
        }
    };

    private void updateUptimeDisplay() {
        if (vpnActive) {
            long startedAt = cachedVpnStartedAt;
            if (startedAt > 0) {
                long sec = Math.max(0L, (System.currentTimeMillis() - startedAt) / 1000L);
                uptimeText.setText(String.format(Locale.US, "%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60));
            }
            if (!Boolean.TRUE.equals(lastDotActive)) {
                lastDotActive = Boolean.TRUE;
                uptimeText.setTextColor(COL_GREEN);
                headerStatusDot.setBackground(circle(COL_GREEN, COL_GREEN, 0));
            }
        } else if (!Boolean.FALSE.equals(lastDotActive)) {
            lastDotActive = Boolean.FALSE;
            uptimeText.setText("Не активен");
            uptimeText.setTextColor(COL_SUB);
            headerStatusDot.setBackground(circle(COL_SUB, COL_SUB, 0));
        }
    }

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            if (ZapretVpnService.BROADCAST_STATE.equals(intent.getAction())) {
                boolean wasActive = vpnActive;
                vpnActive = intent.getBooleanExtra(ZapretVpnService.EXTRA_RUNNING, false);
                String netSt = intent.getStringExtra(ZapretVpnService.EXTRA_NET_STATUS);
                vpnNetStatus = netSt != null ? netSt : ZapretVpnService.NET_OK;
                AppPrefs.setVpnRunningAsync(MainActivity.this, vpnActive);
                if (vpnActive && cachedVpnStartedAt == 0L) {
                    cachedVpnStartedAt = System.currentTimeMillis();
                } else if (!vpnActive) {
                    cachedVpnStartedAt = 0L;
                }
                if (vpnActive != wasActive) resetResults();
                updateUptimeDisplay();
                uiHandler.removeCallbacks(clearTransitionTask);
                vpnTransitioning = false;
                String msg = intent.getStringExtra(ZapretVpnService.EXTRA_MESSAGE);
                updateHeroUi(msg);
                if (vpnActive && ZapretVpnService.NET_RECONNECTED.equals(vpnNetStatus) && !autoPickRunning.get()) {
                    resetResults();
                    uiHandler.postDelayed(() -> runLiveDiagnostics(false), 450);
                } else if (vpnActive && !wasActive && !autoPickRunning.get()) {
                    if (AppPrefs.isAutoCheckUpdates(MainActivity.this) && lastUpdateCheckOkAt == 0L && availableUpdate == null) {
                        uiHandler.postDelayed(() -> runUpdateCheck(true, false), 1800L);
                    }
                    if (AppPrefs.isAutoCheckOnConnect(MainActivity.this) && System.currentTimeMillis() >= suppressAutoHealUntil) {
                        uiHandler.postDelayed(() -> verifyOrAutoHealStrategy(), 2200);
                    } else {
                        uiHandler.postDelayed(() -> runLiveDiagnostics(false), 1600);
                    }
                }
            } else if (TgWsProxyService.BROADCAST_STATE.equals(intent.getAction())) {
                tgActive = intent.getBooleanExtra(TgWsProxyService.EXTRA_RUNNING, false);
                String stats = intent.getStringExtra(TgWsProxyService.EXTRA_STATS);
                updateTgUi(stats);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppPrefs.migrateIfNeeded(this);
        buildRootUi();
        requestNotifPerm();
        new Thread(() -> AppUpdater.cleanupInstalledUpdate(getApplicationContext()), "UpdateCleanup").start();
        if (AppPrefs.isAutoCheckUpdates(this) && !autoUpdateCheckedOnce) {
            autoUpdateCheckedOnce = true;
            uiHandler.postDelayed(() -> runUpdateCheck(true, false), 1200L);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter();
        filter.addAction(ZapretVpnService.BROADCAST_STATE);
        filter.addAction(TgWsProxyService.BROADCAST_STATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(stateReceiver, filter);
        }
        syncStates();
        refreshDnsBanner();
        TgWsProxyService.setUiActive(true);
        uiHandler.removeCallbacks(uptimeTicker);
        uiHandler.post(uptimeTicker);
    }

    @Override
    protected void onStop() {
        TgWsProxyService.setUiActive(false);
        uiHandler.removeCallbacks(uptimeTicker);
        try { unregisterReceiver(stateReceiver); } catch (Exception ignored) {}
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacksAndMessages(null);
        autoPickCancel.set(true);
        updateCancel.set(true);
        super.onDestroy();
    }

    private void requestNotifPerm() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, REQ_NOTIF_PERM);
            }
        }
    }

    private void syncStates() {
        final int generation = connectionGeneration;
        tgActive = TgWsProxyService.isRunningNow();
        updateTgUi(TgWsProxyService.getLiveStatsText());

        new Thread(() -> {
            boolean alive = DiagnosticsRunner.getActiveSocksPort() == AppPrefs.DOH_BRIDGE_PORT
                && isPortOpen(AppPrefs.LOCAL_HOST, AppPrefs.SOCKS_PORT);
            long startedAt = alive ? AppPrefs.getVpnStartedAt(MainActivity.this) : 0L;
            if (alive && startedAt == 0L) startedAt = System.currentTimeMillis();
            final long syncedStart = startedAt;
            runOnUiThread(() -> {
                if (isDestroyed() || generation != connectionGeneration || vpnTransitioning || autoPickRunning.get()) return;
                if (vpnActive != alive) resetResults();
                AppPrefs.setVpnRunningAsync(MainActivity.this, alive);
                cachedVpnStartedAt = syncedStart;
                vpnActive = alive;
                updateUptimeDisplay();
                uiHandler.removeCallbacks(clearTransitionTask);
                vpnTransitioning = false;
                updateHeroUi(null);
                refreshDnsBanner();
                if (returningFromDns) {
                    returningFromDns = false;
                    resetResults();
                    refreshDnsBanner();
                    runLiveDiagnostics(false);
                } else if (alive && !initialDiagRan && !autoPickRunning.get()) {
                    initialDiagRan = true;
                    runLiveDiagnostics(false);
                }
            });
        }).start();
    }

    private boolean isPortOpen(String host, int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 150);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // =========================================================================
    // UI construction
    // =========================================================================
    private void buildRootUi() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(COL_BG);
        outer.setOnApplyWindowInsetsListener((v, insets) -> {
            int top = 0, bottom = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets sys = insets.getInsets(
                    android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                top = sys.top;
                bottom = sys.bottom;
            } else {
                @SuppressWarnings("deprecation")
                int t = insets.getSystemWindowInsetTop();
                @SuppressWarnings("deprecation")
                int b = insets.getSystemWindowInsetBottom();
                top = t;
                bottom = b;
            }
            v.setPadding(0, top, 0, bottom);
            return insets;
        });

        // --- TOP HEADER BAR ---
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(18), dp(14), dp(18), dp(10));
        outer.addView(topBar, matchWrap(0, 0, 0, 0));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        logoLp.setMargins(0, 0, dp(10), 0);
        topBar.addView(logo, logoLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        topBar.addView(titleCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout brandRow = new LinearLayout(this);
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER_VERTICAL);
        titleCol.addView(brandRow);

        TextView brand = new TextView(this);
        brand.setText("Zapret MODIF");
        brand.setTextColor(COL_TEXT);
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brandRow.addView(brand);

        TextView verPill = new TextView(this);
        verPill.setText("v" + AppUpdater.getCurrentVersionName(this));
        verPill.setTextColor(COL_CYAN);
        verPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        verPill.setTypeface(Typeface.DEFAULT_BOLD);
        verPill.setPadding(dp(7), dp(2), dp(7), dp(2));
        verPill.setBackground(rounded(0xFF1F2C48, 0, dp(7)));
        verPill.setOnClickListener(v -> {
            if (availableUpdate != null || downloadedUpdateApk != null) {
                onUpdateBannerClick();
            } else {
                switchTab(2);
                runUpdateCheck(false, true);
            }
        });
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vLp.setMargins(dp(8), 0, 0, 0);
        brandRow.addView(verPill, vLp);

        TextView subBrand = new TextView(this);
        subBrand.setText("Управление сетью");
        subBrand.setTextColor(COL_SUB);
        subBrand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        titleCol.addView(subBrand);

        // Live uptime badge with dot
        LinearLayout clockPill = new LinearLayout(this);
        clockPill.setOrientation(LinearLayout.HORIZONTAL);
        clockPill.setGravity(Gravity.CENTER_VERTICAL);
        clockPill.setPadding(dp(10), dp(6), dp(11), dp(6));
        clockPill.setBackground(rounded(COL_CARD, COL_BORDER, dp(99)));
        topBar.addView(clockPill);

        headerStatusDot = new View(this);
        headerStatusDot.setBackground(circle(COL_SUB, COL_SUB, 0));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dotLp.setMargins(0, 0, dp(6), 0);
        clockPill.addView(headerStatusDot, dotLp);

        uptimeText = new TextView(this);
        uptimeText.setText("Не активен");
        uptimeText.setTextColor(COL_SUB);
        uptimeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        uptimeText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        clockPill.addView(uptimeText);

        // --- GLOBAL AUTO-UPDATE BANNER (visible on all tabs when a newer GitHub release is available) ---
        updateBannerCard = new LinearLayout(this);
        updateBannerCard.setOrientation(LinearLayout.VERTICAL);
        updateBannerCard.setPadding(dp(13), dp(10), dp(13), dp(10));
        updateBannerCard.setBackground(rounded(COL_GREEN_BG, COL_GREEN, dp(16)));
        updateBannerCard.setVisibility(View.GONE);
        updateBannerCard.setOnClickListener(v -> onUpdateBannerClick());

        LinearLayout bannerRow = new LinearLayout(this);
        bannerRow.setOrientation(LinearLayout.HORIZONTAL);
        bannerRow.setGravity(Gravity.CENTER_VERTICAL);
        updateBannerCard.addView(bannerRow, matchWrap(0, 0, 0, 0));

        LinearLayout bannerTextCol = new LinearLayout(this);
        bannerTextCol.setOrientation(LinearLayout.VERTICAL);
        bannerRow.addView(bannerTextCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        updateBannerTitle = new TextView(this);
        updateBannerTitle.setTextColor(COL_GREEN);
        updateBannerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        updateBannerTitle.setTypeface(Typeface.DEFAULT_BOLD);
        bannerTextCol.addView(updateBannerTitle);

        updateBannerSub = new TextView(this);
        updateBannerSub.setTextColor(0xFFD5F5EC);
        updateBannerSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        updateBannerSub.setPadding(0, dp(2), dp(8), 0);
        bannerTextCol.addView(updateBannerSub);

        updateBannerBtn = new TextView(this);
        updateBannerBtn.setText("Обновить");
        updateBannerBtn.setTextColor(COL_BG);
        updateBannerBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        updateBannerBtn.setTypeface(Typeface.DEFAULT_BOLD);
        updateBannerBtn.setPadding(dp(12), dp(7), dp(12), dp(7));
        updateBannerBtn.setBackground(rounded(COL_GREEN, COL_GREEN, dp(11)));
        updateBannerBtn.setOnClickListener(v -> onUpdateBannerActionClick());
        bannerRow.addView(updateBannerBtn);

        updateBannerProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        updateBannerProgress.setMax(100);
        updateBannerProgress.setVisibility(View.GONE);
        updateBannerCard.addView(updateBannerProgress, matchWrap(0, dp(8), 0, 0));

        outer.addView(updateBannerCard, matchWrap(dp(16), 0, dp(16), dp(8)));

        // --- TAB CONTENT STACK ---
        FrameLayout contentHost = new FrameLayout(this);
        outer.addView(contentHost, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        tabViews[0] = buildHomeTab();
        tabViews[1] = buildStrategiesTab();
        tabViews[2] = buildToolsTab();
        for (int i = 0; i < 3; i++) {
            tabViews[i].setVisibility(i == 0 ? View.VISIBLE : View.GONE);
            contentHost.addView(tabViews[i], new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }

        // --- FLOATING CAPSULE BOTTOM NAVIGATION BAR ---
        View navTopRule = new View(this);
        navTopRule.setBackgroundColor(0xFF172238);
        outer.addView(navTopRule, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        FrameLayout navWrap = new FrameLayout(this);
        navWrap.setPadding(dp(16), dp(8), dp(16), dp(12));
        navWrap.setBackgroundColor(COL_BG);
        outer.addView(navWrap, matchWrap(0, 0, 0, 0));

        LinearLayout capsule = new LinearLayout(this);
        capsule.setOrientation(LinearLayout.HORIZONTAL);
        capsule.setGravity(Gravity.CENTER_VERTICAL);
        capsule.setBackground(rounded(0xFF0E1626, 0xFF22314F, dp(22)));
        capsule.setPadding(dp(5), dp(5), dp(5), dp(5));
        capsule.setElevation(dp(10));
        navWrap.addView(capsule, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        int[] icons = {R.drawable.ic_home, R.drawable.ic_tune, R.drawable.ic_gear};
        String[] labels = new String[] { "Главная", "Стратегии", "Настройки" };
        for (int i = 0; i < 3; i++) {
            final int tabIdx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(6), dp(8), dp(6), dp(8));
            item.setOnClickListener(v -> switchTab(tabIdx));

            ImageView ic = new ImageView(this);
            ic.setImageResource(icons[i]);
            ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(20), dp(20));
            icLp.gravity = Gravity.CENTER_HORIZONTAL;
            icLp.bottomMargin = dp(4);
            item.addView(ic, icLp);

            TextView lb = new TextView(this);
            lb.setText(labels[i]);
            lb.setGravity(Gravity.CENTER);
            lb.setSingleLine(true);
            lb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            lb.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lbLp.gravity = Gravity.CENTER_HORIZONTAL;
            item.addView(lb, lbLp);

            navTabs[i] = item;
            navIcons[i] = ic;
            navLabels[i] = lb;
            LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) tabLp.leftMargin = dp(4);
            capsule.addView(item, tabLp);
        }

        setContentView(outer);
        updateHeroUi(null);
        switchTab(0);
    }

    private View buildHomeTab() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(16), dp(4), dp(16), dp(14));
        sv.addView(box);

        signal = new SignalPanel(this);
        signal.setOrientation(LinearLayout.VERTICAL);
        signal.setPadding(dp(16), dp(12), dp(16), dp(2));
        box.addView(signal, matchWrap(0,0,0,dp(10)));
        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setOnClickListener(v -> onHeroPowerClick());
        signal.addView(controls, matchWrap(0,dp(2),0,dp(10)));
        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        controls.addView(copy, new LinearLayout.LayoutParams(0,-2,1f));
        TextView kicker = new TextView(this);
        kicker.setText("ПОДКЛЮЧЕНИЕ");
        kicker.setTextSize(10);
        kicker.setLetterSpacing(.13f);
        kicker.setTypeface(Typeface.DEFAULT_BOLD);
        kicker.setTextColor(COL_SUB);
        copy.addView(kicker);
        orbMainLabel = new TextView(this);
        orbMainLabel.setTextSize(22);
        orbMainLabel.setTextColor(COL_TEXT);
        orbMainLabel.setTypeface(Typeface.DEFAULT_BOLD);
        orbMainLabel.setPadding(0,dp(2),0,dp(2));
        copy.addView(orbMainLabel);
        orbSubLabel = new TextView(this);
        orbSubLabel.setTextSize(12);
        orbSubLabel.setTextColor(0xffc6d4eb);
        copy.addView(orbSubLabel);

        int side = dp(getResources().getConfiguration().screenWidthDp < 360 ? 74 : 84);
        orbOuterGlow = new FrameLayout(this);
        orbOuterGlow.setPadding(dp(7),dp(7),dp(7),dp(7));
        LinearLayout.LayoutParams ring = new LinearLayout.LayoutParams(side,side);
        ring.leftMargin = dp(8);
        controls.addView(orbOuterGlow,ring);
        orbCore = new LinearLayout(this);
        orbCore.setGravity(Gravity.CENTER);
        orbCore.setElevation(dp(6));
        orbCore.setOnClickListener(v -> onHeroPowerClick());
        orbOuterGlow.addView(orbCore,new FrameLayout.LayoutParams(-1,-1));
        ImageView power = new ImageView(this);
        power.setImageResource(R.drawable.ic_power);
        power.setColorFilter(0xff0b1830);
        orbCore.addView(power,new LinearLayout.LayoutParams(dp(30),dp(30)));
        View rule = new View(this);
        rule.setBackgroundColor(0x25ffffff);
        signal.addView(rule,new LinearLayout.LayoutParams(-1,dp(1)));
        LinearLayout choose = new LinearLayout(this);
        choose.setGravity(Gravity.CENTER_VERTICAL);
        choose.setMinimumHeight(dp(42));
        choose.setOnClickListener(v -> switchTab(1));
        homeStrategyChip = new TextView(this);
        homeStrategyChip.setTextColor(COL_TEXT);
        homeStrategyChip.setTextSize(13);
        homeStrategyChip.setTypeface(Typeface.DEFAULT_BOLD);
        homeStrategyChip.setSingleLine(true);
        homeStrategyChip.setEllipsize(TextUtils.TruncateAt.END);
        choose.addView(homeStrategyChip,new LinearLayout.LayoutParams(0,-2,1f));
        TextView more = new TextView(this);
        more.setText("  ›");
        more.setTextSize(23);
        more.setTextColor(COL_CYAN);
        choose.addView(more);
        signal.addView(choose,matchWrap(0,0,0,0));


        // Live Auto-Pick progress card (hidden when idle)
        homeAutoPickBar = makeCard();
        homeAutoPickBar.setVisibility(View.GONE);
        homeAutoPickStatus = new TextView(this);
        homeAutoPickStatus.setTextColor(COL_CYAN);
        homeAutoPickStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        homeAutoPickStatus.setTypeface(Typeface.DEFAULT_BOLD);
        homeAutoPickBar.addView(homeAutoPickStatus);

        homeAutoPickProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        homeAutoPickProgress.setMax(StrategyCatalog.STRATEGIES.length);
        homeAutoPickBar.addView(homeAutoPickProgress, matchWrap(0, dp(8), 0, dp(8)));

        Button cancelAutoBtn = makeBtn("Отменить автоподбор", COL_RED_BG, COL_RED);
        cancelAutoBtn.setOnClickListener(v -> autoPickCancel.set(true));
        homeAutoPickBar.addView(cancelAutoBtn);
        box.addView(homeAutoPickBar, matchWrap(0, 0, 0, dp(12)));

        // --- LIVE 12-METRIC SERVICE GRID (WITH EXACT LATENCY MS!) ---
        LinearLayout gridCard = makeCard();
        gridCard.setPadding(dp(13), dp(11), dp(13), dp(11));
        box.addView(gridCard, matchWrap(0, 0, 0, dp(10)));

        LinearLayout gridHead = new LinearLayout(this);
        gridHead.setOrientation(LinearLayout.HORIZONTAL);
        gridHead.setGravity(Gravity.CENTER_VERTICAL);
        gridCard.addView(gridHead, matchWrap(0, 0, 0, dp(8)));

        TextView gt = new TextView(this);
        gt.setText("Доступность");
        gt.setTextColor(COL_TEXT);
        gt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        gt.setTypeface(Typeface.DEFAULT_BOLD);
        gridHead.addView(gt);
        resultCount = new TextView(this);
        resultCount.setTextSize(12);
        resultCount.setTextColor(COL_SUB);
        resultCount.setPadding(dp(8),0,0,0);
        gridHead.addView(resultCount,new LinearLayout.LayoutParams(0,-2,1f));

        TextView refreshLink = new TextView(this);
        refreshLink.setText("Проверить");
        refreshLink.setTextColor(COL_CYAN);
        refreshLink.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        refreshLink.setTypeface(Typeface.DEFAULT_BOLD);
        refreshLink.setPadding(dp(11), dp(7), dp(11), dp(7));
        refreshLink.setBackground(rounded(0xff203354, 0xFF2E4975, dp(10)));
        refreshLink.setOnClickListener(v -> runLiveDiagnostics(true));
        gridHead.addView(refreshLink);

        String[][] rows = new String[][] {
            { "YouTube Web", "YouTube", "Google Video", "YT Видео", "Discord API", "Discord" },
            { "Discord CDN", "DC Файлы", "Discord WS", "DC Шлюз", "Telegram WS", "Telegram" },
            { "Roblox", "Roblox", "X", "X", "SoundCloud", "SoundCloud" },
            { "Twitch", "Twitch", "Cloudflare 20КБ", "Cloudflare", "GitHub", "GitHub" }
        };
        for (int r = 0; r < rows.length; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            gridCard.addView(row, matchWrap(0, 0, 0, r < rows.length - 1 ? dp(6) : 0));
            for (int c = 0; c < 3; c++) {
                String key = rows[r][c * 2];
                String label = rows[r][c * 2 + 1];

                LinearLayout tile = new LinearLayout(this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER);
                tile.setPadding(dp(3), dp(8), dp(3), dp(8));
                tile.setBackground(rounded(0xFF0E1626, COL_BORDER, dp(11)));
                tile.setOnClickListener(v -> runLiveDiagnostics(true));

                TextView tName = new TextView(this);
                tName.setText(label);
                tName.setTextColor(COL_TEXT);
                tName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                tName.setTypeface(Typeface.DEFAULT_BOLD);
                tName.setGravity(Gravity.CENTER);
                tName.setTag(label);
                tile.addView(tName);

                TextView tVal = new TextView(this);
                tVal.setText("—");
                tVal.setTextColor(COL_SUB);
                tVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                tVal.setGravity(Gravity.CENTER);
                tVal.setPadding(0, dp(2), 0, 0);
                tile.addView(tVal);

                metricTiles.put(key, new MetricTile(tile, tName, tVal));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(c == 0 ? 0 : dp(6), 0, 0, 0);
                row.addView(tile, lp);
            }
        }

        // --- QUICK ACTION DOCK ---
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        box.addView(dock, matchWrap(0, 0, 0, dp(10)));

        Button autoBtn = makeBtn("Автоподбор", COL_CARD_HI, COL_CYAN);
        autoBtn.setOnClickListener(v -> triggerAutoPick());
        dock.addView(autoBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        dock.addView(new View(this), new LinearLayout.LayoutParams(dp(10), 1));

        Button tgBtn = makeBtn("Telegram", COL_GREEN_BG, COL_GREEN);
        tgBtn.setOnClickListener(v -> openTelegramOneTap());
        dock.addView(tgBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // --- BUILT-IN DOH STATUS BANNER ---
        homeDnsBanner = new TextView(this);
        homeDnsBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        homeDnsBanner.setTypeface(Typeface.DEFAULT_BOLD);
        homeDnsBanner.setPadding(dp(13), dp(9), dp(13), dp(9));
        homeDnsBanner.setOnClickListener(v -> showDnsHelp());
        box.addView(homeDnsBanner, matchWrap(0, 0, 0, dp(6)));

        return sv;
    }

    private View buildStrategiesTab() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(16));
        sv.addView(box);

        TextView head = new TextView(this);
        head.setText("Стратегии");
        head.setTextColor(COL_TEXT);
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(head);

        TextView sub = new TextView(this);
        sub.setText("Российские приложения и домены .ru/.рф всегда идут напрямую — стратегии применяются только к зарубежным сервисам.");
        sub.setTextColor(COL_SUB);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sub.setPadding(0, dp(4), 0, dp(12));
        box.addView(sub);

        stratAutoPickBtn = makeBtn("Подобрать стратегию", COL_BLUE, Color.WHITE);
        stratAutoPickBtn.setOnClickListener(v -> triggerAutoPick());
        box.addView(stratAutoPickBtn, matchWrap(0, 0, 0, dp(8)));

        stratProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        stratProgressBar.setMax(StrategyCatalog.STRATEGIES.length);
        stratProgressBar.setVisibility(View.GONE);
        box.addView(stratProgressBar, matchWrap(0, 0, 0, dp(4)));

        stratProgressText = new TextView(this);
        stratProgressText.setTextColor(COL_CYAN);
        stratProgressText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        stratProgressText.setVisibility(View.GONE);
        stratProgressText.setPadding(0, 0, 0, dp(10));
        box.addView(stratProgressText);

        for (int i = 0; i < StrategyCatalog.STRATEGIES.length; i++) {
            final int idx = i;
            StrategyCatalog.Strategy st = StrategyCatalog.STRATEGIES[i];

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            card.setOnClickListener(v -> selectStrategyAndApply(idx));

            TextView radio = new TextView(this);
            radio.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            radio.setPadding(0, 0, dp(12), 0);
            card.addView(radio);

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            card.addView(textCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout topLine = new LinearLayout(this);
            topLine.setOrientation(LinearLayout.HORIZONTAL);
            topLine.setGravity(Gravity.CENTER_VERTICAL);
            textCol.addView(topLine);

            TextView t = new TextView(this);
            t.setText(st.title);
            t.setTextColor(COL_TEXT);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setPadding(0, 0, dp(8), 0);
            topLine.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView tagView = new TextView(this);
            tagView.setText(st.tag);
            tagView.setTextColor(i == 0 ? COL_GREEN : COL_CYAN);
            tagView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
            tagView.setTypeface(Typeface.DEFAULT_BOLD);
            tagView.setPadding(dp(7), dp(2), dp(7), dp(2));
            tagView.setBackground(rounded(i == 0 ? COL_GREEN_BG : 0xFF0E2540, i == 0 ? COL_GREEN : COL_BORDER, dp(99)));
            topLine.addView(tagView);

            TextView d = new TextView(this);
            d.setText(st.subtitle);
            d.setTextColor(COL_SUB);
            d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            d.setPadding(0, dp(4), 0, 0);
            textCol.addView(d);

            TextView scoreBadge = new TextView(this);
            scoreBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            scoreBadge.setTypeface(Typeface.DEFAULT_BOLD);
            scoreBadge.setPadding(dp(8), dp(4), dp(8), dp(4));
            scoreBadge.setVisibility(View.GONE);
            LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            sbLp.setMargins(dp(8), 0, 0, 0);
            card.addView(scoreBadge, sbLp);

            strategyCards[i] = card;
            strategyRadios[i] = radio;
            strategyScoreBadges[i] = scoreBadge;
            box.addView(card, matchWrap(0, 0, 0, dp(10)));
        }

        refreshStrategyCards();
        return sv;
    }

    private View buildToolsTab() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(16));
        sv.addView(box);

        TextView heading = new TextView(this);
        heading.setText("Настройки");
        heading.setTextSize(20);
        heading.setTextColor(COL_TEXT);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(heading, matchWrap(0,0,0,dp(14)));

        // --- IN-APP APK AUTO-UPDATER & REPOSITORY ---
        LinearLayout updCard = makeCard();
        box.addView(updCard, matchWrap(0, 0, 0, dp(12)));

        TextView updTitle = new TextView(this);
        updTitle.setText("Обновления · v" + AppUpdater.getCurrentVersionName(this));
        updTitle.setTextColor(COL_TEXT);
        updTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        updTitle.setTypeface(Typeface.DEFAULT_BOLD);
        updCard.addView(updTitle);

        TextView repoChip = new TextView(this);
        repoChip.setText("GitHub · " + AppUpdater.DEFAULT_GITHUB_REPO + "  ↗");
        repoChip.setTextColor(COL_CYAN);
        repoChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        repoChip.setTypeface(Typeface.DEFAULT_BOLD);
        repoChip.setPadding(dp(10), dp(6), dp(10), dp(6));
        repoChip.setBackground(rounded(0xFF0E1B30, 0xFF28426B, dp(10)));
        repoChip.setOnClickListener(v -> showRepositoryDialog());
        updCard.addView(repoChip, matchWrap(0, dp(8), 0, 0));

        toolsUpdateStatus = new TextView(this);
        toolsUpdateStatus.setText("Автообновление из официального репозитория с проверкой SHA-256");
        toolsUpdateStatus.setTextColor(COL_SUB);
        toolsUpdateStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        toolsUpdateStatus.setPadding(0, dp(8), 0, dp(10));
        updCard.addView(toolsUpdateStatus);

        toolsUpdateProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        toolsUpdateProgress.setMax(100);
        toolsUpdateProgress.setVisibility(View.GONE);
        updCard.addView(toolsUpdateProgress, matchWrap(0, 0, 0, dp(10)));

        LinearLayout updRow = new LinearLayout(this);
        updRow.setOrientation(LinearLayout.HORIZONTAL);
        updCard.addView(updRow);

        toolsUpdateActionBtn = makeBtn("Обновить", COL_BLUE, Color.WHITE);
        toolsUpdateActionBtn.setOnClickListener(v -> onUpdateButtonClick());
        updRow.addView(toolsUpdateActionBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.25f));
        updRow.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));

        toolsUpdateSourceBtn = makeBtn("Источник", COL_BTN_DARK, COL_CYAN);
        toolsUpdateSourceBtn.setOnClickListener(v -> showRepositoryDialog());
        updRow.addView(toolsUpdateSourceBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.95f));

        LinearLayout routeCard = makeCard();
        box.addView(routeCard, matchWrap(0, 0, 0, dp(12)));
        addSwitchRow(routeCard, "Российские приложения напрямую",
            "Банки, Госуслуги, Яндекс, VK, MAX и маркетплейсы всегда идут напрямую без VPN.",
            AppPrefs.directApps(this), enabled -> {
                boolean saved = AppPrefs.setDirectApps(this, enabled);
                Toast.makeText(this, !saved ? "Настройка не сохранена" : vpnActive
                    ? "Переподключите VPN для применения" : "Настройка сохранена", Toast.LENGTH_LONG).show();
            });
        TextView routes = new TextView(this);
        routes.setTextColor(COL_CYAN);
        routes.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        routes.setPadding(0, dp(8), 0, dp(6));
        java.util.List<String> labels = new java.util.ArrayList<>();
        PackageManager pm = getPackageManager();
        for (String pkg : getResources().getStringArray(R.array.direct_apps)) {
            try {
                labels.add(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString());
            } catch (PackageManager.NameNotFoundException absent) {
                // This device only uses the installed subset of the list.
            }
        }
        java.util.Collections.sort(labels);
        String summary = "Список приложений (" + labels.size() + ")";
        routes.setText(summary + "  ▾");
        routes.setOnClickListener(v -> {
            v.setSelected(!v.isSelected());
            routes.setText(v.isSelected() ? summary + "  ▴\n\n" + TextUtils.join("  ·  ", labels) : summary + "  ▾");
        });
        routeCard.addView(routes);

        toolsCustomAppsBtn = makeBtn(formatCustomAppsLabel(), COL_BTN_DARK, COL_CYAN);
        toolsCustomAppsBtn.setOnClickListener(v -> showCustomAppsPickerDialog());
        routeCard.addView(toolsCustomAppsBtn, matchWrap(0, dp(4), 0, dp(8)));

        addDivider(routeCard);
        addSwitchRow(routeCard, "Все домены .ru / .рф / .su напрямую",
            "Ускоряет любые российские сайты без прохода через DPI-движок",
            AppPrefs.isAllRuTldDirect(this), v -> {
                AppPrefs.setAllRuTldDirect(this, v);
                if (vpnActive) Toast.makeText(this, "Применится при переподключении VPN", Toast.LENGTH_SHORT).show();
            });

        // --- AUTOMATION & UNIVERSAL NETWORK SETTINGS ---
        LinearLayout autoCard = makeCard();
        box.addView(autoCard, matchWrap(0, 0, 0, dp(12)));

        TextView aTitle = new TextView(this);
        aTitle.setText("Автоматизация и сеть");
        aTitle.setTextColor(COL_TEXT);
        aTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        aTitle.setTypeface(Typeface.DEFAULT_BOLD);
        aTitle.setPadding(0, 0, 0, dp(8));
        autoCard.addView(aTitle);

        addSwitchRow(autoCard, "Включать Telegram-прокси с главной кнопкой",
            "Одно нажатие поднимает YouTube, Discord и Telegram",
            AppPrefs.isAutoTgWithMain(this), v -> AppPrefs.setAutoTgWithMain(this, v));
        addDivider(autoCard);

        addSwitchRow(autoCard, "Раздельные стратегии для Wi-Fi и 4G/5G",
            "Запоминает и сам переключает лучший профиль для дома и мобильной сети",
            AppPrefs.isSeparateNetStrategies(this), v -> {
                AppPrefs.setSeparateNetStrategies(this, v);
                refreshStrategyCards();
                updateHeroUi(null);
            });
        addDivider(autoCard);

        addSwitchRow(autoCard, "Защита от утечек IPv6 (МТС / Мегафон)",
            "Блокирует IPv6 (::/0 unreachable), чтобы трафик не обходил DPI-обход",
            AppPrefs.isBlockIpv6Leak(this), v -> {
                AppPrefs.setBlockIpv6Leak(this, v);
                if (vpnActive) Toast.makeText(this, "Переподключите VPN для применения", Toast.LENGTH_SHORT).show();
            });
        addDivider(autoCard);

        addSwitchRow(autoCard, "Блокировать QUIC (UDP 443)",
            "Ускоряет YouTube, Discord и браузеры через TCP-обход без зависаний HTTP/3 на ТСПУ",
            AppPrefs.isBlockQuic(this), v -> {
                AppPrefs.setBlockQuic(this, v);
                if (vpnActive) Toast.makeText(this, "Переподключите VPN для применения", Toast.LENGTH_SHORT).show();
            });
        addDivider(autoCard);

        toolsDohModeBtn = makeBtn(formatDohModeLabel(), COL_BTN_DARK, COL_CYAN);
        toolsDohModeBtn.setOnClickListener(v -> showDohProviderDialog());
        autoCard.addView(toolsDohModeBtn, matchWrap(0, dp(6), 0, dp(6)));

        Button clearCacheBtn = makeBtn("Сбросить кэш DPI (при смене оператора)", COL_BTN_DARK, COL_SUB);
        clearCacheBtn.setOnClickListener(v -> clearDpiCaches());
        autoCard.addView(clearCacheBtn, matchWrap(0, 0, 0, dp(6)));
        addDivider(autoCard);

        addSwitchRow(autoCard, "Менять стратегию при сбоях",
            "Подбор запускается после двух неудачных проверок",
            AppPrefs.isAutoCheckOnConnect(this), v -> AppPrefs.setAutoCheckOnConnect(this, v));
        addDivider(autoCard);

        addSwitchRow(autoCard, "Автовосстановление при потере сигнала",
            "Сброс DNS/сокетов и переподключение при обрыве Wi-Fi или 4G",
            AppPrefs.isAutoReconnectOnSignal(this), v -> AppPrefs.setAutoReconnectOnSignal(this, v));
        addDivider(autoCard);

        addSwitchRow(autoCard, "Автопроверка обновлений APK",
            "Проверяет новые релизы на GitHub и показывает плашку обновления",
            AppPrefs.isAutoCheckUpdates(this), v -> AppPrefs.setAutoCheckUpdates(this, v));
        addDivider(autoCard);

        addSwitchRow(autoCard, "Автозапуск Telegram-прокси после перезагрузки",
            "Поднимает локальный порт 1443 при старте Android",
            AppPrefs.isAutoBootTg(this), v -> AppPrefs.setAutoBootTg(this, v));
        addDivider(autoCard);

        addSwitchRow(autoCard, "Автозапуск VPN после перезагрузки",
            "Автоматически включает обход при старте телефона (также поддерживается Постоянная VPN Android)",
            AppPrefs.isAutoBootVpn(this), v -> AppPrefs.setAutoBootVpn(this, v));

        // --- TELEGRAM TG-WS-PROXY ---
        LinearLayout tgCard = makeCard();
        box.addView(tgCard, matchWrap(0, 0, 0, dp(12)));

        LinearLayout tgHead = new LinearLayout(this);
        tgHead.setOrientation(LinearLayout.HORIZONTAL);
        tgHead.setGravity(Gravity.CENTER_VERTICAL);
        tgCard.addView(tgHead);

        TextView tgT = new TextView(this);
        tgT.setText("Telegram TG-WS-Proxy");
        tgT.setTextColor(COL_TEXT);
        tgT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tgT.setTypeface(Typeface.DEFAULT_BOLD);
        tgHead.addView(tgT, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        toolsTgBadge = new TextView(this);
        toolsTgBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        toolsTgBadge.setTypeface(Typeface.DEFAULT_BOLD);
        toolsTgBadge.setPadding(dp(9), dp(3), dp(9), dp(3));
        tgHead.addView(toolsTgBadge);

        toolsTgStats = new TextView(this);
        toolsTgStats.setTextColor(COL_SUB);
        toolsTgStats.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        toolsTgStats.setPadding(0, dp(6), 0, dp(10));
        tgCard.addView(toolsTgStats);

        toolsTgToggleBtn = makeBtn("Запустить TG-WS-Proxy", COL_GREEN, COL_BG);
        toolsTgToggleBtn.setOnClickListener(v -> toggleTgOnly());
        tgCard.addView(toolsTgToggleBtn, matchWrap(0, 0, 0, dp(8)));

        LinearLayout tgRow = new LinearLayout(this);
        tgRow.setOrientation(LinearLayout.HORIZONTAL);
        tgCard.addView(tgRow);

        Button tgOpen = makeBtn("Telegram", COL_BLUE, Color.WHITE);
        tgOpen.setOnClickListener(v -> openTelegramOneTap());
        tgRow.addView(tgOpen, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f));
        tgRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));

        Button tgCopy = makeBtn("Копировать", COL_BTN_DARK, COL_TEXT);
        tgCopy.setOnClickListener(v -> {
            copyClip("TG-WS-Proxy", AppPrefs.getTgProxyLink(this));
            Toast.makeText(this, "Ссылка tg://proxy скопирована", Toast.LENGTH_SHORT).show();
        });
        tgRow.addView(tgCopy, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        tgRow.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));

        Button tgReset = makeBtn("Ключ ↻", COL_BTN_DARK, COL_WARN);
        tgReset.setOnClickListener(v -> {
            AppPrefs.regenerateTgSecretHex(this);
            if (tgActive) {
                startService(new Intent(this, TgWsProxyService.class).setAction(TgWsProxyService.ACTION_STOP));
                uiHandler.postDelayed(() -> startTgService(), 400);
            }
            Toast.makeText(this, "Новый MTProto-ключ создан — нажмите «В Telegram»", Toast.LENGTH_LONG).show();
        });
        tgRow.addView(tgReset, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.85f));

        addDivider(tgCard);
        addSwitchRow(tgCard, "Без TLS для CF-прокси (для 4G LTE)",
            "Помогает на Т2/МТС/Мегафон, где оператор рвёт TLS:443 на Cloudflare (MTProto уже зашифрован)",
            AppPrefs.isTgDisableCfTls(this), v -> {
                AppPrefs.setTgDisableCfTls(this, v);
                if (tgActive) {
                    startService(new Intent(this, TgWsProxyService.class).setAction(TgWsProxyService.ACTION_STOP));
                    uiHandler.postDelayed(this::startTgService, 350);
                }
            });

        Button tgCfDomBtn = makeBtn("Свой CF-домен Telegram (опционально)", COL_BTN_DARK, COL_CYAN);
        tgCfDomBtn.setOnClickListener(v -> showCustomCfDomainDialog());
        tgCard.addView(tgCfDomBtn, matchWrap(0, dp(4), 0, 0));

        // --- FULL DIAGNOSTICS ---
        LinearLayout diagCard = makeCard();
        box.addView(diagCard, matchWrap(0, 0, 0, dp(12)));

        TextView diagT = new TextView(this);
        diagT.setText("Полная диагностика · 13 тестов");
        diagT.setTextColor(COL_TEXT);
        diagT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        diagT.setTypeface(Typeface.DEFAULT_BOLD);
        diagCard.addView(diagT);

        LinearLayout diagRow = new LinearLayout(this);
        diagRow.setOrientation(LinearLayout.HORIZONTAL);
        diagCard.addView(diagRow, matchWrap(0, dp(10), 0, dp(10)));

        toolsDiagBtn = makeBtn("Запустить проверку", COL_BTN_DARK, COL_CYAN);
        toolsDiagBtn.setOnClickListener(v -> runLiveDiagnostics(true));
        diagRow.addView(toolsDiagBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f));
        diagRow.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));

        Button diagCopyBtn = makeBtn("Отчёт", COL_BTN_DARK, COL_SUB);
        diagCopyBtn.setOnClickListener(v -> copyDiagnosticsReport());
        diagRow.addView(diagCopyBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.75f));

        toolsDiagLog = new TextView(this);
        toolsDiagLog.setText("Запустите проверку, чтобы увидеть ответы сервисов и время соединения.");
        toolsDiagLog.setTextColor(COL_SUB);
        toolsDiagLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        toolsDiagLog.setTypeface(Typeface.MONOSPACE);
        toolsDiagLog.setBackground(rounded(0xFF080D18, COL_BORDER, dp(10)));
        toolsDiagLog.setPadding(dp(10), dp(10), dp(10), dp(10));
        diagCard.addView(toolsDiagLog);

        // --- BATTERY OPTIMIZATION (HiOS / Android 14 background reliability) ---
        LinearLayout batCard = makeCard();
        box.addView(batCard, matchWrap(0, 0, 0, dp(12)));

        TextView bT = new TextView(this);
        bT.setText("Работа в фоне и автопереподключение");
        bT.setTextColor(COL_TEXT);
        bT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        bT.setTypeface(Typeface.DEFAULT_BOLD);
        batCard.addView(bT);

        batteryStatus = new TextView(this);
        batteryStatus.setTextColor(COL_SUB);
        batteryStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        batteryStatus.setPadding(0, dp(4), 0, dp(10));
        batCard.addView(batteryStatus);

        batteryBtn = makeBtn("Открыть экономию заряда", COL_BTN_DARK, COL_CYAN);
        batteryBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception e) {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
                } catch (Exception ignored) {
                    Toast.makeText(this, "Настройки → Приложения → Zapret MODIF → Батарея", Toast.LENGTH_LONG).show();
                }
            }
        });
        batCard.addView(batteryBtn, matchWrap(0, 0, 0, 0));

        // --- OPTIONAL SYSTEM PRIVATE DNS ---
        LinearLayout dnsCard = makeCard();
        box.addView(dnsCard, matchWrap(0, 0, 0, dp(8)));

        TextView dT = new TextView(this);
        dT.setText("Системный Частный DNS (опционально)");
        dT.setTextColor(COL_TEXT);
        dT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        dT.setTypeface(Typeface.DEFAULT_BOLD);
        dnsCard.addView(dT);

        TextView dS = new TextView(this);
        dS.setText(Build.VERSION.SDK_INT >= 28
            ? "Рекомендуем оставить «Выключен»: встроенный DoH уже работает без настроек и позволяет приложению обходить битые IP и пускать российские сайты напрямую."
            : "На Android 8 используется встроенный DNS через HTTPS. Системный частный DNS доступен с Android 9.");
        dS.setTextColor(COL_SUB);
        dS.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        dS.setPadding(0, dp(4), 0, dp(10));
        dnsCard.addView(dS);
        dnsStatus = new TextView(this);
        dnsStatus.setTextColor(COL_CYAN);
        dnsStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        dnsStatus.setPadding(0, 0, 0, dp(12));
        dnsCard.addView(dnsStatus);
        if (Build.VERSION.SDK_INT < 28) return sv;

        Button openDnsBtn = makeBtn("Открыть «Частный DNS-сервер»", COL_BTN_DARK, COL_CYAN);
        openDnsBtn.setOnClickListener(v -> openPrivateDnsSettingsOnly());
        dnsCard.addView(openDnsBtn, matchWrap(0, 0, 0, 0));

        return sv;
    }

    // =========================================================================
    // AUTOMATION ENGINE
    // =========================================================================
    private void onHeroPowerClick() {
        if (vpnTransitioning) return;
        if (autoPickRunning.get()) {
            Toast.makeText(this, "Идёт автоподбор — дождитесь окончания или нажмите Отмена", Toast.LENGTH_SHORT).show();
            return;
        }
        if (vpnActive) {
            vpnTransitioning = true;
            scheduleTransitionWatchdog();
            vpnNetStatus = ZapretVpnService.NET_OK;
            AppPrefs.setVpnUserWantedAsync(this, false);
            updateHeroUi("Отключение...");
            if (AppPrefs.isVpnRunning(this)) {
                startService(new Intent(this, ZapretVpnService.class).setAction(ZapretVpnService.ACTION_STOP));
            } else {
                uiHandler.removeCallbacks(clearTransitionTask);
                vpnActive = false;
                vpnTransitioning = false;
                resetResults();
                updateHeroUi(null);
            }
            if (AppPrefs.isAutoTgWithMain(this) && tgActive) {
                startService(new Intent(this, TgWsProxyService.class).setAction(TgWsProxyService.ACTION_STOP));
            }
        } else {
            Intent prep = VpnService.prepare(this);
            if (prep != null) {
                startActivityForResult(prep, REQ_VPN_CONSENT);
            } else {
                startAllAutomated();
            }
        }
    }

    private void scheduleTransitionWatchdog() {
        uiHandler.removeCallbacks(clearTransitionTask);
        uiHandler.postDelayed(clearTransitionTask, 8000L);
    }

    private void startAllAutomated() {
        vpnTransitioning = true;
        scheduleTransitionWatchdog();
        updateHeroUi("Запуск DoH + DPI...");
        startVpnWithStrategy(AppPrefs.getStrategyIndexForTransport(this, isCurrentNetworkCellular()));
        if (AppPrefs.isAutoTgWithMain(this) && !tgActive) {
            startTgService();
        }
    }

    private void startVpnWithStrategy(int idx) {
        AppPrefs.setVpnUserWanted(this, true);
        AppPrefs.setStrategyIndexForTransport(this, isCurrentNetworkCellular(), idx);
        runOnUiThread(this::refreshStrategyCards);
        Intent start = new Intent(this, ZapretVpnService.class)
            .setAction(ZapretVpnService.ACTION_START)
            .putExtra(ZapretVpnService.EXTRA_STRATEGY_IDX, idx);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(start);
        } else {
            startService(start);
        }
    }

    private void startTgService() {
        Intent start = new Intent(this, TgWsProxyService.class).setAction(TgWsProxyService.ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(start);
        } else {
            startService(start);
        }
    }

    private void toggleTgOnly() {
        if (tgActive) {
            startService(new Intent(this, TgWsProxyService.class).setAction(TgWsProxyService.ACTION_STOP));
        } else {
            startTgService();
        }
    }

    private void openTelegramOneTap() {
        if (!tgActive) startTgService();
        String link = AppPrefs.getTgProxyLink(this);
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link)));
        } catch (Exception e) {
            copyClip("TG-WS-Proxy", link);
            Toast.makeText(this, "Telegram не найден — ссылка скопирована", Toast.LENGTH_LONG).show();
        }
    }

    private void selectStrategyAndApply(int idx) {
        if (autoPickRunning.get()) return;
        if (idx == StrategyCatalog.CUSTOM_STRATEGY_IDX) {
            showCustomStrategyDialog();
            return;
        }
        applySelectedStrategy(idx);
    }

    private void applySelectedStrategy(int idx) {
        boolean cellular = isCurrentNetworkCellular();
        int prev = AppPrefs.getStrategyIndexForTransport(this, cellular);
        if (vpnActive && (prev != idx || idx == StrategyCatalog.CUSTOM_STRATEGY_IDX)) {
            if (!strategySwitching.compareAndSet(false, true)) return;
            AppPrefs.setStrategyIndexForTransport(this, cellular, idx);
            refreshStrategyCards();
            updateHeroUi("Переключение стратегии...");
            vpnTransitioning = true;
            scheduleTransitionWatchdog();
            suppressAutoHealUntil = System.currentTimeMillis() + 90_000L;
            Toast.makeText(this, "Переключаю (" + (cellular ? "4G" : "Wi-Fi") + "): " + StrategyCatalog.getByIndex(idx).title, Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                try {
                    startService(new Intent(MainActivity.this, ZapretVpnService.class).setAction(ZapretVpnService.ACTION_STOP));
                    ZapretReconnectReceiver.waitForVpnExit(MainActivity.this, 3800L);
                    runOnUiThread(() -> startVpnWithStrategy(idx));
                } catch (Throwable t) {
                    runOnUiThread(() -> {
                        uiHandler.removeCallbacks(clearTransitionTask);
                        vpnTransitioning = false;
                        updateHeroUi(null);
                    });
                } finally {
                    strategySwitching.set(false);
                }
            }, "StrategySwitchWorker").start();
        } else {
            AppPrefs.setStrategyIndexForTransport(this, cellular, idx);
            refreshStrategyCards();
            updateHeroUi(null);
            Toast.makeText(this, "Выбрана (" + (cellular ? "4G" : "Wi-Fi") + "): " + StrategyCatalog.getByIndex(idx).title, Toast.LENGTH_SHORT).show();
        }
    }

    private void triggerAutoPick() {
        if (autoPickRunning.get()) return;
        Intent prep = VpnService.prepare(this);
        if (prep != null) {
            startActivityForResult(prep, REQ_VPN_FOR_AUTOPICK);
            return;
        }
        runAutoPickWorker();
    }

    private void verifyOrAutoHealStrategy() {
        if (!vpnActive || autoPickRunning.get()) return;
        if (System.currentTimeMillis() < suppressAutoHealUntil) {
            runLiveDiagnostics(false);
            return;
        }
        new Thread(() -> {
            DiagnosticsRunner.QuickScore qs = DiagnosticsRunner.runQuickBenchmark();
            // A single slow site must not interrupt an otherwise working VPN.
            boolean retry = qs.score < 2 && vpnActive && !autoPickRunning.get();
            if (retry) {
                try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
            }
            boolean switchNeeded = retry && DiagnosticsRunner.runQuickBenchmark().score < 2
                && System.currentTimeMillis() >= suppressAutoHealUntil;
            runOnUiThread(() -> {
                if (isDestroyed() || !vpnActive || autoPickRunning.get()) return;
                if (switchNeeded) runAutoPickWorker();
                else runLiveDiagnostics(false);
            });
        }, "AutoHealWorker").start();
    }

    private void runAutoPickWorker() {
        if (!autoPickRunning.compareAndSet(false, true)) return;
        autoPickCancel.set(false);

        runOnUiThread(() -> {
            homeAutoPickBar.setVisibility(View.VISIBLE);
            stratProgressBar.setVisibility(View.VISIBLE);
            stratProgressText.setVisibility(View.VISIBLE);
            stratAutoPickBtn.setEnabled(false);
            stratAutoPickBtn.setText("Идёт автоподбор...");
            for (TextView b : strategyScoreBadges) b.setVisibility(View.GONE);
        });

        new Thread(() -> {
            final boolean cellular = isCurrentNetworkCellular();
            final int originalIdx = AppPrefs.getStrategyIndexForTransport(MainActivity.this, cellular);
            int bestIdx = originalIdx;
            int bestScore = -1;
            long bestMs = Long.MAX_VALUE;
            boolean alreadyRunningWinner = false;
            Throwable fatalErr = null;
            try {
                boolean hasCustom = !AppPrefs.getCustomStrategyArgs(MainActivity.this).isEmpty();
                int[] order = StrategyCatalog.getAutoPickOrder(cellular, hasCustom);
                int count = order.length;
                for (int stepIdx = 0; stepIdx < count; stepIdx++) {
                    if (autoPickCancel.get()) break;
                    final int step = stepIdx;
                    final int i = order[stepIdx];
                    final StrategyCatalog.Strategy st = StrategyCatalog.STRATEGIES[i];
                    runOnUiThread(() -> {
                        String msg = "Тест " + (step + 1) + "/" + count + " (" + getNetworkTag(cellular) + "): " + st.title;
                        homeAutoPickStatus.setText(msg);
                        homeAutoPickProgress.setMax(count);
                        homeAutoPickProgress.setProgress(step);
                        stratProgressText.setText(msg);
                        stratProgressBar.setMax(count);
                        stratProgressBar.setProgress(step);
                    });

                    startService(new Intent(MainActivity.this, ZapretVpnService.class).setAction(ZapretVpnService.ACTION_STOP));
                    ZapretReconnectReceiver.waitForVpnExit(MainActivity.this, 3800L);

                    startVpnWithStrategy(i);
                    boolean ready = waitPortState(AppPrefs.DOH_BRIDGE_PORT, true, 4500);
                    if (!ready) {
                        updateStrategyBadge(i, "ERR", COL_RED_BG, COL_RED);
                        continue;
                    }
                    try { Thread.sleep(1600); } catch (InterruptedException ignored) {}

                    DiagnosticsRunner.QuickScore qs = DiagnosticsRunner.runQuickBenchmark();
                    int bg = qs.score == qs.total ? COL_GREEN_BG : (qs.score >= 4 ? COL_WARN_BG : COL_RED_BG);
                    int fg = qs.score == qs.total ? COL_GREEN : (qs.score >= 4 ? COL_WARN : COL_RED);
                    updateStrategyBadge(i, qs.score + "/" + qs.total + " · " + qs.avgMs + "мс", bg, fg);

                    if (qs.score > bestScore || (qs.score == bestScore && qs.score >= 3 && qs.avgMs < bestMs)) {
                        bestScore = qs.score;
                        bestMs = qs.avgMs;
                        bestIdx = i;
                    }

                    // Early-exit only on a fast 5/5 (YT + YT Video + Discord + CDN PNG + Cloudflare 20KB)
                    if (qs.score == qs.total && qs.avgMs < 1300L) {
                        alreadyRunningWinner = true;
                        break;
                    }
                }

                final boolean canceled = autoPickCancel.get();
                final int winnerIdx = (canceled || bestScore < 2) ? originalIdx : bestIdx;
                if (canceled || !alreadyRunningWinner) {
                    startService(new Intent(MainActivity.this, ZapretVpnService.class).setAction(ZapretVpnService.ACTION_STOP));
                    ZapretReconnectReceiver.waitForVpnExit(MainActivity.this, 3800L);
                    startVpnWithStrategy(winnerIdx);
                    waitPortState(AppPrefs.DOH_BRIDGE_PORT, true, 4500);
                }

                if (!canceled && AppPrefs.isAutoTgWithMain(MainActivity.this) && !tgActive) {
                    startTgService();
                }
                bestIdx = winnerIdx;
            } catch (Throwable t) {
                fatalErr = t;
            } finally {
                // Always release UI lockout even on OS FGS restrictions or unexpected errors
                suppressAutoHealUntil = System.currentTimeMillis() + 90_000L;
                autoPickRunning.set(false);
                final boolean canceledFinal = autoPickCancel.get();
                final int finalWinnerIdx = bestIdx;
                final int finalWinnerScore = Math.max(0, bestScore);
                final Throwable finalErr = fatalErr;
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    homeAutoPickBar.setVisibility(View.GONE);
                    stratProgressBar.setVisibility(View.GONE);
                    stratProgressText.setVisibility(View.GONE);
                    stratAutoPickBtn.setEnabled(true);
                    stratAutoPickBtn.setText("Подобрать стратегию");
                    AppPrefs.setStrategyIndexForTransport(MainActivity.this, cellular, finalWinnerIdx);
                    refreshStrategyCards();
                    updateHeroUi(null);
                    if (finalErr != null) {
                        Toast.makeText(MainActivity.this,
                            "Автоподбор прерван: " + finalErr.getMessage(),
                            Toast.LENGTH_LONG).show();
                    } else if (canceledFinal) {
                        Toast.makeText(MainActivity.this, "Автоподбор отменён", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(MainActivity.this,
                            "Готово (" + finalWinnerScore + "/5, " + (cellular ? "4G" : "Wi-Fi") + "): "
                                + StrategyCatalog.getByIndex(finalWinnerIdx).title,
                            Toast.LENGTH_LONG).show();
                        runLiveDiagnostics(false);
                    }
                });
            }
        }, "AutoPickWorker").start();
    }

    private void updateStrategyBadge(int idx, String text, int bg, int fg) {
        runOnUiThread(() -> {
            TextView b = strategyScoreBadges[idx];
            b.setText(text);
            b.setTextColor(fg);
            b.setBackground(rounded(bg, fg, dp(99)));
            b.setVisibility(View.VISIBLE);
        });
    }

    private boolean waitPortState(int port, boolean wantOpen, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (isPortOpen(AppPrefs.LOCAL_HOST, port) == wantOpen) return true;
            try { Thread.sleep(120); } catch (InterruptedException e) { return false; }
        }
        return isPortOpen(AppPrefs.LOCAL_HOST, port) == wantOpen;
    }

    private void resetResults() {
        ++connectionGeneration;
        checkingGeneration = -1;
        dnsResult = null;
        resultCount.setText("");
        toolsDiagBtn.setEnabled(true);
        toolsDiagBtn.setText("Запустить проверку");
        toolsDiagLog.setText("Подключение изменилось. Запустите проверку.");
        for (MetricTile tile : metricTiles.values()) {
            tile.title.setText((String)tile.title.getTag());
            tile.title.setTextColor(COL_TEXT);
            tile.value.setText("—");
            tile.value.setTextColor(COL_SUB);
            tile.box.setBackground(rounded(0xFF0E1626, COL_BORDER, dp(12)));
        }
    }

    private void runLiveDiagnostics(boolean showToast) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread(() -> runLiveDiagnostics(showToast));
            return;
        }
        if (isDestroyed() || autoPickRunning.get() || vpnTransitioning || checkingGeneration == connectionGeneration) return;
        final int generation = connectionGeneration;
        checkingGeneration = generation;
        resultCount.setText("…");
        pendingDnsHelp = false;
        initialDiagRan = vpnActive;
        runOnUiThread(() -> {
            toolsDiagBtn.setEnabled(false);
            toolsDiagBtn.setText("Проверяю сервисы...");
            for (MetricTile tile : metricTiles.values()) {
                tile.value.setText("...");
                tile.value.setTextColor(COL_WARN);
            }
        });
        new Thread(() -> {
            DiagnosticsRunner.Report rep = DiagnosticsRunner.runAll();
            StringBuilder sb = new StringBuilder();
            sb.append(rep.socksPort > 0 ? "HTTPS через SOCKS5 · порт " + rep.socksPort : "HTTPS напрямую");
            sb.append("\nTelegram WS проверяется отдельно\n\n");
            for (DiagnosticsRunner.CheckItem it : rep.items) {
                sb.append(it.ok ? "[OK] " : "[X]  ").append(it.name).append(": ").append(it.detail).append("\n");
            }
            sb.append("\nИтого: ").append(rep.passedCount).append(" / ").append(rep.items.size());
            sb.append("\n\nПроверяются только зарубежные сервисы (включая тест 20 КБ Cloudflare против 16 КБ блока). Российские приложения и домены .ru/.рф идут напрямую.");
            final String fullLog = sb.toString();

            runOnUiThread(() -> {
                if (isDestroyed() || generation != connectionGeneration) return;
                checkingGeneration = -1;
                resultCount.setText(rep.passedCount + " / " + rep.items.size());
                pendingDnsHelp = DnsAdvice.offer(Build.VERSION.SDK_INT, rep.youtubeDnsPoisoned, rep.passedCount > 0, dnsOffered);
                if (returningFromDns) {
            returningFromDns = false;
            if (vpnActive && !autoPickRunning.get()) {
                uiHandler.postDelayed(() -> runLiveDiagnostics(false), 500L);
            }
        }
        maybeShowDnsHelp();
                toolsDiagBtn.setEnabled(true);
                toolsDiagBtn.setText("Запустить полную проверку");
                toolsDiagLog.setText(fullLog);
                toolsDiagLog.setTextColor(rep.passedCount == rep.items.size() ? COL_GREEN : COL_TEXT);

                for (DiagnosticsRunner.CheckItem it : rep.items) {
                    if (it.name.equals("DNS YouTube")) {
                        dnsOk = it.ok;
                        dnsResult = it.detail;
                        refreshDnsBanner();
                    }
                    MetricTile tile = metricTiles.get(it.name);
                    if (tile != null) {
                        tile.title.setText((String)tile.title.getTag());
                        tile.title.setTextColor(it.ok ? COL_TEXT : COL_RED);
                        tile.value.setText(it.ok ? ("✓ " + it.latencyMs + " мс") :
                            it.detail.startsWith("HTTP ") ? it.detail.substring(0, Math.min(8, it.detail.length())) :
                            it.detail.contains("Timeout") ? "тайм-аут" : "ошибка");
                        tile.value.setTextColor(it.ok ? COL_GREEN : COL_RED);
                        tile.box.setBackground(rounded(it.ok ? 0xFF101928 : 0xFF321D2A,
                            it.ok ? 0xFF1C2A40 : 0xFF79364A, dp(11)));
                    }
                }
                if (showToast) {
                    Toast.makeText(MainActivity.this, "Готово: " + rep.passedCount + "/" + rep.items.size(), Toast.LENGTH_SHORT).show();
                }
            });
        }, "LiveDiagWorker").start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) {
            Toast.makeText(this, "Разрешите VPN-подключение для работы обхода", Toast.LENGTH_LONG).show();
            return;
        }
        if (requestCode == REQ_VPN_CONSENT) startAllAutomated();
        else if (requestCode == REQ_VPN_FOR_AUTOPICK) runAutoPickWorker();
    }

    // =========================================================================
    // UI STATE UPDATERS
    // =========================================================================
    private void switchTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < 3; i++) {
            boolean sel = (i == idx);
            tabViews[i].setVisibility(sel ? View.VISIBLE : View.GONE);
            navIcons[i].setColorFilter(sel ? COL_CYAN : COL_SUB);
            navLabels[i].setTextColor(sel ? COL_TEXT : COL_SUB);
            navTabs[i].setSelected(sel);
            navTabs[i].setBackground(sel ? rounded(0xFF1B2E52, 0xFF2E4D85, dp(16)) : null);
        }
        if (idx == 0) updateUptimeDisplay();
    }

    private void updateHeroUi(String customMsg) {
        boolean cellular = isCurrentNetworkCellular();
        StrategyCatalog.Strategy st = StrategyCatalog.getByIndex(AppPrefs.getStrategyIndexForTransport(this, cellular));
        homeStrategyChip.setText("[" + getNetworkTag(cellular) + "] " + st.title);

        boolean netWarn = vpnActive && (ZapretVpnService.NET_LOST.equals(vpnNetStatus)
            || ZapretVpnService.NET_RECOVERING.equals(vpnNetStatus));
        signal.tint(vpnTransitioning || netWarn ? COL_WARN : vpnActive ? COL_GREEN : COL_CYAN);
        orbCore.setContentDescription(vpnActive ? "Отключить VPN" : "Включить VPN");
        if (vpnTransitioning) {
            orbOuterGlow.setBackground(circle(0x28F59E0B, COL_WARN, dp(2)));
            orbCore.setBackground(gradientCircle(0xFFFFDF92, COL_WARN, COL_WARN));
            orbMainLabel.setText(vpnActive ? "Отключение" : "Запуск…");
            orbSubLabel.setText(customMsg != null ? customMsg : "Поднимаем DoH + DPI");
        } else if (vpnActive && ZapretVpnService.NET_LOST.equals(vpnNetStatus)) {
            orbOuterGlow.setBackground(circle(0x28F59E0B, COL_WARN, dp(2)));
            orbCore.setBackground(gradientCircle(0xFFFFDF92, COL_WARN, COL_WARN));
            orbMainLabel.setText("Нет сигнала");
            orbSubLabel.setText("Жду сеть — переподключу сам");
            refreshDnsBanner();
        } else if (vpnActive && ZapretVpnService.NET_RECOVERING.equals(vpnNetStatus)) {
            orbOuterGlow.setBackground(circle(0x28F59E0B, COL_WARN, dp(2)));
            orbCore.setBackground(gradientCircle(0xFFFFDF92, COL_WARN, COL_WARN));
            orbMainLabel.setText("Сеть вернулась");
            orbSubLabel.setText(customMsg != null ? customMsg : "Обновляю DNS и туннель…");
            refreshDnsBanner();
        } else if (vpnActive) {
            orbOuterGlow.setBackground(circle(0x2810B981, COL_GREEN, dp(2)));
            orbCore.setBackground(gradientCircle(0xFFAEFFE7, 0xFF2EC7B1, 0xFF9CFFE0));
            orbMainLabel.setText("VPN включён");
            orbSubLabel.setText(tgActive ? "Telegram подключён" : "Нажмите для отключения");
            refreshDnsBanner();
        } else {
            orbOuterGlow.setBackground(circle(0x282563EB, 0x8838BDF8, dp(2)));
            orbCore.setBackground(gradientCircle(0xFFD1E4FF, 0xFF739DFF, 0xFFB8D2FF));
            orbMainLabel.setText("VPN выключен");
            orbSubLabel.setText("Нажмите для подключения");
            refreshDnsBanner();
        }
    }

    private void updateTgUi(String stats) {
        if (tgActive) {
            toolsTgBadge.setText("АКТИВЕН");
            toolsTgBadge.setTextColor(COL_GREEN);
            toolsTgBadge.setBackground(rounded(COL_GREEN_BG, COL_GREEN, dp(99)));
            toolsTgToggleBtn.setText("Остановить TG-WS-Proxy");
            toolsTgToggleBtn.setBackground(rounded(COL_RED_BG, COL_RED, dp(12)));
            toolsTgToggleBtn.setTextColor(COL_RED);
        } else {
            toolsTgBadge.setText("ВЫКЛ");
            toolsTgBadge.setTextColor(COL_SUB);
            toolsTgBadge.setBackground(rounded(COL_BTN_DARK, COL_BORDER, dp(99)));
            toolsTgToggleBtn.setText("Запустить TG-WS-Proxy (порт 1443)");
            toolsTgToggleBtn.setBackground(rounded(COL_GREEN, COL_GREEN, dp(12)));
            toolsTgToggleBtn.setTextColor(COL_BG);
        }
        if (stats != null) toolsTgStats.setText(stats);
        if (vpnActive) updateHeroUi(null);
    }

    private void refreshStrategyCards() {
        int sel = AppPrefs.getStrategyIndexForTransport(this, isCurrentNetworkCellular());
        for (int i = 0; i < strategyCards.length; i++) {
            boolean active = (i == sel);
            strategyCards[i].setBackground(rounded(active ? COL_CARD_HI : COL_CARD, active ? COL_CYAN : COL_BORDER, dp(14)));
            strategyRadios[i].setText(active ? "◉" : "○");
            strategyRadios[i].setTextColor(active ? COL_CYAN : COL_SUB);
        }
    }

    private boolean isCurrentNetworkCellular() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            boolean hasWifi = false, hasCell = false;
            for (android.net.Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null) continue;
                if (!nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
                if (!nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue;
                if (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                    || nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)) hasWifi = true;
                else if (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)) hasCell = true;
            }
            return hasCell && !hasWifi;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private String getNetworkTag(boolean cellular) {
        if (!cellular) return "Wi-Fi";
        try {
            android.telephony.TelephonyManager tm =
                (android.telephony.TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            if (tm != null) {
                String op = tm.getNetworkOperatorName();
                if (op != null) {
                    op = op.trim();
                    if (!op.isEmpty() && op.length() <= 14) return "4G · " + op;
                }
            }
        } catch (Throwable ignored) {}
        return "4G";
    }

    private void clearDpiCaches() {
        int removed = 0;
        try {
            java.io.File[] files = getFilesDir().listFiles();
            if (files != null) {
                for (java.io.File f : files) {
                    if (f.getName().startsWith("byedpi_") && f.getName().endsWith(".cache")) {
                        if (f.delete()) removed++;
                    }
                }
            }
        } catch (Throwable ignored) {}
        Toast.makeText(this,
            removed > 0
                ? ("Кэш DPI очищен (" + removed + ") — переподключите VPN при необходимости")
                : "Кэш DPI уже пуст",
            Toast.LENGTH_SHORT).show();
    }

    private String formatDohModeLabel() {
        int m = AppPrefs.getDohMode(this);
        String name = m == AppPrefs.DOH_GOOGLE ? "Google (8.8.8.8)"
            : m == AppPrefs.DOH_CLOUDFLARE ? "Cloudflare (1.1.1.1)"
            : m == AppPrefs.DOH_ADGUARD ? "AdGuard (94.140.14.14)"
            : "Авто (6 серверов DoH)";
        return "Встроенный DoH: " + name;
    }

    private String formatCustomAppsLabel() {
        int cnt = AppPrefs.getCustomDirectApps(this).size();
        return cnt > 0 ? ("Свои исключения приложений (" + cnt + ")") : "Выбрать свои приложения напрямую";
    }

    private void showDohProviderDialog() {
        final String[] labels = new String[] {
            "Авто (Google + Cloudflare + AdGuard, 6 серверов)",
            "Google DoH (8.8.8.8 / 8.8.4.4)",
            "Cloudflare DoH (1.1.1.1 / 1.0.0.1)",
            "AdGuard DoH (94.140.14.14 / 94.140.15.15)"
        };
        int cur = AppPrefs.getDohMode(this);
        new android.app.AlertDialog.Builder(this)
            .setTitle("Встроенный DNS-over-HTTPS")
            .setSingleChoiceItems(labels, cur, (d, which) -> {
                AppPrefs.setDohMode(this, which);
                if (toolsDohModeBtn != null) toolsDohModeBtn.setText(formatDohModeLabel());
                d.dismiss();
                if (vpnActive) Toast.makeText(this, "Переподключите VPN для применения DoH", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("Отмена", null)
            .show();
    }

    private void showCustomStrategyDialog() {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("-r1+s -s1 -s5+s -a1 -At,r,s,c -o1 -r1+s -a1");
        input.setText(AppPrefs.getCustomStrategyArgs(this));
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(18), dp(8), dp(18), 0);
        wrap.addView(input);
        new android.app.AlertDialog.Builder(this)
            .setTitle("Своя стратегия ByeDPI")
            .setMessage("Введите аргументы ciadpi (без --ip, --port и -y). Например:\n-o1 -r1+s -a1 -At,r,s,c -d1+sm -s2+sm -a1")
            .setView(wrap)
            .setPositiveButton("Сохранить и применить", (d, w) -> {
                String raw = input.getText().toString().trim();
                String err = StrategyCatalog.validateCustomArgs(raw);
                if (err != null) {
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                    return;
                }
                AppPrefs.setCustomStrategyArgs(this, raw);
                applySelectedStrategy(StrategyCatalog.CUSTOM_STRATEGY_IDX);
            })
            .setNegativeButton("Отмена", null)
            .show();
    }

    private void showCustomCfDomainDialog() {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine(true);
        input.setHint("example.com (оставьте пустым для авто-пула)");
        input.setText(AppPrefs.getTgCustomCfDomain(this));
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(18), dp(8), dp(18), 0);
        wrap.addView(input);
        new android.app.AlertDialog.Builder(this)
            .setTitle("Свой CF-домен для Telegram")
            .setMessage("При наличии своего домена на Cloudflare с записями kws1..kws5 он будет использоваться первым для максимальной скорости медиа.")
            .setView(wrap)
            .setPositiveButton("Сохранить", (d, w) -> {
                AppPrefs.setTgCustomCfDomain(this, input.getText().toString());
                if (tgActive) {
                    startService(new Intent(this, TgWsProxyService.class).setAction(TgWsProxyService.ACTION_STOP));
                    uiHandler.postDelayed(this::startTgService, 350);
                }
                Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show();
            })
            .setNeutralButton("Сбросить", (d, w) -> {
                AppPrefs.setTgCustomCfDomain(this, "");
                if (tgActive) {
                    startService(new Intent(this, TgWsProxyService.class).setAction(TgWsProxyService.ACTION_STOP));
                    uiHandler.postDelayed(this::startTgService, 350);
                }
            })
            .setNegativeButton("Отмена", null)
            .show();
    }

    private void copyDiagnosticsReport() {
        boolean cellular = isCurrentNetworkCellular();
        StrategyCatalog.Strategy st = StrategyCatalog.getByIndex(AppPrefs.getStrategyIndexForTransport(this, cellular));
        StringBuilder sb = new StringBuilder();
        sb.append("Zapret MODIF v").append(AppUpdater.getCurrentVersionName(this))
            .append(" (Android ").append(Build.VERSION.RELEASE)
            .append(", ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append(")\n");
        sb.append("Сеть: ").append(getNetworkTag(cellular))
            .append(" · Стратегия: ").append(st.title).append("\n");
        sb.append(formatDohModeLabel())
            .append(" · IPv6 блок: ").append(AppPrefs.isBlockIpv6Leak(this) ? "ВКЛ" : "ВЫКЛ")
            .append(" · QUIC блок: ").append(AppPrefs.isBlockQuic(this) ? "ВКЛ" : "ВЫКЛ")
            .append("\n\n")
            .append(toolsDiagLog != null ? toolsDiagLog.getText() : "");
        copyClip("Zapret MODIF Report", sb.toString());
        Toast.makeText(this, "Отчёт диагностики скопирован", Toast.LENGTH_SHORT).show();
    }

    private void showCustomAppsPickerDialog() {
        Toast.makeText(this, "Загрузка списка приложений...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            java.util.Set<String> builtInRu = new java.util.HashSet<>(
                java.util.Arrays.asList(getResources().getStringArray(R.array.direct_apps)));
            Intent q = new Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER);
            java.util.List<android.content.pm.ResolveInfo> riList = pm.queryIntentActivities(q, 0);
            java.util.Map<String, String> pkgToLabel = new java.util.HashMap<>();
            String selfPkg = getPackageName();
            for (android.content.pm.ResolveInfo ri : riList) {
                String pkg = ri.activityInfo != null ? ri.activityInfo.packageName : null;
                if (pkg == null || selfPkg.equals(pkg) || builtInRu.contains(pkg) || pkgToLabel.containsKey(pkg)) continue;
                CharSequence lbl = ri.loadLabel(pm);
                pkgToLabel.put(pkg, lbl != null ? lbl.toString() : pkg);
            }
            java.util.List<java.util.Map.Entry<String, String>> entries = new java.util.ArrayList<>(pkgToLabel.entrySet());
            entries.sort((a, b) -> a.getValue().compareToIgnoreCase(b.getValue()));

            final java.util.Set<String> selected = new java.util.LinkedHashSet<>(AppPrefs.getCustomDirectApps(MainActivity.this));
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (entries.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Дополнительные приложения не найдены", Toast.LENGTH_SHORT).show();
                    return;
                }
                LinearLayout wrap = new LinearLayout(MainActivity.this);
                wrap.setOrientation(LinearLayout.VERTICAL);
                wrap.setPadding(dp(16), dp(8), dp(16), 0);

                TextView note = new TextView(MainActivity.this);
                note.setText("Российские приложения уже идут напрямую автоматически. Здесь можно добавить любые другие:");
                note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                note.setPadding(0, 0, 0, dp(8));
                wrap.addView(note);

                android.widget.EditText search = new android.widget.EditText(MainActivity.this);
                search.setHint("Поиск приложения...");
                search.setSingleLine(true);
                wrap.addView(search, matchWrap(0, 0, 0, dp(8)));

                final java.util.List<java.util.Map.Entry<String, String>> visible = new java.util.ArrayList<>(entries);
                final java.util.List<String> visibleNames = new java.util.ArrayList<>(entries.size());
                for (java.util.Map.Entry<String, String> e : visible) visibleNames.add(e.getValue());

                android.widget.ListView listView = new android.widget.ListView(MainActivity.this);
                listView.setChoiceMode(android.widget.ListView.CHOICE_MODE_MULTIPLE);
                final android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(
                    MainActivity.this, android.R.layout.simple_list_item_multiple_choice, visibleNames);
                listView.setAdapter(adapter);
                Runnable syncChecks = () -> {
                    for (int i = 0; i < visible.size(); i++) {
                        listView.setItemChecked(i, selected.contains(visible.get(i).getKey()));
                    }
                };
                syncChecks.run();
                listView.setOnItemClickListener((parent, view, pos, id) -> {
                    if (pos < 0 || pos >= visible.size()) return;
                    String pkg = visible.get(pos).getKey();
                    if (listView.isItemChecked(pos)) selected.add(pkg);
                    else selected.remove(pkg);
                });
                search.addTextChangedListener(new android.text.TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                    @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                        String query = s == null ? "" : s.toString().trim().toLowerCase(Locale.getDefault());
                        visible.clear();
                        visibleNames.clear();
                        for (java.util.Map.Entry<String, String> e : entries) {
                            if (query.isEmpty()
                                || e.getValue().toLowerCase(Locale.getDefault()).contains(query)
                                || e.getKey().toLowerCase(Locale.US).contains(query)) {
                                visible.add(e);
                                visibleNames.add(e.getValue());
                            }
                        }
                        adapter.notifyDataSetChanged();
                        syncChecks.run();
                    }
                    @Override public void afterTextChanged(android.text.Editable s) {}
                });
                wrap.addView(listView, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(340)));

                new android.app.AlertDialog.Builder(MainActivity.this)
                    .setTitle("Свои исключения приложений")
                    .setView(wrap)
                    .setPositiveButton("Сохранить", (d, w) -> {
                        AppPrefs.setCustomDirectApps(MainActivity.this, selected);
                        if (toolsCustomAppsBtn != null) toolsCustomAppsBtn.setText(formatCustomAppsLabel());
                        Toast.makeText(MainActivity.this,
                            vpnActive ? "Сохранено — переподключите VPN для применения" : "Сохранено",
                            Toast.LENGTH_LONG).show();
                    })
                    .setNegativeButton("Отмена", null)
                    .show();
            });
        }, "AppListLoader").start();
    }

    private void refreshDnsBanner() {
        if (vpnActive) {
            if (Build.VERSION.SDK_INT >= 28 && privateDnsServerHost != null && !privateDnsServerHost.isEmpty()) {
                homeDnsBanner.setText("Частный DNS (" + privateDnsServerHost + ") мешает ротации IP\nОтключить в Android (встроенный DoH быстрее)  ›");
                homeDnsBanner.setTextColor(COL_WARN);
                homeDnsBanner.setBackground(rounded(COL_WARN_BG, COL_BORDER, dp(12)));
                return;
            }
            homeDnsBanner.setText((dnsResult == null ? "DNS ещё не проверен" : "DNS YouTube · " + dnsResult)
                + (Build.VERSION.SDK_INT >= 28 ? "  ·  встроенный DoH" : ""));
            boolean confirmed = dnsResult != null && dnsOk;
            homeDnsBanner.setTextColor(confirmed ? COL_GREEN : COL_WARN);
            homeDnsBanner.setBackground(rounded(confirmed ? COL_GREEN_BG : COL_WARN_BG, COL_BORDER, dp(12)));
        } else {
            homeDnsBanner.setText("Подключите VPN, чтобы проверить доступность сервисов.");
            homeDnsBanner.setTextColor(COL_SUB);
            homeDnsBanner.setBackground(rounded(COL_CARD, COL_BORDER, dp(12)));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        privateDnsServerHost = null;
        String status = "Встроенный DNS через HTTPS";
        if (Build.VERSION.SDK_INT >= 28) {
            status = "Режим DNS определяется системой";
            try {
                android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
                android.net.LinkProperties link = cm.getLinkProperties(cm.getActiveNetwork());
                if (link != null) {
                    String server = link.getPrivateDnsServerName();
                    if (link.isPrivateDnsActive() && server != null && !server.isEmpty()) {
                        privateDnsServerHost = server;
                        status = "Частный DNS · " + server + " (рекомендуем Выкл — встроенный DoH быстрее)";
                    } else if (link.isPrivateDnsActive()) {
                        status = "Частный DNS · автоматически";
                    } else {
                        status = "Частный DNS выключен · работает встроенный DoH";
                    }
                }
            } catch (RuntimeException ignored) {}
        }
        dnsStatus.setText(status);
        refreshBatteryStatus();
        refreshDnsBanner();
        if (pendingInstallApk != null && pendingInstallApk.isFile()) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || getPackageManager().canRequestPackageInstalls()) {
                java.io.File apkToInstall = pendingInstallApk;
                pendingInstallApk = null;
                AppUpdater.launchInstall(this, apkToInstall);
            }
        }
        if (AppPrefs.isAutoCheckUpdates(this) && autoUpdateCheckedOnce && !updateBusy.get()
            && availableUpdate == null && (System.currentTimeMillis() - lastUpdateCheckOkAt > 1_800_000L)) {
            uiHandler.postDelayed(() -> runUpdateCheck(true, false), 1200L);
        }
        if (returningFromDns) {
            returningFromDns = false;
            if (vpnActive && !autoPickRunning.get()) {
                uiHandler.postDelayed(() -> runLiveDiagnostics(false), 500L);
            }
        }
        maybeShowDnsHelp();
    }

    private void refreshBatteryStatus() {
        if (batteryStatus == null || batteryBtn == null) return;
        boolean ignoring = false;
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            ignoring = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable ignored) {}
        if (ignoring) {
            batteryStatus.setText("Батарея · без ограничений (автопереподключение надёжно)");
            batteryStatus.setTextColor(COL_GREEN);
            batteryBtn.setText("Параметры экономии заряда");
            batteryBtn.setBackground(rounded(COL_BTN_DARK, COL_BORDER, dp(12)));
            batteryBtn.setTextColor(COL_SUB);
        } else {
            batteryStatus.setText("Ограничено Android — при сне система может остановить фоновый перезапуск VPN.\nВыберите Zapret MODIF → «Без ограничений».");
            batteryStatus.setTextColor(COL_WARN);
            batteryBtn.setText("Разрешить работу без ограничений");
            batteryBtn.setBackground(rounded(COL_WARN_BG, COL_WARN, dp(12)));
            batteryBtn.setTextColor(COL_WARN);
        }
    }

    // =========================================================================
    // IN-APP APK AUTO-UPDATER & REPOSITORY LINK
    // =========================================================================
    private void onUpdateBannerClick() {
        if (updateBusy.get()) {
            switchTab(2);
            return;
        }
        java.io.File readyApk = downloadedUpdateApk;
        if (readyApk != null && readyApk.isFile()) {
            launchInstallOrAskPerm(readyApk);
            return;
        }
        AppUpdater.UpdateInfo info = availableUpdate;
        if (info != null) {
            startUpdateDownload(info);
        } else {
            switchTab(2);
            runUpdateCheck(false, true);
        }
    }

    private void onUpdateBannerActionClick() {
        if (updateBusy.get()) {
            updateCancel.set(true);
            toolsUpdateStatus.setText("Отмена загрузки...");
            updateBannerSub.setText("Отмена загрузки...");
            return;
        }
        onUpdateBannerClick();
    }

    private void onUpdateButtonClick() {
        if (updateBusy.get()) {
            updateCancel.set(true);
            toolsUpdateStatus.setText("Отмена загрузки...");
            return;
        }
        java.io.File readyApk = downloadedUpdateApk;
        if (readyApk != null && readyApk.isFile()) {
            launchInstallOrAskPerm(readyApk);
            return;
        }
        if (availableUpdate != null) {
            startUpdateDownload(availableUpdate);
        } else {
            runUpdateCheck(false, true);
        }
    }

    private void launchInstallOrAskPerm(java.io.File apk) {
        boolean started = AppUpdater.launchInstall(this, apk);
        if (!started) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getPackageManager().canRequestPackageInstalls()) {
                pendingInstallApk = apk;
                Toast.makeText(this,
                    "Разрешите установку обновлений для Zapret MODIF — установка продолжится сама",
                    Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, "Не удалось открыть установщик Android", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void setUpdateBannerState(
        String title, String sub, String btnText,
        int bg, int stroke, int titleFg, int btnBg, int btnFg,
        int progressPct
    ) {
        updateBannerCard.setBackground(rounded(bg, stroke, dp(16)));
        updateBannerTitle.setText(title);
        updateBannerTitle.setTextColor(titleFg);
        updateBannerSub.setText(sub);
        updateBannerSub.setTextColor(titleFg == COL_WARN ? 0xFFFDE68A : 0xFFD5E6F5);
        updateBannerBtn.setText(btnText);
        updateBannerBtn.setTextColor(btnFg);
        updateBannerBtn.setBackground(rounded(btnBg, btnBg, dp(11)));
        if (progressPct >= 0) {
            updateBannerProgress.setVisibility(View.VISIBLE);
            updateBannerProgress.setProgress(progressPct);
        } else {
            updateBannerProgress.setVisibility(View.GONE);
        }
        updateBannerCard.setVisibility(View.VISIBLE);
    }

    private void runUpdateCheck(boolean silent, boolean autoDownloadIfFound) {
        if (!updateBusy.compareAndSet(false, true)) return;
        runOnUiThread(() -> {
            if (!silent) {
                toolsUpdateStatus.setText("Проверяю релизы GitHub...");
                toolsUpdateStatus.setTextColor(COL_CYAN);
                toolsUpdateActionBtn.setText("Проверка...");
                toolsUpdateActionBtn.setEnabled(false);
            }
        });
        new Thread(() -> {
            AppUpdater.CheckResult res = AppUpdater.checkForUpdate(MainActivity.this);
            java.io.File cachedReady = (res.status == AppUpdater.CheckStatus.UPDATE_AVAILABLE && res.info != null)
                ? AppUpdater.getReadyUpdateApk(MainActivity.this, res.info)
                : null;
            updateBusy.set(false);
            if (res.status == AppUpdater.CheckStatus.UPDATE_AVAILABLE || res.status == AppUpdater.CheckStatus.UP_TO_DATE) {
                lastUpdateCheckOkAt = System.currentTimeMillis();
            }
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                toolsUpdateActionBtn.setEnabled(true);
                if (res.status == AppUpdater.CheckStatus.UPDATE_AVAILABLE && res.info != null) {
                    availableUpdate = res.info;
                    downloadedUpdateApk = cachedReady;
                    String sizeSuffix = res.info.sizeBytes > 0 ? (AppUpdater.formatSize(res.info.sizeBytes) + " · ") : "";
                    String note = res.info.changelog != null && !res.info.changelog.isEmpty()
                        ? "\n" + res.info.changelog : "";
                    toolsUpdateStatus.setText(res.message + (res.info.sizeBytes > 0 ? " · " + AppUpdater.formatSize(res.info.sizeBytes) : "") + note);
                    toolsUpdateStatus.setTextColor(COL_GREEN);
                    if (cachedReady != null) {
                        styleBtn(toolsUpdateActionBtn, "Установить v" + res.info.versionName, COL_GREEN, COL_BG);
                        setUpdateBannerState(
                            "Обновление v" + res.info.versionName + " готово",
                            "Проверено (SHA-256) · Нажмите для установки",
                            "Установить",
                            COL_GREEN_BG, COL_GREEN, COL_GREEN, COL_GREEN, COL_BG, -1);
                        if (autoDownloadIfFound) {
                            launchInstallOrAskPerm(cachedReady);
                        }
                    } else {
                        styleBtn(toolsUpdateActionBtn, "Обновить до v" + res.info.versionName, COL_GREEN, COL_BG);
                        setUpdateBannerState(
                            "Доступно обновление v" + res.info.versionName,
                            sizeSuffix + "Автообновление с GitHub",
                            "Обновить",
                            COL_GREEN_BG, COL_GREEN, COL_GREEN, COL_GREEN, COL_BG, -1);
                        if (autoDownloadIfFound) {
                            startUpdateDownload(res.info);
                        }
                    }
                } else {
                    availableUpdate = null;
                    downloadedUpdateApk = null;
                    updateBannerCard.setVisibility(View.GONE);
                    styleBtn(toolsUpdateActionBtn, "Обновить", COL_BLUE, Color.WHITE);
                    if (!silent || res.status == AppUpdater.CheckStatus.UP_TO_DATE) {
                        toolsUpdateStatus.setText(res.status == AppUpdater.CheckStatus.UP_TO_DATE
                            ? "✓ " + res.message : res.message);
                        toolsUpdateStatus.setTextColor(res.status == AppUpdater.CheckStatus.UP_TO_DATE ? COL_GREEN : COL_RED);
                    }
                }
            });
        }, "AppUpdateCheck").start();
    }

    private void startUpdateDownload(AppUpdater.UpdateInfo info) {
        if (!updateBusy.compareAndSet(false, true)) return;
        updateCancel.set(false);
        runOnUiThread(() -> {
            toolsUpdateProgress.setVisibility(View.VISIBLE);
            toolsUpdateProgress.setProgress(0);
            toolsUpdateStatus.setText("Загрузка v" + info.versionName + " с GitHub...");
            toolsUpdateStatus.setTextColor(COL_CYAN);
            styleBtn(toolsUpdateActionBtn, "Отменить", COL_RED_BG, COL_RED);
            toolsUpdateSourceBtn.setEnabled(false);
            setUpdateBannerState(
                "Загрузка v" + info.versionName + "...",
                "Подключение к GitHub Releases",
                "Отмена",
                COL_CARD_HI, COL_CYAN, COL_CYAN, COL_RED_BG, COL_RED, 0);
        });

        new Thread(() -> {
            try {
                java.io.File apk = AppUpdater.downloadWithResume(MainActivity.this, info, updateCancel,
                    (pct, done, total, text) -> runOnUiThread(() -> {
                        if (isDestroyed()) return;
                        boolean waitingNet = text.contains("Сигнал пропал");
                        toolsUpdateProgress.setProgress(pct);
                        toolsUpdateStatus.setText(text);
                        toolsUpdateStatus.setTextColor(waitingNet ? COL_WARN : COL_CYAN);
                        String title = waitingNet
                            ? "Ожидание сети (" + pct + "%)"
                            : ("Загрузка v" + info.versionName + " · " + pct + "%");
                        String sub = done > 0 && !waitingNet
                            ? (AppUpdater.formatSize(done) + (total > 0 ? " / " + AppUpdater.formatSize(total) : ""))
                            : text;
                        setUpdateBannerState(
                            title, sub, "Отмена",
                            waitingNet ? COL_WARN_BG : COL_CARD_HI,
                            waitingNet ? COL_WARN : COL_CYAN,
                            waitingNet ? COL_WARN : COL_CYAN,
                            COL_RED_BG, COL_RED, pct);
                    }));
                downloadedUpdateApk = apk;
                updateBusy.set(false);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    toolsUpdateProgress.setVisibility(View.GONE);
                    toolsUpdateSourceBtn.setEnabled(true);
                    styleBtn(toolsUpdateActionBtn, "Установить v" + info.versionName, COL_GREEN, COL_BG);
                    toolsUpdateStatus.setText("v" + info.versionName + " загружено и проверено (SHA-256). Открываю установщик...");
                    toolsUpdateStatus.setTextColor(COL_GREEN);
                    setUpdateBannerState(
                        "Обновление v" + info.versionName + " готово",
                        "Проверено (SHA-256) · Открываю установщик",
                        "Установить",
                        COL_GREEN_BG, COL_GREEN, COL_GREEN, COL_GREEN, COL_BG, -1);
                    launchInstallOrAskPerm(apk);
                });
            } catch (Throwable e) {
                final boolean canceled = updateCancel.get();
                updateBusy.set(false);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    toolsUpdateProgress.setVisibility(View.GONE);
                    toolsUpdateSourceBtn.setEnabled(true);
                    styleBtn(toolsUpdateActionBtn,
                        availableUpdate != null ? "Повторить загрузку" : "Обновить",
                        COL_BLUE, Color.WHITE);
                    toolsUpdateStatus.setText(canceled
                        ? "Загрузка приостановлена — можно докачать позже"
                        : "Ошибка загрузки: " + e.getMessage());
                    toolsUpdateStatus.setTextColor(canceled ? COL_SUB : COL_RED);
                    if (availableUpdate != null) {
                        setUpdateBannerState(
                            canceled ? "Загрузка v" + info.versionName + " на паузе" : "Ошибка загрузки v" + info.versionName,
                            canceled ? "Нажмите для продолжения с места обрыва" : "Нажмите, чтобы повторить загрузку",
                            canceled ? "Докачать" : "Повторить",
                            canceled ? COL_CARD_HI : COL_RED_BG,
                            canceled ? COL_CYAN : COL_RED,
                            canceled ? COL_CYAN : COL_RED,
                            COL_BLUE, Color.WHITE, -1);
                    }
                });
            }
        }, "AppUpdateDownload").start();
    }

    private void showRepositoryDialog() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(12), dp(20), dp(4));

        TextView desc = new TextView(this);
        desc.setText("Официальный репозиторий GitHub, откуда приложение получает автообновления и где другие пользователи могут скачать актуальный APK:");
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        desc.setPadding(0, 0, 0, dp(12));
        body.addView(desc);

        TextView urlBox = new TextView(this);
        urlBox.setText(AppUpdater.REPO_URL);
        urlBox.setTextColor(COL_CYAN);
        urlBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        urlBox.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        urlBox.setPadding(dp(11), dp(10), dp(11), dp(10));
        urlBox.setBackground(rounded(0xFF0E1B30, 0xFF2E4D85, dp(12)));
        urlBox.setOnClickListener(v -> {
            copyClip("Zapret MODIF GitHub", AppUpdater.REPO_URL);
            Toast.makeText(this, "Ссылка на репозиторий скопирована", Toast.LENGTH_SHORT).show();
        });
        body.addView(urlBox, matchWrap(0, 0, 0, dp(6)));

        TextView hint = new TextView(this);
        hint.setText("Нажмите на ссылку выше, чтобы скопировать её.");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        body.addView(hint);

        new android.app.AlertDialog.Builder(this)
            .setTitle("Репозиторий Zapret MODIF")
            .setView(body)
            .setPositiveButton("Открыть GitHub", (d, w) -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdater.REPO_URL)));
                } catch (Exception e) {
                    copyClip("Zapret MODIF GitHub", AppUpdater.REPO_URL);
                    Toast.makeText(this, "Браузер не найден — ссылка скопирована", Toast.LENGTH_LONG).show();
                }
            })
            .setNeutralButton("Поделиться", (d, w) -> {
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("text/plain");
                share.putExtra(Intent.EXTRA_SUBJECT, "Zapret MODIF для Android");
                share.putExtra(Intent.EXTRA_TEXT,
                    "Zapret MODIF для Android — скачать актуальную версию:\n" + AppUpdater.RELEASES_URL);
                try {
                    startActivity(Intent.createChooser(share, "Поделиться ссылкой"));
                } catch (Exception e) {
                    copyClip("Zapret MODIF", AppUpdater.RELEASES_URL);
                    Toast.makeText(this, "Ссылка скопирована", Toast.LENGTH_SHORT).show();
                }
            })
            .setNegativeButton("Закрыть", null)
            .show();
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) maybeShowDnsHelp();
    }

    private void maybeShowDnsHelp() {
        if (pendingDnsHelp && hasWindowFocus() && !isFinishing() && !isDestroyed()) showDnsHelp();
    }

    private void showDnsHelp() {
        dnsOffered = true;
        pendingDnsHelp = false;
        android.app.AlertDialog.Builder dialog = new android.app.AlertDialog.Builder(this)
            .setTitle("Частный DNS").setNegativeButton("Закрыть", null);
        if (Build.VERSION.SDK_INT < 28) {
            dialog.setMessage("На Android 8 работает встроенный DNS приложения. Системная настройка доступна с Android 9.");
        } else if (privateDnsServerHost != null && !privateDnsServerHost.isEmpty()) {
            dialog.setMessage("Сейчас включён «Частный DNS-сервер»: " + privateDnsServerHost
                + "\n\nКогда он включён вручную, Android обходит наш встроенный DoH — из-за этого не работает ротация заблокированных IP и замедляются российские сайты.\n\nПуть на вашем устройстве:\n"
                + DnsAdvice.oemDnsPathHint(Build.MANUFACTURER, Build.BRAND))
                .setPositiveButton("Открыть настройки DNS", (d, w) -> openPrivateDnsSettingsOnly());
        } else {
            dialog.setMessage(dnsStatus.getText()
                + "\n\nВстроенный DoH (Google / Cloudflare / AdGuard) уже активен — менять системный DNS не требуется. Рекомендуем оставить «Частный DNS-сервер» в режиме «Выключен».")
                .setPositiveButton("Открыть настройки DNS", (d, w) -> openPrivateDnsSettingsOnly());
        }
        dialog.show();
    }

    private boolean launchPrivateDnsScreen() {
        if (Build.VERSION.SDK_INT < 28) return false;
        // 1. Standard Android 9+ Private DNS screen (Pixel, Samsung, Lineage, etc.)
        try {
            startActivity(new Intent("android.settings.PRIVATE_DNS_SETTINGS"));
            returningFromDns = true;
            return true;
        } catch (android.content.ActivityNotFoundException | SecurityException ignored) {}

        // 2. TECNO / Infinix / itel (HiOS/XOS): "Частный DNS-сервер" lives under
        //    "Точка доступа и подключения" (ConnectedDeviceDashboardActivity), NOT WIRELESS_SETTINGS!
        if (DnsAdvice.isTranssion(Build.MANUFACTURER, Build.BRAND)) {
            try {
                Intent conn = new Intent();
                conn.setClassName(DnsAdvice.TRANSSION_CONNECTIONS_PKG, DnsAdvice.TRANSSION_CONNECTIONS_CLS);
                conn.putExtra(":settings:fragment_args_key", "private_dns_settings");
                startActivity(conn);
                returningFromDns = true;
                Toast.makeText(this, "Прокрутите вниз → «Частный DNS-сервер»", Toast.LENGTH_LONG).show();
                return true;
            } catch (android.content.ActivityNotFoundException | SecurityException ignored) {}
        }

        // 3. Fallback: try ConnectedDeviceDashboardActivity on other OEMs if WIRELESS_SETTINGS lacks DNS,
        //    then standard WIRELESS_SETTINGS -> SETTINGS.
        for (String action : DnsAdvice.settingsActions(Build.VERSION.SDK_INT)) {
            if ("android.settings.PRIVATE_DNS_SETTINGS".equals(action)) continue;
            try {
                startActivity(new Intent(action));
                returningFromDns = true;
                Toast.makeText(this, "В настройках найдите «Частный DNS-сервер»", Toast.LENGTH_LONG).show();
                return true;
            } catch (android.content.ActivityNotFoundException | SecurityException ignored) {}
        }
        return false;
    }

    private void openPrivateDnsSettingsOnly() {
        if (Build.VERSION.SDK_INT < 28) return;
        if (!launchPrivateDnsScreen()) {
            Toast.makeText(this, "Откройте настройки телефона и найдите «Частный DNS-сервер»", Toast.LENGTH_LONG).show();
        }
    }

    private void copyClip(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
    }

    // =========================================================================
    // UI HELPERS
    // =========================================================================
    private interface BoolCallback { void onChanged(boolean value); }

    private void addSwitchRow(LinearLayout parent, String title, String desc, boolean init, BoolCallback cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(COL_TEXT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(t);

        TextView s = new TextView(this);
        s.setText(desc);
        s.setTextColor(COL_SUB);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        col.addView(s);

        Switch sw = new Switch(this);
        sw.setChecked(init);
        sw.setOnCheckedChangeListener((btn, isChecked) -> cb.onChanged(isChecked));
        row.addView(sw);
        parent.addView(row);
    }

    private void addDivider(LinearLayout parent) {
        View v = new View(this);
        v.setBackgroundColor(COL_DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        lp.setMargins(0, dp(2), 0, dp(2));
        parent.addView(v, lp);
    }

    private LinearLayout makeCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(COL_CARD, COL_BORDER, dp(20)));
        c.setPadding(dp(15), dp(14), dp(15), dp(14));
        return c;
    }

    private void styleBtn(Button b, String text, int bg, int fg) {
        b.setText(text);
        b.setTextColor(fg);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x30ffffff), rounded(bg, COL_BORDER, dp(14)), null));
    }

    private Button makeBtn(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        styleBtn(b, text, bg, fg);
        b.setPadding(dp(12), dp(11), dp(12), dp(11));
        return b;
    }

    private GradientDrawable rounded(int fill, int stroke, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        d.setStroke(dp(1), stroke);
        return d;
    }

    private GradientDrawable circle(int fill, int stroke, int strokeW) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        if (strokeW > 0) d.setStroke(strokeW, stroke);
        return d;
    }

    private GradientDrawable gradientCircle(int topColor, int bottomColor, int strokeColor) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] { topColor, bottomColor });
        d.setShape(GradientDrawable.OVAL);
        d.setStroke(dp(2), strokeColor);
        return d;
    }

    private LinearLayout.LayoutParams matchWrap(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
