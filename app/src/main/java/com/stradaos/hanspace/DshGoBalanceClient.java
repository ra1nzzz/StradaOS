package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/**
 * L1 Multi-provider API balance query & low-balance alert guard (Wave 9 Module E).
 *
 * Supports official balance endpoints for DeepSeek, StepFun (StepAudio 3 Realtime),
 * SiliconFlow, and Moonshot (Kimi), plus universal HTTP 402 / insufficient-balance
 * interception and 24-hour anti-spam cooldown with ¥1.00 / 402 redline escalation.
 *
 * Layer contract: L1 — depends ONLY on HanPrefs, DshGoProviders, and Net.
 * Pure Java 8 / minSdk 16 compatible. Never logs or stores plaintext API keys.
 */
public final class DshGoBalanceClient {

    public static final String STATUS_OK = "OK";
    public static final String STATUS_LOW = "LOW";
    public static final String STATUS_EXHAUSTED = "EXHAUSTED";
    public static final String STATUS_UNSUPPORTED = "UNSUPPORTED";
    public static final String STATUS_UNCONFIGURED = "UNCONFIGURED";
    public static final String STATUS_ERROR = "ERROR";

    public static final float DEFAULT_ALERT_THRESHOLD = 5.0f;
    public static final double CRITICAL_REDLINE_BALANCE = 1.0;
    public static final long STARTUP_CACHE_TTL_MS = 6L * 3600_000L;
    public static final long POST_VOICE_CACHE_TTL_MS = 30L * 60_000L;
    public static final long ALERT_COOLDOWN_MS = 24L * 3600_000L;
    public static final long CRITICAL_BURST_COOLDOWN_MS = 15L * 60_000L;
    private static final int HTTP_TIMEOUT_MS = 6500;
    private static final int MAX_RESP_BYTES = 131072;
    private static final Pattern HTTP_402_PATTERN = Pattern.compile(
            "(?:\\bhttp(?:/\\d(?:\\.\\d)?)?\\s+402\\b|\\b(?:status|code)[\"']?\\s*[:=]\\s*402\\b|^402\\b)");

    public static final class AccountBalance {
        public final String channel;       // "text" | "realtime"
        public final String providerId;
        public final String providerLabel;
        public final String status;        // OK | LOW | EXHAUSTED | UNSUPPORTED | UNCONFIGURED | ERROR
        public final String currency;      // CNY | USD
        public final double totalBalance;  // Double.NaN if unavailable
        public final double cashBalance;   // Double.NaN if unavailable
        public final double voucherBalance;// Double.NaN if unavailable
        public final boolean available;
        public final long checkedAtMs;
        public final String errorMessage;

        public AccountBalance(String channel, String providerId, String providerLabel,
                              String status, String currency,
                              double totalBalance, double cashBalance, double voucherBalance,
                              boolean available, long checkedAtMs, String errorMessage) {
            this.channel = safe(channel);
            this.providerId = safe(providerId);
            this.providerLabel = safe(providerLabel);
            this.status = safe(status).length() > 0 ? status : STATUS_ERROR;
            this.currency = safe(currency).length() > 0 ? currency : "CNY";
            this.totalBalance = totalBalance;
            this.cashBalance = cashBalance;
            this.voucherBalance = voucherBalance;
            this.available = available;
            this.checkedAtMs = checkedAtMs;
            this.errorMessage = DshGoProviders.scrubSecrets(safe(errorMessage));
        }

        public boolean hasNumericBalance() {
            return !Double.isNaN(totalBalance) && !Double.isInfinite(totalBalance);
        }

        public boolean isAlertState(float threshold) {
            if (STATUS_EXHAUSTED.equals(status)) return true;
            if (!hasNumericBalance()) return false;
            return threshold > 0f && totalBalance <= threshold;
        }

        public String currencySymbol() {
            return "USD".equalsIgnoreCase(currency) ? "$" : "¥";
        }

        public String formatCompact() {
            if (STATUS_UNCONFIGURED.equals(status)) return providerLabel + "：未配置";
            if (STATUS_UNSUPPORTED.equals(status)) return providerLabel + "：渠道暂不支持在线查询";
            if (STATUS_EXHAUSTED.equals(status)) return providerLabel + "：余额耗尽（402）";
            if (STATUS_ERROR.equals(status)) {
                return providerLabel + "：查询失败" + (errorMessage.length() > 0 ? "（" + errorMessage + "）" : "");
            }
            if (!hasNumericBalance()) return providerLabel + "：暂无读数";
            StringBuilder sb = new StringBuilder();
            sb.append(providerLabel).append("：").append(currencySymbol())
              .append(String.format(Locale.US, "%.2f", totalBalance));
            if (!Double.isNaN(cashBalance) || !Double.isNaN(voucherBalance)) {
                sb.append("（");
                boolean added = false;
                if (!Double.isNaN(cashBalance)) {
                    sb.append("现金 ").append(currencySymbol()).append(String.format(Locale.US, "%.2f", cashBalance));
                    added = true;
                }
                if (!Double.isNaN(voucherBalance)) {
                    if (added) sb.append(" / ");
                    sb.append("赠金 ").append(currencySymbol()).append(String.format(Locale.US, "%.2f", voucherBalance));
                }
                sb.append("）");
            }
            return sb.toString();
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            put(o, "channel", channel);
            put(o, "provider_id", providerId);
            put(o, "provider_label", providerLabel);
            put(o, "status", status);
            put(o, "currency", currency);
            if (hasNumericBalance()) put(o, "total_balance", totalBalance);
            if (!Double.isNaN(cashBalance) && !Double.isInfinite(cashBalance)) put(o, "cash_balance", cashBalance);
            if (!Double.isNaN(voucherBalance) && !Double.isInfinite(voucherBalance)) put(o, "voucher_balance", voucherBalance);
            put(o, "available", available);
            put(o, "checked_at_ms", checkedAtMs);
            if (errorMessage.length() > 0) put(o, "error_message", errorMessage);
            return o;
        }

        public static AccountBalance fromJson(JSONObject o) {
            if (o == null) return null;
            return new AccountBalance(
                    o.optString("channel", ""),
                    o.optString("provider_id", ""),
                    o.optString("provider_label", ""),
                    o.optString("status", STATUS_ERROR),
                    o.optString("currency", "CNY"),
                    o.has("total_balance") ? o.optDouble("total_balance", Double.NaN) : Double.NaN,
                    o.has("cash_balance") ? o.optDouble("cash_balance", Double.NaN) : Double.NaN,
                    o.has("voucher_balance") ? o.optDouble("voucher_balance", Double.NaN) : Double.NaN,
                    o.optBoolean("available", false),
                    o.optLong("checked_at_ms", 0L),
                    o.optString("error_message", ""));
        }
    }

    public static final class BalanceSnapshot {
        public final AccountBalance textAccount;
        public final AccountBalance realtimeAccount;
        public final long checkedAtMs;

        public BalanceSnapshot(AccountBalance textAccount, AccountBalance realtimeAccount, long checkedAtMs) {
            this.textAccount = textAccount;
            this.realtimeAccount = realtimeAccount;
            this.checkedAtMs = checkedAtMs;
        }

        public AccountBalance findMostUrgentAlert(float threshold) {
            boolean rtAlert = realtimeAccount != null && realtimeAccount.isAlertState(threshold);
            boolean txAlert = textAccount != null && textAccount.isAlertState(threshold);
            if (!rtAlert && !txAlert) return null;
            if (rtAlert && !txAlert) return realtimeAccount;
            if (txAlert && !rtAlert) return textAccount;
            if (STATUS_EXHAUSTED.equals(realtimeAccount.status)) return realtimeAccount;
            if (STATUS_EXHAUSTED.equals(textAccount.status)) return textAccount;
            double rb = realtimeAccount.hasNumericBalance() ? realtimeAccount.totalBalance : Double.MAX_VALUE;
            double tb = textAccount.hasNumericBalance() ? textAccount.totalBalance : Double.MAX_VALUE;
            return rb <= tb ? realtimeAccount : textAccount;
        }

        public String formatVoiceSummary() {
            StringBuilder sb = new StringBuilder();
            if (realtimeAccount != null && !STATUS_UNCONFIGURED.equals(realtimeAccount.status)) {
                sb.append(realtimeAccount.formatCompact());
            }
            if (textAccount != null && !STATUS_UNCONFIGURED.equals(textAccount.status)) {
                if (sb.length() > 0) sb.append("；");
                sb.append(textAccount.formatCompact());
            }
            if (sb.length() == 0) {
                return "当前尚未配置支持在线查余额的云端或实时语音 API 密钥。";
            }
            return "API 账户余额：" + sb.toString() + "。";
        }

        public String formatBannerText(float threshold) {
            AccountBalance urgent = findMostUrgentAlert(threshold);
            if (urgent == null) return "";
            if (STATUS_EXHAUSTED.equals(urgent.status)) {
                return urgent.providerLabel + " 余额已耗尽（402），请及时充值";
            }
            return urgent.providerLabel + " 余额告急：" + urgent.currencySymbol()
                    + String.format(Locale.US, "%.2f", urgent.totalBalance);
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            put(o, "checked_at_ms", checkedAtMs);
            if (textAccount != null) put(o, "text", textAccount.toJson());
            if (realtimeAccount != null) put(o, "realtime", realtimeAccount.toJson());
            return o;
        }

        public static BalanceSnapshot fromJson(String raw) {
            if (raw == null || raw.trim().length() == 0) return null;
            try {
                JSONObject o = new JSONObject(raw);
                AccountBalance tx = AccountBalance.fromJson(o.optJSONObject("text"));
                AccountBalance rt = AccountBalance.fromJson(o.optJSONObject("realtime"));
                long ts = o.optLong("checked_at_ms", 0L);
                return new BalanceSnapshot(tx, rt, ts);
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    public interface BalanceListener {
        void onBalanceUpdated(BalanceSnapshot snapshot);
        void onBalanceAlert(AccountBalance urgent, String voicePrompt, boolean critical);
    }

    private static final CopyOnWriteArrayList<BalanceListener> LISTENERS =
            new CopyOnWriteArrayList<BalanceListener>();

    private DshGoBalanceClient() { }

    public static void addListener(BalanceListener l) {
        if (l != null) LISTENERS.addIfAbsent(l);
    }

    public static void removeListener(BalanceListener l) {
        if (l != null) LISTENERS.remove(l);
    }

    // ───────────────────────── Pure JVM-Testable Parsers & Policy ─────────────────────────

    /** Detects HTTP 402 or provider-specific insufficient balance / quota errors across all vendors. */
    public static boolean isBalanceExhaustedError(int httpCode, String rawMessage) {
        if (httpCode == 402) return true;
        if (rawMessage == null || rawMessage.trim().length() == 0) return false;
        String low = rawMessage.toLowerCase(Locale.US);
        return HTTP_402_PATTERN.matcher(low).find()
                || low.contains("insufficient_credit")
                || low.contains("insufficient_balance")
                || low.contains("insufficient_quota")
                || low.contains("insufficient balance")
                || low.contains("exceeded your current quota")
                || low.contains("arrearage")
                || rawMessage.contains("余额不足")
                || rawMessage.contains("欠费");
    }

    /**
     * Pure anti-spam alert policy:
     * - 402 exhausted or balance <= ¥1.00 redline escalates with 15-min burst guard.
     * - Otherwise balance <= threshold fires at most once per 24 hours (threshold <= 0 disables).
     */
    public static boolean shouldEmitAlert(double balance, boolean exhausted, float threshold,
                                          long lastAlertMs, long nowMs) {
        long elapsed = (lastAlertMs > 0L && nowMs >= lastAlertMs) ? (nowMs - lastAlertMs) : Long.MAX_VALUE;
        if (exhausted) {
            return elapsed >= CRITICAL_BURST_COOLDOWN_MS;
        }
        if (Double.isNaN(balance) || Double.isInfinite(balance)) return false;
        if (balance <= CRITICAL_REDLINE_BALANCE && threshold > 0f) {
            return elapsed >= CRITICAL_BURST_COOLDOWN_MS;
        }
        if (threshold <= 0f || balance > threshold) return false;
        return elapsed >= ALERT_COOLDOWN_MS;
    }

    /** Parses DeepSeek GET https://api.deepseek.com/user/balance JSON. */
    public static AccountBalance parseDeepSeekBalance(String json, String channel, float threshold, long nowMs) {
        if (json == null || json.trim().length() == 0) {
            return errorBalance(channel, "deepseek", "DeepSeek", "返回为空", nowMs);
        }
        try {
            JSONObject root = new JSONObject(json);
            boolean avail = root.optBoolean("is_available", true);
            JSONArray infos = root.optJSONArray("balance_infos");
            JSONObject chosen = null;
            if (infos != null) {
                for (int i = 0; i < infos.length(); i++) {
                    JSONObject item = infos.optJSONObject(i);
                    if (item == null) continue;
                    if (chosen == null || "CNY".equalsIgnoreCase(item.optString("currency", ""))) {
                        chosen = item;
                    }
                }
            }
            if (chosen == null) {
                return errorBalance(channel, "deepseek", "DeepSeek", "缺少 balance_infos 字段", nowMs);
            }
            String currency = chosen.optString("currency", "CNY");
            double total = parseDoubleLoose(chosen, "total_balance");
            double cash = parseDoubleLoose(chosen, "topped_up_balance");
            double grant = parseDoubleLoose(chosen, "granted_balance");
            if (Double.isNaN(total) && (!Double.isNaN(cash) || !Double.isNaN(grant))) {
                total = (Double.isNaN(cash) ? 0.0 : cash) + (Double.isNaN(grant) ? 0.0 : grant);
            }
            String st = computeStatus(avail, total, threshold);
            return new AccountBalance(channel, "deepseek", "DeepSeek", st, currency,
                    total, cash, grant, avail, nowMs, "");
        } catch (Throwable t) {
            return errorBalance(channel, "deepseek", "DeepSeek", "JSON 解析失败", nowMs);
        }
    }

    /** Parses StepFun GET https://api.stepfun.com/v1/accounts JSON. */
    public static AccountBalance parseStepFunBalance(String json, String channel, float threshold, long nowMs) {
        if (json == null || json.trim().length() == 0) {
            return errorBalance(channel, "stepfun", "阶跃星辰 StepAudio 3", "返回为空", nowMs);
        }
        try {
            JSONObject root = new JSONObject(json);
            JSONObject target = root;
            if (root.has("data") && root.optJSONObject("data") != null) {
                target = root.optJSONObject("data");
            } else if (root.has("accounts") && root.optJSONArray("accounts") != null
                    && root.optJSONArray("accounts").length() > 0) {
                JSONObject first = root.optJSONArray("accounts").optJSONObject(0);
                if (first != null) target = first;
            } else if (root.has("data") && root.optJSONArray("data") != null
                    && root.optJSONArray("data").length() > 0) {
                JSONObject first = root.optJSONArray("data").optJSONObject(0);
                if (first != null) target = first;
            }
            double cash = parseDoubleLoose(target, "total_cash_balance");
            if (Double.isNaN(cash)) cash = parseDoubleLoose(target, "cash_balance");
            double voucher = parseDoubleLoose(target, "total_voucher_balance");
            if (Double.isNaN(voucher)) voucher = parseDoubleLoose(target, "voucher_balance");
            double total = parseDoubleLoose(target, "balance");
            if (Double.isNaN(total)) total = parseDoubleLoose(target, "total_balance");
            if (Double.isNaN(total) && (!Double.isNaN(cash) || !Double.isNaN(voucher))) {
                total = (Double.isNaN(cash) ? 0.0 : cash) + (Double.isNaN(voucher) ? 0.0 : voucher);
            }
            if (Double.isNaN(total)) {
                return errorBalance(channel, "stepfun", "阶跃星辰 StepAudio 3", "未找到余额字段", nowMs);
            }
            String currency = target.optString("currency", "CNY");
            boolean avail = total > 0.0;
            String st = computeStatus(avail, total, threshold);
            return new AccountBalance(channel, "stepfun", "阶跃星辰 StepAudio 3", st, currency,
                    total, cash, voucher, avail, nowMs, "");
        } catch (Throwable t) {
            return errorBalance(channel, "stepfun", "阶跃星辰 StepAudio 3", "JSON 解析失败", nowMs);
        }
    }

    /** Parses SiliconFlow GET https://api.siliconflow.cn/v1/user/info JSON. */
    public static AccountBalance parseSiliconFlowBalance(String json, String channel, float threshold, long nowMs) {
        if (json == null || json.trim().length() == 0) {
            return errorBalance(channel, "siliconflow", "硅基流动", "返回为空", nowMs);
        }
        try {
            JSONObject root = new JSONObject(json);
            JSONObject data = root.optJSONObject("data");
            if (data == null) data = root;
            double total = parseDoubleLoose(data, "totalBalance");
            double gift = parseDoubleLoose(data, "balance");
            double charge = parseDoubleLoose(data, "chargeBalance");
            if (Double.isNaN(total)) total = gift;
            if (Double.isNaN(total)) {
                return errorBalance(channel, "siliconflow", "硅基流动", "缺少 totalBalance 字段", nowMs);
            }
            boolean avail = total > 0.0;
            String st = computeStatus(avail, total, threshold);
            return new AccountBalance(channel, "siliconflow", "硅基流动", st, "CNY",
                    total, charge, gift, avail, nowMs, "");
        } catch (Throwable t) {
            return errorBalance(channel, "siliconflow", "硅基流动", "JSON 解析失败", nowMs);
        }
    }

    /** Parses Moonshot (Kimi) GET https://api.moonshot.cn/v1/users/me/balance JSON. */
    public static AccountBalance parseMoonshotBalance(String json, String channel, float threshold, long nowMs) {
        if (json == null || json.trim().length() == 0) {
            return errorBalance(channel, "moonshot", "Kimi (Moonshot)", "返回为空", nowMs);
        }
        try {
            JSONObject root = new JSONObject(json);
            JSONObject data = root.optJSONObject("data");
            if (data == null) data = root;
            double total = parseDoubleLoose(data, "available_balance");
            double cash = parseDoubleLoose(data, "cash_balance");
            double voucher = parseDoubleLoose(data, "voucher_balance");
            if (Double.isNaN(total) && (!Double.isNaN(cash) || !Double.isNaN(voucher))) {
                total = (Double.isNaN(cash) ? 0.0 : cash) + (Double.isNaN(voucher) ? 0.0 : voucher);
            }
            if (Double.isNaN(total)) {
                return errorBalance(channel, "moonshot", "Kimi (Moonshot)", "缺少 available_balance 字段", nowMs);
            }
            boolean avail = total > 0.0;
            String st = computeStatus(avail, total, threshold);
            return new AccountBalance(channel, "moonshot", "Kimi (Moonshot)", st, "CNY",
                    total, cash, voucher, avail, nowMs, "");
        } catch (Throwable t) {
            return errorBalance(channel, "moonshot", "Kimi (Moonshot)", "JSON 解析失败", nowMs);
        }
    }

    /** Strictly validates that {@code url}'s parsed host matches one of the allowed official domain suffixes. */
    public static boolean matchesOfficialHost(String url, String... allowedSuffixes) {
        if (url == null || url.trim().length() == 0 || allowedSuffixes == null) return false;
        try {
            URI u = URI.create(url.trim());
            String host = u.getHost();
            if (host == null || host.length() == 0) return false;
            String h = host.toLowerCase(Locale.US);
            for (int i = 0; i < allowedSuffixes.length; i++) {
                String suf = allowedSuffixes[i];
                if (suf == null || suf.length() == 0) continue;
                String s = suf.toLowerCase(Locale.US);
                if (h.equals(s) || h.endsWith("." + s)) return true;
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Resolves official StepFun accounts endpoint (auto-switches .com vs .ai from realtime WS URL). */
    public static String resolveStepFunBalanceUrl(String wsOrBaseUrl) {
        if (matchesOfficialHost(wsOrBaseUrl, "stepfun.ai")) {
            return "https://api.stepfun.ai/v1/accounts";
        }
        return "https://api.stepfun.com/v1/accounts";
    }

    // ───────────────────────── Preferences & Cache Helpers ─────────────────────────

    public static float getAlertThreshold(Context ctx) {
        SharedPreferences sp = HanPrefs.open(ctx);
        if (sp == null) return DEFAULT_ALERT_THRESHOLD;
        return Math.max(0f, sp.getFloat(HanPrefs.KEY_BALANCE_ALERT_THRESHOLD, DEFAULT_ALERT_THRESHOLD));
    }

    public static void setAlertThreshold(Context ctx, float threshold) {
        SharedPreferences.Editor ed = HanPrefs.edit(ctx);
        if (ed != null) ed.putFloat(HanPrefs.KEY_BALANCE_ALERT_THRESHOLD, Math.max(0f, threshold)).apply();
    }

    /** Recomputes cached balance statuses under the current alert threshold and notifies listeners. */
    public static void notifyThresholdChanged(Context ctx) {
        if (ctx == null) return;
        BalanceSnapshot cached = loadCached(ctx);
        if (cached == null) return;
        float threshold = getAlertThreshold(ctx);
        AccountBalance tx = recomputeStatusForThreshold(cached.textAccount, threshold);
        AccountBalance rt = recomputeStatusForThreshold(cached.realtimeAccount, threshold);
        BalanceSnapshot updated = new BalanceSnapshot(tx, rt, cached.checkedAtMs);
        saveCached(ctx, updated);
        notifyUpdated(updated);
    }

    /** Clears cached balance readings (e.g. when API provider or key changes). */
    public static void clearCache(Context ctx) {
        if (ctx == null) return;
        SharedPreferences.Editor ed = HanPrefs.edit(ctx);
        if (ed != null) {
            ed.remove(HanPrefs.KEY_BALANCE_CACHE_JSON).apply();
        }
        notifyUpdated(new BalanceSnapshot(null, null, 0L));
    }

    private static AccountBalance recomputeStatusForThreshold(AccountBalance b, float threshold) {
        if (b == null) return null;
        if (!STATUS_OK.equals(b.status) && !STATUS_LOW.equals(b.status)) return b;
        if (!b.hasNumericBalance()) return b;
        String st = computeStatus(b.available, b.totalBalance, threshold);
        if (st.equals(b.status)) return b;
        return new AccountBalance(b.channel, b.providerId, b.providerLabel, st, b.currency,
                b.totalBalance, b.cashBalance, b.voucherBalance, b.available, b.checkedAtMs, b.errorMessage);
    }

    public static boolean isVoiceAlertEnabled(Context ctx) {
        SharedPreferences sp = HanPrefs.open(ctx);
        return sp == null || sp.getBoolean(HanPrefs.KEY_BALANCE_ALERT_VOICE, true);
    }

    public static void setVoiceAlertEnabled(Context ctx, boolean enabled) {
        SharedPreferences.Editor ed = HanPrefs.edit(ctx);
        if (ed != null) ed.putBoolean(HanPrefs.KEY_BALANCE_ALERT_VOICE, enabled).apply();
    }

    public static boolean isWebhookAlertEnabled(Context ctx) {
        SharedPreferences sp = HanPrefs.open(ctx);
        return sp == null || sp.getBoolean(HanPrefs.KEY_BALANCE_ALERT_WEBHOOK, true);
    }

    public static void setWebhookAlertEnabled(Context ctx, boolean enabled) {
        SharedPreferences.Editor ed = HanPrefs.edit(ctx);
        if (ed != null) ed.putBoolean(HanPrefs.KEY_BALANCE_ALERT_WEBHOOK, enabled).apply();
    }

    public static BalanceSnapshot loadCached(Context ctx) {
        SharedPreferences sp = HanPrefs.open(ctx);
        if (sp == null) return null;
        return BalanceSnapshot.fromJson(sp.getString(HanPrefs.KEY_BALANCE_CACHE_JSON, ""));
    }

    public static void saveCached(Context ctx, BalanceSnapshot snap) {
        SharedPreferences.Editor ed = HanPrefs.edit(ctx);
        if (ed == null || snap == null) return;
        ed.putString(HanPrefs.KEY_BALANCE_CACHE_JSON, snap.toJson().toString()).apply();
    }

    // ───────────────────────── Live Query & 402 Capture ─────────────────────────

    /**
     * Queries balances for configured text LLM and StepAudio 3 Realtime channels.
     * Respects {@code maxCacheAgeMs} unless {@code force == true}. Safe to call off main thread.
     */
    public static BalanceSnapshot refreshAll(Context ctx, boolean force, long maxCacheAgeMs) {
        long now = System.currentTimeMillis();
        BalanceSnapshot prev = ctx != null ? loadCached(ctx) : null;
        if (!force && prev != null && maxCacheAgeMs > 0L && prev.checkedAtMs > 0L) {
            long age = now - prev.checkedAtMs;
            if (age >= 0L && age < maxCacheAgeMs) {
                return prev;
            }
        }
        DshGoProviders.Config cfg = ctx != null ? DshGoProviders.loadConfig(ctx) : new DshGoProviders.Config();
        float threshold = getAlertThreshold(ctx);

        AccountBalance liveText = queryTextAccount(cfg, threshold, now);
        AccountBalance liveRt = queryRealtimeAccount(cfg, threshold, now);

        AccountBalance cachedText = preservePriorOnError(liveText, prev != null ? prev.textAccount : null);
        AccountBalance cachedRt = preservePriorOnError(liveRt, prev != null ? prev.realtimeAccount : null);

        boolean anyConfiguredLive = (!STATUS_UNCONFIGURED.equals(liveText.status) && !STATUS_UNSUPPORTED.equals(liveText.status))
                || (!STATUS_UNCONFIGURED.equals(liveRt.status) && !STATUS_UNSUPPORTED.equals(liveRt.status));
        boolean allConfiguredErrored = anyConfiguredLive
                && (STATUS_ERROR.equals(liveText.status) || STATUS_UNCONFIGURED.equals(liveText.status) || STATUS_UNSUPPORTED.equals(liveText.status))
                && (STATUS_ERROR.equals(liveRt.status) || STATUS_UNCONFIGURED.equals(liveRt.status) || STATUS_UNSUPPORTED.equals(liveRt.status));

        long cacheTs = allConfiguredErrored ? (prev != null ? prev.checkedAtMs : 0L) : now;
        BalanceSnapshot toCache = new BalanceSnapshot(cachedText, cachedRt, cacheTs);
        BalanceSnapshot toReturn = force ? new BalanceSnapshot(liveText, liveRt, now) : toCache;

        if (ctx != null) {
            saveCached(ctx, toCache);
        }
        notifyUpdated(toReturn);
        evaluateAndEmitAlert(ctx, toCache, threshold, now);
        return toReturn;
    }

    private static AccountBalance preservePriorOnError(AccountBalance fresh, AccountBalance prior) {
        if (fresh == null || !STATUS_ERROR.equals(fresh.status) || prior == null) return fresh;
        if (!STATUS_ERROR.equals(prior.status) && !STATUS_UNCONFIGURED.equals(prior.status)
                && (prior.hasNumericBalance() || STATUS_EXHAUSTED.equals(prior.status))) {
            return prior;
        }
        return fresh;
    }

    /** Immediately marks a channel EXHAUSTED when HTTP 402 / insufficient_credit occurs during live traffic. */
    public static BalanceSnapshot recordChannelExhausted(Context ctx, String channel, String providerLabel, String reason) {
        long now = System.currentTimeMillis();
        float threshold = getAlertThreshold(ctx);
        BalanceSnapshot prev = loadCached(ctx);
        String label = safe(providerLabel).length() > 0 ? providerLabel
                : ("realtime".equals(channel) ? "阶跃星辰 StepAudio 3" : "云端大模型");
        AccountBalance exhausted = new AccountBalance(
                channel, "realtime".equals(channel) ? "stepfun" : "text", label,
                STATUS_EXHAUSTED, "CNY", 0.0, Double.NaN, Double.NaN, false, now, reason);
        AccountBalance tx = "realtime".equals(channel)
                ? (prev != null ? prev.textAccount : null) : exhausted;
        AccountBalance rt = "realtime".equals(channel)
                ? exhausted : (prev != null ? prev.realtimeAccount : null);
        long snapTs = (prev != null && prev.checkedAtMs > 0L) ? prev.checkedAtMs : now;
        BalanceSnapshot snap = new BalanceSnapshot(tx, rt, snapTs);
        if (ctx != null) saveCached(ctx, snap);
        notifyUpdated(snap);
        evaluateAndEmitAlert(ctx, snap, threshold, now);
        return snap;
    }

    /** Background non-blocking refresh helper for startup (6h TTL) or post-call (30m TTL). */
    public static void refreshAsync(final Context ctx, final boolean force, final long maxCacheAgeMs) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    refreshAll(app, force, maxCacheAgeMs);
                } catch (Throwable ignored) { }
            }
        }, "dshgo-balance");
        t.setDaemon(true);
        t.start();
    }

    private static AccountBalance queryTextAccount(DshGoProviders.Config cfg, float threshold, long now) {
        if (cfg == null || !cfg.hasApiKey()) {
            return new AccountBalance("text", cfg != null ? cfg.providerId : "",
                    cfg != null ? cfg.displayName() : "文本大模型",
                    STATUS_UNCONFIGURED, "CNY", Double.NaN, Double.NaN, Double.NaN, false, now, "");
        }
        String pid = safe(cfg.providerId).toLowerCase(Locale.US);
        String base = safe(cfg.resolvedBaseUrl());
        String url;
        String kind;
        if (matchesOfficialHost(base, "deepseek.com")) {
            url = "https://api.deepseek.com/user/balance";
            kind = "deepseek";
        } else if (matchesOfficialHost(base, "stepfun.com", "stepfun.ai")) {
            url = resolveStepFunBalanceUrl(base);
            kind = "stepfun";
        } else if (matchesOfficialHost(base, "siliconflow.cn", "siliconflow.com")) {
            url = "https://api.siliconflow.cn/v1/user/info";
            kind = "siliconflow";
        } else if (matchesOfficialHost(base, "moonshot.cn", "moonshot.ai")) {
            url = "https://api.moonshot.cn/v1/users/me/balance";
            kind = "moonshot";
        } else {
            return new AccountBalance("text", pid, cfg.displayName(), STATUS_UNSUPPORTED,
                    "CNY", Double.NaN, Double.NaN, Double.NaN, true, now, "");
        }
        return fetchAndParse(url, cfg.apiKey, kind, "text", cfg.displayName(), threshold, now);
    }

    private static AccountBalance queryRealtimeAccount(DshGoProviders.Config cfg, float threshold, long now) {
        if (cfg == null || !DshGoProviders.nonEmpty(cfg.realtimeApiKey)) {
            return new AccountBalance("realtime", "stepfun", "阶跃星辰 StepAudio 3",
                    STATUS_UNCONFIGURED, "CNY", Double.NaN, Double.NaN, Double.NaN, false, now, "");
        }
        String ws = safe(cfg.realtimeWsUrl);
        if (ws.length() > 0 && !matchesOfficialHost(ws, "stepfun.com", "stepfun.ai")) {
            return new AccountBalance("realtime", "custom_rt", "自定义实时语音",
                    STATUS_UNSUPPORTED, "CNY", Double.NaN, Double.NaN, Double.NaN, true, now, "");
        }
        String url = resolveStepFunBalanceUrl(ws);
        return fetchAndParse(url, cfg.realtimeApiKey, "stepfun", "realtime", "阶跃星辰 StepAudio 3", threshold, now);
    }

    private static AccountBalance fetchAndParse(String url, String apiKey, String kind,
                                                String channel, String label, float threshold, long now) {
        HttpURLConnection conn = null;
        try {
            conn = Net.open(url, HTTP_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            int code = conn.getResponseCode();
            InputStream in = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String body = readAll(in);
            if (isBalanceExhaustedError(code, body)) {
                return new AccountBalance(channel, kind, label, STATUS_EXHAUSTED, "CNY",
                        0.0, Double.NaN, Double.NaN, false, now, "HTTP " + code);
            }
            if (code < 200 || code >= 300) {
                return errorBalance(channel, kind, label, "HTTP " + code, now);
            }
            if ("deepseek".equals(kind)) return parseDeepSeekBalance(body, channel, threshold, now);
            if ("stepfun".equals(kind)) return parseStepFunBalance(body, channel, threshold, now);
            if ("siliconflow".equals(kind)) return parseSiliconFlowBalance(body, channel, threshold, now);
            return parseMoonshotBalance(body, channel, threshold, now);
        } catch (Throwable t) {
            return errorBalance(channel, kind, label, DshGoProviders.scrubSecrets(String.valueOf(t.getMessage())), now);
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) { }
            }
        }
    }

    private static void evaluateAndEmitAlert(Context ctx, BalanceSnapshot snap, float threshold, long now) {
        if (snap == null) return;
        AccountBalance first = snap.findMostUrgentAlert(threshold);
        if (first == null) return;
        AccountBalance second = null;
        if (first == snap.realtimeAccount && snap.textAccount != null && snap.textAccount.isAlertState(threshold)) {
            second = snap.textAccount;
        } else if (first == snap.textAccount && snap.realtimeAccount != null && snap.realtimeAccount.isAlertState(threshold)) {
            second = snap.realtimeAccount;
        }
        AccountBalance[] candidates = second != null ? new AccountBalance[]{first, second} : new AccountBalance[]{first};
        SharedPreferences sp = HanPrefs.open(ctx);

        for (int i = 0; i < candidates.length; i++) {
            AccountBalance urgent = candidates[i];
            boolean exhausted = STATUS_EXHAUSTED.equals(urgent.status);
            String cdKey = HanPrefs.KEY_BALANCE_LAST_ALERT_MS + "_" + (urgent.channel.length() > 0 ? urgent.channel : "default");
            long lastAlertMs = sp != null ? sp.getLong(cdKey, 0L) : 0L;
            if (!shouldEmitAlert(urgent.totalBalance, exhausted, threshold, lastAlertMs, now)) {
                continue;
            }
            if (sp != null) {
                sp.edit().putLong(cdKey, now).apply();
            }
            boolean critical = exhausted || (urgent.hasNumericBalance() && urgent.totalBalance <= CRITICAL_REDLINE_BALANCE);
            String voicePrompt = exhausted
                    ? ("主人，" + urgent.providerLabel + "余额已耗尽，记得抽空充值哦。")
                    : ("主人，" + urgent.providerLabel + "余额只剩"
                        + String.format(Locale.US, "%.2f", urgent.totalBalance)
                        + ("USD".equalsIgnoreCase(urgent.currency) ? "美元" : "元") + "啦，记得抽空充值哦。");
            for (BalanceListener l : LISTENERS) {
                try { l.onBalanceAlert(urgent, voicePrompt, critical); } catch (Throwable ignored) { }
            }
            return;
        }
    }

    private static void notifyUpdated(BalanceSnapshot snap) {
        for (BalanceListener l : LISTENERS) {
            try { l.onBalanceUpdated(snap); } catch (Throwable ignored) { }
        }
    }

    private static String computeStatus(boolean available, double total, float threshold) {
        if (!available || (!Double.isNaN(total) && total <= 0.0)) return STATUS_EXHAUSTED;
        if (!Double.isNaN(total) && threshold > 0f && total <= threshold) return STATUS_LOW;
        return STATUS_OK;
    }

    private static AccountBalance errorBalance(String channel, String pid, String label, String err, long now) {
        return new AccountBalance(channel, pid, label, STATUS_ERROR, "CNY",
                Double.NaN, Double.NaN, Double.NaN, false, now, err);
    }

    private static double parseDoubleLoose(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) return Double.NaN;
        try {
            Object v = o.opt(key);
            if (v instanceof Number) return ((Number) v).doubleValue();
            if (v != null) {
                String s = String.valueOf(v).trim();
                if (s.length() > 0) return Double.parseDouble(s);
            }
        } catch (Throwable ignored) { }
        return Double.NaN;
    }

    private static String readAll(InputStream in) {
        if (in == null) return "";
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                int remain = MAX_RESP_BYTES - bos.size();
                if (remain <= 0) break;
                bos.write(buf, 0, Math.min(n, remain));
            }
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable ignored) {
            return "";
        } finally {
            try { in.close(); } catch (Throwable ignored) { }
        }
    }

    private static void put(JSONObject o, String k, Object v) {
        try { if (v != null) o.put(k, v); } catch (JSONException ignored) { }
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
