package dev.android.dynamicisland.standalone;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Root-free stand-in for One UI's {@code OngoingActivityDataHelper}, the store the Now Bar reads inside System UI.
 *
 * <p>The island's {@code OaSource} reads that store by reflection, by field name. Inside System UI the fields are
 * Samsung's; here they are filled from the notifications the {@link IslandNotificationListener} sees, so the very
 * same card code (pill, live card, chronometer, progress, buttons) draws timers, navigation, recordings, deliveries
 * and every other One UI live notification exactly as the module does. Main thread only.
 */
public final class OngoingStore {
    // ---- the fields OaReader reads (names must match Samsung's) --------------------------------

    public static final List<Object> mOngoingActivityLists = new ArrayList<>();
    public static final List<Object> hiddenOngoingActivityDataList = new ArrayList<>();
    public static final Map<String, Object> onlyShownNowbarItemMap = new HashMap<>();
    public static final List<ComponentName> pipEnabledComponentNameList = new ArrayList<>();
    /** The app in front, from the accessibility service; the island hides an app's own card while it is open. */
    public static volatile ComponentName baseActivityComponentName;

    /** Samsung's live-notification extras all start with this. */
    private static final String SAMSUNG_LIVE_PREFIX = "android.ongoingActivityNoti.";
    /** Notification.FLAG_PROMOTED_ONGOING (Android 16): those go to the island's promoted-notification source. */
    private static final int FLAG_PROMOTED_ONGOING = 0x00040000;
    private static final List<String> LIVE_PACKAGES = Arrays.asList(
            "com.sec.android.app.clockpackage", "com.google.android.deskclock", "com.sec.android.app.voicenote");

    /** One activity, with the field names OaActivity / OaCardBuilder read. */
    public static final class Data {
        public String mNotiID;
        public String mPackageName;
        public PendingIntent mPendingIntent;
        public Entry mNotificationEntry;
        public int mUserId;
        public Long mWhen;
        public String mAppName;
        public Icon mChipIcon;
        public Integer mChipBackground;
        public boolean mIsMediaOngoingData;
        public int mStyle;
        public List<Notification.Action> mActions;
        /** Posting time of the notification this data was made from: a newer posting makes a new data object. */
        final long postTime;

        Data(long postTime) {
            this.postTime = postTime;
        }
    }

    /** Stand-in for System UI's NotificationEntry: OaActivity takes the posting from its {@code mSbn}. */
    public static final class Entry {
        public StatusBarNotification mSbn;
    }

    private static final Map<String, Data> BY_KEY = new HashMap<>();
    private static final Map<String, String> LABELS = new HashMap<>();

    private OngoingStore() {
    }

    /** Rebuilds the store from the current notifications; keeps the data object of a posting that did not change. */
    static void update(Context ctx, List<StatusBarNotification> all) {
        Map<String, Data> next = new HashMap<>();
        List<Object> showing = new ArrayList<>();
        for (StatusBarNotification sbn : all) {
            if (sbn == null || !qualifies(ctx, sbn)) continue;
            Data data = BY_KEY.get(sbn.getKey());
            if (data == null || data.postTime != sbn.getPostTime()) {
                data = build(ctx, sbn);
            }
            next.put(sbn.getKey(), data);
            showing.add(data);
        }
        BY_KEY.clear();
        BY_KEY.putAll(next);
        mOngoingActivityLists.clear();
        mOngoingActivityLists.addAll(showing);
    }

    /** A notification One UI would put in the Now Bar / status bar capsule. */
    static boolean qualifies(Context ctx, StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (n == null || ctx.getPackageName().equals(sbn.getPackageName())) return false;
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;
        if ((n.flags & FLAG_PROMOTED_ONGOING) != 0) return false;
        Bundle extras = n.extras;
        if (extras == null) return false;
        String template = extras.getString(Notification.EXTRA_TEMPLATE);
        if (template != null && (template.endsWith("$MediaStyle") || template.endsWith("$DecoratedMediaCustomViewStyle")
                || template.endsWith("$CallStyle"))) return false;
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return false;
        if (Notification.CATEGORY_CALL.equals(n.category)) return false;
        for (String key : extras.keySet()) {
            if (key != null && key.startsWith(SAMSUNG_LIVE_PREFIX)) return true;
        }
        boolean ongoing = (n.flags & Notification.FLAG_ONGOING_EVENT) != 0 || (n.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0;
        if (!ongoing) return false;
        if (Notification.CATEGORY_NAVIGATION.equals(n.category) || Notification.CATEGORY_STOPWATCH.equals(n.category)) return true;
        return LIVE_PACKAGES.contains(sbn.getPackageName()) && (extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
                || Notification.CATEGORY_ALARM.equals(n.category) || Notification.CATEGORY_STATUS.equals(n.category)
                || Notification.CATEGORY_PROGRESS.equals(n.category));
    }

    private static Data build(Context ctx, StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        Data data = new Data(sbn.getPostTime());
        data.mNotiID = sbn.getKey();
        data.mPackageName = sbn.getPackageName();
        data.mPendingIntent = n.contentIntent;
        data.mNotificationEntry = new Entry();
        data.mNotificationEntry.mSbn = sbn;
        data.mUserId = sbn.getUser() == null ? 0 : sbn.getUser().getIdentifier();
        data.mWhen = n.when > 0 && n.extras.getBoolean(Notification.EXTRA_SHOW_WHEN, false) ? n.when : null;
        data.mAppName = label(ctx, sbn.getPackageName());
        data.mChipIcon = n.getSmallIcon();
        data.mChipBackground = n.color == 0 ? null : n.color;
        data.mStyle = 0; // the island shows the notification's own card, whatever Now Bar style it asks for
        data.mActions = n.actions == null ? null : Arrays.asList(n.actions);
        return data;
    }

    private static String label(Context ctx, String pkg) {
        String cached = LABELS.get(pkg);
        if (cached != null) return cached;
        String label = pkg;
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence name = pm.getApplicationLabel(info);
            if (name != null) label = name.toString();
        } catch (Throwable ignored) {
            // not visible to this app: the package name stays
        }
        LABELS.put(pkg, label);
        return label;
    }
}
