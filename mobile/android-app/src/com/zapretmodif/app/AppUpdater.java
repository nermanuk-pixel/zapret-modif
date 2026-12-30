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
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLException;

/**
 * Self-contained in-app APK updater backed strictly by official GitHub Releases:
 *  - Checks latest version.json (zero API rate limit) with GitHub Releases API fallback
 *  - HTTPS-only, GitHub-host-verified downloads with HTTP Range resume across signal drops
 *  - SHA-256 and packageName verification before launching Android's PackageInstaller
 */
public final class AppUpdater {
    private static final String TAG = "AppUpdater";
    public static final String DEFAULT_GITHUB_REPO = "nermanuk-pixel/zapret-modif";
    public static final String REPO_URL = "https://github.com/" + DEFAULT_GITHUB_REPO;
    public static final String RELEASES_URL = REPO_URL + "/releases/latest";
    public static final String DEFAULT_GITHUB_MANIFEST_URL =
        REPO_URL + "/releases/latest/download/version.json";
    public static final String DEFAULT_GITHUB_RELEASES_URL =
        "https://api.github.com/repos/" + DEFAULT_GITHUB_REPO + "/releases/latest";

    private static final int FALLBACK_VERSION_CODE = 295;
    private static final String FALLBACK_VERSION_NAME = "1.1.9";
    private static final String UPDATE_APK_NAME = "ZapretModif-update.apk";
    private static final long MAX_APK_BYTES = 100L * 1024L * 1024L;
    private static final Pattern VERSION_CODE_PATTERN =
        Pattern.compile("(?:versionCode|version_code)\\s*[=:]\\s*(\\d+)");
    private static final Pattern SHA256_NOTES_PATTERN =
        Pattern.compile("(?i)sha-?256\\s*[:=]?\\s*`?([0-9a-f]{64})`?");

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
            return FALLBACK_VERSION_CODE;
        }
    }

    public static String getCurrentVersionName(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : FALLBACK_VERSION_NAME;
        } catch (Exception e) {
            return FALLBACK_VERSION_NAME;
        }
    }

    public static CheckResult checkForUpdate(Context ctx) {
        int curCode = getCurrentVersionCode(ctx);
        String curName = getCurrentVersionName(ctx);
        String userAgent = "ZapretModif/" + curName;

        // Primary: release version.json (zero API rate limit). Fallback: GitHub Releases API.
        String[] urls = new String[] {
            DEFAULT_GITHUB_MANIFEST_URL,
            DEFAULT_GITHUB_RELEASES_URL
        };

        String lastErr = null;
        for (String manifestUrl : urls) {
            try {
                UpdateInfo info = fetchManifest(manifestUrl, userAgent);
                if (info == null) continue;
                if (isUpdateNewer(info, curCode, curName)) {
                    return new CheckResult(
                        CheckStatus.UPDATE_AVAILABLE,
                        info,
                        "Найдена версия v" + info.versionName + " (текущая v" + curName + ")"
                    );
                }
                return new CheckResult(
                    CheckStatus.UP_TO_DATE,
                    info,
                    "Установлена актуальная версия v" + curName
                );
            } catch (Exception e) {
                lastErr = formatNetworkError(e);
            }
        }

        return new CheckResult(
            CheckStatus.ERROR,
            null,
            lastErr != null
                ? "Не удалось проверить обновления (" + lastErr + ")"
                : "GitHub временно недоступен. Проверьте интернет."
        );
    }

    private static UpdateInfo fetchManifest(String manifestUrl, String userAgent) throws Exception {
        HttpURLConnection conn = openWithRedirects(manifestUrl, 6000, 7500, "application/json", null, userAgent, false);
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
                if (!isTrustedUpdateUrl(apkUrl)) {
                    throw new IOException("Недопустимый источник APK");
                }
                String sha = json.optString("sha256", "").trim().toLowerCase(Locale.US);
                long size = json.optLong("size", 0L);
                String notes = json.optString("changelog", "");
                return new UpdateInfo(vCode, vName, apkUrl, sha, size, notes, "GitHub");
            }

            // GitHub Releases /releases/latest API fallback
            if (json.has("tag_name") && json.has("assets")) {
                String tag = json.optString("tag_name", "").replaceFirst("^[vV]", "");
                String rawBody = json.optString("body", "").trim();
                int bodyCode = extractVersionCodeFromNotes(rawBody);
                String bodySha = extractSha256FromNotes(rawBody);
                JSONArray assets = json.getJSONArray("assets");
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    String name = a.optString("name", "");
                    if (name.toLowerCase(Locale.US).endsWith(".apk")) {
                        String dl = a.optString("browser_download_url", "");
                        if (!isTrustedUpdateUrl(dl)) continue;
                        long sz = a.optLong("size", 0L);
                        String digest = a.optString("digest", "").trim().toLowerCase(Locale.US);
                        String sha = digest.startsWith("sha256:") ? digest.substring(7) : bodySha;
                        String notes = rawBody.length() > 280 ? rawBody.substring(0, 280) + "…" : rawBody;
                        if (!tag.isEmpty()) {
                            return new UpdateInfo(bodyCode, tag, dl, sha, sz, notes, "GitHub");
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
        Matcher m = VERSION_CODE_PATTERN.matcher(body);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
        }
        return 0;
    }

    static String extractSha256FromNotes(String body) {
        if (body == null || body.isEmpty()) return "";
        Matcher m = SHA256_NOTES_PATTERN.matcher(body);
        return m.find() ? m.group(1).toLowerCase(Locale.US) : "";
    }

    static boolean isUpdateNewer(UpdateInfo info, int curCode, String curName) {
        if (info == null) return false;
        if (info.versionCode > 0) {
            return info.versionCode > curCode;
        }
        return compareSemVer(info.versionName, curName) > 0;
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

    private static String resolveRelativeUrl(String baseUrl, String target) {
        if (target.startsWith("http://") || target.startsWith("https://")) return target;
        try {
            return new URL(new URL(baseUrl), target).toString();
        } catch (Exception e) {
            return target;
        }
    }

    /** Returns an already downloaded, SHA-256 and package-verified APK for info, or null. */
    public static File getReadyUpdateApk(Context ctx, UpdateInfo info) {
        if (info == null) return null;
        try {
            File finalFile = new File(ApkUpdateProvider.getUpdatesDir(ctx), UPDATE_APK_NAME);
            if (!finalFile.isFile() || finalFile.length() < 65536L) return null;
            String expectedSha = info.sha256 == null ? "" : info.sha256.trim().toLowerCase(Locale.US);
            if (!expectedSha.matches("^[0-9a-f]{64}$")) return null;
            if (!expectedSha.equalsIgnoreCase(sha256File(finalFile))) return null;
            PackageInfo pi = ctx.getPackageManager().getPackageArchiveInfo(finalFile.getAbsolutePath(), 0);
            if (pi == null || !ctx.getPackageName().equals(pi.packageName)) return null;
            long apkCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? pi.getLongVersionCode() : pi.versionCode;
            if (info.versionCode > 0 && apkCode != info.versionCode) return null;
            if (apkCode <= getCurrentVersionCode(ctx)) return null;
            return finalFile;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Downloads APK from official GitHub Releases with HTTP Range resume support.
     * Alternates SOCKS/direct on retries and waits for network return if signal drops.
     */
    public static File downloadWithResume(
        Context ctx,
        UpdateInfo info,
        AtomicBoolean cancelFlag,
        DownloadListener listener
    ) throws Exception {
        if (info == null || !isTrustedUpdateUrl(info.apkUrl)) {
            throw new IOException("Недопустимая ссылка обновления");
        }
        String expectedSha = info.sha256 == null ? "" : info.sha256.trim().toLowerCase(Locale.US);
        if (!expectedSha.matches("^[0-9a-f]{64}$")) {
            throw new IOException("Отсутствует корректный SHA-256 в релизе");
        }

        File cachedReady = getReadyUpdateApk(ctx, info);
        if (cachedReady != null) {
            if (listener != null) {
                listener.onProgress(100, cachedReady.length(), cachedReady.length(), "Файл обновления готов к установке");
            }
            return cachedReady;
        }

        String userAgent = "ZapretModif/" + getCurrentVersionName(ctx);
        File dir = ApkUpdateProvider.getUpdatesDir(ctx);
        File partFile = new File(dir, UPDATE_APK_NAME + ".part");
        File metaFile = new File(dir, UPDATE_APK_NAME + ".meta");
        File finalFile = new File(dir, UPDATE_APK_NAME);

        String expectedMeta = info.apkUrl + "|" + info.versionCode + "|" + expectedSha;
        String prevMeta = readSmallFile(metaFile);
        if (!expectedMeta.equals(prevMeta) && partFile.exists()) {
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
                break;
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
                        ? "Докачка v" + info.versionName + " с " + pct + "% (" + formatSize(existingBytes) + ")..."
                        : "Скачивание v" + info.versionName + "...";
                    listener.onProgress(pct, existingBytes, totalBytes, msg);
                }

                String rangeHdr = existingBytes > 0 ? ("bytes=" + existingBytes + "-") : null;
                boolean preferDirect = (attempt % 2 == 0);
                conn = openWithRedirects(info.apkUrl, 8000, 15000, "*/*", rangeHdr, userAgent, preferDirect);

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
                        if (listener != null && (now - lastUiAt >= 160 || (totalBytes > 0 && downloaded >= totalBytes))) {
                            lastUiAt = now;
                            int pct = totalBytes > 0 ? (int) Math.min(100, (downloaded * 100L) / totalBytes) : 0;
                            listener.onProgress(pct, downloaded, totalBytes,
                                "Скачано " + formatSize(downloaded) + (totalBytes > 0 ? " / " + formatSize(totalBytes) : ""));
                        }
                    }
                    out.flush();
                }

                if (totalBytes <= 0 || downloaded >= totalBytes) {
                    break;
                }
                throw new IOException("Соединение оборвалось на " + formatSize(downloaded));
            } catch (IOException ioe) {
                if (cancelFlag.get()) throw ioe;
                if (attempt >= maxAttempts) {
                    throw new IOException("Не удалось докачать: " + formatNetworkError(ioe), ioe);
                }
                long saved = partFile.isFile() ? partFile.length() : 0L;
                int pct = totalBytes > 0 ? (int) Math.min(99, (saved * 100L) / totalBytes) : 0;
                if (listener != null) {
                    listener.onProgress(pct, saved, totalBytes,
                        "Сигнал пропал на " + pct + "% — переподключаюсь (" + attempt + "/" + maxAttempts + ")...");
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

        if (listener != null) {
            listener.onProgress(100, partFile.length(), partFile.length(), "Проверка SHA-256...");
        }
        String actualSha = sha256File(partFile);
        if (!expectedSha.equalsIgnoreCase(actualSha)) {
            // noinspection ResultOfMethodCallIgnored
            partFile.delete();
            throw new IOException("Ошибка SHA-256: файл повреждён при передаче");
        }

        // Verify downloaded APK belongs to this application package before installing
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
            int curCode = getCurrentVersionCode(ctx);
            File finalFile = new File(dir, UPDATE_APK_NAME);
            if (finalFile.isFile()) {
                PackageInfo pi = ctx.getPackageManager().getPackageArchiveInfo(finalFile.getAbsolutePath(), 0);
                if (pi == null) {
                    // noinspection ResultOfMethodCallIgnored
                    finalFile.delete();
                } else {
                    long apkCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? pi.getLongVersionCode() : pi.versionCode;
                    if (apkCode <= curCode) {
                        // noinspection ResultOfMethodCallIgnored
                        finalFile.delete();
                    }
                }
            }
            File metaFile = new File(dir, UPDATE_APK_NAME + ".meta");
            File partFile = new File(dir, UPDATE_APK_NAME + ".part");
            if (metaFile.isFile()) {
                String[] parts = readSmallFile(metaFile).split("\\|");
                if (parts.length >= 2) {
                    try {
                        int partCode = Integer.parseInt(parts[1]);
                        if (partCode > 0 && partCode <= curCode) {
                            // noinspection ResultOfMethodCallIgnored
                            partFile.delete();
                            // noinspection ResultOfMethodCallIgnored
                            metaFile.delete();
                        }
                    } catch (NumberFormatException ignored) {}
                }
            }
        } catch (Throwable ignored) {}
    }

    public static boolean launchInstall(Activity activity, File apkFile) {
        if (apkFile == null || !apkFile.isFile()) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!activity.getPackageManager().canRequestPackageInstalls()) {
                try {
                    Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                    activity.startActivity(perm);
                } catch (RuntimeException e) {
                    Log.w(TAG, "Cannot open unknown sources settings: " + e.getMessage());
                }
                return false;
            }
        }
        Uri contentUri = ApkUpdateProvider.uriForApk(apkFile.getName());
        Intent install = new Intent(Intent.ACTION_VIEW);
        install.setDataAndType(contentUri, ApkUpdateProvider.MIME_APK);
        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            activity.startActivity(install);
            return true;
        } catch (RuntimeException e) {
            Log.e(TAG, "Failed to launch installer: " + e.getMessage());
            return false;
        }
    }

    private static void waitForNetworkReturn(Context ctx, AtomicBoolean cancelFlag, long maxWaitMs) {
        long deadline = System.currentTimeMillis() + maxWaitMs;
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
            Network[] all = cm.getAllNetworks();
            if (all != null) {
                for (Network net : all) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                    if (caps == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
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
        String urlStr, int connectMs, int readMs, String accept, String rangeHeader,
        String userAgent, boolean preferDirect
    ) throws IOException {
        boolean socksAvailable = DiagnosticsRunner.getActiveSocksPort() == AppPrefs.DOH_BRIDGE_PORT;
        boolean firstViaSocks = !preferDirect && socksAvailable;
        if (firstViaSocks) {
            HttpURLConnection conn = null;
            try {
                conn = openWithRedirectsMode(urlStr, connectMs, readMs, accept, rangeHeader, userAgent, true);
                int code = conn.getResponseCode();
                if (code == 200 || code == 206 || code == 416) {
                    return conn;
                }
                conn.disconnect();
                conn = null;
            } catch (IOException socksErr) {
                if (conn != null) conn.disconnect();
            }
            return openWithRedirectsMode(urlStr, connectMs, readMs, accept, rangeHeader, userAgent, false);
        }
        try {
            return openWithRedirectsMode(urlStr, connectMs, readMs, accept, rangeHeader, userAgent, false);
        } catch (IOException directErr) {
            if (socksAvailable) {
                return openWithRedirectsMode(urlStr, connectMs, readMs, accept, rangeHeader, userAgent, true);
            }
            throw directErr;
        }
    }

    private static HttpURLConnection openWithRedirectsMode(
        String urlStr, int connectMs, int readMs, String accept, String rangeHeader,
        String userAgent, boolean useSocks
    ) throws IOException {
        String current = urlStr;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection conn = openSingleConnection(current, connectMs, readMs, useSocks);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", userAgent);
            if (accept != null) conn.setRequestProperty("Accept", accept);
            if (rangeHeader != null) conn.setRequestProperty("Range", rangeHeader);
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) throw new IOException("Empty redirect location");
                String next = resolveRelativeUrl(current, loc);
                if (!isRedirectAllowed(current, next)) {
                    throw new IOException("Заблокирован небезопасный редирект");
                }
                current = next;
                continue;
            }
            return conn;
        }
        throw new IOException("Слишком много перенаправлений");
    }

    static boolean isRedirectAllowed(String currentUrl, String nextUrl) {
        if (nextUrl == null) return false;
        String nextLow = nextUrl.toLowerCase(Locale.US);
        return nextLow.startsWith("https://");
    }

    static boolean isTrustedUpdateUrl(String urlStr) {
        if (urlStr == null) return false;
        try {
            URL u = new URL(urlStr);
            if (!"https".equalsIgnoreCase(u.getProtocol())) return false;
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.US);
            return host.equals("github.com")
                || host.equals("api.github.com")
                || host.equals("githubusercontent.com")
                || host.endsWith(".githubusercontent.com");
        } catch (Exception e) {
            return false;
        }
    }

    private static HttpURLConnection openSingleConnection(
        String urlStr, int connectMs, int readMs, boolean useSocks
    ) throws IOException {
        URL url = new URL(urlStr);
        HttpURLConnection conn;
        if (useSocks) {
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

    private static String formatNetworkError(Exception e) {
        if (e instanceof UnknownHostException) return "нет связи с интернетом / DNS";
        if (e instanceof SocketTimeoutException) return "тайм-аут соединения";
        if (e instanceof SSLException) return "ошибка TLS-соединения";
        String msg = e.getMessage();
        return (msg != null && !msg.isEmpty()) ? msg : e.getClass().getSimpleName();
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
                if (total > maxBytes) throw new IOException("Ответ сервера слишком большой");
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

    public static String formatSize(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.2f МБ", bytes / (1024.0 * 1024.0));
        }
        return Math.max(1L, bytes / 1024L) + " КБ";
    }
}
