package com.zapretmodif.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Self-contained in-app APK updater with:
 *  - Automatic PC Mobile Bridge Wi-Fi LAN discovery (UDP :10881 -> HTTP :10880/api/version.json)
 *  - Optional custom version.json or GitHub Releases API URL
 *  - HTTP Range resumable downloads that survive signal drops & Wi-Fi <-> 4G switches
 *  - SHA-256 verification before launching Android's system PackageInstaller
 */
public final class AppUpdater {
    private static final String TAG = "AppUpdater";
    public static final String DEFAULT_GITHUB_REPO = "nermanuk-pixel/zapret-modif";
    public static final String DEFAULT_GITHUB_MANIFEST_URL =
        "https://github.com/" + DEFAULT_GITHUB_REPO + "/releases/latest/download/version.json";
    public static final String DEFAULT_GITHUB_RELEASES_URL =
        "https://api.github.com/repos/" + DEFAULT_GITHUB_REPO + "/releases/latest";
    private static final int DISCOVERY_PORT = 10881;
    private static final String DISCOVERY_MAGIC = "ZAPRET_MODIF_DISCOVER";
    private static final String UPDATE_APK_NAME = "ZapretModif-update.apk";
    private static final long MAX_APK_BYTES = 100L * 1024L * 1024L;

    public static final class UpdateInfo {
        public final int versionCode;
        public final String versionName;
        public final String apkUrl;
        public final String sha256;
        public final long sizeBytes;
        public final String changelog;
        public final String sourceLabel;

        public UpdateInfo(int versionCode, String versionName, String apkUrl, String sha256,
                          long sizeBytes, String changelog, String sourceLabel) {
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.apkUrl = apkUrl;
            this.sha256 = sha256;
            this.sizeBytes = sizeBytes;
            this.changelog = changelog;
            this.sourceLabel = sourceLabel;
        }
    }

    public enum CheckStatus {
        UPDATE_AVAILABLE,
        UP_TO_DATE,
        NO_SERVER,
        ERROR
    }

    public static final class CheckResult {
        public final CheckStatus status;
        public final UpdateInfo info;
        public final String message;

        public CheckResult(CheckStatus status, UpdateInfo info, String message) {
            this.status = status;
            this.info = info;
            this.message = message;
        }
    }

    public interface DownloadListener {
        void onProgress(int percent, long downloadedBytes, long totalBytes, String statusText);
    }

    public static int getCurrentVersionCode(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) pi.getLongVersionCode();
            }
            @SuppressWarnings("deprecation")
            int code = pi.versionCode;
            return code;
        } catch (Exception e) {
            return 293;
        }
    }

    public static String getCurrentVersionName(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "1.1.7";
        } catch (Exception e) {
            return "1.1.7";
        }
    }

    public static CheckResult checkForUpdate(Context ctx) {
        int curCode = getCurrentVersionCode(ctx);
        String curName = getCurrentVersionName(ctx);

        List<String[]> candidates = new ArrayList<>();
        String customUrl = AppPrefs.getUpdateServerUrl(ctx);
        if (!customUrl.isEmpty()) {
            candidates.add(new String[] { normalizeManifestUrl(customUrl), "Свой сервер" });
        }

        // Primary cloud update source: GitHub Releases (version.json has zero API rate limit; API is fallback)
        candidates.add(new String[] { DEFAULT_GITHUB_MANIFEST_URL, "GitHub Releases" });
        candidates.add(new String[] { DEFAULT_GITHUB_RELEASES_URL, "GitHub Releases" });

        String lastErr = null;
        CheckResult cloudRes = tryCandidates(candidates, curCode, curName, null);
        if (cloudRes != null && cloudRes.status != CheckStatus.ERROR) {
            return cloudRes;
        }
        if (cloudRes != null) lastErr = cloudRes.message;

        // Lazy LAN fallback: only send UDP broadcast (1.1s timeout) when cloud sources failed
        List<String[]> lanCandidates = new ArrayList<>();
        String discoveredHost = discoverPcBridgeLan();
        if (discoveredHost != null) {
            AppPrefs.setLastPcBridgeHost(ctx, discoveredHost);
            lanCandidates.add(new String[] { "http://" + discoveredHost + "/api/version.json", "ПК-мост (" + discoveredHost + ")" });
        } else {
            String lastHost = AppPrefs.getLastPcBridgeHost(ctx);
            if (!lastHost.isEmpty()) {
                lanCandidates.add(new String[] { "http://" + lastHost + "/api/version.json", "ПК-мост (" + lastHost + ")" });
            }
        }
        CheckResult lanRes = tryCandidates(lanCandidates, curCode, curName, lastErr);
        if (lanRes != null && lanRes.status != CheckStatus.ERROR) {
            return lanRes;
        }

        return new CheckResult(
            CheckStatus.NO_SERVER,
            null,
            lastErr != null
                ? "Не удалось проверить GitHub (" + lastErr + ")"
                : "Сервер обновлений временно недоступен. Проверьте интернет."
        );
    }

    private static CheckResult tryCandidates(List<String[]> candidates, int curCode, String curName, String prevErr) {
        String lastErr = prevErr;
        for (String[] cand : candidates) {
            try {
                UpdateInfo info = fetchManifest(cand[0], cand[1]);
                if (info == null) continue;
                if (isUpdateNewer(info, curCode, curName)) {
                    return new CheckResult(
                        CheckStatus.UPDATE_AVAILABLE,
                        info,
                        "Найдена версия v" + info.versionName + " (текущая v" + curName + ") · " + info.sourceLabel
                    );
                }
                return new CheckResult(
                    CheckStatus.UP_TO_DATE,
                    info,
                    "Установлена актуальная версия v" + curName + " · " + info.sourceLabel
                );
            } catch (Exception e) {
                lastErr = e.getClass().getSimpleName() + ": " + e.getMessage();
            }
        }
        return lastErr != null ? new CheckResult(CheckStatus.ERROR, null, lastErr) : null;
    }

    private static String normalizeManifestUrl(String raw) {
        String u = raw.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            u = "https://" + u;
        }
        // Allow pasting https://github.com/owner/repo directly
        java.util.regex.Matcher gh = java.util.regex.Pattern
            .compile("^https?://(?:www\\.)?github\\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+?)(?:/releases.*|/)?$")
            .matcher(u);
        if (gh.matches() && !u.endsWith(".json")) {
            return "https://api.github.com/repos/" + gh.group(1) + "/releases/latest";
        }
        if (u.endsWith(".json") || u.contains("/releases/latest")) {
            return u;
        }
        if (u.endsWith("/")) return u + "api/version.json";
        return u + "/api/version.json";
    }

    /** Sends a 1-packet LAN UDP broadcast to locate mobile_bridge.py on Wi-Fi without typing an IP. */
    static String discoverPcBridgeLan() {
        DatagramSocket sock = null;
        try {
            sock = new DatagramSocket();
            sock.setBroadcast(true);
            sock.setSoTimeout(1100);
            byte[] probe = DISCOVERY_MAGIC.getBytes(StandardCharsets.US_ASCII);
            DatagramPacket out = new DatagramPacket(
                probe, probe.length, InetAddress.getByName("255.255.255.255"), DISCOVERY_PORT);
            sock.send(out);

            byte[] buf = new byte[1024];
            DatagramPacket in = new DatagramPacket(buf, buf.length);
            sock.receive(in);
            String text = new String(in.getData(), 0, in.getLength(), StandardCharsets.UTF_8).trim();
            JSONObject obj = new JSONObject(text);
            String ip = obj.optString("lan_ip", in.getAddress().getHostAddress());
            int port = obj.optInt("portal_port", 10880);
            if (ip != null && !ip.isEmpty() && port > 0 && port <= 65535) {
                return ip + ":" + port;
            }
        } catch (Exception ignored) {
        } finally {
            if (sock != null) sock.close();
        }
        return null;
    }

    private static UpdateInfo fetchManifest(String manifestUrl, String sourceLabel) throws Exception {
        HttpURLConnection conn = openWithRedirects(manifestUrl, 5500, 7000, "application/json", null);
        try {
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IOException("HTTP " + code);
            }
            String body = readTextBounded(conn.getInputStream(), 256 * 1024);
            JSONObject json = new JSONObject(body);

            // Standard Zapret MODIF version.json format
            if (json.has("version_code") && json.has("apk_url")) {
                int vCode = json.getInt("version_code");
                String vName = json.optString("version_name", String.valueOf(vCode));
                String apkUrl = resolveRelativeUrl(manifestUrl, json.getString("apk_url"));
                String sha = json.optString("sha256", "").trim().toLowerCase(Locale.US);
                long size = json.optLong("size", 0L);
                String notes = json.optString("changelog", "");
                return new UpdateInfo(vCode, vName, apkUrl, sha, size, notes, sourceLabel);
            }

            // GitHub Releases /releases/latest API fallback (extract versionCode from release body if present)
            if (json.has("tag_name") && json.has("assets")) {
                String tag = json.optString("tag_name", "").replaceFirst("^[vV]", "");
                String rawBody = json.optString("body", "").trim();
                int bodyCode = extractVersionCodeFromNotes(rawBody);
                JSONArray assets = json.getJSONArray("assets");
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    String name = a.optString("name", "");
                    if (name.toLowerCase(Locale.US).endsWith(".apk")) {
                        String dl = a.optString("browser_download_url", "");
                        long sz = a.optLong("size", 0L);
                        String digest = a.optString("digest", "").trim().toLowerCase(Locale.US);
                        String sha = digest.startsWith("sha256:") ? digest.substring(7) : "";
                        String notes = rawBody.length() > 280 ? rawBody.substring(0, 280) + "…" : rawBody;
                        if (!dl.isEmpty() && !tag.isEmpty()) {
                            return new UpdateInfo(bodyCode, tag, dl, sha, sz, notes, "GitHub Releases");
                        }
                    }
                }
            }
            return null;
        } finally {
            conn.disconnect();
        }
    }

    static int extractVersionCodeFromNotes(String body) {
        if (body == null || body.isEmpty()) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("(?:versionCode|version_code)\\s*[=:]\\s*(\\d+)")
            .matcher(body);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
        }
        return 0;
    }

    static boolean isUpdateNewer(UpdateInfo info, int curCode, String curName) {
        if (info == null) return false;
        if (info.versionCode > 0) {
            return info.versionCode > curCode;
        }
        // API fallback lacks explicit version_code: compare SemVer without colliding minor/patch >= 10
        int cmp = compareSemVer(info.versionName, curName);
        return cmp > 0;
    }

    static int compareSemVer(String a, String b) {
        int[] pa = parseSemVerParts(a);
        int[] pb = parseSemVerParts(b);
        for (int i = 0; i < 3; i++) {
            if (pa[i] != pb[i]) return Integer.compare(pa[i], pb[i]);
        }
        return 0;
    }

    private static int[] parseSemVerParts(String ver) {
        int[] out = new int[] { 0, 0, 0 };
        if (ver == null) return out;
        String clean = ver.trim().replaceFirst("^[vV]", "").replaceAll("[^0-9.]", "");
        if (clean.isEmpty()) return out;
        String[] parts = clean.split("\\.");
        for (int i = 0; i < 3 && i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            try {
                out[i] = Math.max(0, Integer.parseInt(parts[i]));
            } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    static int parseVersionToCode(String ver) {
        int[] p = parseSemVerParts(ver);
        return p[0] * 10000 + p[1] * 100 + p[2];
    }

    private static String resolveRelativeUrl(String baseUrl, String target) {
        if (target.startsWith("http://") || target.startsWith("https://")) return target;
        try {
            return new URL(new URL(baseUrl), target).toString();
        } catch (Exception e) {
            return target;
        }
    }

    /**
     * Downloads APK with full HTTP Range resume support. If mobile/Wi-Fi signal drops mid-download,
     * waits for connectivity to return and resumes from the exact already-downloaded byte offset.
     */
    public static File downloadWithResume(
        Context ctx,
        UpdateInfo info,
        AtomicBoolean cancelFlag,
        DownloadListener listener
    ) throws Exception {
        File dir = ApkUpdateProvider.getUpdatesDir(ctx);
        File partFile = new File(dir, UPDATE_APK_NAME + ".part");
        File metaFile = new File(dir, UPDATE_APK_NAME + ".meta");
        File finalFile = new File(dir, UPDATE_APK_NAME);

        String expectedMeta = info.apkUrl + "|" + info.versionCode + "|" + info.sha256;
        String prevMeta = readSmallFile(metaFile);
        if (!expectedMeta.equals(prevMeta) && partFile.exists()) {
            // Different version or URL: discard stale partial download
            // noinspection ResultOfMethodCallIgnored
            partFile.delete();
        }
        writeSmallFile(metaFile, expectedMeta);

        final int maxAttempts = 8;
        int attempt = 0;
        boolean reset416Once = false;

        while (!cancelFlag.get()) {
            attempt++;
            long existingBytes = partFile.isFile() ? partFile.length() : 0L;
            long totalBytes = info.sizeBytes;

            if (existingBytes > 0 && totalBytes > 0 && existingBytes == totalBytes) {
                break; // Already fully downloaded in previous interrupted attempt!
            }
            if (existingBytes > MAX_APK_BYTES || (totalBytes > 0 && existingBytes > totalBytes)) {
                // noinspection ResultOfMethodCallIgnored
                partFile.delete();
                existingBytes = 0L;
            }

            HttpURLConnection conn = null;
            try {
                if (listener != null) {
                    int pct = totalBytes > 0 ? (int) Math.min(99, (existingBytes * 100L) / totalBytes) : 0;
                    String msg = existingBytes > 0
                        ? "Докачка с " + pct + "% (" + formatKb(existingBytes) + ")..."
                        : "Скачивание v" + info.versionName + "...";
                    listener.onProgress(pct, existingBytes, totalBytes, msg);
                }

                String rangeHdr = existingBytes > 0 ? ("bytes=" + existingBytes + "-") : null;
                conn = openWithRedirects(info.apkUrl, 8000, 15000, "*/*", rangeHdr);

                int code = conn.getResponseCode();
                boolean append;
                if (code == 206 && existingBytes > 0) {
                    append = true;
                    long rem = conn.getContentLengthLong();
                    if (rem > 0) totalBytes = existingBytes + rem;
                } else if (code == 200) {
                    append = false;
                    existingBytes = 0L;
                    long len = conn.getContentLengthLong();
                    if (len > 0) totalBytes = len;
                } else if (code == 416 && existingBytes > 0) {
                    if (info.sizeBytes > 0 && existingBytes == info.sizeBytes) {
                        break;
                    }
                    // Stale/corrupted .part length mismatched remote file: restart cleanly from byte 0 once
                    // noinspection ResultOfMethodCallIgnored
                    partFile.delete();
                    if (!reset416Once) {
                        reset416Once = true;
                        attempt = Math.max(0, attempt - 1);
                        continue;
                    }
                    throw new IOException("HTTP 416 после сброса частичной загрузки");
                } else {
                    throw new IOException("HTTP " + code);
                }

                if (totalBytes > MAX_APK_BYTES) {
                    throw new IOException("APK превышает допустимый размер");
                }

                long downloaded = existingBytes;
                try (InputStream in = new BufferedInputStream(conn.getInputStream(), 32768);
                     FileOutputStream out = new FileOutputStream(partFile, append)) {
                    byte[] buf = new byte[16384];
                    int n;
                    long lastUiAt = 0L;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelFlag.get()) {
                            throw new IOException("Отменено пользователем");
                        }
                        out.write(buf, 0, n);
                        downloaded += n;
                        if (downloaded > MAX_APK_BYTES) {
                            throw new IOException("APK превышает допустимый размер");
                        }
                        long now = System.currentTimeMillis();
                        if (listener != null && (now - lastUiAt >= 180 || (totalBytes > 0 && downloaded >= totalBytes))) {
                            lastUiAt = now;
                            int pct = totalBytes > 0 ? (int) Math.min(100, (downloaded * 100L) / totalBytes) : 0;
                            listener.onProgress(pct, downloaded, totalBytes,
                                "Скачано " + formatKb(downloaded) + (totalBytes > 0 ? " / " + formatKb(totalBytes) : ""));
                        }
                    }
                    out.flush();
                }

                if (totalBytes <= 0 || downloaded >= totalBytes) {
                    break; // Download complete!
                }
                throw new IOException("Соединение оборвалось на " + downloaded + " / " + totalBytes);
            } catch (IOException ioe) {
                if (cancelFlag.get()) throw ioe;
                if (attempt >= maxAttempts) {
                    throw new IOException("Не удалось докачать после " + maxAttempts + " попыток: " + ioe.getMessage(), ioe);
                }
                long saved = partFile.isFile() ? partFile.length() : 0L;
                int pct = totalBytes > 0 ? (int) Math.min(99, (saved * 100L) / totalBytes) : 0;
                if (listener != null) {
                    listener.onProgress(pct, saved, totalBytes,
                        "Сигнал пропал на " + pct + "% — жду сеть (попытка " + attempt + "/" + maxAttempts + ")...");
                }
                waitForNetworkReturn(ctx, cancelFlag, 45_000L);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        if (cancelFlag.get()) {
            throw new IOException("Отменено пользователем");
        }
        if (!partFile.isFile() || partFile.length() < 65536L) {
            // noinspection ResultOfMethodCallIgnored
            partFile.delete();
            throw new IOException("Загруженный файл повреждён или пуст");
        }

        boolean remoteHttps = !isLanHost(new URL(info.apkUrl).getHost());
        String expectedSha = info.sha256 == null ? "" : info.sha256.trim().toLowerCase(Locale.US);
        boolean hasValidSha = expectedSha.matches("^[0-9a-f]{64}$");
        if (remoteHttps && !hasValidSha) {
            // noinspection ResultOfMethodCallIgnored
            partFile.delete();
            throw new IOException("Отсутствует корректный SHA-256 в манифесте обновления");
        }
        if (hasValidSha) {
            if (listener != null) {
                listener.onProgress(100, partFile.length(), partFile.length(), "Проверка SHA-256...");
            }
            String actualSha = sha256File(partFile);
            if (!expectedSha.equalsIgnoreCase(actualSha)) {
                // noinspection ResultOfMethodCallIgnored
                partFile.delete();
                throw new IOException("Ошибка SHA-256: файл повреждён при передаче");
            }
        }

        // Verify downloaded APK actually belongs to this application package before installing
        try {
            PackageInfo archiveInfo = ctx.getPackageManager().getPackageArchiveInfo(partFile.getAbsolutePath(), 0);
            if (archiveInfo == null || !ctx.getPackageName().equals(archiveInfo.packageName)) {
                // noinspection ResultOfMethodCallIgnored
                partFile.delete();
                throw new IOException("Загруженный APK не совпадает с пакетом " + ctx.getPackageName());
            }
        } catch (IOException ioe) {
            throw ioe;
        } catch (Throwable t) {
            Log.w(TAG, "Package archive check skipped: " + t.getMessage());
        }

        if (finalFile.exists()) {
            // noinspection ResultOfMethodCallIgnored
            finalFile.delete();
        }
        if (!partFile.renameTo(finalFile)) {
            throw new IOException("Не удалось сохранить итоговый APK");
        }
        // noinspection ResultOfMethodCallIgnored
        metaFile.delete();
        return finalFile;
    }

    public static void cleanupInstalledUpdate(Context ctx) {
        try {
            File dir = ApkUpdateProvider.getUpdatesDir(ctx);
            File finalFile = new File(dir, UPDATE_APK_NAME);
            if (!finalFile.isFile()) return;
            PackageInfo pi = ctx.getPackageManager().getPackageArchiveInfo(finalFile.getAbsolutePath(), 0);
            int curCode = getCurrentVersionCode(ctx);
            if (pi != null) {
                long apkCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? pi.getLongVersionCode() : pi.versionCode;
                if (apkCode <= curCode) {
                    // noinspection ResultOfMethodCallIgnored
                    finalFile.delete();
                }
            }
        } catch (Throwable ignored) {}
    }

    public static boolean launchInstall(Activity activity, File apkFile) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!activity.getPackageManager().canRequestPackageInstalls()) {
                Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(perm);
                return false;
            }
        }
        Uri contentUri = ApkUpdateProvider.uriForApk(apkFile.getName());
        Intent install = new Intent(Intent.ACTION_VIEW);
        install.setDataAndType(contentUri, ApkUpdateProvider.MIME_APK);
        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        activity.startActivity(install);
        return true;
    }

    private static void waitForNetworkReturn(Context ctx, AtomicBoolean cancelFlag, long maxWaitMs) {
        long deadline = System.currentTimeMillis() + maxWaitMs;
        // Brief pause before polling so transient radio glitches settle
        try { Thread.sleep(1500L); } catch (InterruptedException ignored) { return; }
        while (!cancelFlag.get() && System.currentTimeMillis() < deadline) {
            if (hasActiveInternet(ctx)) {
                try { Thread.sleep(1000L); } catch (InterruptedException ignored) {}
                return;
            }
            try { Thread.sleep(1000L); } catch (InterruptedException ignored) { return; }
        }
    }

    private static boolean hasActiveInternet(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            // Prefer validated underlying physical network so a dead tun0 VPN never fools resume polling
            Network[] all = cm.getAllNetworks();
            if (all != null) {
                for (Network net : all) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                    if (caps == null) continue;
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                        return true;
                    }
                }
            }
            Network active = cm.getActiveNetwork();
            if (active == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            return caps != null
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (Throwable t) {
            return true;
        }
    }

    private static HttpURLConnection openWithRedirects(
        String urlStr, int connectMs, int readMs, String accept, String rangeHeader
    ) throws IOException {
        boolean trySocksFirst = !isLanHost(new URL(urlStr).getHost())
            && DiagnosticsRunner.getActiveSocksPort() == AppPrefs.DOH_BRIDGE_PORT;
        if (trySocksFirst) {
            try {
                return openWithRedirectsMode(urlStr, connectMs, readMs, accept, rangeHeader, true);
            } catch (IOException socksErr) {
                // Fallback direct (GitHub is generally accessible directly; handles SOCKS warmup cleanly)
                return openWithRedirectsMode(urlStr, connectMs, readMs, accept, rangeHeader, false);
            }
        }
        return openWithRedirectsMode(urlStr, connectMs, readMs, accept, rangeHeader, false);
    }

    private static HttpURLConnection openWithRedirectsMode(
        String urlStr, int connectMs, int readMs, String accept, String rangeHeader, boolean useSocks
    ) throws IOException {
        String current = urlStr;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection conn = openSingleConnection(current, connectMs, readMs, useSocks);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "ZapretModif-Updater/1.1.7");
            if (accept != null) conn.setRequestProperty("Accept", accept);
            if (rangeHeader != null) conn.setRequestProperty("Range", rangeHeader);
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) throw new IOException("Empty redirect location");
                String next = resolveRelativeUrl(current, loc);
                if (!isRedirectAllowed(current, next)) {
                    throw new IOException("Blocked unsafe redirect: " + next);
                }
                current = next;
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects");
    }

    static boolean isRedirectAllowed(String currentUrl, String nextUrl) {
        if (nextUrl == null) return false;
        String curLow = currentUrl == null ? "" : currentUrl.toLowerCase(Locale.US);
        String nextLow = nextUrl.toLowerCase(Locale.US);
        if (!nextLow.startsWith("http://") && !nextLow.startsWith("https://")) {
            return false;
        }
        // Never allow HTTPS -> HTTP downgrade during manifest or APK download
        if (curLow.startsWith("https://") && nextLow.startsWith("http://")) {
            return false;
        }
        return true;
    }

    private static HttpURLConnection openSingleConnection(
        String urlStr, int connectMs, int readMs, boolean useSocks
    ) throws IOException {
        URL url = new URL(urlStr);
        String host = url.getHost();
        HttpURLConnection conn;
        if (useSocks && !isLanHost(host)) {
            Proxy socks = new Proxy(Proxy.Type.SOCKS, new InetSocketAddress(AppPrefs.LOCAL_HOST, AppPrefs.DOH_BRIDGE_PORT));
            conn = (HttpURLConnection) url.openConnection(socks);
        } else {
            conn = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
        }
        conn.setConnectTimeout(connectMs);
        conn.setReadTimeout(readMs);
        conn.setInstanceFollowRedirects(false);
        return conn;
    }

    private static boolean isLanHost(String host) {
        if (host == null) return false;
        return host.startsWith("192.168.")
            || host.startsWith("10.")
            || host.startsWith("127.")
            || host.equals("localhost")
            || host.matches("^172\\.(1[6-9]|2\\d|3[01])\\..*");
    }

    private static String sha256File(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[16384];
        try (FileInputStream in = new FileInputStream(f)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(64);
        for (byte b : digest) {
            sb.append(String.format(Locale.US, "%02x", b & 0xFF));
        }
        return sb.toString();
    }

    private static String readTextBounded(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        int total = 0;
        try (InputStream src = in) {
            while ((n = src.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) throw new IOException("Response too large");
                out.write(buf, 0, n);
            }
        }
        return out.toString("UTF-8");
    }

    private static String readSmallFile(File f) {
        if (!f.isFile()) return "";
        try (FileInputStream in = new FileInputStream(f)) {
            return readTextBounded(in, 4096).trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static void writeSmallFile(File f, String content) {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.w(TAG, "writeSmallFile failed: " + e.getMessage());
        }
    }

    private static String formatKb(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.2f МБ", bytes / (1024.0 * 1024.0));
        }
        return (bytes / 1024L) + " КБ";
    }
}
