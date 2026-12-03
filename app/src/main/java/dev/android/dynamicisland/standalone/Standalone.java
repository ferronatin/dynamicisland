package dev.android.dynamicisland.standalone;

import android.accessibilityservice.AccessibilityService;
import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;
import android.text.TextUtils;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Root-free mode: the app runs the island itself instead of being loaded into System UI by LSPosed.
 *
 * <p>The island lives in the app's own {@code :island} process, owned by {@link IslandAccessibilityService} (which may
 * draw an overlay above the status bar, see which app is in front and whether the shade is open) and fed by
 * {@link IslandNotificationListener} (notifications and media sessions). Everything uses ordinary Android permissions
 * the user grants in Settings: no root, no LSPosed, no ADB.
 *
 * <p>{@link #ACTIVE} is set by {@link IslandApp} in the app's own processes only. When the same code is loaded into
 * System UI as an LSPosed module the app's {@code Application} is never created there, so the flag stays false and the
 * module behaves exactly as before.
 */
public final class Standalone {
    /** True in the app's own processes (settings and island), false inside System UI (LSPosed module). */
    public static volatile boolean ACTIVE;
    /** True in the {@code :island} process, where the island window and its sources run. */
    public static volatile boolean ISLAND_PROCESS;

    public static final String ISLAND_PROCESS_SUFFIX = ":island";
    /** Sent by the settings app to restart the island process (the root-free "restart System UI"). */
    public static final String ACTION_RESTART = "dev.android.dynamicisland.standalone.RESTART";
    /** Sent by the settings app after every saved change, so the island reads the settings at once. */
    public static final String ACTION_SETTINGS_CHANGED = "dev.android.dynamicisland.standalone.SETTINGS_CHANGED";

    private static final String REPORT_FILE = "island_report.txt";
    private static final String STATUS_FILE = "island_status_ack.txt";

    /** The running accessibility service, null while it is off. Island process only. */
    public static volatile AccessibilityService service;
    /**
     * Where One UI's status bar icons end, in screen pixels: the right edge of the clock and notification icons left of
     * the camera, and the left edge of the system icons right of it. -1 while unknown. The island cannot hide those
     * icons without root, so its pill keeps to the free gap between them (see {@link #limitPillWidthDp}).
     */
    public static volatile int statusBarFreeLeft = -1;
    public static volatile int statusBarFreeRight = -1;
    /** Room kept between the pill and the nearest status bar icon. */
    private static final float ICON_MARGIN_DP = 4.0f;
    private static final int MIN_FREE_DP = 64;

    /**
     * The widest the compact pill may be, in dp, so it stays clear of the status bar icons around {@code centerX};
     * {@code userMaxDp} (0 = automatic) is kept when it is already narrower.
     */
    public static int limitPillWidthDp(int userMaxDp, float centerX, float density) {
        int left = statusBarFreeLeft;
        int right = statusBarFreeRight;
        if (left < 0 || right < 0 || right <= left || density <= 0) {
            return userMaxDp;
        }
        float half = Math.min(centerX - left, right - centerX) - (ICON_MARGIN_DP * density);
        if (half <= 0) {
            return userMaxDp;
        }
        // never thinner than the smallest pill the island draws (with many icons it may touch them a little)
        int freeDp = Math.max(MIN_FREE_DP, (int) Math.floor((2.0f * half) / density));
        return userMaxDp > 0 ? Math.min(userMaxDp, freeDp) : freeDp;
    }

    /** The connected notification listener, null while it is not connected. Island process only. */
    public static volatile IslandNotificationListener listener;

    private Standalone() {
    }

    static void init(Application app) {
        if ("robolectric".equals(android.os.Build.FINGERPRINT)) {
            return; // the unit tests exercise the module as it runs inside System UI
        }
        ACTIVE = true;
        String process = Application.getProcessName();
        ISLAND_PROCESS = process != null && process.endsWith(ISLAND_PROCESS_SUFFIX);
    }

    /** Component of the notification listener, which also unlocks {@code MediaSessionManager.getActiveSessions}. */
    public static ComponentName listenerComponent(Context ctx) {
        return new ComponentName(ctx.getPackageName(), IslandNotificationListener.class.getName());
    }

    public static ComponentName accessibilityComponent(Context ctx) {
        return new ComponentName(ctx.getPackageName(), IslandAccessibilityService.class.getName());
    }

    /** Whether the user switched the island's accessibility service on. */
    public static boolean accessibilityEnabled(Context ctx) {
        try {
            String enabled = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) return false;
            ComponentName mine = accessibilityComponent(ctx);
            TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
            splitter.setString(enabled);
            for (String entry : splitter) {
                ComponentName component = ComponentName.unflattenFromString(entry);
                if (mine.equals(component)) return true;
            }
        } catch (RuntimeException ignored) {
            // unreadable setting: report off
        }
        return false;
    }

    /** Whether the user granted notification access to the island's listener. */
    public static boolean notificationAccessGranted(Context ctx) {
        try {
            android.app.NotificationManager nm = ctx.getSystemService(android.app.NotificationManager.class);
            return nm != null && nm.isNotificationListenerAccessGranted(listenerComponent(ctx));
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ---- diagnostics between the island process and the settings process ----------------------

    /** The diagnostics report the island process left, or null. */
    public static String readReport(Context ctx) {
        return readFile(ctx, REPORT_FILE);
    }

    public static void writeReport(Context ctx, String text) {
        writeFile(ctx, REPORT_FILE, text);
    }

    public static String readStatus(Context ctx) {
        return readFile(ctx, STATUS_FILE);
    }

    public static void writeStatus(Context ctx, String text) {
        writeFile(ctx, STATUS_FILE, text);
    }

    private static String readFile(Context ctx, String name) {
        File file = new File(ctx.getFilesDir(), name);
        if (!file.isFile()) return null;
        try (FileInputStream in = new FileInputStream(file)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void writeFile(Context ctx, String name, String text) {
        try {
            File dir = ctx.getFilesDir();
            File tmp = new File(dir, name + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8));
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(new File(dir, name));
        } catch (Throwable ignored) {
            // diagnostics are best effort
        }
    }
}
