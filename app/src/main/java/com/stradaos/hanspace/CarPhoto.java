package com.stradaos.hanspace;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.InputStream;

/**
 * EXIF-aware downsampling bitmap decoder for custom wallpaper and avatar imports.
 * Pure Java 8 / minSdk 16 compatible without external ExifInterface dependencies.
 */
public final class CarPhoto {

    private static final int MAX = 1600;

    public interface Opener {
        InputStream open() throws Exception;
    }

    private CarPhoto() { }

    public static Bitmap decode(Opener o) throws Exception {
        BitmapFactory.Options b = new BitmapFactory.Options();
        b.inJustDecodeBounds = true;
        InputStream in = o.open();
        try {
            BitmapFactory.decodeStream(in, null, b);
        } finally {
            in.close();
        }
        int sample = 1;
        while (b.outWidth / sample > MAX * 2 || b.outHeight / sample > MAX * 2) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        d.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bmp;
        in = o.open();
        try {
            bmp = BitmapFactory.decodeStream(in, null, d);
        } finally {
            in.close();
        }
        if (bmp == null) throw new Exception("Invalid image stream");
        int deg = 0;
        try {
            in = o.open();
            try { deg = exifRotation(in); } finally { in.close(); }
        } catch (Throwable ignored) { }
        if (deg != 0) {
            Matrix m = new Matrix();
            m.postRotate(deg);
            Bitmap r = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (r != bmp) bmp.recycle();
            bmp = r;
        }
        float k = Math.min(1f, MAX / (float) Math.max(bmp.getWidth(), bmp.getHeight()));
        if (k < 1f) {
            Bitmap sc = Bitmap.createScaledBitmap(bmp,
                Math.max(1, Math.round(bmp.getWidth() * k)),
                Math.max(1, Math.round(bmp.getHeight() * k)), true);
            if (sc != bmp) bmp.recycle();
            bmp = sc;
        }
        return bmp.isMutable() && bmp.getConfig() == Bitmap.Config.ARGB_8888
            ? bmp : bmp.copy(Bitmap.Config.ARGB_8888, true);
    }

    static int exifRotation(InputStream in) throws Exception {
        DataInputStream d = new DataInputStream(new BufferedInputStream(in, 65536));
        if (d.readUnsignedShort() != 0xFFD8) return 0;
        for (int seg = 0; seg < 64; seg++) {
            int marker = d.readUnsignedShort();
            if ((marker & 0xFF00) != 0xFF00 || marker == 0xFFDA || marker == 0xFFD9) return 0;
            int len = d.readUnsignedShort() - 2;
            if (len < 0) return 0;
            if (marker != 0xFFE1) { skip(d, len); continue; }
            byte[] b = new byte[len];
            d.readFully(b);
            if (len < 14 || b[0] != 'E' || b[1] != 'x' || b[2] != 'i' || b[3] != 'f') continue;
            int t = 6;
            boolean le = b[t] == 'I';
            int ifd = u32(b, t + 4, le);
            int p = t + ifd;
            if (p + 2 > len) return 0;
            int n = u16(b, p, le);
            for (int i = 0; i < n; i++) {
                int e = p + 2 + i * 12;
                if (e + 12 > len) return 0;
                if (u16(b, e, le) == 0x0112) {
                    int v = u16(b, e + 8, le);
                    return v == 6 ? 90 : v == 3 ? 180 : v == 8 ? 270 : 0;
                }
            }
            return 0;
        }
        return 0;
    }

    private static void skip(DataInputStream d, int n) throws Exception {
        while (n > 0) {
            int k = d.skipBytes(n);
            if (k <= 0) { d.readByte(); k = 1; }
            n -= k;
        }
    }

    private static int u16(byte[] b, int i, boolean le) {
        int a = b[i] & 0xFF, c = b[i + 1] & 0xFF;
        return le ? a | (c << 8) : (a << 8) | c;
    }

    private static int u32(byte[] b, int i, boolean le) {
        return le ? u16(b, i, true) | (u16(b, i + 2, true) << 16) : (u16(b, i, false) << 16) | u16(b, i + 2, false);
    }
}
