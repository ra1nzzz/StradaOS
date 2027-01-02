package com.stradaos.hanspace;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Uninstall-proof local encrypted configuration vault for HanSpace (2022 BYD Han DM-i).
 *
 * Persists API keys (DeepSeek / StepAudio 3 / AMap / remote tokens / Webhook) and core cockpit
 * preferences into public shared storage ({@code Documents/HanSpace/hanspace_vault_v1.json} and
 * {@code HanSpace/hanspace_vault_v1.json}) outside app-private {@code /data/data/...}, so
 * uninstalling and reinstalling an APK automatically restores all keys without re-typing.
 *
 * Security:
 * - Authenticated AES-256-GCM encryption (with AES-256-CBC + HMAC-SHA256 fallback on API 16-18)
 * - Random per-write IV + plaintext SHA-256 integrity verification (zero plaintext API keys on /sdcard)
 * - Does not rely on Android Keystore (which is wiped on app uninstall)
 * - Transparent Shizuku shell I/O fallback if scoped storage blocks direct File access
 *
 * Layer contract: L2 (depends only on HanPrefs, DshGoProviders, BydHanDmiProfile,
 * BydSentryTelemetry, BydEnergyDataSync, BydAdbKeeper, BydShizukuBridge).
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class HanConfigVault {

    public static final int SCHEMA_VERSION = 1;
    public static final String VAULT_DIR_NAME = "HanSpace";
    public static final String VAULT_FILE_NAME = "hanspace_vault_v1.json";
    public static final String PREF_VAULT_RESTORE_DONE = "hanspace_vault_restore_done";
    public static final String PREF_VAULT_LAST_BACKUP_MS = "hanspace_vault_last_backup_ms";

    private static final String VAULT_APP_ID = "com.stradaos.hanspace";
    private static final String CIPHER_GCM = "AES-256-GCM";
    private static final String CIPHER_CBC_HMAC = "AES-256-CBC-HMAC";
    private static final String KEY_DERIVE_SALT = "HanSpace::BYD-Han-DMi::DiLink4::Vault::v1::2026";
    private static final int MAX_VAULT_BYTES = 256 * 1024;

    private static final String[] STRING_KEYS = {
        DshGoProviders.PREF_PROVIDER,
        DshGoProviders.PREF_BASE_URL,
        DshGoProviders.PREF_MODEL,
        DshGoProviders.PREF_API_KEY,
        DshGoProviders.PREF_MODE,
        DshGoProviders.PREF_REMOTE_URL,
        DshGoProviders.PREF_REMOTE_TOKEN,
        DshGoProviders.PREF_BRIDGE_TOKEN,
        DshGoProviders.PREF_VOICE_MODE,
        DshGoProviders.PREF_REALTIME_URL,
        DshGoProviders.PREF_REALTIME_KEY,
        DshGoProviders.PREF_REALTIME_VOICE,
        DshGoProviders.PREF_WAKE_WORD,
        "amap_key",
        BydSentryTelemetry.PREF_WEBHOOK_URL,
        BydSentryTelemetry.PREF_WEBHOOK_TYPE,
        BydHanDmiProfile.PREF_TRIM,
        HanPrefs.KEY_GLASS_MATERIAL,
        HanPrefs.KEY_WALL_MODE,
        HanPrefs.KEY_WALL_VIDEO,
        HanPrefs.KEY_DRIVING_PRESET,
        HanPrefs.KEY_LAYOUT_JSON,
        HanPrefs.KEY_CUSTOM_SYSTEM_PROMPT,
        HanPrefs.KEY_LOCAL_MEMORY_SNAPSHOT,
        "music_app",
        "hanspace_ota_mirror",
        "hanspace_ota_custom_mirror"
    };

    private static final String[] BOOLEAN_KEYS = {
        DshGoProviders.PREF_LAN_ENABLED,
        DshGoProviders.PREF_WHALE_PERSONA,
        DshGoProviders.PREF_REALTIME_WEB_SEARCH,
        DshGoProviders.PREF_REALTIME_ECHO_GUARD,
        DshGoProviders.PREF_VOICE_AUTO_FALLBACK,
        DshGoProviders.PREF_WAKE_ENABLED,
        DshGoProviders.PREF_NOWAKE_QUICK,
        HanPrefs.KEY_AUTO_DRIVE_LAYOUT,
        HanPrefs.KEY_MAP_BACKDROP,
        HanPrefs.KEY_HIDE_NAVBAR,
        HanPrefs.KEY_BALANCE_ALERT_VOICE,
        HanPrefs.KEY_BALANCE_ALERT_WEBHOOK,
        HanPrefs.KEY_DSHGO_MEMORY_PA_LINK,
        HanPrefs.KEY_PA_ENABLED,
        HanPrefs.KEY_PA_VOICE_ENABLED,
        BydAdbKeeper.PREF_ADB_KEEPALIVE,
        "hanspace_ota_auto_check"
    };

    private static final String[] INT_KEYS = {
        DshGoProviders.PREF_BRIDGE_PORT,
        DshGoProviders.PREF_REALTIME_VAD_SILENCE_MS,
        DshGoProviders.PREF_REALTIME_VAD_ENERGY,
        DshGoProviders.PREF_REALTIME_IDLE_TIMEOUT_SEC,
        DshGoProviders.PREF_CONTINUOUS_DIALOG_SEC
    };

    private static final String[] FLOAT_KEYS = {
        BydEnergyDataSync.PREF_ELEC_PRICE,
        BydEnergyDataSync.PREF_FUEL_PRICE,
        HanPrefs.KEY_BALANCE_ALERT_THRESHOLD
    };

    private static final char[] B64_ENC =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final int[] B64_DEC = new int[128];

    static {
        Arrays.fill(B64_DEC, -1);
        for (int i = 0; i < B64_ENC.length; i++) {
            B64_DEC[B64_ENC[i]] = i;
        }
    }

    public static final class DecryptedVault {
        public final JSONObject payload;
        public final String appVersion;
        public final long updatedAtMs;
        public final String keySummary;
        public final String sha256;
        public final String cipher;

        public DecryptedVault(JSONObject payload, String appVersion, long updatedAtMs,
                              String keySummary, String sha256, String cipher) {
            this.payload = payload;
            this.appVersion = appVersion != null ? appVersion : "";
            this.updatedAtMs = updatedAtMs;
            this.keySummary = keySummary != null ? keySummary : "";
            this.sha256 = sha256 != null ? sha256 : "";
            this.cipher = cipher != null ? cipher : "";
        }
    }

    public static final class VaultResult {
        public final boolean ok;
        public final boolean restored;
        public final String path;
        public final String summary;
        public final String message;

        public VaultResult(boolean ok, boolean restored, String path, String summary, String message) {
            this.ok = ok;
            this.restored = restored;
            this.path = path != null ? path : "";
            this.summary = summary != null ? summary : "";
            this.message = message != null ? message : "";
        }
    }

    public static final class VaultStatus {
        public final boolean hasBackup;
        public final String path;
        public final long updatedAtMs;
        public final String appVersion;
        public final String keySummary;
        public final boolean storageGranted;
        public final boolean shizukuReady;

        public VaultStatus(boolean hasBackup, String path, long updatedAtMs, String appVersion,
                           String keySummary, boolean storageGranted, boolean shizukuReady) {
            this.hasBackup = hasBackup;
            this.path = path != null ? path : "";
            this.updatedAtMs = updatedAtMs;
            this.appVersion = appVersion != null ? appVersion : "";
            this.keySummary = keySummary != null ? keySummary : "";
            this.storageGranted = storageGranted;
            this.shizukuReady = shizukuReady;
        }

        public String formatUpdatedTime() {
            if (updatedAtMs <= 0L) return "尚未备份";
            try {
                return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(updatedAtMs));
            } catch (Throwable ignored) {
                return String.valueOf(updatedAtMs);
            }
        }
    }

    private HanConfigVault() { }

    // ───────────────────────── Public Android Entrypoints ─────────────────────────

    public static boolean hasStoragePermission(Context ctx) {
        if (ctx == null) return false;
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            return ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED
                    && ctx.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static List<File> candidateVaultFiles() {
        List<File> out = new ArrayList<File>();
        try {
            File docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
            if (docs != null) {
                out.add(new File(new File(docs, VAULT_DIR_NAME), VAULT_FILE_NAME));
            }
        } catch (Throwable ignored) { }
        try {
            File ext = Environment.getExternalStorageDirectory();
            if (ext != null) {
                File mirror = new File(new File(ext, VAULT_DIR_NAME), VAULT_FILE_NAME);
                if (out.isEmpty() || !out.get(0).getAbsolutePath().equals(mirror.getAbsolutePath())) {
                    out.add(mirror);
                }
            }
        } catch (Throwable ignored) { }
        if (out.isEmpty()) {
            out.add(new File("/storage/emulated/0/Documents/" + VAULT_DIR_NAME + "/" + VAULT_FILE_NAME));
            out.add(new File("/storage/emulated/0/" + VAULT_DIR_NAME + "/" + VAULT_FILE_NAME));
        }
        return out;
    }

    public static String primaryVaultPath() {
        return candidateVaultFiles().get(0).getAbsolutePath();
    }

    private static final java.util.concurrent.ExecutorService BACKUP_EXEC =
            java.util.concurrent.Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "HanVaultBackup");
                    t.setDaemon(true);
                    return t;
                }
            });

    public static void backupAsync(final Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        BACKUP_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                backupNow(app);
            }
        });
    }

    /**
     * Encrypts and writes current API keys & cockpit configuration to uninstall-proof public paths.
     * Falls back to Shizuku shell write if storage permission is not granted.
     */
    public static synchronized VaultResult backupNow(Context ctx) {
        if (ctx == null) {
            return new VaultResult(false, false, "", "", "Context 不可用");
        }
        SharedPreferences sp = HanPrefs.open(ctx);
        if (sp == null) {
            return new VaultResult(false, false, "", "", "无法读取本地配置");
        }
        try {
            JSONObject payload = exportPrefsToJson(sp);
            String appVer = resolveAppVersion(ctx);
            long now = System.currentTimeMillis();
            String envelope = sealEnvelope(payload, appVer, now);
            String summary = buildKeySummary(payload);

            List<File> targets = candidateVaultFiles();
            String writtenPath = "";
            int okCount = 0;
            for (int i = 0; i < targets.size(); i++) {
                File f = targets.get(i);
                if (writeDirectAtomic(f, envelope)) {
                    if (writtenPath.length() == 0) writtenPath = f.getAbsolutePath();
                    okCount++;
                }
            }

            if (okCount == 0 && BydShizukuBridge.isReady(ctx)) {
                File primary = targets.get(0);
                if (writeViaShizuku(primary.getAbsolutePath(), envelope)) {
                    writtenPath = primary.getAbsolutePath();
                    okCount = 1;
                }
            }

            if (okCount > 0) {
                sp.edit()
                    .putLong(PREF_VAULT_LAST_BACKUP_MS, now)
                    .putBoolean(PREF_VAULT_RESTORE_DONE, true)
                    .apply();
                return new VaultResult(true, false, writtenPath, summary,
                    "已加密备份至本机公共目录（卸载重装不丢失）");
            }
            return new VaultResult(false, false, targets.get(0).getAbsolutePath(), summary,
                "未获得外部存储写入权限（请授予存储权限或启动 Shizuku 后重试）");
        } catch (Throwable t) {
            return new VaultResult(false, false, primaryVaultPath(), "",
                "备份失败：" + t.getMessage());
        }
    }

    /**
     * Automatically restores API keys & preferences on a fresh install after uninstall.
     * Safe to invoke on startup and after granting storage / Shizuku permission.
     */
    public static VaultResult restoreIfNeeded(Context ctx) {
        if (ctx == null) {
            return new VaultResult(false, false, "", "", "Context 不可用");
        }
        SharedPreferences sp = HanPrefs.open(ctx);
        if (sp == null) {
            return new VaultResult(false, false, "", "", "无法读取本地配置");
        }
        if (hasLocalCredentials(sp)) {
            if (!sp.getBoolean(PREF_VAULT_RESTORE_DONE, false)) {
                sp.edit().putBoolean(PREF_VAULT_RESTORE_DONE, true).apply();
            }
            return new VaultResult(true, false, "", "", "本地已存在密钥配置");
        }
        if (sp.getBoolean(PREF_VAULT_RESTORE_DONE, false)) {
            return new VaultResult(true, false, "", "", "已完成初始检测");
        }

        boolean canReadDirect = hasStoragePermission(ctx);
        boolean canReadShizuku = BydShizukuBridge.isReady(ctx);
        VaultResult res = restoreNowInternal(ctx, sp, true);
        if (res.ok && res.restored) {
            sp.edit().putBoolean(PREF_VAULT_RESTORE_DONE, true).apply();
            return res;
        }
        // Only mark done if we actually had read access and confirmed no backup exists.
        if (canReadDirect || canReadShizuku) {
            sp.edit().putBoolean(PREF_VAULT_RESTORE_DONE, true).apply();
        }
        return res;
    }

    /** Explicit user-triggered restore from the newest valid vault file on device. */
    public static VaultResult restoreNow(Context ctx) {
        if (ctx == null) {
            return new VaultResult(false, false, "", "", "Context 不可用");
        }
        SharedPreferences sp = HanPrefs.open(ctx);
        if (sp == null) {
            return new VaultResult(false, false, "", "", "无法读取本地配置");
        }
        return restoreNowInternal(ctx, sp, false);
    }

    private static VaultResult restoreNowInternal(Context ctx, SharedPreferences sp, boolean onlyIfHasData) {
        VaultCandidate best = findNewestVault(ctx);
        if (best == null || best.vault == null) {
            return new VaultResult(false, false, primaryVaultPath(), "",
                hasStoragePermission(ctx) || BydShizukuBridge.isReady(ctx)
                    ? "未在本机公共目录找到配置备份文件"
                    : "尚未获得存储读取权限，请先授权后再恢复");
        }
        if (onlyIfHasData && !hasPayloadCredentialsOrPrefs(best.vault.payload)) {
            return new VaultResult(true, false, best.path, best.vault.keySummary, "备份为空");
        }
        int count = applyJsonToPrefs(sp, best.vault.payload);
        sp.edit()
            .putBoolean(PREF_VAULT_RESTORE_DONE, true)
            .putLong(PREF_VAULT_LAST_BACKUP_MS, best.vault.updatedAtMs)
            .apply();
        return new VaultResult(true, count > 0, best.path, best.vault.keySummary,
            "已自动恢复 " + count + " 项配置（" + best.vault.keySummary + "）");
    }

    public static VaultStatus inspectStatus(Context ctx) {
        boolean storageOk = hasStoragePermission(ctx);
        boolean szOk = BydShizukuBridge.isReady(ctx);
        VaultCandidate best = findNewestVault(ctx);
        if (best != null && best.vault != null) {
            return new VaultStatus(true, best.path, best.vault.updatedAtMs,
                best.vault.appVersion, best.vault.keySummary, storageOk, szOk);
        }
        return new VaultStatus(false, primaryVaultPath(), 0L, "", "", storageOk, szOk);
    }

    public static boolean hasLocalCredentials(SharedPreferences sp) {
        if (sp == null) return false;
        return nonEmpty(sp.getString(DshGoProviders.PREF_API_KEY, ""))
            || nonEmpty(sp.getString(DshGoProviders.PREF_REALTIME_KEY, ""))
            || nonEmpty(sp.getString(DshGoProviders.PREF_REMOTE_TOKEN, ""))
            || nonEmpty(sp.getString("amap_key", ""))
            || nonEmpty(sp.getString(BydSentryTelemetry.PREF_WEBHOOK_URL, ""));
    }

    private static boolean hasPayloadCredentialsOrPrefs(JSONObject payload) {
        if (payload == null || payload.length() == 0) return false;
        JSONObject strObj = payload.optJSONObject("strings");
        if (strObj != null && strObj.length() > 0) return true;
        JSONObject boolObj = payload.optJSONObject("booleans");
        return boolObj != null && boolObj.length() > 0;
    }

    // ───────────────────────── Pure JVM-Testable Serialization & Crypto ─────────────────────────

    public static JSONObject exportPrefsToJson(SharedPreferences sp) throws Exception {
        JSONObject root = new JSONObject();
        JSONObject strings = new JSONObject();
        JSONObject booleans = new JSONObject();
        JSONObject ints = new JSONObject();
        JSONObject floats = new JSONObject();

        for (int i = 0; i < STRING_KEYS.length; i++) {
            String k = STRING_KEYS[i];
            if (sp.contains(k)) {
                String v = sp.getString(k, null);
                if (v != null) strings.put(k, v);
            }
        }
        for (int i = 0; i < BOOLEAN_KEYS.length; i++) {
            String k = BOOLEAN_KEYS[i];
            if (sp.contains(k)) {
                booleans.put(k, sp.getBoolean(k, false));
            }
        }
        for (int i = 0; i < INT_KEYS.length; i++) {
            String k = INT_KEYS[i];
            if (sp.contains(k)) {
                ints.put(k, sp.getInt(k, 0));
            }
        }
        for (int i = 0; i < FLOAT_KEYS.length; i++) {
            String k = FLOAT_KEYS[i];
            if (sp.contains(k)) {
                floats.put(k, (double) sp.getFloat(k, 0f));
            }
        }

        root.put("strings", strings);
        root.put("booleans", booleans);
        root.put("ints", ints);
        root.put("floats", floats);
        return root;
    }

    public static int applyJsonToPrefs(SharedPreferences sp, JSONObject payload) {
        if (sp == null || payload == null) return 0;
        SharedPreferences.Editor ed = sp.edit();
        int count = 0;

        JSONObject strings = payload.optJSONObject("strings");
        if (strings != null) {
            for (int i = 0; i < STRING_KEYS.length; i++) {
                String k = STRING_KEYS[i];
                if (strings.has(k) && !strings.isNull(k)) {
                    ed.putString(k, strings.optString(k, ""));
                    count++;
                }
            }
        }
        JSONObject booleans = payload.optJSONObject("booleans");
        if (booleans != null) {
            for (int i = 0; i < BOOLEAN_KEYS.length; i++) {
                String k = BOOLEAN_KEYS[i];
                if (booleans.has(k) && !booleans.isNull(k)) {
                    ed.putBoolean(k, booleans.optBoolean(k, false));
                    count++;
                }
            }
        }
        JSONObject ints = payload.optJSONObject("ints");
        if (ints != null) {
            for (int i = 0; i < INT_KEYS.length; i++) {
                String k = INT_KEYS[i];
                if (ints.has(k) && !ints.isNull(k)) {
                    ed.putInt(k, ints.optInt(k, 0));
                    count++;
                }
            }
        }
        JSONObject floats = payload.optJSONObject("floats");
        if (floats != null) {
            for (int i = 0; i < FLOAT_KEYS.length; i++) {
                String k = FLOAT_KEYS[i];
                if (floats.has(k) && !floats.isNull(k)) {
                    ed.putFloat(k, (float) floats.optDouble(k, 0.0));
                    count++;
                }
            }
        }
        ed.apply();
        return count;
    }

    public static String buildKeySummary(JSONObject payload) {
        List<String> tags = new ArrayList<String>();
        JSONObject strings = payload != null ? payload.optJSONObject("strings") : null;
        if (strings != null) {
            if (nonEmpty(strings.optString(DshGoProviders.PREF_API_KEY, ""))) {
                tags.add("大模型 Key");
            }
            if (nonEmpty(strings.optString(DshGoProviders.PREF_REALTIME_KEY, ""))) {
                tags.add("实时语音 Key");
            }
            if (nonEmpty(strings.optString("amap_key", ""))) {
                tags.add("高德 Key");
            }
            if (nonEmpty(strings.optString(DshGoProviders.PREF_REMOTE_TOKEN, ""))
                    || nonEmpty(strings.optString(DshGoProviders.PREF_BRIDGE_TOKEN, ""))) {
                tags.add("远程令牌");
            }
            if (nonEmpty(strings.optString(BydSentryTelemetry.PREF_WEBHOOK_URL, ""))) {
                tags.add("哨兵 Webhook");
            }
        }
        if (tags.isEmpty()) return "座舱偏好设置";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < tags.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(tags.get(i));
        }
        return sb.toString();
    }

    /**
     * Seals a configuration JSON payload into an authenticated encrypted JSON envelope.
     */
    public static String sealEnvelope(JSONObject payloadObj, String appVersion, long updatedAtMs) throws Exception {
        byte[] plainBytes = payloadObj.toString().getBytes("UTF-8");
        String shaHex = sha256Hex(plainBytes);
        byte[] encKey = deriveKey("enc");
        String summary = buildKeySummary(payloadObj);

        JSONObject env = new JSONObject();
        env.put("schema", SCHEMA_VERSION);
        env.put("app", VAULT_APP_ID);
        env.put("appVersion", appVersion != null ? appVersion : "");
        env.put("updatedAtMs", updatedAtMs);
        env.put("keySummary", summary);
        env.put("sha256", shaHex);

        SecureRandom rng = new SecureRandom();
        boolean useGcm = Build.VERSION.SDK_INT == 0 || Build.VERSION.SDK_INT >= 19;
        if (useGcm) {
            try {
                byte[] iv = new byte[12];
                rng.nextBytes(iv);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(encKey, "AES"), new GCMParameterSpec(128, iv));
                cipher.updateAAD(VAULT_APP_ID.getBytes("UTF-8"));
                byte[] ct = cipher.doFinal(plainBytes);
                env.put("cipher", CIPHER_GCM);
                env.put("iv", base64Encode(iv));
                env.put("payload", base64Encode(ct));
                return env.toString(2);
            } catch (Throwable ignored) {
                // Fall back to AES-256-CBC + HMAC-SHA256 if GCM provider is unavailable
            }
        }

        byte[] iv = new byte[16];
        rng.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(encKey, "AES"), new IvParameterSpec(iv));
        byte[] ct = cipher.doFinal(plainBytes);
        byte[] mac = computeHmac(deriveKey("mac"), iv, ct);
        env.put("cipher", CIPHER_CBC_HMAC);
        env.put("iv", base64Encode(iv));
        env.put("payload", base64Encode(ct));
        env.put("mac", base64Encode(mac));
        return env.toString(2);
    }

    /**
     * Verifies and decrypts an envelope JSON string. Returns {@code null} on invalid or tampered data.
     */
    public static DecryptedVault openEnvelope(String envelopeJson) {
        if (envelopeJson == null || envelopeJson.trim().length() == 0) return null;
        try {
            JSONObject env = new JSONObject(envelopeJson);
            if (env.optInt("schema", -1) != SCHEMA_VERSION) return null;
            if (!VAULT_APP_ID.equals(env.optString("app", ""))) return null;
            String cipherName = env.optString("cipher", "");
            byte[] iv = base64Decode(env.optString("iv", ""));
            byte[] ct = base64Decode(env.optString("payload", ""));
            if (iv == null || ct == null || ct.length == 0) return null;

            byte[] encKey = deriveKey("enc");
            byte[] plain;
            if (CIPHER_GCM.equals(cipherName)) {
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(encKey, "AES"), new GCMParameterSpec(128, iv));
                cipher.updateAAD(VAULT_APP_ID.getBytes("UTF-8"));
                plain = cipher.doFinal(ct);
            } else if (CIPHER_CBC_HMAC.equals(cipherName)) {
                byte[] gotMac = base64Decode(env.optString("mac", ""));
                byte[] expectedMac = computeHmac(deriveKey("mac"), iv, ct);
                if (gotMac == null || !constantTimeEquals(gotMac, expectedMac)) return null;
                Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(encKey, "AES"), new IvParameterSpec(iv));
                plain = cipher.doFinal(ct);
            } else {
                return null;
            }

            String expectedSha = env.optString("sha256", "");
            String actualSha = sha256Hex(plain);
            if (expectedSha.length() > 0 && !expectedSha.equalsIgnoreCase(actualSha)) return null;

            JSONObject payload = new JSONObject(new String(plain, "UTF-8"));
            return new DecryptedVault(
                payload,
                env.optString("appVersion", ""),
                env.optLong("updatedAtMs", 0L),
                env.optString("keySummary", buildKeySummary(payload)),
                actualSha,
                cipherName
            );
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ───────────────────────── Storage I/O Helpers ─────────────────────────

    private static final class VaultCandidate {
        final String path;
        final DecryptedVault vault;

        VaultCandidate(String path, DecryptedVault vault) {
            this.path = path;
            this.vault = vault;
        }
    }

    private static VaultCandidate findNewestVault(Context ctx) {
        List<File> files = candidateVaultFiles();
        VaultCandidate best = null;
        for (int i = 0; i < files.size(); i++) {
            File f = files.get(i);
            String raw = readDirect(f);
            if (raw == null && BydShizukuBridge.isReady(ctx)) {
                raw = readViaShizuku(f.getAbsolutePath());
            }
            if (raw == null) continue;
            DecryptedVault v = openEnvelope(raw);
            if (v != null && (best == null || v.updatedAtMs > best.vault.updatedAtMs)) {
                best = new VaultCandidate(f.getAbsolutePath(), v);
            }
        }
        return best;
    }

    private static boolean writeDirectAtomic(File target, String content) {
        if (target == null || content == null) return false;
        File dir = target.getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs()) return false;
        File tmp = new File(dir, target.getName() + ".tmp");
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(tmp);
            fos.write(content.getBytes("UTF-8"));
            fos.flush();
            fos.close();
            fos = null;
            if (target.exists()) target.delete();
            if (tmp.renameTo(target)) return true;
            // Fallback direct overwrite if rename across FUSE mount fails
            fos = new FileOutputStream(target);
            fos.write(content.getBytes("UTF-8"));
            fos.flush();
            return true;
        } catch (Throwable ignored) {
            try { if (tmp.exists()) tmp.delete(); } catch (Throwable ignored2) { }
            return false;
        } finally {
            if (fos != null) {
                try { fos.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private static String readDirect(File file) {
        if (file == null || !file.exists() || !file.isFile()) return null;
        if (file.length() <= 0L || file.length() > MAX_VAULT_BYTES) return null;
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(file);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > MAX_VAULT_BYTES) return null;
            }
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (fis != null) {
                try { fis.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private static boolean writeViaShizuku(String absPath, String content) {
        try {
            String dir = new File(absPath).getParent();
            String b64 = base64Encode(content.getBytes("UTF-8"));
            String safePath = shellQuote(absPath);
            String safeDir = shellQuote(dir);
            String cmd = "mkdir -p " + safeDir + " && printf '%s' " + shellQuote(b64)
                    + " | base64 -d > " + safePath;
            BydShizukuBridge.ShellResult r = BydShizukuBridge.execShell(cmd);
            return r.exitCode == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String readViaShizuku(String absPath) {
        try {
            String safePath = shellQuote(absPath);
            BydShizukuBridge.ShellResult r = BydShizukuBridge.execShell("[ -f " + safePath + " ] && cat " + safePath);
            if (r.exitCode == 0 && r.output != null && r.output.trim().startsWith("{")) {
                return r.output;
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String shellQuote(String s) {
        return "'" + (s == null ? "" : s.replace("'", "'\\''")) + "'";
    }

    private static String resolveAppVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (pi != null && pi.versionName != null) return pi.versionName;
        } catch (Throwable ignored) { }
        return "";
    }

    // ───────────────────────── Crypto & Base64 Primitives ─────────────────────────

    private static byte[] deriveKey(String purpose) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(KEY_DERIVE_SALT.getBytes("UTF-8"));
        md.update((byte) ':');
        md.update(purpose.getBytes("UTF-8"));
        return md.digest();
    }

    private static byte[] computeHmac(byte[] key, byte[] iv, byte[] ct) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        mac.update(VAULT_APP_ID.getBytes("UTF-8"));
        mac.update(iv);
        mac.update(ct);
        return mac.doFinal();
    }

    private static boolean constantTimeEquals(byte[] a, byte[] b) {
        if (a == null || b == null || a.length != b.length) return false;
        int diff = 0;
        for (int i = 0; i < a.length; i++) diff |= (a[i] ^ b[i]);
        return diff == 0;
    }

    public static String sha256Hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (int i = 0; i < digest.length; i++) {
            int v = digest[i] & 0xFF;
            if (v < 16) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }

    public static String base64Encode(byte[] data) {
        if (data == null || data.length == 0) return "";
        StringBuilder out = new StringBuilder(((data.length + 2) / 3) * 4);
        int i = 0;
        while (i < data.length) {
            int b0 = data[i++] & 0xFF;
            int has1 = i < data.length ? 1 : 0;
            int b1 = has1 == 1 ? (data[i++] & 0xFF) : 0;
            int has2 = i < data.length ? 1 : 0;
            int b2 = has2 == 1 ? (data[i++] & 0xFF) : 0;
            out.append(B64_ENC[b0 >>> 2]);
            out.append(B64_ENC[((b0 & 0x03) << 4) | (b1 >>> 4)]);
            out.append(has1 == 1 ? B64_ENC[((b1 & 0x0F) << 2) | (b2 >>> 6)] : '=');
            out.append(has2 == 1 ? B64_ENC[b2 & 0x3F] : '=');
        }
        return out.toString();
    }

    public static byte[] base64Decode(String s) {
        if (s == null || s.length() == 0) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream((s.length() * 3) / 4);
        int buf = 0;
        int bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '=' || c == '\n' || c == '\r' || c == ' ' || c == '\t') continue;
            if (c >= 128 || B64_DEC[c] < 0) return null;
            buf = (buf << 6) | B64_DEC[c];
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((buf >>> bits) & 0xFF);
            }
        }
        return out.toByteArray();
    }

    private static boolean nonEmpty(String s) {
        return s != null && s.trim().length() > 0;
    }
}
