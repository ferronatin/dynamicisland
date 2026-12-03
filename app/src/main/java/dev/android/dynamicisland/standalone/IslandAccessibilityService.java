package dev.android.dynamicisland.standalone;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import dev.android.dynamicisland.island.IslandController;
import dev.android.dynamicisland.xposed.XLog;
import java.util.List;

/**
 * Owner of the root-free island. An accessibility service may add a {@code TYPE_ACCESSIBILITY_OVERLAY} window, which
 * sits above the status bar and the camera cutout without any special permission, so the island can be drawn exactly
 * where the module draws it inside System UI. The service also tells the island what System UI's hooks would: the
 * screen going off and on, the lock screen, the app in front and whether the notification shade is pulled down.
 *
 * <p>It runs in the {@code :island} process. Switching the service off ends that process, which takes the island
 * window and every listener with it; switching it on starts a fresh one.
 */
public final class IslandAccessibilityService extends AccessibilityService {
    /** Window changes come in bursts; the windows are looked at once per burst. */
    private static final long WINDOW_SCAN_DELAY_MS = 120;
    /** A System UI window at least this tall (part of the screen) is the pulled-down shade. */
    private static final float SHADE_MIN_HEIGHT = 0.55f;
    private static final String SYSTEM_UI = "com.android.systemui";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable windowScan = this::scanWindows;
    private IslandController controller;
    private boolean shadeOpen;
    private String lastForeground;
    private BroadcastReceiver screenReceiver;
    private BroadcastReceiver restartReceiver;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        Standalone.service = this;
        XLog.event("accessibility service connected");
        try {
            controller = IslandController.init(this, getClassLoader());
        } catch (Throwable t) {
            XLog.e("island controller failed to start", t);
            return;
        }
        registerReceivers();
        main.post(this::applyPowerState);
        IslandNotificationListener listener = Standalone.listener;
        if (listener != null) listener.scheduleSnapshot();
        scanWindows();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || controller == null) return;
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED || type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            main.removeCallbacks(windowScan);
            main.postDelayed(windowScan, WINDOW_SCAN_DELAY_MS);
        }
    }

    @Override
    public void onInterrupt() {
        // no spoken feedback to stop
    }

    @Override
    public boolean onUnbind(Intent intent) {
        endProcessSoon();
        return false;
    }

    @Override
    public void onDestroy() {
        Standalone.service = null;
        super.onDestroy();
        endProcessSoon();
    }

    /** The island window belongs to this service: without it, the whole island process goes away. */
    private void endProcessSoon() {
        main.postDelayed(() -> Process.killProcess(Process.myPid()), 300);
    }

    // ---- what System UI's hooks would tell the island -----------------------------------------

    private void registerReceivers() {
        screenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                    controller.setSleeping(true);
                    controller.setDozing(true);
                    controller.finishSleeping();
                } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                    applyPowerState();
                } else if (Intent.ACTION_USER_PRESENT.equals(action)) {
                    controller.setBarState(0);
                }
            }
        };
        IntentFilter screen = new IntentFilter();
        screen.addAction(Intent.ACTION_SCREEN_OFF);
        screen.addAction(Intent.ACTION_SCREEN_ON);
        screen.addAction(Intent.ACTION_USER_PRESENT);
        try {
            registerReceiver(screenReceiver, screen, Context.RECEIVER_EXPORTED);
        } catch (Throwable t) {
            XLog.e("screen receiver failed", t);
        }
        restartReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                XLog.event("restart asked by the settings app");
                // the system binds the accessibility service again in a fresh process
                Process.killProcess(Process.myPid());
            }
        };
        try {
            registerReceiver(restartReceiver, new IntentFilter(Standalone.ACTION_RESTART), Context.RECEIVER_NOT_EXPORTED);
        } catch (Throwable t) {
            XLog.e("restart receiver failed", t);
        }
    }

    /** Screen on or off, and whether the lock screen is up, as they are right now. */
    private void applyPowerState() {
        if (controller == null) return;
        PowerManager pm = getSystemService(PowerManager.class);
        KeyguardManager km = getSystemService(KeyguardManager.class);
        boolean interactive = pm == null || pm.isInteractive();
        boolean locked = km != null && km.isKeyguardLocked();
        if (interactive) {
            controller.setDozing(false);
            controller.setSleeping(false);
        } else {
            controller.setSleeping(true);
            controller.setDozing(true);
            controller.finishSleeping();
        }
        controller.setBarState(locked ? 1 : 0);
    }

    /** The app in front and the shade, read from the windows on screen. */
    private void scanWindows() {
        if (controller == null) return;
        List<AccessibilityWindowInfo> windows;
        try {
            windows = getWindows();
        } catch (Throwable t) {
            XLog.once("IslandAccessibilityService.getWindows", t);
            return;
        }
        if (windows == null) return;
        Rect screen = new Rect();
        try {
            screen.set(getSystemService(android.view.WindowManager.class).getCurrentWindowMetrics().getBounds());
        } catch (Throwable ignored) {
            // no size: the shade check below stays off
        }
        boolean shade = false;
        String foreground = null;
        Rect bounds = new Rect();
        KeyguardManager km = getSystemService(KeyguardManager.class);
        boolean locked = km != null && km.isKeyguardLocked();
        for (AccessibilityWindowInfo window : windows) {
            if (window == null) continue;
            int type = window.getType();
            if (type == AccessibilityWindowInfo.TYPE_APPLICATION && foreground == null && (window.isActive() || window.isFocused())) {
                foreground = packageOf(window);
            } else if (type == AccessibilityWindowInfo.TYPE_SYSTEM && !locked && screen.height() > 0) {
                window.getBoundsInScreen(bounds);
                if (bounds.top <= 0 && bounds.height() >= screen.height() * SHADE_MIN_HEIGHT) {
                    String pkg = packageOf(window);
                    shade |= pkg == null || SYSTEM_UI.equals(pkg);
                }
            }
        }
        if (shade != shadeOpen) {
            shadeOpen = shade;
            controller.setShadeExpansion(shade ? 1.0f : 0.0f);
        }
        if (foreground != null && !foreground.equals(lastForeground)) {
            lastForeground = foreground;
            OngoingStore.baseActivityComponentName = new ComponentName(foreground, "");
            controller.requestRefresh();
        }
    }

    private static String packageOf(AccessibilityWindowInfo window) {
        try {
            AccessibilityNodeInfo root = window.getRoot();
            if (root == null) return null;
            CharSequence pkg = root.getPackageName();
            return pkg == null ? null : pkg.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    /** For the island: pull the notification shade down (a swipe down on the collapsed island). */
    public static boolean openNotificationShade() {
        AccessibilityService service = Standalone.service;
        return service != null && service.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
    }
}
