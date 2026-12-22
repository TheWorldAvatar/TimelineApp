package uk.ac.cam.cares.jps.login;

import android.content.Context;
import android.content.Intent;
import android.util.Base64;

import org.apache.log4j.LogManager;
import org.apache.log4j.Logger;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;

/**
 * Stops one account seeing another's data. When the account that logs in differs from the last one,
 * cached results are deleted and the app is restarted, which drops everything held in memory
 * (singletons and ViewModels).
 */
final class UserSwitchGuard {
    private static final Logger LOGGER = LogManager.getLogger(UserSwitchGuard.class);
    private static final String PREFS = "last_user";
    private static final String KEY = "sub";

    // SharedPreferences files holding per-user results. Add any new cache here.
    private static final String[] USER_CACHES = {
            "exposure_segment_cache", "exposure_overview_cache", "compare_trips_cache",
            "compare_trips_traj_cache", "weekly_trends_ui_state"};

    private UserSwitchGuard() {
    }

    static void onLoggedIn(Context context, String accessToken) {
        String current;
        try {
            byte[] payload = Base64.decode(accessToken.split("\\.")[1], Base64.URL_SAFE);
            current = new JSONObject(new String(payload, StandardCharsets.UTF_8)).getString("sub");
        } catch (Exception e) {
            LOGGER.error("Could not read the user id from the token", e);
            return;
        }

        String previous = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null);
        if (current.equals(previous)) {
            return;
        }

        // commit() rather than apply(): these must be on disk before the process exits
        for (String name : USER_CACHES) {
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit();
        }
        File[] httpCache = new File(context.getCacheDir(), "volley").listFiles();
        if (httpCache != null) {
            for (File file : httpCache) {
                file.delete();
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, current).commit();

        // previous == null: first run with this check, so nothing from another account is in memory
        if (previous != null) {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
            context.startActivity(Intent.makeRestartActivityTask(launch.getComponent()));
            Runtime.getRuntime().exit(0);
        }
    }
}
