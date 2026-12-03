package dev.android.dynamicisland.standalone;

import android.app.Notification;
import android.app.NotificationManager;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import dev.android.dynamicisland.island.IslandController;
import dev.android.dynamicisland.xposed.XLog;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Notification access for the root-free island: feeds the island the same notification snapshots the LSPosed module
 * gets from System UI's notification list, keeps {@link OngoingStore} (the Now Bar data) in step, and lets
 * {@code MediaSessionManager} hand over the media sessions. Runs in the {@code :island} process, main thread.
 */
public final class IslandNotificationListener extends NotificationListenerService {
    /** Snapshots are coalesced: a burst of postings costs one rebuild. */
    private static final long SNAPSHOT_DELAY_MS = 60;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable snapshot = this::pushSnapshot;
    /** Postings already offered to the island as a banner card (key to post time). */
    private final Map<String, Long> offered = new HashMap<>();
    private boolean connected;

    @Override
    public void onListenerConnected() {
        connected = true;
        Standalone.listener = this;
        XLog.event("notification listener connected");
        IslandController controller = IslandController.get();
        if (controller != null) controller.onStandaloneMediaAccess();
        // what is already there is not news: it gets no banner card
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) for (StatusBarNotification sbn : active) offered.put(sbn.getKey(), sbn.getPostTime());
        } catch (Throwable ignored) {
            // nothing to remember
        }
        scheduleSnapshot();
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
        if (Standalone.listener == this) Standalone.listener = null;
        XLog.event("notification listener disconnected");
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn, RankingMap rankingMap) {
        offerBanner(sbn, rankingMap);
        scheduleSnapshot();
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn, RankingMap rankingMap, int reason) {
        if (sbn != null) offered.remove(sbn.getKey());
        scheduleSnapshot();
    }

    @Override
    public void onNotificationRankingUpdate(RankingMap rankingMap) {
        scheduleSnapshot();
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(snapshot);
        if (Standalone.listener == this) Standalone.listener = null;
        super.onDestroy();
    }

    /** Asks for a fresh snapshot soon (the controller calls this once it exists). */
    public void scheduleSnapshot() {
        main.removeCallbacks(snapshot);
        main.postDelayed(snapshot, SNAPSHOT_DELAY_MS);
    }

    private void pushSnapshot() {
        if (!connected) return;
        List<StatusBarNotification> all;
        RankingMap ranking;
        try {
            StatusBarNotification[] active = getActiveNotifications();
            all = active == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(active));
            ranking = getCurrentRanking();
        } catch (Throwable t) {
            XLog.once("IslandNotificationListener.snapshot", t);
            return;
        }
        Map<String, Integer> importance = new HashMap<>();
        Set<String> blocked = new HashSet<>();
        if (ranking != null) {
            Ranking r = new Ranking();
            for (StatusBarNotification sbn : all) {
                if (sbn != null && ranking.getRanking(sbn.getKey(), r)) {
                    importance.put(sbn.getKey(), r.getImportance());
                    if ((r.getSuppressedVisualEffects() & NotificationManager.Policy.SUPPRESSED_EFFECT_PEEK) != 0) {
                        blocked.add(sbn.getKey());
                    }
                }
            }
        }
        try {
            OngoingStore.update(this, all);
        } catch (Throwable t) {
            XLog.once("OngoingStore.update", t);
        }
        IslandController controller = IslandController.get();
        if (controller == null) return; // the accessibility service is not running: nothing to draw on
        controller.onNotificationsSnapshot(all, importance, blocked);
        IslandAccessibilityService.rescanSoon(); // notification icons in the status bar may have moved
        controller.requestRefresh();
    }

    /**
     * A new alerting notification is what System UI would show as a heads-up banner: offer it to the island, which
     * turns it into a card when its settings say so. (One UI's own banner cannot be hidden without root; choosing
     * "Brief" as the pop-up style in the phone's notification settings avoids seeing both.)
     */
    private void offerBanner(StatusBarNotification sbn, RankingMap rankingMap) {
        if (sbn == null) return;
        Notification n = sbn.getNotification();
        if (n == null || getPackageName().equals(sbn.getPackageName())) return;
        Long seen = offered.get(sbn.getKey());
        if (seen != null && ((n.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0 || seen == sbn.getPostTime())) return;
        offered.put(sbn.getKey(), sbn.getPostTime());
        if (offered.size() > 256) offered.clear();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0 || sbn.isOngoing()) return;
        if (rankingMap != null) {
            Ranking r = new Ranking();
            if (rankingMap.getRanking(sbn.getKey(), r)) {
                if (r.getImportance() < NotificationManager.IMPORTANCE_HIGH) return;
                if ((r.getSuppressedVisualEffects() & NotificationManager.Policy.SUPPRESSED_EFFECT_PEEK) != 0) return;
            }
        }
        IslandController controller = IslandController.get();
        if (controller == null) return;
        // the snapshot first, so the card decision sees the notification in the list
        pushSnapshot();
        try {
            controller.peekHeadsUp(sbn);
        } catch (Throwable t) {
            XLog.once("IslandNotificationListener.peek", t);
        }
    }

    /** The notifications now, for the controller when it starts after the listener (any thread is fine to ask). */
    public List<StatusBarNotification> current() {
        try {
            StatusBarNotification[] active = getActiveNotifications();
            return active == null ? Collections.emptyList() : Arrays.asList(active);
        } catch (Throwable t) {
            return Collections.emptyList();
        }
    }
}
