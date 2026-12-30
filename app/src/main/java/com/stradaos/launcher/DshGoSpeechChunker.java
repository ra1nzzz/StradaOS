package com.stradaos.launcher;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Streaming TTS markdown sanitizer and clause chunker (HeartBeat-derived).
 * Strips code blocks, inline backticks, Markdown formatting, and URLs, then yields
 * natural speech clauses coalesced above 6 chars and soft-broken at 80 chars.
 */
public final class DshGoSpeechChunker {

    public static final int MIN_CHUNK_CHARS = 6;
    public static final int SOFT_BREAK_CHARS = 80;

    private static final Pattern FENCED_CODE = Pattern.compile("```[\\s\\S]*?```");
    private static final Pattern INLINE_CODE = Pattern.compile("`([^`]+)`");
    private static final Pattern MD_IMAGE = Pattern.compile("!\\[([^\\]]*)\\]\\([^)]*\\)");
    private static final Pattern MD_LINK = Pattern.compile("\\[([^\\]]+)\\]\\([^)]*\\)");
    private static final Pattern URL_PAT = Pattern.compile("https?://[^\\s)\\]>]+");
    private static final Pattern MD_HEADING = Pattern.compile("(?m)^\\s{0,3}#{1,6}\\s+");
    private static final Pattern MD_QUOTE = Pattern.compile("(?m)^\\s{0,3}>\\s?");
    private static final Pattern MD_LIST = Pattern.compile("(?m)^\\s*(?:[-*+•]|\\d+\\.)\\s+");
    private static final Pattern MD_BOLD_ITALIC = Pattern.compile("\\*\\*|__|~~|\\*|(?<!\\w)_|_(?!\\w)");
    private static final Pattern MULTI_SPACE = Pattern.compile("[ \\t\\r\\n]+");

    private final StringBuilder rawPending = new StringBuilder();
    private final StringBuilder readyPending = new StringBuilder();
    private boolean inCodeFence = false;

    public synchronized List<String> pushDelta(String delta) {
        List<String> out = new ArrayList<String>();
        if (delta == null || delta.length() == 0) return out;
        rawPending.append(delta);
        drainCodeFences();
        extractClauses(out, false);
        return out;
    }

    public synchronized List<String> flush() {
        List<String> out = new ArrayList<String>();
        if (!inCodeFence && rawPending.length() > 0) {
            readyPending.append(rawPending.toString());
        }
        rawPending.setLength(0);
        inCodeFence = false;
        extractClauses(out, true);
        String tail = sanitizeForSpeech(readyPending.toString());
        readyPending.setLength(0);
        if (tail.length() > 0) out.add(tail);
        return out;
    }

    public synchronized void reset() {
        rawPending.setLength(0);
        readyPending.setLength(0);
        inCodeFence = false;
    }

    public static String sanitizeForSpeech(String markdown) {
        if (markdown == null || markdown.length() == 0) return "";
        String s = FENCED_CODE.matcher(markdown).replaceAll(" ");
        s = MD_IMAGE.matcher(s).replaceAll("$1");
        s = MD_LINK.matcher(s).replaceAll("$1");
        s = URL_PAT.matcher(s).replaceAll(" ");
        s = INLINE_CODE.matcher(s).replaceAll("$1");
        s = s.replace("`", "");
        s = MD_HEADING.matcher(s).replaceAll("");
        s = MD_QUOTE.matcher(s).replaceAll("");
        s = MD_LIST.matcher(s).replaceAll("");
        s = MD_BOLD_ITALIC.matcher(s).replaceAll("");
        s = MULTI_SPACE.matcher(s).replaceAll(" ").trim();
        return s;
    }

    private void drainCodeFences() {
        while (rawPending.length() > 0) {
            int idx = rawPending.indexOf("```");
            if (idx < 0) {
                if (inCodeFence) {
                    // Keep last 2 chars in case a closing fence splits across deltas.
                    if (rawPending.length() > 2) {
                        rawPending.delete(0, rawPending.length() - 2);
                    }
                } else {
                    // Keep trailing backticks if fence might be opening across chunks.
                    int keep = trailingBackticks(rawPending);
                    int moveEnd = rawPending.length() - keep;
                    if (moveEnd > 0) {
                        readyPending.append(rawPending.substring(0, moveEnd));
                        rawPending.delete(0, moveEnd);
                    }
                }
                return;
            }
            if (!inCodeFence) {
                if (idx > 0) readyPending.append(rawPending.substring(0, idx));
                readyPending.append(' ');
                rawPending.delete(0, idx + 3);
                inCodeFence = true;
            } else {
                rawPending.delete(0, idx + 3);
                inCodeFence = false;
            }
        }
    }

    private static int trailingBackticks(StringBuilder sb) {
        int count = 0;
        for (int i = sb.length() - 1; i >= 0 && count < 2; i--) {
            if (sb.charAt(i) == '`') count++;
            else break;
        }
        return count;
    }

    private void extractClauses(List<String> out, boolean flushing) {
        while (readyPending.length() > 0) {
            int breakAt = -1;
            int scanEnd = Math.min(readyPending.length(), SOFT_BREAK_CHARS);
            for (int i = 0; i < scanEnd; i++) {
                char c = readyPending.charAt(i);
                if (isClauseDelimiter(c)) {
                    int candidateLen = i + 1;
                    if (candidateLen >= MIN_CHUNK_CHARS || flushing) {
                        breakAt = candidateLen;
                        break;
                    }
                }
            }

            if (breakAt > 0) {
                String raw = readyPending.substring(0, breakAt);
                readyPending.delete(0, breakAt);
                String clean = sanitizeForSpeech(raw);
                if (clean.length() > 0) out.add(clean);
                continue;
            }

            if (readyPending.length() >= SOFT_BREAK_CHARS) {
                int soft = findSoftBreak(readyPending, SOFT_BREAK_CHARS);
                String raw = readyPending.substring(0, soft);
                readyPending.delete(0, soft);
                String clean = sanitizeForSpeech(raw);
                if (clean.length() > 0) out.add(clean);
                continue;
            }

            break;
        }
    }

    private static boolean isClauseDelimiter(char c) {
        return c == '。' || c == '！' || c == '？' || c == '；'
                || c == '\n' || c == '.' || c == '!' || c == '?' || c == ';';
    }

    private static int findSoftBreak(StringBuilder sb, int limit) {
        for (int i = limit - 1; i >= MIN_CHUNK_CHARS; i--) {
            char c = sb.charAt(i);
            if (c == '，' || c == ',' || c == '、' || c == '：' || c == ':' || c == ' ' || c == '\t') {
                return i + 1;
            }
        }
        return limit;
    }
}
