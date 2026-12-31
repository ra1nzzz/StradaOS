package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

/**
 * Canonical wallpaper asset registry and single-source-of-truth separable boxBlur implementation.
 *
 * Keeps the 9 offline HD wallpapers (assets/mirage/<id>.jpg) + user custom wallpaper file
 * (files/mirage_fondo.jpg) and provides {@link #boxBlur(Bitmap, int, int)} used by
 * {@link Cristal.Stage}, {@link BydCockpitPanel}, and {@link DshGoPanel}.
 * Pure Java 8 / minSdk 16 compatible.
 */
final class Mirage {
    private Mirage() { }

    static final String[] WALLS = {
        "atardecer", "liquido", "ciudad", "boreal", "oceano", "dunas", "neon", "grafito", "bosque"
    };
    static final String[] WALL_NAMES = {
        "日落霞光", "液态流光", "都市夜色", "极光幻彩", "深海静谧", "大漠流沙", "霓虹幻夜", "石墨质感", "森境苍翠"
    };
    static final String OWN = "own";

    static Context app;
    static SharedPreferences prefs;

    static void init(Context c, SharedPreferences p) {
        if (c != null) app = c.getApplicationContext();
        prefs = p;
    }

    static File ownFile() {
        return new File(app.getFilesDir(), "mirage_fondo.jpg");
    }

    static String wallName(String id) {
        if (OWN.equals(id)) return "自定义图片";
        for (int i = 0; i < WALLS.length; i++) {
            if (WALLS[i].equals(id)) return WALL_NAMES[i];
        }
        return WALL_NAMES[0];
    }

    /** Decodes a built-in or user custom wallpaper sampled to fit maxW x maxH. */
    static Bitmap decode(String id, int maxW, int maxH) {
        if (app == null || id == null) return null;
        InputStream in = null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            in = open(id);
            BitmapFactory.decodeStream(in, null, o);
            in.close();
            int ss = 1;
            int mw = Math.max(1, maxW);
            int mh = Math.max(1, maxH);
            while (o.outWidth / (ss * 2) >= mw && o.outHeight / (ss * 2) >= mh) ss *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = ss;
            in = open(id);
            return BitmapFactory.decodeStream(in, null, o2);
        } catch (Throwable e) {
            Guard.log("Mirage: wallpaper " + id + ": " + e);
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
        }
    }

    private static InputStream open(String id) throws Exception {
        if (OWN.equals(id)) return new FileInputStream(ownFile());
        return app.getAssets().open("mirage/" + id + ".jpg");
    }

    /** Canonical separable box blur (horizontal + vertical sliding sums with clamped edges). */
    static void boxBlur(Bitmap b, int r, int passes) {
        if (b == null || !b.isMutable() || r < 1 || passes < 1) return;
        int w = b.getWidth(), h = b.getHeight();
        if (w < 2 || h < 2) return;
        int[] px = new int[w * h];
        int[] tmp = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        for (int p = 0; p < passes; p++) {
            blurLine(px, tmp, w, h, r, true);
            blurLine(tmp, px, w, h, r, false);
        }
        b.setPixels(px, 0, w, 0, 0, w, h);
    }

    private static void blurLine(int[] in, int[] out, int w, int h, int r, boolean horizontal) {
        int n = horizontal ? w : h;
        int lines = horizontal ? h : w;
        int div = 2 * r + 1;
        for (int l = 0; l < lines; l++) {
            int sa = 0, sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++) {
                int c = in[idx(l, Math.max(0, Math.min(n - 1, i)), w, horizontal)];
                sa += c >>> 24;
                sr += (c >> 16) & 255;
                sg += (c >> 8) & 255;
                sb += c & 255;
            }
            for (int i = 0; i < n; i++) {
                out[idx(l, i, w, horizontal)] = ((sa / div) << 24) | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
                int ci = in[idx(l, Math.min(n - 1, i + r + 1), w, horizontal)];
                int co = in[idx(l, Math.max(0, i - r), w, horizontal)];
                sa += (ci >>> 24) - (co >>> 24);
                sr += ((ci >> 16) & 255) - ((co >> 16) & 255);
                sg += ((ci >> 8) & 255) - ((co >> 8) & 255);
                sb += (ci & 255) - (co & 255);
            }
        }
    }

    private static int idx(int line, int i, int w, boolean horizontal) {
        return horizontal ? line * w + i : i * w + line;
    }
}
