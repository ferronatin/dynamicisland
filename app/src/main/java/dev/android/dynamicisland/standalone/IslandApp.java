package dev.android.dynamicisland.standalone;

import android.app.Application;
import android.util.Log;

/**
 * The app's {@code Application}. Only ever created in the app's own processes, which is how {@link Standalone#ACTIVE}
 * tells the root-free island apart from the LSPosed module running inside System UI.
 */
public final class IslandApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Standalone.init(this);
        if (Standalone.ISLAND_PROCESS) {
            liftHiddenApiLimits();
        }
    }

    /**
     * The island's window code uses a few framework calls that are not in the public SDK (the touchable region of the
     * overlay, Samsung's view blur). {@code HiddenApiBypass} makes them reachable from an ordinary app without root;
     * every such call is guarded, so the island still works (with fewer effects) when this fails.
     */
    private static void liftHiddenApiLimits() {
        try {
            Class.forName("org.lsposed.hiddenapibypass.HiddenApiBypass")
                    .getMethod("addHiddenApiExemptions", String[].class)
                    .invoke(null, (Object) new String[] {"L"});
        } catch (Throwable t) {
            Log.w("DynamicIsland", "hidden API exemptions unavailable", t);
        }
    }
}
