package dev.android.dynamicisland.settings;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.LinearLayout;
import dev.android.dynamicisland.R;
import dev.android.dynamicisland.standalone.Standalone;

/**
 * The root-free set-up on the settings home page: which Android permissions the island has, each a tap away from
 * the system page that grants it. Two are needed (accessibility for the window, notification access for the
 * content); the others add details. Re-read every time the page is shown (the activity re-renders on resume).
 */
final class StandaloneSetup {
    private static final int REQUEST_PERMISSION = 41;

    private StandaloneSetup() {
    }

    /** Whether the island can run at all: both required permissions are on. */
    static boolean ready(Activity activity) {
        return Standalone.accessibilityEnabled(activity) && Standalone.notificationAccessGranted(activity);
    }

    static void addTo(Activity activity, OneUi ui, LinearLayout page) {
        ui.category(page, activity.getString(R.string.standalone_permissions), activity.getString(R.string.standalone_permissions_desc));
        LinearLayout card = ui.card(page);
        row(activity, ui, card, R.string.standalone_perm_accessibility, R.string.standalone_perm_accessibility_sum,
                Standalone.accessibilityEnabled(activity), () -> openAccessibility(activity));
        row(activity, ui, card, R.string.standalone_perm_notifications, R.string.standalone_perm_notifications_sum,
                Standalone.notificationAccessGranted(activity), () -> openNotificationAccess(activity));
        row(activity, ui, card, R.string.standalone_perm_phone, R.string.standalone_perm_phone_sum,
                granted(activity, Manifest.permission.READ_PHONE_STATE), () -> request(activity, Manifest.permission.READ_PHONE_STATE));
        row(activity, ui, card, R.string.standalone_perm_nearby, R.string.standalone_perm_nearby_sum,
                granted(activity, Manifest.permission.BLUETOOTH_CONNECT), () -> request(activity, Manifest.permission.BLUETOOTH_CONNECT));
        row(activity, ui, card, R.string.standalone_perm_microphone, R.string.standalone_perm_microphone_sum,
                granted(activity, Manifest.permission.RECORD_AUDIO), () -> request(activity, Manifest.permission.RECORD_AUDIO));
        row(activity, ui, card, R.string.standalone_perm_battery, R.string.standalone_perm_battery_sum,
                unrestrictedBattery(activity), () -> openBattery(activity));
        ui.note(page, activity.getString(R.string.standalone_restricted_note));
        ui.note(page, activity.getString(R.string.standalone_popup_note));
    }

    private static void row(Activity activity, OneUi ui, LinearLayout card, int title, int summary, boolean on, Runnable open) {
        CharSequence state = activity.getString(on ? R.string.standalone_allowed : R.string.standalone_allow);
        ui.valueRow(card, activity.getString(title), activity.getString(summary) + "\n" + state, open);
    }

    private static boolean granted(Activity activity, String permission) {
        return activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private static void request(Activity activity, String permission) {
        if (granted(activity, permission)) {
            openAppDetails(activity);
        } else if (!activity.shouldShowRequestPermissionRationale(permission) && asked(activity, permission)) {
            openAppDetails(activity); // denied for good: only the app's page can change it now
        } else {
            remember(activity, permission);
            activity.requestPermissions(new String[] {permission}, REQUEST_PERMISSION);
        }
    }

    private static boolean asked(Activity activity, String permission) {
        return activity.getSharedPreferences("standalone_setup", Activity.MODE_PRIVATE).getBoolean(permission, false);
    }

    private static void remember(Activity activity, String permission) {
        activity.getSharedPreferences("standalone_setup", Activity.MODE_PRIVATE).edit().putBoolean(permission, true).apply();
    }

    private static boolean unrestrictedBattery(Activity activity) {
        PowerManager pm = activity.getSystemService(PowerManager.class);
        return pm != null && pm.isIgnoringBatteryOptimizations(activity.getPackageName());
    }

    private static void openAccessibility(Activity activity) {
        Intent detail = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS");
        detail.putExtra(Intent.EXTRA_COMPONENT_NAME, Standalone.accessibilityComponent(activity).flattenToString());
        if (!start(activity, detail)) start(activity, new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    private static void openNotificationAccess(Activity activity) {
        Intent detail = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
        detail.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, Standalone.listenerComponent(activity).flattenToString());
        if (!start(activity, detail)) start(activity, new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
    }

    @SuppressWarnings("BatteryLife")
    private static void openBattery(Activity activity) {
        if (unrestrictedBattery(activity)) {
            openAppDetails(activity);
            return;
        }
        Intent ask = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + activity.getPackageName()));
        if (!start(activity, ask)) openAppDetails(activity);
    }

    private static void openAppDetails(Activity activity) {
        start(activity, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + activity.getPackageName())));
    }

    private static boolean start(Activity activity, Intent intent) {
        try {
            activity.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    /** Ends the island process; the system starts the accessibility service again in a fresh one. */
    static void confirmRestart(Activity activity) {
        new AlertDialog.Builder(activity)
                .setTitle(R.string.standalone_restart)
                .setMessage(R.string.standalone_restart_confirm)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> restart(activity))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    static void restart(Activity activity) {
        activity.sendBroadcast(new Intent(Standalone.ACTION_RESTART).setPackage(activity.getPackageName()));
    }
}
