package com.stradaos.hanspace;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * NotificationListenerService required on Android 5+ for MediaSessionManager access
 * so HanSpace can sync real-time track metadata, playback progress, and artwork.
 */
public class MediaListener extends NotificationListenerService {
    static volatile boolean connected;

    @Override
    public void onListenerConnected() {
        connected = true;
        MediaWatcher.kick(this);
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) { }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) { }
}
