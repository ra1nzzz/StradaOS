package com.stradaos.hanspace;

import android.content.Context;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * L5 Composition Root for BYD vehicle domain services.
 *
 * Subscribes downstream domain consumers ({@link BydTripLedger}, {@link BydSentryTelemetry},
 * {@link BydBlindSpotController}, {@link BydAutomationEngine}) to {@link BydHal}'s snapshot bus
 * idempotently across all process entry points, keeping {@link BydHal} free of upward domain dependencies.
 */
public final class BydVehicleCoordinator {

    private static final AtomicBoolean ATTACHED = new AtomicBoolean(false);

    private static final BydHal.SnapshotObserver DOMAIN_PIPELINE = new BydHal.SnapshotObserver() {
        @Override
        public void onSnapshot(Context c, BydHal.Snapshot s) {
            if (c == null || s == null) return;
            try {
                BydTripLedger ledger = BydTripLedger.getInstance(c);
                if (s.demoMode) {
                    ledger.seedDemoHistoryIfEmpty(s.trim, s.timestampMs);
                }
                ledger.onSnapshot(s);
            } catch (Throwable ignored) { }
            try {
                BydSentryTelemetry.getInstance(c).onSnapshot(c, s, s.timestampMs);
            } catch (Throwable ignored) { }
            try {
                BydBlindSpotController.onSnapshot(c, s);
            } catch (Throwable ignored) { }
            try {
                BydAutomationEngine.getInstance(c).onSnapshot(c, s);
            } catch (Throwable ignored) { }
            try {
                DshGoProactiveHub.getInstance(c).onSnapshot(c, s);
            } catch (Throwable ignored) { }
        }
    };

    private BydVehicleCoordinator() { }

    /** Thread-safely and idempotently attaches all BYD vehicle domain observers to BydHal. */
    public static void attach(Context ctx) {
        if (!ATTACHED.compareAndSet(false, true)) return;
        BydHal.addSnapshotObserver(DOMAIN_PIPELINE);
    }
}
