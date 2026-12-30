package com.stradaos.hanspace;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java Chinese wake-word matcher with ASR homophone normalization, edit-distance<=1
 * fuzzy matching (len >= 3), one-shot command splitting, custom CSV wake words, and
 * no-wake safe quick-command detection. Zero android.* imports.
 */
public final class DshGoWakeWordMatcher {

    public static final String DEFAULT_WAKE_WORD = "你好大肥鱼";
    public static final int DEFAULT_CONTINUOUS_SEC = 15;
    public static final int MIN_WAKE_LEN = 2;
    public static final int MAX_WAKE_LEN = 16;

    public static final class MatchResult {
        public final boolean matched;
        public final boolean noWakeQuickCommand;
        public final String matchedWakeWord;
        public final String remainderCommand;

        public MatchResult(boolean matched, boolean noWakeQuickCommand,
                           String matchedWakeWord, String remainderCommand) {
            this.matched = matched;
            this.noWakeQuickCommand = noWakeQuickCommand;
            this.matchedWakeWord = matchedWakeWord != null ? matchedWakeWord : "";
            this.remainderCommand = remainderCommand != null ? remainderCommand : "";
        }
    }

    private static final String[] NO_WAKE_QUICK_COMMANDS = {
        "打开空调", "关闭空调", "调高温度", "调低温度", "最大制冷", "前除霜", "后除霜",
        "打开天窗", "关闭天窗", "打开车窗", "关闭车窗", "透气", "开窗透气", "打开遮阳帘", "关闭遮阳帘",
        "打开绿净", "关闭绿净", "空气质量", "车内pm2.5", "胎压多少", "剩余电量", "车辆状态",
        "下一首", "上一首", "暂停播放", "暂停音乐", "继续播放", "恢复播放",
        "音量调大", "音量调小", "大声点", "小声点", "静音", "取消静音",
        "闭嘴", "别说了", "停止播报", "停止说话",
        "导航回家", "回家", "去公司", "附近充电站", "退出导航",
        "打开360", "360全景", "全景影像",
        "驻车模式", "恢复三栏", "恢复默认三栏", "放大地图", "极客三电"
    };

    private DshGoWakeWordMatcher() { }

    public static MatchResult match(String rawTranscript, String wakeWordsCsv, boolean allowNoWakeQuick) {
        if (rawTranscript == null) {
            return new MatchResult(false, false, "", "");
        }
        String trimmed = stripEdgePunct(rawTranscript.trim());
        if (trimmed.isEmpty()) {
            return new MatchResult(false, false, "", "");
        }

        // Map compact normalized chars back to their end index in `trimmed`.
        StringBuilder normBuf = new StringBuilder();
        List<Integer> endIndices = new ArrayList<Integer>();
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (isIgnorablePunct(ch)) continue;
            normBuf.append(normalizeChar(ch));
            endIndices.add(i + 1);
        }
        String normText = normBuf.toString();
        if (normText.isEmpty()) {
            return new MatchResult(false, false, "", "");
        }

        List<String> words = normalizeWakeWordCsv(wakeWordsCsv);
        String bestWord = null;
        int bestEndOrig = 0;
        int bestDist = Integer.MAX_VALUE;

        // Pass 1: exact homophone-normalized prefix match (prefer longest).
        for (String w : words) {
            String nw = normalizeForCompare(w);
            if (nw.isEmpty()) continue;
            if (normText.startsWith(nw)) {
                int endIdx = endIndices.get(nw.length() - 1);
                if (bestWord == null || nw.length() > normalizeForCompare(bestWord).length()) {
                    bestWord = w;
                    bestEndOrig = endIdx;
                    bestDist = 0;
                }
            }
        }

        // Pass 2: fuzzy Levenshtein edit distance <= 1 for wake words length >= 3.
        if (bestWord == null) {
            for (String w : words) {
                String nw = normalizeForCompare(w);
                if (nw.length() < 3) continue;
                int minLen = Math.max(2, nw.length() - 1);
                int maxLen = Math.min(normText.length(), nw.length() + 1);
                for (int len = maxLen; len >= minLen; len--) {
                    String prefix = normText.substring(0, len);
                    int d = editDistance(nw, prefix);
                    if (d <= 1 && (d < bestDist || (d == bestDist && len > bestEndOrig))) {
                        bestWord = w;
                        bestEndOrig = endIndices.get(len - 1);
                        bestDist = d;
                    }
                }
            }
        }

        if (bestWord != null) {
            String rem = bestEndOrig < trimmed.length() ? trimmed.substring(bestEndOrig) : "";
            rem = stripLeadingPunct(rem);
            return new MatchResult(true, false, bestWord, rem);
        }

        if (allowNoWakeQuick && isNoWakeQuickCommand(trimmed)) {
            return new MatchResult(true, true, "", trimmed);
        }

        return new MatchResult(false, false, "", "");
    }

    public static boolean isNoWakeQuickCommand(String text) {
        if (text == null) return false;
        String compact = stripAllPunct(text.trim()).toLowerCase(Locale.US);
        if (compact.isEmpty() || compact.length() > 14) return false;
        // Never allow HIGH_RISK commands (door locks, trunk, clear DTC) without wake word.
        if (compact.contains("锁车") || compact.contains("解锁") || compact.contains("后备箱")
                || compact.contains("故障码") || compact.contains("消码")) {
            return false;
        }
        for (String qc : NO_WAKE_QUICK_COMMANDS) {
            if (compact.equals(qc.toLowerCase(Locale.US))) {
                return true;
            }
        }
        return false;
    }

    public static List<String> normalizeWakeWordCsv(String input) {
        List<String> out = new ArrayList<String>();
        if (input != null && input.trim().length() > 0) {
            String[] parts = input.split("[,，]");
            for (String p : parts) {
                String clean = stripAllPunct(p.trim());
                if (clean.length() >= MIN_WAKE_LEN && clean.length() <= MAX_WAKE_LEN) {
                    if (!out.contains(clean)) {
                        out.add(clean);
                    }
                }
            }
        }
        if (out.isEmpty()) {
            out.add(DEFAULT_WAKE_WORD);
        }
        return out;
    }

    public static String normalizeWakeWordCsvString(String input) {
        List<String> words = normalizeWakeWordCsv(input);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(words.get(i));
        }
        return sb.toString();
    }

    public static String normalizeHomophones(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            sb.append(normalizeChar(s.charAt(i)));
        }
        return sb.toString();
    }

    private static String normalizeForCompare(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (!isIgnorablePunct(ch)) {
                sb.append(normalizeChar(ch));
            }
        }
        return sb.toString();
    }

    private static char normalizeChar(char ch) {
        char c = Character.toLowerCase(ch);
        if (c == '肥' || c == '飞' || c == '菲' || c == '非' || c == '费') return '肥';
        if (c == '鱼' || c == '余' || c == '雨' || c == '语' || c == '玉' || c == '宇') return '鱼';
        if (c == '鲸' || c == '精' || c == '经' || c == '京') return '鲸';
        if (c == '娘' || c == '良' || c == '亮') return '娘';
        if (c == '迪' || c == '滴' || c == '的' || c == '弟') return '迪';
        if (c == '好' || c == '号' || c == '浩') return '好';
        if (c == '你' || c == '泥' || c == '尼') return '你';
        return c;
    }

    private static boolean isIgnorablePunct(char ch) {
        return ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n'
                || ch == '，' || ch == ',' || ch == '。' || ch == '.'
                || ch == '！' || ch == '!' || ch == '？' || ch == '?'
                || ch == '；' || ch == ';' || ch == '：' || ch == ':'
                || ch == '、' || ch == '~' || ch == '～' || ch == '·';
    }

    private static String stripAllPunct(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (!isIgnorablePunct(ch)) sb.append(ch);
        }
        return sb.toString();
    }

    private static String stripLeadingPunct(String s) {
        int i = 0;
        while (i < s.length() && isIgnorablePunct(s.charAt(i))) i++;
        return s.substring(i).trim();
    }

    private static String stripEdgePunct(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isIgnorablePunct(s.charAt(start))) start++;
        while (end > start && isIgnorablePunct(s.charAt(end - 1))) end--;
        return s.substring(start, end);
    }

    private static int editDistance(String a, String b) {
        int m = a.length();
        int n = b.length();
        int[] prev = new int[n + 1];
        int[] cur = new int[n + 1];
        for (int j = 0; j <= n; j++) prev[j] = j;
        for (int i = 1; i <= m; i++) {
            cur[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= n; j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                int del = prev[j] + 1;
                int ins = cur[j - 1] + 1;
                int sub = prev[j - 1] + cost;
                cur[j] = Math.min(del, Math.min(ins, sub));
            }
            int[] tmp = prev;
            prev = cur;
            cur = tmp;
        }
        return prev[n];
    }
}
