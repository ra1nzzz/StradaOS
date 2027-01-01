package com.stradaos.hanspace;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;

import moe.shizuku.api.BinderContainer;

/**
 * Pure Android SDK Shizuku Binder receiver provider (no androidx dependencies).
 * Matches Shizuku server's ContentProvider.call contract: authority "${applicationId}.shizuku",
 * exported=true, multiprocess=false, permission=android.permission.INTERACT_ACROSS_USERS_FULL.
 */
public class BydShizukuProvider extends ContentProvider {

    private static final String METHOD_SEND_BINDER = "sendBinder";
    private static final String METHOD_GET_BINDER = "getBinder";
    private static final String METHOD_SEND_WINDOW_BRIDGE = "sendWindowBridge";
    private static final String EXTRA_BINDER = "moe.shizuku.privileged.api.intent.extra.BINDER";
    private static final String EXTRA_WINDOW_BINDER = "hanspace.extra.WINDOW_BINDER";

    @Override
    public void attachInfo(android.content.Context context, ProviderInfo info) {
        super.attachInfo(context, info);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (METHOD_SEND_WINDOW_BRIDGE.equals(method)) {
            if (extras == null) return null;
            IBinder wb = null;
            if (android.os.Build.VERSION.SDK_INT >= 18) {
                wb = extras.getBinder(EXTRA_WINDOW_BINDER);
            }
            if (wb == null) {
                extras.setClassLoader(BinderContainer.class.getClassLoader());
                BinderContainer container = extras.getParcelable(EXTRA_BINDER);
                if (container != null) wb = container.binder;
            }
            if (wb != null) {
                HanWindowBridge.onBinderReceived(wb);
            }
            return new Bundle();
        }
        if (METHOD_SEND_BINDER.equals(method)) {
            if (extras == null) return null;
            extras.setClassLoader(BinderContainer.class.getClassLoader());
            BinderContainer container = extras.getParcelable(EXTRA_BINDER);
            if (container != null && container.binder != null && getContext() != null) {
                BydShizukuBridge.onBinderReceived(container.binder, getContext().getPackageName());
            }
            return new Bundle();
        }
        if (METHOD_GET_BINDER.equals(method)) {
            IBinder binder = BydShizukuBridge.getBinder();
            if (binder == null || !binder.pingBinder()) return null;
            Bundle reply = new Bundle();
            reply.putParcelable(EXTRA_BINDER, new BinderContainer(binder));
            return reply;
        }
        return null;
    }

    @Override public Cursor query(Uri uri, String[] proj, String sel, String[] args, String order) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String sel, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String sel, String[] args) { return 0; }
}
