package com.stradaos.hanspace;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Built-in OTA updater for HanSpace with multi-scheme China GitHub mirror acceleration,
 * live mirror latency probing, automatic failover, SHA-256 + ZIP integrity verification,
 * pre-upgrade Config Vault backup, and Shizuku silent install / Android PackageInstaller support.
 *
 * Layer contract: L2 (depends only on HanPrefs, Net, BydShizukuBridge, HanOtaFileProvider, HanConfigVault).
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class HanOtaUpdater {

    public static final String REPO_OWNER = "ra1nzzz";
    public static final String REPO_NAME = "StradaOS";
    public static final String ASSETS_BRANCH = "release-assets";
    public static final String MANIFEST_FILE = "latest.json";

    public static final String ORIGIN_MANIFEST_URL =
        "https://raw.githubusercontent.com/" + REPO_OWNER + "/" + REPO_NAME + "/" + ASSETS_BRANCH + "/" + MANIFEST_FILE;
    public static final String ORIGIN_JSDELIVR_MANIFEST =
        "https://fastly.jsdelivr.net/gh/" + REPO_OWNER + "/" + REPO_NAME + "@" + ASSETS_BRANCH + "/" + MANIFEST_FILE;
    public static final String GITHUB_RELEASES_API =
        "https://api.github.com/repos/" + REPO_OWNER + "/" + REPO_NAME + "/releases/latest";

    public static final String PREF_MIRROR_ID = "hanspace_ota_mirror";
    public static final String PREF_CUSTOM_MIRROR = "hanspace_ota_custom_mirror";
    public static final String PREF_AUTO_CHECK = "hanspace_ota_auto_check";
    public static final String PREF_LAST_CHECK_MS = "hanspace_ota_last_check_ms";

    public static final String MIRROR_AUTO = "auto";
    public static final String MIRROR_JSDELIVR_FASTLY = "jsdelivr_fastly";
    public static final String MIRROR_GHPROXY_COM = "ghproxy_com";
    public static final String MIRROR_GHFAST = "ghfast";
    public static final String MIRROR_JSDELIVR_GCORE = "jsdelivr_gcore";
    public static final String MIRROR_HK_GHPROXY = "hk_ghproxy";
    public static final String MIRROR_GHPROXY_NET = "ghproxy_net";
    public static final String MIRROR_GH_LLKK = "gh_llkk";
    public static final String MIRROR_DIRECT = "direct";
    public static final String MIRROR_CUSTOM = "custom";

    /** Mirror definitions: {id, displayName, description, prefixOrHost}. */
    public static final String[][] MIRRORS = {
        {MIRROR_AUTO, "智能优选（推荐）", "自动按国内高速镜像顺次容灾，单节点失效自动切换", ""},
        {MIRROR_JSDELIVR_FASTLY, "jsDelivr Fastly CDN", "全球 CDN 直连 release-assets（国内响应快）", "https://fastly.jsdelivr.net/gh/"},
        {MIRROR_GHPROXY_COM, "gh-proxy.com 镜像", "国内常用 GitHub 文件与 Release 加速", "https://gh-proxy.com/"},
        {MIRROR_GHFAST, "ghfast.top 镜像", "多线路 GitHub Raw / Release 加速", "https://ghfast.top/"},
        {MIRROR_JSDELIVR_GCORE, "jsDelivr Gcore CDN", "备用全球 CDN 节点（适合北方/移动网络）", "https://gcore.jsdelivr.net/gh/"},
        {MIRROR_HK_GHPROXY, "hk.gh-proxy.com 香港", "香港 BGP 加速节点", "https://hk.gh-proxy.com/"},
        {MIRROR_GHPROXY_NET, "ghproxy.net 镜像", "经典开源 GitHub 代理线路", "https://ghproxy.net/"},
        {MIRROR_GH_LLKK, "gh.llkk.cc 镜像", "备用 GitHub 代理线路", "https://gh.llkk.cc/"},
        {MIRROR_DIRECT, "GitHub 官方直连", "直连 raw.githubusercontent.com（无代理）", ""},
        {MIRROR_CUSTOM, "自定义镜像前缀", "填写自建 Cloudflare Worker 或私有加速域名", ""}
    };

    private static final String[] AUTO_FAILOVER_ORDER = {
        MIRROR_JSDELIVR_FASTLY,
        MIRROR_GHPROXY_COM,
        MIRROR_GHFAST,
        MIRROR_JSDELIVR_GCORE,
        MIRROR_HK_GHPROXY,
        MIRROR_GHPROXY_NET,
        MIRROR_GH_LLKK,
        MIRROR_DIRECT
    };

    private static final int CHECK_TIMEOUT_MS = 7000;
    private static final int PROBE_TIMEOUT_MS = 4500;
    private static final int DL_CONNECT_TIMEOUT_MS = 10000;
    private static final int DL_READ_TIMEOUT_MS = 20000;
    private static final int MAX_REDIRECTS = 5;
    private static final long AUTO_CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L;
    private static final long MIN_VALID_APK_BYTES = 100L * 1024L;
    private static final String OTA_UA = "HanSpace-OTA/4.3 (Android; BYD Han DM-i)";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static final class MirrorCandidate {
        public final String mirrorId;
        public final String mirrorLabel;
        public final String url;

        public MirrorCandidate(String mirrorId, String mirrorLabel, String url) {
            this.mirrorId = mirrorId;
            this.mirrorLabel = mirrorLabel;
            this.url = url;
        }
    }

    public static final class ReleaseInfo {
        public final int versionCode;
        public final String versionName;
        public final String publishedAt;
        public final String apkName;
        public final String apkUrl;
        public final String jsdelivrUrl;
        public final long sizeBytes;
        public final String sha256;
        public final List<String> changelog;
        public String usedMirrorLabel = "";

        public ReleaseInfo(int versionCode, String versionName, String publishedAt, String apkName,
                           String apkUrl, String jsdelivrUrl, long sizeBytes, String sha256,
                           List<String> changelog) {
            this.versionCode = versionCode;
            this.versionName = versionName != null ? versionName : "";
            this.publishedAt = publishedAt != null ? publishedAt : "";
            this.apkName = apkName != null ? apkName : "";
            this.apkUrl = apkUrl != null ? apkUrl : "";
            this.jsdelivrUrl = jsdelivrUrl != null ? jsdelivrUrl : "";
            this.sizeBytes = sizeBytes;
            this.sha256 = sha256 != null ? sha256 : "";
            this.changelog = changelog != null ? changelog : Collections.<String>emptyList();
        }
    }

    public static final class CheckResult {
        public final boolean ok;
        public final boolean hasUpdate;
        public final int localVersionCode;
        public final String localVersionName;
        public final ReleaseInfo release;
        public final String usedMirror;
        public final String error;

        public CheckResult(boolean ok, boolean hasUpdate, int localVersionCode, String localVersionName,
                           ReleaseInfo release, String usedMirror, String error) {
            this.ok = ok;
            this.hasUpdate = hasUpdate;
            this.localVersionCode = localVersionCode;
            this.localVersionName = localVersionName != null ? localVersionName : "";
            this.release = release;
            this.usedMirror = usedMirror != null ? usedMirror : "";
            this.error = error != null ? error : "";
        }
    }

    public static final class ProbeResult {
        public final String mirrorId;
        public final String mirrorLabel;
        public final boolean reachable;
        public final long latencyMs;
        public final String detail;

        public ProbeResult(String mirrorId, String mirrorLabel, boolean reachable, long latencyMs, String detail) {
            this.mirrorId = mirrorId;
            this.mirrorLabel = mirrorLabel;
            this.reachable = reachable;
            this.latencyMs = latencyMs;
            this.detail = detail != null ? detail : "";
        }
    }

    public interface CheckCallback {
        void onResult(CheckResult result);
    }

    public interface ProbeCallback {
        void onFinished(List<ProbeResult> results);
    }

    public interface DownloadCallback {
        void onProgress(long downloadedBytes, long totalBytes, int percent, int speedKbps, String mirrorLabel);
        void onSuccess(File apkFile, String mirrorLabel);
        void onError(String message);
    }

    public interface InstallCallback {
        void onResult(boolean ok, String message);
    }

    private HanOtaUpdater() { }

    // ───────────────────────── Preferences Helpers ─────────────────────────

    public static String getMirrorId(Context ctx) {
        SharedPreferences sp = HanPrefs.open(ctx);
        String v = sp != null ? sp.getString(PREF_MIRROR_ID, MIRROR_AUTO) : MIRROR_AUTO;
        return isKnownMirrorId(v) ? v : MIRROR_AUTO;
    }

    public static void setMirrorId(Context ctx, String mirrorId) {
        SharedPreferences.Editor ed = HanPrefs.edit(ctx);
        if (ed != null) {
            ed.putString(PREF_MIRROR_ID, isKnownMirrorId(mirrorId) ? mirrorId : MIRROR_AUTO).apply();
        }
    }

    public static String getCustomMirrorPrefix(Context ctx) {
        SharedPreferences sp = HanPrefs.open(ctx);
        return sp != null ? safeTrim(sp.getString(PREF_CUSTOM_MIRROR, "")) : "";
    }

    public static void setCustomMirrorPrefix(Context ctx, String prefix) {
        SharedPreferences.Editor ed = HanPrefs.edit(ctx);
        if (ed != null) {
            ed.putString(PREF_CUSTOM_MIRROR, normalizeCustomPrefix(prefix)).apply();
        }
    }

    public static boolean isAutoCheckEnabled(Context ctx) {
        SharedPreferences sp = HanPrefs.open(ctx);
        return sp == null || sp.getBoolean(PREF_AUTO_CHECK, true);
    }

    public static void setAutoCheckEnabled(Context ctx, boolean enabled) {
        SharedPreferences.Editor ed = HanPrefs.edit(ctx);
        if (ed != null) ed.putBoolean(PREF_AUTO_CHECK, enabled).apply();
    }

    public static String mirrorDisplayName(String mirrorId) {
        if (mirrorId != null) {
            for (int i = 0; i < MIRRORS.length; i++) {
                if (MIRRORS[i][0].equals(mirrorId)) return MIRRORS[i][1];
            }
        }
        return "智能优选（推荐）";
    }

    public static boolean isKnownMirrorId(String id) {
        if (id == null) return false;
        for (int i = 0; i < MIRRORS.length; i++) {
            if (MIRRORS[i][0].equals(id)) return true;
        }
        return false;
    }

    public static String normalizeCustomPrefix(String raw) {
        String s = safeTrim(raw);
        if (s.length() == 0) return "";
        if (!s.startsWith("https://") && !s.startsWith("http://")) {
            s = "https://" + s;
        }
        if (!s.endsWith("/")) s = s + "/";
        return s;
    }

    // ───────────────────────── Pure JVM-Testable URL / SemVer / Manifest Logic ─────────────────────────

    /**
     * Rewrites a GitHub raw or release URL through the requested mirror scheme.
     * Returns empty string when a mirror cannot serve the given URL shape (e.g. jsDelivr for non-raw URLs).
     */
    public static String buildMirroredUrl(String originUrl, String mirrorId, String customPrefix) {
        String url = safeTrim(originUrl);
        if (url.length() == 0) return "";
        String id = mirrorId != null ? mirrorId.trim() : MIRROR_AUTO;

        if (MIRROR_DIRECT.equals(id)) {
            return url;
        }
        if (MIRROR_CUSTOM.equals(id)) {
            String cp = normalizeCustomPrefix(customPrefix);
            if (cp.length() == 0) return "";
            if (cp.contains("{url}")) return cp.replace("{url}", url);
            return cp + url;
        }
        if (MIRROR_JSDELIVR_FASTLY.equals(id) || MIRROR_JSDELIVR_GCORE.equals(id)) {
            String host = MIRROR_JSDELIVR_FASTLY.equals(id) ? "fastly.jsdelivr.net" : "gcore.jsdelivr.net";
            return rewriteRawToJsdelivr(url, host);
        }
        for (int i = 0; i < MIRRORS.length; i++) {
            if (MIRRORS[i][0].equals(id)) {
                String prefix = MIRRORS[i][3];
                if (prefix.length() > 0) return prefix + url;
            }
        }
        return url;
    }

    private static String rewriteRawToJsdelivr(String rawUrl, String jsdelivrHost) {
        String prefix = "https://raw.githubusercontent.com/";
        if (!rawUrl.startsWith(prefix)) return "";
        String rest = rawUrl.substring(prefix.length());
        String[] parts = rest.split("/", 4);
        if (parts.length < 4) return "";
        String owner = parts[0];
        String repo = parts[1];
        String branch = parts[2];
        String path = parts[3];
        if (owner.length() == 0 || repo.length() == 0 || branch.length() == 0 || path.length() == 0) return "";
        return "https://" + jsdelivrHost + "/gh/" + owner + "/" + repo + "@" + branch + "/" + path;
    }

    /**
     * Builds a deduplicated, ordered list of mirror candidates with automatic failover.
     */
    public static List<MirrorCandidate> buildCandidateUrls(String originUrl, String preferredMirrorId,
                                                           String customPrefix, String explicitJsdelivrUrl) {
        List<MirrorCandidate> out = new ArrayList<MirrorCandidate>();
        Set<String> seen = new HashSet<String>();
        String pref = isKnownMirrorId(preferredMirrorId) ? preferredMirrorId : MIRROR_AUTO;

        if (!MIRROR_AUTO.equals(pref)) {
            addCandidate(out, seen, pref, originUrl, customPrefix, explicitJsdelivrUrl);
        }
        // Always append custom mirror early if configured while on auto
        if (MIRROR_AUTO.equals(pref) && safeTrim(customPrefix).length() > 0) {
            addCandidate(out, seen, MIRROR_CUSTOM, originUrl, customPrefix, explicitJsdelivrUrl);
        }
        for (int i = 0; i < AUTO_FAILOVER_ORDER.length; i++) {
            addCandidate(out, seen, AUTO_FAILOVER_ORDER[i], originUrl, customPrefix, explicitJsdelivrUrl);
        }
        return out;
    }

    private static void addCandidate(List<MirrorCandidate> out, Set<String> seen, String mirrorId,
                                     String originUrl, String customPrefix, String explicitJsdelivrUrl) {
        String u;
        if (MIRROR_JSDELIVR_FASTLY.equals(mirrorId) && safeTrim(explicitJsdelivrUrl).length() > 0) {
            u = safeTrim(explicitJsdelivrUrl);
        } else {
            u = buildMirroredUrl(originUrl, mirrorId, customPrefix);
        }
        if (u.length() > 0 && seen.add(u)) {
            out.add(new MirrorCandidate(mirrorId, mirrorDisplayName(mirrorId), u));
        }
    }

    /**
     * Parses either HanSpace {@code latest.json} manifest OR GitHub Releases API JSON.
     */
    public static ReleaseInfo parseManifest(String json) {
        if (json == null || json.trim().length() == 0) return null;
        try {
            JSONObject o = new JSONObject(json);
            // Format A: HanSpace OTA latest.json
            if (o.has("versionName") || o.has("apkUrl")) {
                int vc = o.optInt("versionCode", 0);
                String vn = safeTrim(o.optString("versionName", ""));
                String pub = safeTrim(o.optString("publishedAt", ""));
                String apkName = safeTrim(o.optString("apkName", ""));
                String apkUrl = safeTrim(o.optString("apkUrl", ""));
                String jsdUrl = safeTrim(o.optString("jsdelivrUrl", ""));
                long size = o.optLong("sizeBytes", 0L);
                String sha = safeTrim(o.optString("sha256", "")).toLowerCase(Locale.US);
                if (apkName.length() == 0 && apkUrl.length() > 0) {
                    int slash = apkUrl.lastIndexOf('/');
                    if (slash >= 0 && slash + 1 < apkUrl.length()) apkName = apkUrl.substring(slash + 1);
                }
                if (vn.length() == 0 || apkUrl.length() == 0) return null;
                List<String> notes = new ArrayList<String>();
                JSONArray arr = o.optJSONArray("changelog");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        String line = safeTrim(arr.optString(i, ""));
                        if (line.length() > 0) notes.add(line);
                    }
                } else {
                    String body = safeTrim(o.optString("changelog", ""));
                    if (body.length() > 0) {
                        String[] lines = body.split("\\r\\n|\\r|\\n");
                        for (int i = 0; i < lines.length; i++) {
                            String ln = lines[i].trim();
                            if (ln.length() > 0) notes.add(ln);
                        }
                    }
                }
                return new ReleaseInfo(vc, vn, pub, apkName, apkUrl, jsdUrl, size, sha, notes);
            }

            // Format B: GitHub Releases API fallback
            if (o.has("tag_name") && o.has("assets")) {
                String tag = safeTrim(o.optString("tag_name", ""));
                String vn = tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
                JSONArray assets = o.optJSONArray("assets");
                String apkUrl = "";
                String apkName = "";
                long size = 0L;
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.optJSONObject(i);
                        if (a == null) continue;
                        String nm = safeTrim(a.optString("name", ""));
                        if (nm.endsWith(".apk")) {
                            apkName = nm;
                            apkUrl = safeTrim(a.optString("browser_download_url", ""));
                            size = a.optLong("size", 0L);
                            break;
                        }
                    }
                }
                if (vn.length() == 0 || apkUrl.length() == 0) return null;
                List<String> notes = new ArrayList<String>();
                String body = safeTrim(o.optString("body", ""));
                if (body.length() > 0) {
                    String[] lines = body.split("\\r\\n|\\r|\\n");
                    for (int i = 0; i < lines.length && notes.size() < 8; i++) {
                        String ln = lines[i].trim();
                        if (ln.length() > 0) notes.add(ln);
                    }
                }
                return new ReleaseInfo(0, vn, safeTrim(o.optString("published_at", "")),
                    apkName, apkUrl, "", size, "", notes);
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * SemVer 2.0 comparator: returns >0 if {@code a} > {@code b}, <0 if {@code a} < {@code b}, 0 if equal.
     */
    public static int compareSemver(String a, String b) {
        String sa = stripLeadingV(safeTrim(a));
        String sb = stripLeadingV(safeTrim(b));
        if (sa.equals(sb)) return 0;

        String[] aMainPre = splitPre(sa);
        String[] bMainPre = splitPre(sb);
        int[] ac = parseCoreTriplet(aMainPre[0]);
        int[] bc = parseCoreTriplet(bMainPre[0]);
        for (int i = 0; i < 3; i++) {
            if (ac[i] != bc[i]) return ac[i] > bc[i] ? 1 : -1;
        }
        // Stable release has higher precedence than pre-release
        boolean aPre = aMainPre[1].length() > 0;
        boolean bPre = bMainPre[1].length() > 0;
        if (!aPre && bPre) return 1;
        if (aPre && !bPre) return -1;
        return aMainPre[1].compareTo(bMainPre[1]);
    }

    public static boolean isNewerVersion(int remoteCode, String remoteName, int localCode, String localName) {
        if (remoteCode > 0 && localCode > 0 && remoteCode != localCode) {
            return remoteCode > localCode;
        }
        return compareSemver(remoteName, localName) > 0;
    }

    /**
     * Verifies downloaded APK file size, ZIP/APK magic header (PK\x03\x04), and optional SHA-256 hex digest.
     */
    public static boolean verifyApkFile(File file, String expectedSha256, long minBytes) {
        if (file == null || !file.isFile()) return false;
        long len = file.length();
        if (len < Math.max(4L, minBytes)) return false;
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(file);
            byte[] header = new byte[4];
            if (fis.read(header) != 4) return false;
            if (header[0] != 0x50 || header[1] != 0x4B || header[2] != 0x03 || header[3] != 0x04) {
                return false;
            }
            String want = safeTrim(expectedSha256).toLowerCase(Locale.US);
            if (want.length() == 0) return true;
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(header, 0, 4);
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            byte[] digest = md.digest();
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                if (v < 16) hex.append('0');
                hex.append(Integer.toHexString(v));
            }
            return want.equals(hex.toString());
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (fis != null) {
                try { fis.close(); } catch (Throwable ignored) { }
            }
        }
    }

    // ───────────────────────── Async Update Check, Probe, Download & Install ─────────────────────────

    public static void maybeAutoCheckQuietly(final Context ctx, final CheckCallback onUpdateFound) {
        if (ctx == null || onUpdateFound == null || !isAutoCheckEnabled(ctx)) return;
        SharedPreferences sp = HanPrefs.open(ctx);
        long last = sp != null ? sp.getLong(PREF_LAST_CHECK_MS, 0L) : 0L;
        long now = System.currentTimeMillis();
        if (last > 0L && now - last < AUTO_CHECK_INTERVAL_MS) return;
        if (sp != null) sp.edit().putLong(PREF_LAST_CHECK_MS, now).apply();
        checkForUpdateAsync(ctx, new CheckCallback() {
            @Override
            public void onResult(CheckResult result) {
                if (result != null && result.ok && result.hasUpdate) {
                    onUpdateFound.onResult(result);
                }
            }
        });
    }

    public static void checkForUpdateAsync(final Context ctx, final CheckCallback cb) {
        if (ctx == null || cb == null) return;
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final CheckResult res = checkForUpdateBlocking(app);
                MAIN.post(new Runnable() {
                    @Override
                    public void run() { cb.onResult(res); }
                });
            }
        }, "HanOtaCheck").start();
    }

    private static CheckResult checkForUpdateBlocking(Context app) {
        try { Net.init(app); } catch (Throwable ignored) { }
        int localCode = 0;
        String localName = "0.0.0";
        try {
            PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            if (pi != null) {
                localCode = pi.versionCode;
                if (pi.versionName != null) localName = pi.versionName;
            }
        } catch (Throwable ignored) { }

        String prefMirror = getMirrorId(app);
        String custom = getCustomMirrorPrefix(app);
        List<MirrorCandidate> cands = buildCandidateUrls(ORIGIN_MANIFEST_URL, prefMirror, custom, ORIGIN_JSDELIVR_MANIFEST);
        // Append GitHub Releases API as last-resort metadata fallback
        cands.add(new MirrorCandidate(MIRROR_DIRECT, "GitHub Releases API", GITHUB_RELEASES_API));

        String lastErr = "所有镜像节点均无响应";
        for (int i = 0; i < cands.size(); i++) {
            MirrorCandidate mc = cands.get(i);
            try {
                String body = httpGetStringFollowRedirects(mc.url, CHECK_TIMEOUT_MS, 256 * 1024);
                ReleaseInfo rel = parseManifest(body);
                if (rel != null) {
                    rel.usedMirrorLabel = mc.mirrorLabel;
                    boolean newer = isNewerVersion(rel.versionCode, rel.versionName, localCode, localName);
                    return new CheckResult(true, newer, localCode, localName, rel, mc.mirrorLabel, "");
                }
            } catch (Throwable e) {
                lastErr = mc.mirrorLabel + " 不可达 (" + shortErr(e) + ")";
            }
        }
        return new CheckResult(false, false, localCode, localName, null, "", lastErr);
    }

    /**
     * Concurrently probes latency of all built-in GitHub mirrors on the car's current network.
     */
    public static void probeMirrorsAsync(final Context ctx, final ProbeCallback cb) {
        if (ctx == null || cb == null) return;
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        final String custom = getCustomMirrorPrefix(app);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try { Net.init(app); } catch (Throwable ignored) { }
                final List<String> ids = new ArrayList<String>();
                for (int i = 0; i < AUTO_FAILOVER_ORDER.length; i++) ids.add(AUTO_FAILOVER_ORDER[i]);
                if (custom.length() > 0) ids.add(MIRROR_CUSTOM);

                final List<ProbeResult> results = Collections.synchronizedList(new ArrayList<ProbeResult>());
                final CountDownLatch latch = new CountDownLatch(ids.size());
                for (int i = 0; i < ids.size(); i++) {
                    final String id = ids.get(i);
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            long t0 = SystemClock.elapsedRealtime();
                            try {
                                String u = buildMirroredUrl(ORIGIN_MANIFEST_URL, id, custom);
                                String body = httpGetStringFollowRedirects(u, PROBE_TIMEOUT_MS, 128 * 1024);
                                ReleaseInfo rel = parseManifest(body);
                                long ms = Math.max(1L, SystemClock.elapsedRealtime() - t0);
                                if (rel != null) {
                                    results.add(new ProbeResult(id, mirrorDisplayName(id), true, ms, "v" + rel.versionName));
                                } else {
                                    results.add(new ProbeResult(id, mirrorDisplayName(id), false, ms, "返回非 JSON"));
                                }
                            } catch (Throwable e) {
                                long ms = Math.max(1L, SystemClock.elapsedRealtime() - t0);
                                results.add(new ProbeResult(id, mirrorDisplayName(id), false, ms, shortErr(e)));
                            } finally {
                                latch.countDown();
                            }
                        }
                    }, "HanOtaProbe-" + id).start();
                }
                try { latch.await(6000L, TimeUnit.MILLISECONDS); } catch (Throwable ignored) { }
                final List<ProbeResult> sorted = new ArrayList<ProbeResult>(results);
                Collections.sort(sorted, new Comparator<ProbeResult>() {
                    @Override
                    public int compare(ProbeResult a, ProbeResult b) {
                        if (a.reachable != b.reachable) return a.reachable ? -1 : 1;
                        return a.latencyMs < b.latencyMs ? -1 : (a.latencyMs > b.latencyMs ? 1 : 0);
                    }
                });
                MAIN.post(new Runnable() {
                    @Override
                    public void run() { cb.onFinished(sorted); }
                });
            }
        }, "HanOtaProbeMaster").start();
    }

    /**
     * Downloads the release APK with automatic multi-mirror failover, live progress, and SHA-256 verification.
     */
    public static void downloadApkAsync(final Context ctx, final ReleaseInfo release,
                                        final AtomicBoolean cancelFlag, final DownloadCallback cb) {
        if (ctx == null || release == null || cb == null) return;
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try { Net.init(app); } catch (Throwable ignored) { }
                File dir = resolveOtaDir(app);
                if (dir == null || (!dir.exists() && !dir.mkdirs())) {
                    postDownloadError(cb, "无法创建本地 OTA 缓存目录");
                    return;
                }
                String safeName = HanOtaFileProvider.isSafeApkFileName(release.apkName)
                    ? release.apkName
                    : ("HanSpace-" + release.versionName.replaceAll("[^0-9A-Za-z._-]", "_") + ".apk");
                final File finalApk = new File(dir, safeName);
                final File partApk = new File(dir, safeName + ".part");

                // Reuse already-verified local download if present!
                if (finalApk.isFile() && verifyApkFile(finalApk, release.sha256, MIN_VALID_APK_BYTES)) {
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() { cb.onSuccess(finalApk, "本地已校验缓存"); }
                    });
                    return;
                }

                List<MirrorCandidate> cands = buildCandidateUrls(
                    release.apkUrl, getMirrorId(app), getCustomMirrorPrefix(app), release.jsdelivrUrl);
                String lastErr = "下载失败，请切换镜像线路或检查网络";

                for (int i = 0; i < cands.size(); i++) {
                    if (cancelFlag != null && cancelFlag.get()) {
                        postDownloadError(cb, "已取消下载");
                        return;
                    }
                    final MirrorCandidate mc = cands.get(i);
                    try {
                        if (partApk.exists()) partApk.delete();
                        downloadStreamToFile(mc.url, partApk, release.sizeBytes, mc.mirrorLabel, cancelFlag, cb);
                        if (cancelFlag != null && cancelFlag.get()) {
                            try { partApk.delete(); } catch (Throwable ignored) { }
                            postDownloadError(cb, "已取消下载");
                            return;
                        }
                        if (!verifyApkFile(partApk, release.sha256, MIN_VALID_APK_BYTES)) {
                            lastErr = mc.mirrorLabel + " 校验失败（文件不完整或非有效 APK），正在切换下一镜像";
                            try { partApk.delete(); } catch (Throwable ignored) { }
                            continue;
                        }
                        if (finalApk.exists()) finalApk.delete();
                        if (!partApk.renameTo(finalApk)) {
                            copyFile(partApk, finalApk);
                            partApk.delete();
                        }
                        MAIN.post(new Runnable() {
                            @Override
                            public void run() { cb.onSuccess(finalApk, mc.mirrorLabel); }
                        });
                        return;
                    } catch (Throwable e) {
                        lastErr = mc.mirrorLabel + " 失败 (" + shortErr(e) + ")";
                        try { if (partApk.exists()) partApk.delete(); } catch (Throwable ignored) { }
                    }
                }
                postDownloadError(cb, lastErr);
            }
        }, "HanOtaDownload").start();
    }

    /**
     * Installs a verified OTA APK: backs up Config Vault first, then attempts Shizuku silent install
     * (if requested & ready) or launches Android's system PackageInstaller via {@link HanOtaFileProvider}.
     */
    public static void installApk(final Context ctx, final File apkFile, final boolean preferShizuku,
                                  final InstallCallback cb) {
        if (ctx == null || apkFile == null || !apkFile.isFile()) {
            if (cb != null) cb.onResult(false, "安装包不存在，请重新下载");
            return;
        }
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;

        // Always snapshot API keys & config to the uninstall-proof vault before upgrading.
        new Thread(new Runnable() {
            @Override
            public void run() {
                HanConfigVault.backupNow(app);
                if (preferShizuku && BydShizukuBridge.isReady(app)) {
                    String path = apkFile.getAbsolutePath();
                    String safePath = "'" + path.replace("'", "'\\''") + "'";
                    String cmd = "cp " + safePath + " /data/local/tmp/hanspace_ota.apk"
                        + " && pm install -r /data/local/tmp/hanspace_ota.apk"
                        + " ; rc=$?; rm -f /data/local/tmp/hanspace_ota.apk; exit $rc";
                    final BydShizukuBridge.ShellResult r = BydShizukuBridge.execShell(cmd);
                    if (r.exitCode == 0 || (r.output != null && r.output.contains("Success"))) {
                        if (cb != null) {
                            MAIN.post(new Runnable() {
                                @Override
                                public void run() { cb.onResult(true, "Shizuku 静默升级成功，正在重启…"); }
                            });
                        }
                        return;
                    }
                }
                MAIN.post(new Runnable() {
                    @Override
                    public void run() { launchSystemInstaller(ctx, apkFile, cb); }
                });
            }
        }, "HanOtaInstall").start();
    }

    private static void launchSystemInstaller(Context ctx, File apkFile, InstallCallback cb) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !ctx.getPackageManager().canRequestPackageInstalls()) {
                try {
                    Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + ctx.getPackageName()));
                    perm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(perm);
                } catch (Throwable ignored) { }
                if (cb != null) {
                    cb.onResult(false, "请在系统弹窗中允许「汉Space」安装未知来源应用，开启后再次点击安装");
                }
                return;
            }
            Uri uri = Build.VERSION.SDK_INT >= 24
                ? HanOtaFileProvider.buildUri(ctx, apkFile)
                : Uri.fromFile(apkFile);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ctx.startActivity(intent);
            if (cb != null) cb.onResult(true, "已拉起系统安装器，请确认更新（配置已加密备份）");
        } catch (Throwable t) {
            if (cb != null) cb.onResult(false, "拉起系统安装器失败：" + t.getMessage());
        }
    }

    // ───────────────────────── HTTP & File Internals ─────────────────────────

    private static String httpGetStringFollowRedirects(String urlStr, int timeoutMs, int maxBytes) throws Exception {
        HttpURLConnection conn = openWithRedirects(urlStr, timeoutMs, timeoutMs);
        try {
            int code = conn.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) throw new Exception("响应过大");
                bos.write(buf, 0, n);
            }
            in.close();
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            conn.disconnect();
        }
    }

    private static void downloadStreamToFile(String urlStr, File dest, long fallbackTotal,
                                             final String mirrorLabel, AtomicBoolean cancelFlag,
                                             final DownloadCallback cb) throws Exception {
        HttpURLConnection conn = openWithRedirects(urlStr, DL_CONNECT_TIMEOUT_MS, DL_READ_TIMEOUT_MS);
        InputStream in = null;
        FileOutputStream fos = null;
        try {
            int code = conn.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);
            String ct = conn.getContentType();
            if (ct != null && ct.toLowerCase(Locale.US).contains("text/html")) {
                throw new Exception("镜像返回网页而非 APK");
            }
            long cl = conn.getContentLength();
            final long total = cl > 0L ? cl : Math.max(0L, fallbackTotal);
            in = conn.getInputStream();
            fos = new FileOutputStream(dest);
            byte[] buf = new byte[16384];
            long downloaded = 0L;
            long startMs = SystemClock.elapsedRealtime();
            long lastNotify = 0L;
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancelFlag != null && cancelFlag.get()) return;
                fos.write(buf, 0, n);
                downloaded += n;
                long now = SystemClock.elapsedRealtime();
                if (now - lastNotify >= 220L) {
                    lastNotify = now;
                    final long fd = downloaded;
                    final int pct = total > 0L ? (int) Math.min(99L, (downloaded * 100L) / total) : -1;
                    long elapsed = Math.max(1L, now - startMs);
                    final int kbps = (int) ((downloaded * 1000L) / (elapsed * 1024L));
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() { cb.onProgress(fd, total, pct, kbps, mirrorLabel); }
                    });
                }
            }
            fos.flush();
            final long finalD = downloaded;
            final int finalPct = total > 0L ? 100 : -1;
            MAIN.post(new Runnable() {
                @Override
                public void run() { cb.onProgress(finalD, total, finalPct, 0, mirrorLabel); }
            });
        } finally {
            if (fos != null) { try { fos.close(); } catch (Throwable ignored) { } }
            if (in != null) { try { in.close(); } catch (Throwable ignored) { } }
            conn.disconnect();
        }
    }

    private static HttpURLConnection openWithRedirects(String urlStr, int connectMs, int readMs) throws Exception {
        String current = urlStr;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            HttpURLConnection conn = Net.open(current, connectMs);
            conn.setReadTimeout(readMs);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", OTA_UA);
            conn.setRequestProperty("Accept", "*/*");
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.trim().length() == 0) throw new Exception("无效重定向");
                current = new java.net.URL(new java.net.URL(current), loc.trim()).toString();
                continue;
            }
            return conn;
        }
        throw new Exception("重定向次数过多");
    }

    private static File resolveOtaDir(Context app) {
        try {
            File ext = app.getExternalCacheDir();
            if (ext != null) {
                File dir = new File(ext, HanOtaFileProvider.OTA_DIR);
                if (dir.exists() || dir.mkdirs()) return dir;
            }
        } catch (Throwable ignored) { }
        try {
            File cache = app.getCacheDir();
            if (cache != null) return new File(cache, HanOtaFileProvider.OTA_DIR);
        } catch (Throwable ignored) { }
        return null;
    }

    private static void copyFile(File src, File dst) throws Exception {
        FileInputStream in = new FileInputStream(src);
        FileOutputStream out = new FileOutputStream(dst);
        try {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
        } finally {
            try { out.close(); } catch (Throwable ignored) { }
            try { in.close(); } catch (Throwable ignored) { }
        }
    }

    private static void postDownloadError(final DownloadCallback cb, final String msg) {
        MAIN.post(new Runnable() {
            @Override
            public void run() { cb.onError(msg); }
        });
    }

    private static String stripLeadingV(String s) {
        if (s.startsWith("v") || s.startsWith("V")) return s.substring(1);
        return s;
    }

    private static String[] splitPre(String v) {
        int plus = v.indexOf('+');
        if (plus >= 0) v = v.substring(0, plus);
        int dash = v.indexOf('-');
        if (dash >= 0) return new String[]{v.substring(0, dash), v.substring(dash + 1)};
        return new String[]{v, ""};
    }

    private static int[] parseCoreTriplet(String core) {
        int[] out = {0, 0, 0};
        String[] parts = core.split("\\.");
        for (int i = 0; i < parts.length && i < 3; i++) {
            try { out[i] = Integer.parseInt(parts[i].replaceAll("[^0-9]", "")); }
            catch (Throwable ignored) { out[i] = 0; }
        }
        return out;
    }

    private static String shortErr(Throwable e) {
        if (e == null) return "未知错误";
        String m = e.getMessage();
        if (m == null || m.trim().length() == 0) return e.getClass().getSimpleName();
        return m.length() > 48 ? m.substring(0, 48) : m;
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }
}
