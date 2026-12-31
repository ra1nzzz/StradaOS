package com.stradaos.hanspace;

import android.annotation.TargetApi;
import android.app.Notification;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.media.session.MediaSession;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.Locale;

/**
 * NotificationListenerService required on Android 5+ for MediaSessionManager access
 * and direct media-notification fallback (NetEase Cloud Music, QQ Music, Kuwo, Soda, BYD Music)
 * so HanSpace reliably syncs track metadata, artwork, MediaSession token, and status-bar lyrics.
 */
@TargetApi(18)
public class MediaListener extends NotificationListenerService {
    static volatile boolean connected;
    private static volatile MediaListener activeService;

    @Override
    public void onListenerConnected() {
        connected = true;
        activeService = this;
        MediaWatcher.kick(this);
        syncActiveNotifications();
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
        if (activeService == this) activeService = null;
    }

    static void syncActiveNotifications() {
        MediaListener svc = activeService;
        if (svc == null) return;
        try {
            StatusBarNotification[] list = svc.getActiveNotifications();
            if (list == null) return;
            for (int i = 0; i < list.length; i++) {
                svc.inspectNotification(list[i]);
            }
        } catch (Throwable ignored) { }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        inspectNotification(sbn);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null) return;
        String pkg = sbn.getPackageName();
        if (MediaWatcher.isKnownMusicPackage(pkg)) {
            MediaWatcher.onNotificationRemoved(pkg);
        }
        if (ChinaCarNav.isKnownNavPackage(pkg)) {
            ChinaCarNav.onNavNotificationRemoved(pkg);
        }
    }

    private void inspectNotification(StatusBarNotification sbn) {
        if (sbn == null || Build.VERSION.SDK_INT < 19) return;
        Notification n = sbn.getNotification();
        if (n == null) return;
        String pkg = sbn.getPackageName();
        if (pkg == null || pkg.equals(getPackageName())) return;
        Bundle extras = n.extras;
        if (extras == null) return;

        // Forward AutoNavi / BYD AutoMap / Baidu navigation notifications as TBT HUD fallback
        // (automatically yields to richer AUTONAVI_STANDARD_BROADCAST_SEND 10001 packets when live).
        if (ChinaCarNav.isKnownNavPackage(pkg)) {
            String navTitle = charSeq(extras.getCharSequence(Notification.EXTRA_TITLE));
            String navText = charSeq(extras.getCharSequence(Notification.EXTRA_TEXT));
            String navSub = charSeq(extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
            boolean navOngoing = (n.flags & Notification.FLAG_ONGOING_EVENT) != 0;
            ChinaCarNav.onNavNotification(pkg, navTitle, navText, navSub, navOngoing);
            return;
        }

        boolean hasMediaToken = false;
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                Parcelable p = extras.getParcelable(Notification.EXTRA_MEDIA_SESSION);
                if (p instanceof MediaSession.Token) {
                    hasMediaToken = true;
                    MediaWatcher.attachTokenFromNotification((MediaSession.Token) p, pkg);
                }
            } catch (Throwable ignored) { }
        }

        boolean isTransport = Build.VERSION.SDK_INT >= 21
                && Notification.CATEGORY_TRANSPORT.equals(n.category);
        boolean isMusicPkg = MediaWatcher.isKnownMusicPackage(pkg);
        if (!hasMediaToken && !isTransport && !isMusicPkg) return;

        String title = charSeq(extras.getCharSequence(Notification.EXTRA_TITLE));
        String text = charSeq(extras.getCharSequence(Notification.EXTRA_TEXT));
        String subText = charSeq(extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
        String ticker = charSeq(n.tickerText);

        // NetEase Cloud Music status-bar lyrics often arrive in tickerText while keeping
        // the real song title/artist in EXTRA_TITLE / EXTRA_TEXT (or MediaSession).
        String liveLyric = null;
        if (ticker != null && ticker.length() > 0 && !ticker.equals(title) && !ticker.equals(text)) {
            if (isNeteasePkg(pkg) || isMusicPkg) {
                liveLyric = ticker;
            }
        }

        Bitmap art = extractLargeIcon(n, extras);
        boolean ongoing = (n.flags & Notification.FLAG_ONGOING_EVENT) != 0;
        MediaWatcher.onNotificationTrack(pkg, title, text, subText, art, liveLyric, ongoing);
    }

    @SuppressWarnings("deprecation")
    private Bitmap extractLargeIcon(Notification n, Bundle extras) {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                Icon ic = n.getLargeIcon();
                if (ic != null) {
                    Drawable d = ic.loadDrawable(this);
                    Bitmap b = drawableToBitmap(d);
                    if (b != null) return b;
                }
            }
        } catch (Throwable ignored) { }
        try {
            Object raw = extras.get(Notification.EXTRA_LARGE_ICON);
            if (raw instanceof Bitmap) return (Bitmap) raw;
        } catch (Throwable ignored) { }
        try {
            if (n.largeIcon != null) return n.largeIcon;
        } catch (Throwable ignored) { }
        return null;
    }

    private static Bitmap drawableToBitmap(Drawable d) {
        if (d == null) return null;
        if (d instanceof BitmapDrawable) {
            Bitmap b = ((BitmapDrawable) d).getBitmap();
            if (b != null && !b.isRecycled()) return b;
        }
        int w = d.getIntrinsicWidth();
        int h = d.getIntrinsicHeight();
        if (w <= 0 || h <= 0) { w = 160; h = 160; }
        if (w > 320 || h > 320) { w = 256; h = 256; }
        try {
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            d.setBounds(0, 0, w, h);
            d.draw(c);
            return out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isNeteasePkg(String pkg) {
        if (pkg == null) return false;
        String l = pkg.toLowerCase(Locale.US);
        return l.contains("netease") || l.contains("cloudmusic");
    }

    private static String charSeq(CharSequence cs) {
        if (cs == null) return null;
        String s = cs.toString().trim();
        return s.length() > 0 ? s : null;
    }
}

