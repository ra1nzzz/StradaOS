package com.stradaos.hanspace;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Outline;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Reusable Concept A ("Fluid Glass") VirtualDisplay floating app card.
 * Matches HanSpace's desktop Cristal.Glass side cards 1:1 (identical frosted blur, luminous rim,
 * concentric corner radius, and text-free SVG thin-line vector controls).
 *
 * Layout modes:
 * 1) Center Navigation Card (!portraitPhoneMode): 100% full-bleed map canvas inside the Cristal.Glass
 *    card (zero dedicated top bar -> maximum live map height!) with a frosted floating SVG control pill
 *    at Top-Right and a subtle drag pill at Top-Center overlaid directly over the map edge.
 * 2) Portrait Smartphone Float (portraitPhoneMode): Slim translucent glass top bar (so phone app toolbars
 *    are never covered) with app icon, auto-centered drag pill, and SVG-only action icons.
 *
 * Strict Java 8 / minSdk 16 compatible, zero UI emojis.
 */
public class HanFloatingAppView extends FrameLayout {

    public interface Host {
        void onDragDelta(int dx, int dy);
        void onResizeDelta(int dw, int dh);
        void onMinimizeRequested();
        void onExpandToFullscreen(String pkg, int displayId);
        void onClosed(String pkg, boolean userDismissed);
    }

    private final float k;
    private final boolean light;
    private final boolean portraitPhoneMode;
    private final float cardRadiusDp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Host host;

    private final ImageView appIconIv;
    private final FrameLayout surfaceWrap;
    private final TextureView textureView;
    private final TextView loadingTv;
    private final View resizeCorner;

    private volatile int displayId = -1;
    private volatile String hostedPkg = "";
    private volatile String hostedCmp = "";
    private volatile boolean moveExistingMode = true;
    private volatile boolean released = false;
    private volatile boolean creatingVd = false;

    private Surface activeSurface;
    private int vdWidth;
    private int vdHeight;
    private int vdDpi;
    private volatile boolean magicCenterCrop = false;

    private float dragLastRawX;
    private float dragLastRawY;
    private float resizeLastRawX;
    private float resizeLastRawY;
    private Runnable pendingResizeSync;

    public HanFloatingAppView(Context c, float scale, boolean light, boolean portraitPhoneMode,
                              boolean showMinimize, boolean allowResize) {
        this(c, scale, light, portraitPhoneMode, showMinimize, allowResize, null, 24f, 0.78f);
    }

    public HanFloatingAppView(Context c, float scale, boolean light, boolean portraitPhoneMode,
                              boolean showMinimize, boolean allowResize,
                              Cristal.Stage glassStage, float cornerRadiusDp, float glassAlpha) {
        super(c);
        this.k = scale > 0f ? scale : 1f;
        this.light = light;
        this.portraitPhoneMode = portraitPhoneMode;
        this.cardRadiusDp = (cornerRadiusDp >= 12f && cornerRadiusDp <= 34f) ? cornerRadiusDp : 24f;
        this.vdWidth = portraitPhoneMode ? 720 : 824;
        this.vdHeight = portraitPhoneMode ? 1280 : 860;
        this.vdDpi = portraitPhoneMode ? 280 : 200;

        setClickable(true);
        setClipChildren(false);
        setClipToPadding(false);

        // Outer glass shell identical to CockpitLayoutEngine's desktop side cards
        FrameLayout cardShell = buildDesktopGlassShell(c, glassStage, glassAlpha);
        addView(cardShell, new LayoutParams(-1, -1));

        // ── Concentric Inset Live 60fps VirtualDisplay Viewport (edge-to-edge app canvas) ──
        final float insetDp = portraitPhoneMode ? 7f : 6f;
        final float innerRadDp = Math.max(12f, cardRadiusDp - insetDp);
        final float innerRadiusPx = px(innerRadDp);
        surfaceWrap = new FrameLayout(c);
        surfaceWrap.setBackground(round(light ? 0xFFE6EEF9 : 0xFF0A1220, innerRadDp, 0));
        if (Build.VERSION.SDK_INT >= 21) {
            surfaceWrap.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), innerRadiusPx);
                }
            });
            surfaceWrap.setClipToOutline(true);
        }

        textureView = new TextureView(c);
        textureView.setOpaque(true);
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
                if (released) return;
                onTextureReady(st, width, height);
            }

            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
                if (released) return;
                applyTextureCropTransform(width, height);
                if (displayId <= 0) return;
                if (!portraitPhoneMode && width >= 200 && height >= 200) {
                    scheduleVdResize(st, width, height);
                }
            }

            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                int id = displayId;
                if (id > 0) {
                    HanWindowBridge.setVirtualDisplaySurface(id, null);
                }
                if (activeSurface != null) {
                    try { activeSurface.release(); } catch (Throwable ignored) { }
                    activeSurface = null;
                }
                return true;
            }

            public void onSurfaceTextureUpdated(SurfaceTexture st) {
                if (loadingTv.getVisibility() == VISIBLE) {
                    loadingTv.setVisibility(GONE);
                }
            }
        });

        textureView.setOnTouchListener(new OnTouchListener() {
            public boolean onTouch(View v, MotionEvent ev) {
                int id = displayId;
                if (id <= 0) return false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                float x0 = magicCenterCrop ? 0.252f : 0f;
                float x1 = magicCenterCrop ? 0.748f : 1f;
                MotionEvent scaled = HanWindowBridge.buildScaledMotionEvent(
                    ev, v.getWidth(), v.getHeight(), vdWidth, vdHeight, x0, x1);
                if (scaled != null) {
                    try {
                        HanWindowBridge.injectMotionEvent(id, scaled);
                    } finally {
                        scaled.recycle();
                    }
                }
                return true;
            }
        });

        surfaceWrap.addView(textureView, new LayoutParams(-1, -1));

        loadingTv = new TextView(c);
        loadingTv.setText("");
        loadingTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * k * HanDesignTokens.fontScale());
        loadingTv.setTextColor(light ? 0xAA142544 : 0xBBE2EEFF);
        loadingTv.setGravity(Gravity.CENTER);
        loadingTv.setBackgroundColor(light ? 0xCCE8F1FC : 0xDD0B1526);
        surfaceWrap.addView(loadingTv, new LayoutParams(-1, -1));

        // Optional bottom-right resize grip for portrait phone windows
        if (allowResize) {
            View grip = new View(c);
            GradientDrawable gBg = new GradientDrawable();
            gBg.setColor(0x4438BDF8);
            gBg.setCornerRadius(px(8));
            grip.setBackground(gBg);
            grip.setOnTouchListener(new OnTouchListener() {
                public boolean onTouch(View v, MotionEvent ev) {
                    int act = ev.getActionMasked();
                    if (act == MotionEvent.ACTION_DOWN) {
                        resizeLastRawX = ev.getRawX();
                        resizeLastRawY = ev.getRawY();
                        return true;
                    } else if (act == MotionEvent.ACTION_MOVE) {
                        int dw = Math.round(ev.getRawX() - resizeLastRawX);
                        int dh = Math.round(ev.getRawY() - resizeLastRawY);
                        if (Math.abs(dw) >= 2 || Math.abs(dh) >= 2) {
                            resizeLastRawX = ev.getRawX();
                            resizeLastRawY = ev.getRawY();
                            if (host != null) host.onResizeDelta(dw, dh);
                        }
                        return true;
                    }
                    return false;
                }
            });
            LayoutParams gLp = new LayoutParams(px(26), px(26), Gravity.BOTTOM | Gravity.RIGHT);
            gLp.rightMargin = px(4);
            gLp.bottomMargin = px(4);
            surfaceWrap.addView(grip, gLp);
            resizeCorner = grip;
        } else {
            resizeCorner = null;
        }

        OnTouchListener dragListener = new OnTouchListener() {
            public boolean onTouch(View v, MotionEvent ev) {
                int act = ev.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) {
                    dragLastRawX = ev.getRawX();
                    dragLastRawY = ev.getRawY();
                    return true;
                } else if (act == MotionEvent.ACTION_MOVE) {
                    int dx = Math.round(ev.getRawX() - dragLastRawX);
                    int dy = Math.round(ev.getRawY() - dragLastRawY);
                    if (dx != 0 || dy != 0) {
                        dragLastRawX = ev.getRawX();
                        dragLastRawY = ev.getRawY();
                        if (host != null) host.onDragDelta(dx, dy);
                    }
                    return true;
                }
                return false;
            }
        };

        if (!portraitPhoneMode) {
            // ── Center Nav Card: 100% Full-Bleed Map Canvas + Overlaid Translucent SVG Controls ──
            int inset = px(insetDp);
            LayoutParams swLp = new LayoutParams(-1, -1);
            swLp.setMargins(inset, inset, inset, inset);
            cardShell.addView(surfaceWrap, swLp);

            // Top-center subtle drag handle overlaid over map top edge (releases full top height to map!)
            FrameLayout dragZone = new FrameLayout(c);
            dragZone.setOnTouchListener(dragListener);
            View dragPill = new View(c);
            dragPill.setBackground(round(light ? 0x66102247 : 0x88E2EEFF, 2.5f,
                light ? 0x33FFFFFF : 0x440B1526));
            dragZone.addView(dragPill, new LayoutParams(px(40), px(4.5f), Gravity.CENTER));
            LayoutParams dzLp = new LayoutParams(px(120), px(26), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            dzLp.topMargin = inset + px(3);
            cardShell.addView(dragZone, dzLp);

            // Top-right floating translucent frosted glass pill containing SVG-only action icons
            LinearLayout floatPill = new LinearLayout(c);
            floatPill.setOrientation(LinearLayout.HORIZONTAL);
            floatPill.setGravity(Gravity.CENTER_VERTICAL);
            floatPill.setPadding(px(5), px(4), px(5), px(4));
            floatPill.setBackground(round(
                light ? 0xCCF2F7FF : 0xB80D1B2E, 14f, HanSpace.glassRim(light)));

            appIconIv = new ImageView(c);
            appIconIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(px(18), px(18));
            icLp.leftMargin = px(4);
            icLp.rightMargin = px(5);
            floatPill.addView(appIconIv, icLp);

            floatPill.addView(iconActionBtn(HanDockIcons.IconKind.CHEVRON_L, "返回", false, false, true, new OnClickListener() {
                public void onClick(View v) {
                    int id = displayId;
                    if (id > 0) HanWindowBridge.injectKeyEvent(id, KeyEvent.KEYCODE_BACK);
                }
            }));
            if (showMinimize) {
                floatPill.addView(iconActionBtn(HanDockIcons.IconKind.MINUS, "收起", false, true, true, new OnClickListener() {
                    public void onClick(View v) {
                        if (host != null) host.onMinimizeRequested();
                    }
                }));
            }
            floatPill.addView(iconActionBtn(HanDockIcons.IconKind.EXPAND, "全屏", true, true, true, new OnClickListener() {
                public void onClick(View v) {
                    expandToFullscreen();
                }
            }));
            floatPill.addView(iconActionBtn(HanDockIcons.IconKind.CLOSE, "关闭", false, true, true, new OnClickListener() {
                public void onClick(View v) {
                    closeInternal(true);
                }
            }));

            LayoutParams fpLp = new LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            fpLp.topMargin = inset + px(8);
            fpLp.rightMargin = inset + px(8);
            cardShell.addView(floatPill, fpLp);
        } else {
            // ── Portrait Phone Float: Slim Translucent Glass Bar (never blocks phone app's top toolbar) ──
            LinearLayout rootCol = new LinearLayout(c);
            rootCol.setOrientation(LinearLayout.VERTICAL);
            rootCol.setBackgroundColor(0x00000000);

            LinearLayout headerRow = new LinearLayout(c);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);
            headerRow.setPadding(px(10), 0, px(8), 0);
            headerRow.setBackgroundColor(0x00000000);
            headerRow.setOnTouchListener(dragListener);

            FrameLayout iconBadge = new FrameLayout(c);
            iconBadge.setBackground(round(
                light ? 0x180F235E : 0x1CFFFFFF, 9f, HanSpace.glassRim(light)));
            appIconIv = new ImageView(c);
            appIconIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iconBadge.addView(appIconIv, new LayoutParams(px(18), px(18), Gravity.CENTER));
            headerRow.addView(iconBadge, new LinearLayout.LayoutParams(px(28), px(28)));

            // Flexible drag zone so the centered pill NEVER collides with buttons at any width
            FrameLayout flexDrag = new FrameLayout(c);
            flexDrag.setOnTouchListener(dragListener);
            View dragPill = new View(c);
            dragPill.setBackground(round(light ? 0x330F235E : 0x44FFFFFF, 2f, 0));
            flexDrag.addView(dragPill, new LayoutParams(px(26), px(4), Gravity.CENTER));
            headerRow.addView(flexDrag, new LinearLayout.LayoutParams(0, -1, 1f));

            headerRow.addView(iconActionBtn(HanDockIcons.IconKind.CHEVRON_L, "返回", false, false, false, new OnClickListener() {
                public void onClick(View v) {
                    int id = displayId;
                    if (id > 0) HanWindowBridge.injectKeyEvent(id, KeyEvent.KEYCODE_BACK);
                }
            }));
            if (showMinimize) {
                headerRow.addView(iconActionBtn(HanDockIcons.IconKind.MINUS, "收起", false, true, false, new OnClickListener() {
                    public void onClick(View v) {
                        if (host != null) host.onMinimizeRequested();
                    }
                }));
            }
            headerRow.addView(iconActionBtn(HanDockIcons.IconKind.EXPAND, "全屏", true, true, false, new OnClickListener() {
                public void onClick(View v) {
                    expandToFullscreen();
                }
            }));
            headerRow.addView(iconActionBtn(HanDockIcons.IconKind.CLOSE, "关闭", false, true, false, new OnClickListener() {
                public void onClick(View v) {
                    closeInternal(true);
                }
            }));

            rootCol.addView(headerRow, new LinearLayout.LayoutParams(-1, px(40)));

            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(-1, 0, 1f);
            int inset = px(insetDp);
            swLp.setMargins(inset, 0, inset, inset);
            rootCol.addView(surfaceWrap, swLp);

            cardShell.addView(rootCol, new LayoutParams(-1, -1));
        }
    }

    private FrameLayout buildDesktopGlassShell(Context c, Cristal.Stage glassStage, float glassAlpha) {
        float clampedAlpha = glassAlpha >= 0.35f && glassAlpha <= 0.95f ? glassAlpha : 0.78f;
        if (glassStage != null) {
            int baseVeil = HanSpace.glassVeil(light);
            int defaultA = (baseVeil >>> 24) & 0xFF;
            int scaledA = Math.max(72, Math.min(238, Math.round(defaultA * (clampedAlpha / 0.78f))));
            int veil = (scaledA << 24) | (baseVeil & 0x00FFFFFF);
            Cristal.Glass g = new Cristal.Glass(c, k, cardRadiusDp, light, veil, glassStage).softRim();
            g.setClickable(true);
            return g;
        }
        FrameLayout f = new FrameLayout(c);
        f.setClickable(true);
        f.setBackground(HanSpace.floatingCardDrawable(light, clampedAlpha, px(cardRadiusDp), HanSpace.SAPPHIRE));
        if (Build.VERSION.SDK_INT >= 21) {
            f.setElevation(px(14));
            f.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), px(cardRadiusDp));
                }
            });
            f.setClipToOutline(true);
        }
        return f;
    }

    public void setHost(Host host) {
        this.host = host;
    }

    public String getHostedPackage() {
        return hostedPkg;
    }

    public int getDisplayId() {
        return displayId;
    }

    public boolean isShowingPackage(String pkg) {
        return !released && pkg != null && pkg.equals(hostedPkg) && displayId > 0;
    }

    public void attachPackage(String pkg, boolean moveExisting) {
        if (pkg == null || pkg.trim().length() == 0) return;
        released = false;
        this.hostedPkg = pkg.trim();
        this.moveExistingMode = moveExisting;
        this.hostedCmp = resolveLaunchComponent(getContext(), this.hostedPkg);
        if (portraitPhoneMode) HanWindowBridge.setHostedPortraitPkg(this.hostedPkg);
        else HanWindowBridge.setHostedCenterNavPkg(this.hostedPkg);
        loadAppHeaderIcon(this.hostedPkg);
        loadingTv.setText("");
        loadingTv.setVisibility(VISIBLE);

        if (displayId > 0) {
            final int id = displayId;
            final String p = this.hostedPkg;
            final String cmp = this.hostedCmp;
            final boolean move = this.moveExistingMode;
            final Context appCtx = getContext().getApplicationContext() != null
                    ? getContext().getApplicationContext() : getContext();
            runAsync(new Runnable() {
                public void run() {
                    if (portraitPhoneMode) {
                        int[] spec = resolvePortraitVdSpec(appCtx, p);
                        boolean wantCrop = spec[3] != 0;
                        if (spec[0] != vdWidth || spec[1] != vdHeight || spec[2] != vdDpi || wantCrop != magicCenterCrop) {
                            vdWidth = spec[0];
                            vdHeight = spec[1];
                            vdDpi = spec[2];
                            magicCenterCrop = wantCrop;
                            ui.post(new Runnable() {
                                public void run() {
                                    if (!released) {
                                        SurfaceTexture st = textureView.getSurfaceTexture();
                                        if (st != null) st.setDefaultBufferSize(vdWidth, vdHeight);
                                        applyTextureCropTransform(textureView.getWidth(), textureView.getHeight());
                                    }
                                }
                            });
                            HanWindowBridge.resizeVirtualDisplay(id, vdWidth, vdHeight, vdDpi);
                        }
                    }
                    if (move) HanWindowBridge.movePackageToDisplay(appCtx, p, id);
                    else HanWindowBridge.launchOnDisplay(appCtx, id, p, cmp);
                    ui.postDelayed(new Runnable() {
                        public void run() {
                            if (!released && loadingTv.getVisibility() == VISIBLE) {
                                loadingTv.setVisibility(GONE);
                            }
                        }
                    }, 1600L);
                }
            });
        } else if (textureView.isAvailable()) {
            onTextureReady(textureView.getSurfaceTexture(), textureView.getWidth(), textureView.getHeight());
        }
    }

    /** Temporarily suspends GPU surface rendering when HanSpace goes to background without losing VD state. */
    public void pauseSurface() {
        int id = displayId;
        if (id > 0) {
            HanWindowBridge.setVirtualDisplaySurface(id, null);
        }
    }

    /** Restores live GPU surface rendering when HanSpace returns to foreground, re-pulling the hosted nav app if it moved back to display 0. */
    public void resumeSurface() {
        if (released) return;
        final int id = displayId;
        if (id > 0 && textureView.isAvailable()) {
            SurfaceTexture st = textureView.getSurfaceTexture();
            if (st != null) {
                st.setDefaultBufferSize(vdWidth, vdHeight);
                applyTextureCropTransform(textureView.getWidth(), textureView.getHeight());
                if (activeSurface != null) {
                    try { activeSurface.release(); } catch (Throwable ignored) { }
                }
                activeSurface = new Surface(st);
                HanWindowBridge.setVirtualDisplaySurface(id, activeSurface);
            }
            final String pkg = hostedPkg;
            if (!portraitPhoneMode && pkg != null && pkg.length() > 0) {
                final Context appCtx = getContext().getApplicationContext() != null
                        ? getContext().getApplicationContext() : getContext();
                runAsync(new Runnable() {
                    public void run() {
                        String topOnVd = HanWindowBridge.getTopPackageOnDisplay(id);
                        if (!pkg.equals(topOnVd)) {
                            HanWindowBridge.movePackageToDisplay(appCtx, pkg, id);
                        }
                    }
                });
            }
        }
    }

    public void expandToFullscreen() {
        final String pkg = hostedPkg;
        final int id = displayId;
        final Host h = host;
        released = true;
        displayId = -1;
        if (portraitPhoneMode) HanWindowBridge.setHostedPortraitPkg("");
        else HanWindowBridge.setHostedCenterNavPkg("");
        if (activeSurface != null) {
            try { activeSurface.release(); } catch (Throwable ignored) { }
            activeSurface = null;
        }
        runAsync(new Runnable() {
            public void run() {
                if (pkg != null && pkg.length() > 0) {
                    boolean moved = HanWindowBridge.movePackageToDisplay(getContext(), pkg, 0);
                    if (!moved) {
                        try {
                            Intent li = getContext().getPackageManager().getLaunchIntentForPackage(pkg);
                            if (li != null) {
                                li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                getContext().startActivity(li);
                            }
                        } catch (Throwable ignored) { }
                    }
                }
                if (id > 0) {
                    try { Thread.sleep(180L); } catch (InterruptedException ignored) { }
                    HanWindowBridge.releaseVirtualDisplay(id);
                }
            }
        });
        if (h != null) h.onExpandToFullscreen(pkg, id);
    }

    public void closeAndRelease(boolean userDismissed) {
        closeInternal(userDismissed);
    }

    private void closeInternal(boolean userDismissed) {
        final String pkg = hostedPkg;
        final int id = displayId;
        final Host h = host;
        released = true;
        displayId = -1;
        hostedPkg = "";
        if (portraitPhoneMode) HanWindowBridge.setHostedPortraitPkg("");
        else HanWindowBridge.setHostedCenterNavPkg("");
        if (pendingResizeSync != null) {
            ui.removeCallbacks(pendingResizeSync);
            pendingResizeSync = null;
        }
        if (activeSurface != null) {
            try { activeSurface.release(); } catch (Throwable ignored) { }
            activeSurface = null;
        }
        if (id > 0) {
            final boolean isCenterNav = !portraitPhoneMode;
            final Context appCtx = getContext().getApplicationContext() != null
                    ? getContext().getApplicationContext() : getContext();
            runAsync(new Runnable() {
                public void run() {
                    HanWindowBridge.releaseVirtualDisplay(id);
                    // Closing Center Nav keeps AutoMap running in background for voice/HUD,
                    // but immediately ensures HanSpace stays front on display 0 instead of letting AutoMap pop fullscreen.
                    if (isCenterNav) {
                        try { Thread.sleep(120L); } catch (InterruptedException ignored) { }
                        HanWindowBridge.movePackageToDisplay(appCtx, appCtx.getPackageName(), 0);
                    }
                }
            });
        }
        if (h != null) h.onClosed(pkg, userDismissed);
    }

    private void onTextureReady(SurfaceTexture st, int viewW, int viewH) {
        if (st == null || released) return;
        if (!portraitPhoneMode && viewW >= 240 && viewH >= 240) {
            vdWidth = viewW;
            vdHeight = viewH;
        }
        st.setDefaultBufferSize(vdWidth, vdHeight);
        if (activeSurface != null) {
            try { activeSurface.release(); } catch (Throwable ignored) { }
        }
        activeSurface = new Surface(st);

        if (displayId > 0) {
            HanWindowBridge.setVirtualDisplaySurface(displayId, activeSurface);
            return;
        }
        if (creatingVd) return;
        creatingVd = true;
        final SurfaceTexture stRef = st;
        final int initW = viewW;
        final int initH = viewH;
        final String pkg = hostedPkg;
        final String cmp = hostedCmp;
        final boolean move = moveExistingMode;
        final String vdName = portraitPhoneMode ? "han_phone_float" : "han_nav_float";
        final Context appCtx = getContext().getApplicationContext() != null
                ? getContext().getApplicationContext() : getContext();
        runAsync(new Runnable() {
            public void run() {
                int created = -1;
                try {
                    if (portraitPhoneMode && pkg != null && pkg.length() > 0) {
                        int[] spec = resolvePortraitVdSpec(appCtx, pkg);
                        vdWidth = spec[0];
                        vdHeight = spec[1];
                        vdDpi = spec[2];
                        magicCenterCrop = spec[3] != 0;
                        ui.post(new Runnable() {
                            public void run() {
                                if (!released) {
                                    stRef.setDefaultBufferSize(vdWidth, vdHeight);
                                    applyTextureCropTransform(textureView.getWidth() > 0 ? textureView.getWidth() : initW,
                                            textureView.getHeight() > 0 ? textureView.getHeight() : initH);
                                }
                            }
                        });
                    }
                    final Surface surf = activeSurface;
                    created = HanWindowBridge.createVirtualDisplay(appCtx, vdName, vdWidth, vdHeight, vdDpi, surf);
                    if (created > 0 && !released) {
                        displayId = created;
                        if (pkg != null && pkg.length() > 0) {
                            if (move) HanWindowBridge.movePackageToDisplay(appCtx, pkg, created);
                            else HanWindowBridge.launchOnDisplay(appCtx, created, pkg, cmp);
                        }
                        ui.postDelayed(new Runnable() {
                            public void run() {
                                if (!released && loadingTv.getVisibility() == VISIBLE) {
                                    loadingTv.setVisibility(GONE);
                                }
                            }
                        }, 1800L);
                    } else if (created > 0) {
                        HanWindowBridge.releaseVirtualDisplay(created);
                    } else {
                        ui.post(new Runnable() {
                            public void run() {
                                if (!released) loadingTv.setText("Shizuku 浮窗桥接未就绪");
                            }
                        });
                    }
                } finally {
                    creatingVd = false;
                }
            }
        });
    }

    /**
     * Resolves optimal VirtualDisplay geometry [w, h, dpi, isMagicHalfCrop] for a portrait app:
     * 1) BYD MagicWindow apps (106 Chinese apps like Quark, WeChat, Xiaohongshu, Bilibili, Taobao):
     *    BYD slices them into center 50% width ([W/4..3W/4]); creating a 1440x1280 @ 300dpi VD gives
     *    the app a native 720x1280 (384dp x 682dp) 9:16 canvas, cropped edge-to-edge on GPU!
     * 2) Car/tablet-scaled portrait apps (launcher NOSENSOR=5 or awemenplay): 720x1280 @ 200dpi (576dp wide)
     *    so large typography tabs ("同城 · 关注 · 推荐") fit cleanly without clipping.
     * 3) Standard Android phone apps (v2rayNG, Xunlei, Salt Player, ADBHelper, StreamMusic):
     *    720x1280 @ 280dpi (411dp x 731dp flagship smartphone density).
     */
    private int[] resolvePortraitVdSpec(Context ctx, String pkg) {
        if (HanWindowBridge.isMagicWindowApp(ctx, pkg)) {
            return new int[]{1440, 1280, 300, 1};
        }
        int dpi = 280;
        try {
            if ("com.ss.android.ugc.awemenplay".equals(pkg)) {
                dpi = 190;
            } else {
                PackageManager pm = ctx.getPackageManager();
                Intent li = pm != null ? pm.getLaunchIntentForPackage(pkg) : null;
                ResolveInfo ri = li != null ? pm.resolveActivity(li, 0) : null;
                if (ri != null && ri.activityInfo != null
                        && ri.activityInfo.screenOrientation == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_NOSENSOR) {
                    dpi = 200;
                }
            }
        } catch (Throwable ignored) { }
        return new int[]{720, 1280, dpi, 0};
    }

    private void applyTextureCropTransform(int viewW, int viewH) {
        if (textureView == null || viewW <= 0 || viewH <= 0) return;
        android.graphics.Matrix m = new android.graphics.Matrix();
        if (magicCenterCrop) {
            // Center 50% crop (with tiny 1.5% overscan to hide BYD MagicWindow's 2px compat edge)
            m.setScale(2.03f, 1.0f, viewW * 0.5f, viewH * 0.5f);
        }
        textureView.setTransform(m);
    }

    private void scheduleVdResize(final SurfaceTexture st, final int w, final int h) {
        if (pendingResizeSync != null) ui.removeCallbacks(pendingResizeSync);
        pendingResizeSync = new Runnable() {
            public void run() {
                pendingResizeSync = null;
                if (released || displayId <= 0) return;
                vdWidth = w;
                vdHeight = h;
                if (st != null) st.setDefaultBufferSize(w, h);
                final int id = displayId;
                runAsync(new Runnable() {
                    public void run() {
                        HanWindowBridge.resizeVirtualDisplay(id, w, h, vdDpi);
                    }
                });
            }
        };
        ui.postDelayed(pendingResizeSync, 140L);
    }

    private void loadAppHeaderIcon(String pkg) {
        try {
            PackageManager pm = getContext().getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            Drawable icon = pm.getApplicationIcon(ai);
            if (icon != null) appIconIv.setImageDrawable(icon);
        } catch (Throwable ignored) { }
    }

    private static String resolveLaunchComponent(Context ctx, String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            Intent li = pm.getLaunchIntentForPackage(pkg);
            if (li != null && li.getComponent() != null) {
                return li.getComponent().flattenToShortString();
            }
            if (li != null) {
                ResolveInfo ri = pm.resolveActivity(li, 0);
                if (ri != null && ri.activityInfo != null) {
                    return ri.activityInfo.packageName + "/" + ri.activityInfo.name;
                }
            }
        } catch (Throwable ignored) { }
        return "";
    }

    /** Crisp desktop-card style translucent glass SVG icon button (zero text). */
    private FrameLayout iconActionBtn(HanDockIcons.IconKind kind, String desc,
                                      boolean accentTint, boolean leftMargin, boolean overlayStyle,
                                      OnClickListener click) {
        FrameLayout btn = new FrameLayout(getContext());
        btn.setContentDescription(desc);
        int fill = accentTint
            ? (light ? 0x282563EB : 0x3838BDF8)
            : (overlayStyle ? (light ? 0x100F235E : 0x16FFFFFF) : (light ? 0x140F235E : 0x18FFFFFF));
        int rim = accentTint
            ? (light ? 0x552563EB : 0x6638BDF8)
            : (overlayStyle ? 0x00000000 : HanSpace.glassRim(light));
        btn.setBackground(round(fill, 9.5f, rim));

        int iconCol = accentTint
            ? (light ? 0xFF1D4ED8 : 0xFF7DD3FC)
            : (light ? 0xFF122342 : 0xF2F0F7FF);
        HanDockIcons.IconView iv = new HanDockIcons.IconView(getContext(), kind, iconCol);
        iv.setStrokeDp(kind == HanDockIcons.IconKind.EXPAND ? 1.75f : 1.85f);
        int icSz = kind == HanDockIcons.IconKind.CLOSE ? px(13.5f) : px(14.5f);
        btn.addView(iv, new LayoutParams(icSz, icSz, Gravity.CENTER));
        btn.setOnClickListener(click);
        HanMotion.attachPressFeedback(btn);

        int btnSz = px(29);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(btnSz, btnSz);
        if (leftMargin) lp.leftMargin = px(overlayStyle ? 4 : 5);
        btn.setLayoutParams(lp);
        return btn;
    }

    private GradientDrawable round(int fill, float radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(radiusDp));
        if ((stroke >>> 24) > 0) g.setStroke(Math.max(1, px(1)), stroke);
        return g;
    }

    private int px(float dp) {
        return Math.round(dp * k);
    }

    private static void runAsync(Runnable r) {
        new Thread(r, "HanFloatVdOp").start();
    }
}
