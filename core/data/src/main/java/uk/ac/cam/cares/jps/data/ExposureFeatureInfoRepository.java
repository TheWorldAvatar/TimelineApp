package uk.ac.cam.cares.jps.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.LruCache;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import uk.ac.cam.cares.jps.login.LoginRepository;
import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.network.ExposureFeatureInfoNetworkSource;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

public class ExposureFeatureInfoRepository {
    private final ExposureFeatureInfoNetworkSource networkSource;
    private final LoginRepository loginRepository;

    /** Bump to throw away every stored reply (e.g. after the agent's reply format changes). */
    private static final int CACHE_VERSION = 1;
    private static final String PREFS_NAME = "exposure_segment_cache";
    /** At most this many windows are kept on disk; the oldest saved are deleted first. */
    private static final int MAX_DISK_ENTRIES = 100;

    /**
     * Two layers:
     *  1. memory (cache): last successful reply per time window, the raw JSON string from
     *     exposure-feature-info-agent /timeline. Fast, and what the UI reads from.
     *  2. disk (prefs): the same replies in SharedPreferences, so they survive the app being closed.
     *     A memory miss falls back to disk and promotes the entry back into memory.
     * Only successful replies are stored, so a failed request never overwrites good data.
     * This repository is a Hilt @Singleton, so the memory layer is shared by every screen.
     */
    private final LruCache<String, String> cache = new LruCache<>(100);
    private final SharedPreferences prefs;
    /** Tags every disk entry with the server it came from, so switching stacks never shows old results. */
    private final String host;
    private boolean pruned = false;

    /**
     * Requests currently running, keyed by time window. If the user taps the same segment again while the
     * first request is still in flight, the new caller just waits for that request instead of starting a
     * second heavy query on the server (the agent keeps working on a request even after the app gives up on it).
     */
    private final Map<String, List<RepositoryCallback<String>>> inFlight = new HashMap<>();

    public ExposureFeatureInfoRepository(ExposureFeatureInfoNetworkSource networkSource, LoginRepository loginRepository,
                                         Context context) {
        this.networkSource = networkSource;
        this.loginRepository = loginRepository;
        Context appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.host = appContext.getString(uk.ac.cam.cares.jps.utils.R.string.host_with_port);
    }

    private static String key(long lowerbound, long upperbound) {
        return lowerbound + "-" + upperbound;
    }

    /** Disk key: version + server + window. */
    private String diskKey(String k) {
        return "v" + CACHE_VERSION + "|" + host + "|" + k;
    }

    /** @return the last reply stored for this window (this session or an earlier one), or null if none. */
    public String getCachedTimelineResults(long lowerbound, long upperbound) {
        String k = key(lowerbound, upperbound);
        String inMemory = cache.get(k);
        if (inMemory != null) return withConfiguredUnits(inMemory);

        // Memory miss (e.g. first tap after a restart): try disk. Stored as "<savedAtMs>\n<json>".
        String stored = prefs.getString(diskKey(k), null);
        if (stored == null) return null;
        int nl = stored.indexOf('\n');
        if (nl < 0) return null;
        String json = stored.substring(nl + 1);
        cache.put(k, json);
        return withConfiguredUnits(json);
    }

    private static String withConfiguredUnits(String json) {
        for (ExposureCalculationPreset preset : ExposureCalculationPreset.getAllPresets()) {
            for (ExposureCalculationPreset.CalculationRequestSpec request : preset.getRequests()) {
                if (request.getUnit().isEmpty()) continue;
                json = ExposureUnitFiller.fill(json,
                        new String[]{preset.getDisplayName(), preset.getTableName()},
                        request.getRdfTypeShortName(), request.getUnit());
            }
        }
        return json;
    }

    /** Forget a window (memory and disk), e.g. after the user recalculated exposure for that day. */
    public void invalidate(long lowerbound, long upperbound) {
        String k = key(lowerbound, upperbound);
        cache.remove(k);
        prefs.edit().remove(diskKey(k)).apply();
    }

    /** Forget everything stored, e.g. on logout so another account never sees these results. */
    public void clearAll() {
        cache.evictAll();
        prefs.edit().clear().apply();
    }

    private void store(String k, String json) {
        cache.put(k, json);
        // apply() writes to disk in the background, so this does not block the main thread
        prefs.edit().putString(diskKey(k), System.currentTimeMillis() + "\n" + json).apply();
        if (!pruned) {          // once per app start is enough to keep the disk copy bounded
            pruned = true;
            pruneDisk();
        }
    }

    /** Deletes entries from other cache versions, then the oldest ones beyond MAX_DISK_ENTRIES. */
    private void pruneDisk() {
        Map<String, ?> all = prefs.getAll();
        String currentPrefix = "v" + CACHE_VERSION + "|";
        SharedPreferences.Editor editor = prefs.edit();
        Map<String, Long> savedAt = new HashMap<>();
        for (Map.Entry<String, ?> e : all.entrySet()) {
            if (!e.getKey().startsWith(currentPrefix) || !(e.getValue() instanceof String)) {
                editor.remove(e.getKey());
                continue;
            }
            String v = (String) e.getValue();
            int nl = v.indexOf('\n');
            try {
                savedAt.put(e.getKey(), Long.parseLong(v.substring(0, nl)));
            } catch (RuntimeException ex) {      // malformed entry
                editor.remove(e.getKey());
            }
        }
        int excess = savedAt.size() - MAX_DISK_ENTRIES;
        if (excess > 0) {
            List<Map.Entry<String, Long>> byAge = new ArrayList<>(savedAt.entrySet());
            byAge.sort(Map.Entry.comparingByValue());
            for (int i = 0; i < excess; i++) editor.remove(byAge.get(i).getKey());
        }
        editor.apply();
    }

    public void getTimelineResults(long lowerbound, long upperbound, RepositoryCallback<String> callback) {
        String k = key(lowerbound, upperbound);

        synchronized (inFlight) {
            List<RepositoryCallback<String>> waiting = inFlight.get(k);
            if (waiting != null) {          // same window already being fetched: just wait for it
                waiting.add(callback);
                return;
            }
            List<RepositoryCallback<String>> callbacks = new ArrayList<>();
            callbacks.add(callback);
            inFlight.put(k, callbacks);
        }

        loginRepository.getAccessToken(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String accessToken) {
                networkSource.getTimelineResults(accessToken, lowerbound, upperbound,
                        result -> {
                            store(k, result);
                            String shown = withConfiguredUnits(result);
                            for (RepositoryCallback<String> cb : drain(k)) cb.onSuccess(shown);
                        },
                        error -> {
                            Throwable t = new Throwable("Failed to get exposure timeline results", error);
                            for (RepositoryCallback<String> cb : drain(k)) cb.onFailure(t);
                        });
            }

            @Override
            public void onFailure(Throwable error) {
                for (RepositoryCallback<String> cb : drain(k)) cb.onFailure(error);
            }
        });
    }

    private List<RepositoryCallback<String>> drain(String k) {
        synchronized (inFlight) {
            List<RepositoryCallback<String>> cbs = inFlight.remove(k);
            return cbs == null ? new ArrayList<>() : cbs;
        }
    }
}