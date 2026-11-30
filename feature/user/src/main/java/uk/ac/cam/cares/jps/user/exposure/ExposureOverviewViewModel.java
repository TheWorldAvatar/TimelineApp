package uk.ac.cam.cares.jps.user.exposure;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import dagger.hilt.android.qualifiers.ApplicationContext;
import uk.ac.cam.cares.jps.data.DatesWithTrajectoryRepository;
import uk.ac.cam.cares.jps.data.ExposureCalculationAgentRepository;
import uk.ac.cam.cares.jps.data.ExposureFeatureInfoRepository;
import uk.ac.cam.cares.jps.data.TripAgentRepository;
import uk.ac.cam.cares.jps.model.YearMonthCompositeKey;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

@HiltViewModel
public class ExposureOverviewViewModel extends ViewModel {

    /**
     * CALCULATED   - the server returned exposure results for this day.
     * RUNNING      - a calculation started from this screen is in progress.
     * MISSING      - the server answered, and there really are no results for this day.
     * UNAVAILABLE  - we could not find out (request failed / timed out / unreadable reply). This used to be
     *                shown as MISSING, which made network problems look like "not calculated".
     */
    public enum DayStatus { CALCULATED, RUNNING, MISSING, UNAVAILABLE, LOADING }
    // LOADING: the request for this day has not finished yet (rows are shown straight away and fill in one by one)
    public enum Filter { ALL, CALCULATED, MISSING }

    public static final class ConfigSummary {
        public final String dataset;
        public final String calcType;
        public final List<String> buffers;
        public final int segmentCount;

        ConfigSummary(String dataset, String calcType, List<String> buffers, int segmentCount) {
            this.dataset = dataset;
            this.calcType = calcType;
            this.buffers = buffers;
            this.segmentCount = segmentCount;
        }
    }

    public static final class DaySummary {
        public final LocalDate date;
        public final DayStatus status;
        public final int tripOrStayCount;
        public final List<ConfigSummary> configs;
        /** True when only some time windows of the day could be loaded (never cached, so it is retried). */
        public final boolean partial;

        DaySummary(LocalDate date, DayStatus status, int tripOrStayCount, List<ConfigSummary> configs) {
            this(date, status, tripOrStayCount, configs, false);
        }

        DaySummary(LocalDate date, DayStatus status, int tripOrStayCount, List<ConfigSummary> configs,
                   boolean partial) {
            this.date = date;
            this.status = status;
            this.tripOrStayCount = tripOrStayCount;
            this.configs = configs;
            this.partial = partial;
        }
    }

    private static final String TAG = "ExposureOverviewVM";

    /** Bump this to throw away every cached day (e.g. after changing how replies are parsed). */
    private static final int CACHE_VERSION = 2;
    /** A cached CALCULATED day older than this is re-fetched, because results can be added outside this app. */
    private static final long CACHE_TTL_MS = 12L * 60 * 60 * 1000;

    private static final String CACHE_PREFS_NAME = "exposure_overview_cache";
    private static final String COMPARE_CACHE_PREFS_NAME = "compare_trips_cache";
    private static final String KEY_LAST_CALC_MS = "__last_calc_ms";
    // The agent answers a whole-day request with many SPARQL queries against the stack, and when those fail
    // the agent returns HTTP 500. Several days at once made that worse, so days are requested one at a time.
    private static final int MAX_CONCURRENT_DAY_REQUESTS = 1;
    /** If a whole-day request fails, the day is requested again in this many equal time windows. */
    private static final int SPLIT_WINDOWS = 4;
    /** Stop loading the rest of the month after this many days in a row failed completely (server is down). */
    private static final int MAX_CONSECUTIVE_FAILED_DAYS = 3;

    private static final Pattern STRICT_DISTANCE_KEY =
            Pattern.compile("^\\s*\\d+(?:\\.\\d+)?\\s*(?:km|m)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DISTANCE_VALUE =
            Pattern.compile("^\\s*(\\d+(?:\\.\\d+)?)\\s*(km|m)\\s*$", Pattern.CASE_INSENSITIVE);

    private final DatesWithTrajectoryRepository datesRepository;
    private final ExposureFeatureInfoRepository exposureInfoRepository;
    private final TripAgentRepository tripAgentRepository;
    private final ExposureCalculationAgentRepository exposureCalcRepository;
    private final SharedPreferences cachePrefs;
    private final SharedPreferences compareCachePrefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    /** Cached entries are tagged with the server they came from, so switching stacks never shows old results. */
    private final String host;

    // _allDays.postValue() is asynchronous, so reading _allDays.getValue() right after posting can return the
    // previous list and updates then overwrite each other. This is the always-current copy used for updates.
    private final Object daysLock = new Object();
    private List<DaySummary> latestDays = new ArrayList<>();

    private final MutableLiveData<YearMonth> _selectedMonth = new MutableLiveData<>(YearMonth.now());
    private final MutableLiveData<Filter> _filter = new MutableLiveData<>(Filter.ALL);
    private final MutableLiveData<Boolean> _isLoading = new MutableLiveData<>(false);
    private final MutableLiveData<String> _error = new MutableLiveData<>();
    private final MutableLiveData<String> _freshnessLabel = new MutableLiveData<>("");
    private final MutableLiveData<List<DaySummary>> _allDays = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<List<DaySummary>> _visibleDays = new MutableLiveData<>(new ArrayList<>());

    public final LiveData<YearMonth> selectedMonth = _selectedMonth;
    public final LiveData<Filter> filter = _filter;
    public final LiveData<Boolean> isLoading = _isLoading;
    public final LiveData<String> error = _error;
    public final LiveData<String> freshnessLabel = _freshnessLabel;
    public final LiveData<List<DaySummary>> allDays = _allDays;
    public final LiveData<List<DaySummary>> visibleDays = _visibleDays;

    private Map<YearMonthCompositeKey, List<Integer>> cachedTrajectoryDates;
    private LocalDate latestRecordedDate;
    private final Set<LocalDate> runningDates = Collections.synchronizedSet(new HashSet<>());
    private int loadGeneration = 0;
    private long lastLoadedCalcMs = 0L;
    private boolean initialized = false;

    @Inject
    public ExposureOverviewViewModel(
            DatesWithTrajectoryRepository datesRepository,
            ExposureFeatureInfoRepository exposureInfoRepository,
            TripAgentRepository tripAgentRepository,
            ExposureCalculationAgentRepository exposureCalcRepository,
            @ApplicationContext Context context) {
        this.datesRepository = datesRepository;
        this.exposureInfoRepository = exposureInfoRepository;
        this.tripAgentRepository = tripAgentRepository;
        this.exposureCalcRepository = exposureCalcRepository;
        this.host = context.getString(uk.ac.cam.cares.jps.utils.R.string.host_with_port);
        this.cachePrefs = context.getSharedPreferences(CACHE_PREFS_NAME, Context.MODE_PRIVATE);
        this.compareCachePrefs = context.getSharedPreferences(COMPARE_CACHE_PREFS_NAME, Context.MODE_PRIVATE);
    }

    public void loadMonthIfNeeded() {
        if (!initialized) {
            initialized = true;
            YearMonth current = _selectedMonth.getValue();
            loadMonth(current != null ? current : YearMonth.now(), false);
        }
    }

    public void loadMonth(YearMonth month) {
        loadMonth(month, false);
    }

    public void refreshCurrentMonth() {
        YearMonth current = _selectedMonth.getValue();
        if (current != null) {
            loadMonth(current, true);
        }
    }

    public void refreshIfInvalidated() {
        if (!initialized) return;
        YearMonth current = _selectedMonth.getValue();
        if (current == null) return;
        long latestCalcMs = cachePrefs.getLong(KEY_LAST_CALC_MS, 0L);
        if (latestCalcMs > lastLoadedCalcMs) {
            loadMonth(current, false);
        }
    }

    public void previousMonth() {
        YearMonth current = _selectedMonth.getValue();
        if (current != null) {
            loadMonth(current.minusMonths(1), false);
        }
    }

    public void nextMonth() {
        YearMonth current = _selectedMonth.getValue();
        if (current != null && current.isBefore(YearMonth.now())) {
            loadMonth(current.plusMonths(1), false);
        }
    }

    public void setFilter(Filter newFilter) {
        if (newFilter == null) return;
        _filter.setValue(newFilter);
        applyFilter(snapshotDays(), newFilter);
    }

    public void triggerCalculationForDay(LocalDate date) {
        if (date == null || runningDates.contains(date)) return;
        String previousSignature = buildDaySignature(date);
        runningDates.add(date);
        updateSingleDayStatus(date, DayStatus.RUNNING);

        ZoneId zone = ZoneId.systemDefault();
        long lowerbound = date.atStartOfDay(zone).toInstant().toEpochMilli();
        long upperbound = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1;
        // NOTE: the generation is deliberately NOT captured here any more. Any loadMonth() while the calculation
        // runs (month change, refresh icon, or onResume after another calculation finished) bumps loadGeneration,
        // and a refresh using the old value is ignored, which left the row showing "Running" after the run had
        // finished. The refresh below therefore reads loadGeneration when the run actually ends.

        tripAgentRepository.runTripAgent(lowerbound, upperbound, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String tripResult) {
                exposureCalcRepository.triggerCalculation(lowerbound, upperbound, new RepositoryCallback<>() {
                    @Override
                    public void onSuccess(String result) {
                        runningDates.remove(date);
                        cachePrefs.edit().remove(date.toString()).apply();
                        compareCachePrefs.edit()
                                .remove(date.toString())
                                .putLong(KEY_LAST_CALC_MS, System.currentTimeMillis())
                                .apply();
                        // Allow KG/feature-info endpoint to settle before querying updated results
                        mainHandler.postDelayed(() ->
                                refreshSingleDay(date, loadGeneration, previousSignature, true), 1500L);
                    }

                    @Override
                    public void onFailure(Throwable throwable) {
                        runningDates.remove(date);
                        _error.postValue("Calculation failed for " + date + ".");
                        refreshSingleDay(date, loadGeneration, previousSignature, false);
                    }
                });
            }

            @Override
            public void onFailure(Throwable throwable) {
                runningDates.remove(date);
                _error.postValue("Trip detection failed for " + date + ".");
                refreshSingleDay(date, loadGeneration, previousSignature, false);
            }
        });
    }

    private void loadMonth(YearMonth month, boolean forceRefresh) {
        int generation = ++loadGeneration;
        lastLoadedCalcMs = cachePrefs.getLong(KEY_LAST_CALC_MS, 0L);
        _selectedMonth.setValue(month);
        _isLoading.setValue(true);
        _error.setValue(null);

        if (cachedTrajectoryDates == null || forceRefresh) {
            datesRepository.getDatesWithTrajectory(ZoneId.systemDefault().getId(), new RepositoryCallback<>() {
                @Override
                public void onSuccess(Map<YearMonthCompositeKey, List<Integer>> result) {
                    if (generation != loadGeneration) return;
                    cachedTrajectoryDates = result;
                    latestRecordedDate = findLatestRecordedDate(result);
                    fetchMonthDays(month, forceRefresh, generation);
                }

                @Override
                public void onFailure(Throwable throwable) {
                    if (generation != loadGeneration) return;
                    _isLoading.postValue(false);
                    _error.postValue("Could not load trajectory dates.");
                }
            });
        } else {
            fetchMonthDays(month, forceRefresh, generation);
        }
    }

    private void fetchMonthDays(YearMonth month, boolean forceRefresh, int generation) {
        if (generation != loadGeneration) return;

        List<LocalDate> daysWithData = getSortedDatesInMonth(month);
        if (daysWithData.isEmpty()) {
            setAllDays(new ArrayList<>());
            _freshnessLabel.postValue("No recorded trips in this month");
            _isLoading.postValue(false);
            return;
        }

        Map<LocalDate, DaySummary> dayMap = new LinkedHashMap<>();
        Queue<LocalDate> toFetch = new ArrayDeque<>();
        int cachedHits = 0;

        for (LocalDate day : daysWithData) {
            if (runningDates.contains(day)) {
                DaySummary existing = readCachedDay(day, true);
                dayMap.put(day, new DaySummary(
                        day,
                        DayStatus.RUNNING,
                        existing != null ? existing.tripOrStayCount : 0,
                        existing != null ? existing.configs : new ArrayList<>()));
                continue;
            }

            boolean isLatestDay = day.equals(latestRecordedDate);
            DaySummary cached = readCachedDay(day);
            if (!forceRefresh && !isLatestDay && cached != null) {
                dayMap.put(day, cached);
                cachedHits++;
            } else {
                toFetch.add(day);
                // show something straight away: an out-of-date result if we have one, otherwise "checking"
                DaySummary stale = readCachedDay(day, true);
                dayMap.put(day, stale != null
                        ? stale
                        : new DaySummary(day, DayStatus.LOADING, 0, new ArrayList<>()));
            }
        }

        if (toFetch.isEmpty()) {
            publishDayMap(dayMap, generation, forceRefresh, cachedHits, 0);
            return;
        }

        // the list appears immediately and each day fills in as soon as its request finishes,
        // instead of the screen staying blank until the whole month has been fetched
        publishSnapshot(dayMap, generation);

        MonthLoad load = new MonthLoad(generation, forceRefresh, toFetch, dayMap, cachedHits);
        int workers = Math.min(MAX_CONCURRENT_DAY_REQUESTS, toFetch.size());
        for (int i = 0; i < workers; i++) {
            load.next();
        }
    }

    /** One run of "fetch every uncached day of the month", worked through one day at a time. */
    private final class MonthLoad {
        private final int generation;
        private final boolean forceRefresh;
        private final Queue<LocalDate> toFetch;
        private final Map<LocalDate, DaySummary> dayMap;
        private final int cachedHits;
        private final int total;
        private int completed = 0;
        private int failed = 0;
        private int consecutiveFailed = 0;
        private boolean aborted = false;

        MonthLoad(int generation, boolean forceRefresh, Queue<LocalDate> toFetch,
                  Map<LocalDate, DaySummary> dayMap, int cachedHits) {
            this.generation = generation;
            this.forceRefresh = forceRefresh;
            this.toFetch = toFetch;
            this.dayMap = dayMap;
            this.cachedHits = cachedHits;
            this.total = toFetch.size();
        }

        void next() {
            if (generation != loadGeneration) return;
            LocalDate day;
            boolean skip;
            synchronized (this) {
                day = toFetch.poll();
                skip = aborted;
            }
            if (day == null) return;

            if (skip) {
                // the server has failed several days in a row: do not keep hammering it
                DaySummary fallback = readCachedDay(day, true);
                finishDay(day, fallback != null ? fallback
                        : new DaySummary(day, DayStatus.UNAVAILABLE, 0, new ArrayList<>()), true);
                return;
            }

            fetchDayJson(day, generation, new DayJsonCallback() {
                @Override
                public void onResult(@Nullable String json, boolean partial) {
                    DaySummary parsed = parseDayResults(day, json, partial);
                    writeCachedDay(parsed);   // only complete CALCULATED days are stored, see writeCachedDay
                    finishDay(day, parsed, parsed.status == DayStatus.UNAVAILABLE);
                }

                @Override
                public void onFailure(Throwable error) {
                    // keep an out-of-date calculated result if there is one, otherwise say we could not load it
                    DaySummary fallback = readCachedDay(day, true);
                    finishDay(day, fallback != null ? fallback
                            : new DaySummary(day, DayStatus.UNAVAILABLE, 0, new ArrayList<>()), true);
                }
            });
        }

        private void finishDay(LocalDate day, DaySummary summary, boolean isFailure) {
            if (generation != loadGeneration) return;
            boolean allDone;
            synchronized (this) {
                synchronized (dayMap) {
                    dayMap.put(day, summary);
                }
                completed++;
                if (isFailure) {
                    failed++;
                    consecutiveFailed++;
                    if (consecutiveFailed >= MAX_CONSECUTIVE_FAILED_DAYS && !aborted) {
                        aborted = true;
                        Log.w(TAG, consecutiveFailed + " days in a row failed completely; skipping the rest");
                    }
                } else {
                    consecutiveFailed = 0;
                }
                allDone = completed >= total;
            }
            if (allDone) {
                if (failed > 0) {
                    _error.postValue(aborted
                            ? "The server keeps returning errors, so loading stopped early. Tap the refresh icon to try again."
                            : "Could not load " + failed + " of " + total + " day(s). Tap the refresh icon to retry.");
                }
                publishDayMap(dayMap, generation, forceRefresh, cachedHits, total - failed);
            } else {
                publishSnapshot(dayMap, generation);
                next();
            }
        }
    }

    private interface DayJsonCallback {
        /** json is the agent's reply (possibly merged from several windows); partial = some windows failed. */
        void onResult(@Nullable String json, boolean partial);

        void onFailure(Throwable error);
    }

    /**
     * Fetches one day. If the whole-day request fails (the agent turns any failing SPARQL query into an HTTP 500,
     * so a day with many trips and stays fails as a whole), the day is requested again in smaller windows so
     * that one bad query only costs that window instead of the whole day.
     */
    private void fetchDayJson(LocalDate day, int generation, DayJsonCallback callback) {
        ZoneId zone = ZoneId.systemDefault();
        long lb = day.atStartOfDay(zone).toInstant().toEpochMilli();
        long ub = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1;

        exposureInfoRepository.getTimelineResults(lb, ub, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                if (generation != loadGeneration) return;
                callback.onResult(result, false);
            }

            @Override
            public void onFailure(Throwable throwable) {
                if (generation != loadGeneration) return;
                Log.w(TAG, "Whole-day request failed for " + day + ", trying " + SPLIT_WINDOWS
                        + " smaller windows", throwable);
                new WindowedFetch(day, lb, ub, generation, throwable, callback).next();
            }
        });
    }

    /** Requests one day in SPLIT_WINDOWS consecutive windows, one after the other, and merges the groups. */
    private final class WindowedFetch {
        private final LocalDate day;
        private final long startMs;
        private final long endMs;   // inclusive
        private final int generation;
        private final Throwable wholeDayError;
        private final DayJsonCallback callback;
        private final JSONArray merged = new JSONArray();
        private final Set<String> seenTrips = new HashSet<>();
        private int index = 0;
        private int okWindows = 0;
        private int failedWindows = 0;

        WindowedFetch(LocalDate day, long startMs, long endMs, int generation,
                      Throwable wholeDayError, DayJsonCallback callback) {
            this.day = day;
            this.startMs = startMs;
            this.endMs = endMs;
            this.generation = generation;
            this.wholeDayError = wholeDayError;
            this.callback = callback;
        }

        void next() {
            if (generation != loadGeneration) return;
            // two windows failed and none worked: the server is not going to answer this day, stop early
            if (index >= SPLIT_WINDOWS || (okWindows == 0 && failedWindows >= 2)) {
                finish();
                return;
            }
            long span = (endMs + 1 - startMs) / SPLIT_WINDOWS;
            long lb = startMs + index * span;
            long ub = (index == SPLIT_WINDOWS - 1) ? endMs : lb + span - 1;
            index++;

            exposureInfoRepository.getTimelineResults(lb, ub, new RepositoryCallback<>() {
                @Override
                public void onSuccess(String result) {
                    if (generation != loadGeneration) return;
                    if (mergeWindow(result)) okWindows++; else failedWindows++;
                    next();
                }

                @Override
                public void onFailure(Throwable throwable) {
                    if (generation != loadGeneration) return;
                    Log.w(TAG, "Window " + index + "/" + SPLIT_WINDOWS + " failed for " + day, throwable);
                    failedWindows++;
                    next();
                }
            });
        }

        private boolean mergeWindow(@Nullable String result) {
            if (result == null || result.isBlank()) return true;   // the server answered: nothing in this window
            try {
                JSONArray groups = new JSONArray(result);
                for (int i = 0; i < groups.length(); i++) {
                    JSONObject group = groups.optJSONObject(i);
                    if (group == null) continue;
                    // a trip that crosses a window boundary is returned by both windows: count it once
                    String key = group.optString("key", "");
                    if (key.startsWith("trip-") && !seenTrips.add(key)) continue;
                    merged.put(group);
                }
                return true;
            } catch (JSONException e) {
                Log.w(TAG, "Unreadable window reply for " + day + ": " + abbreviate(result), e);
                return false;
            }
        }

        private void finish() {
            if (okWindows == 0) {
                callback.onFailure(wholeDayError);
            } else {
                callback.onResult(merged.toString(), failedWindows > 0);
            }
        }
    }

    private void refreshSingleDay(LocalDate day, int expectedGeneration,
                                  String previousSignature, boolean retryOnceIfUnchanged) {
        if (expectedGeneration != loadGeneration) return;

        fetchDayJson(day, expectedGeneration, new DayJsonCallback() {
            @Override
            public void onResult(@Nullable String json, boolean partial) {
                if (expectedGeneration != loadGeneration) return;
                DaySummary updated = parseDayResults(day, json, partial);
                writeCachedDay(updated);
                replaceDayInLiveList(updated);

                if (retryOnceIfUnchanged && buildDaySignature(updated).equals(previousSignature)) {
                    mainHandler.postDelayed(() ->
                            refreshSingleDay(day, loadGeneration, previousSignature, false), 3000L);
                }
            }

            @Override
            public void onFailure(Throwable error) {
                if (expectedGeneration != loadGeneration) return;
                DaySummary cached = readCachedDay(day, true);
                if (cached != null) {
                    replaceDayInLiveList(cached);
                } else {
                    updateSingleDayStatus(day, DayStatus.UNAVAILABLE);
                }
            }
        });
    }

    private String buildDaySignature(LocalDate date) {
        for (DaySummary d : snapshotDays()) {
            if (d.date.equals(date)) return buildDaySignature(d);
        }
        return "";
    }

    private String buildDaySignature(DaySummary summary) {
        StringBuilder sb = new StringBuilder();
        sb.append(summary.status.name()).append('|').append(summary.tripOrStayCount);
        for (ConfigSummary c : summary.configs) {
            sb.append('|').append(c.dataset).append(':').append(c.calcType).append(':').append(c.buffers);
        }
        return sb.toString();
    }

    /** Publishes what has been loaded so far, without ending the loading state. */
    private void publishSnapshot(Map<LocalDate, DaySummary> dayMap, int generation) {
        if (generation != loadGeneration) return;
        List<DaySummary> sorted;
        synchronized (dayMap) {
            sorted = new ArrayList<>(dayMap.values());
        }
        sorted.sort((a, b) -> b.date.compareTo(a.date));
        setAllDays(sorted);
    }

    private void publishDayMap(Map<LocalDate, DaySummary> dayMap,
                               int generation,
                               boolean forceRefresh,
                               int cachedHits,
                               int fetchedCount) {
        if (generation != loadGeneration) return;

        List<DaySummary> sorted = new ArrayList<>(dayMap.values());
        sorted.sort((a, b) -> b.date.compareTo(a.date));

        String freshness;
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault());
        if (forceRefresh) {
            freshness = "Refreshed all " + sorted.size() + " days";
        } else if (fetchedCount > 0 && cachedHits > 0) {
            String latestNote = latestRecordedDate != null ? latestRecordedDate.format(fmt) : "latest";
            freshness = "Checked " + latestNote + " · " + cachedHits + " days from cache";
        } else if (cachedHits > 0) {
            freshness = "Loaded " + cachedHits + " days from cache · tap ↻ to re-check";
        } else {
            freshness = "Checked " + sorted.size() + " days";
        }

        _freshnessLabel.postValue(freshness);
        setAllDays(sorted);
        _isLoading.postValue(false);
    }

    private void updateSingleDayStatus(LocalDate date, DayStatus status) {
        List<DaySummary> current = snapshotDays();
        List<DaySummary> next = new ArrayList<>(current.size());
        for (DaySummary item : current) {
            if (item.date.equals(date)) {
                next.add(new DaySummary(item.date, status, item.tripOrStayCount, item.configs));
            } else {
                next.add(item);
            }
        }
        setAllDays(next);
    }

    private void replaceDayInLiveList(DaySummary replacement) {
        List<DaySummary> current = snapshotDays();
        List<DaySummary> next = new ArrayList<>(current.size());
        for (DaySummary item : current) {
            next.add(item.date.equals(replacement.date) ? replacement : item);
        }
        setAllDays(next);
    }

    /** Single place that publishes the day list, so latestDays, _allDays and _visibleDays never disagree. */
    private void setAllDays(List<DaySummary> days) {
        synchronized (daysLock) {
            latestDays = days;
        }
        _allDays.postValue(days);
        applyFilter(days, _filter.getValue());
    }

    private List<DaySummary> snapshotDays() {
        synchronized (daysLock) {
            return new ArrayList<>(latestDays);
        }
    }

    private void applyFilter(@Nullable List<DaySummary> all, @Nullable Filter activeFilter) {
        if (all == null) {
            _visibleDays.postValue(new ArrayList<>());
            return;
        }
        Filter effective = activeFilter != null ? activeFilter : Filter.ALL;
        if (effective == Filter.ALL) {
            _visibleDays.postValue(new ArrayList<>(all));
            return;
        }
        List<DaySummary> filtered = new ArrayList<>();
        for (DaySummary item : all) {
            if (effective == Filter.CALCULATED && item.status == DayStatus.CALCULATED) {
                filtered.add(item);
            } else if (effective == Filter.MISSING && item.status != DayStatus.CALCULATED
                    && item.status != DayStatus.LOADING) {
                filtered.add(item);
            }
        }
        _visibleDays.postValue(filtered);
    }

    private DaySummary parseDayResults(LocalDate day, @Nullable String json) {
        return parseDayResults(day, json, false);
    }

    private DaySummary parseDayResults(LocalDate day, @Nullable String json, boolean partial) {
        if (runningDates.contains(day)) {
            return new DaySummary(day, DayStatus.RUNNING, 0, new ArrayList<>());
        }
        // an empty body means the server answered with nothing for this day
        if (json == null || json.isBlank()) {
            return new DaySummary(day, DayStatus.MISSING, 0, new ArrayList<>());
        }

        Map<String, Set<String>> buffersByConfig = new LinkedHashMap<>();
        Map<String, Integer> countByConfig = new LinkedHashMap<>();
        int groupsWithResults = 0;

        try {
            JSONArray groups = new JSONArray(json);
            for (int i = 0; i < groups.length(); i++) {
                JSONObject group = groups.optJSONObject(i);
                if (group == null) continue;
                JSONObject results = group.optJSONObject("results");
                if (results == null || results.length() == 0) continue;

                groupsWithResults++;
                Set<String> seenInThisGroup = new HashSet<>();

                Iterator<String> datasetKeys = results.keys();
                while (datasetKeys.hasNext()) {
                    String dataset = datasetKeys.next();
                    JSONObject root = results.optJSONObject(dataset);
                    if (root == null) continue;

                    List<List<String>> leafPaths = new ArrayList<>();
                    collectLeafPaths(root, new ArrayList<>(), leafPaths);

                    for (List<String> path : leafPaths) {
                        int distanceIdx = -1;
                        for (int k = 0; k < path.size(); k++) {
                            String part = path.get(k);
                            if ("-".equals(part) || STRICT_DISTANCE_KEY.matcher(part).matches()) {
                                distanceIdx = k;
                                break;
                            }
                        }

                        String calcType;
                        String buffer;
                        if (distanceIdx < 0) {
                            calcType = String.join(" · ", path);
                            buffer = "Direct";
                        } else {
                            calcType = String.join(" · ", path.subList(0, distanceIdx));
                            String rawBuf = path.get(distanceIdx).trim();
                            buffer = "-".equals(rawBuf) ? "Direct" : rawBuf;
                        }
                        if (calcType.isEmpty()) calcType = dataset;

                        String configKey = dataset + "|" + calcType;
                        buffersByConfig.computeIfAbsent(configKey, x -> new LinkedHashSet<>()).add(buffer);
                        if (seenInThisGroup.add(configKey)) {
                            countByConfig.put(configKey, countByConfig.getOrDefault(configKey, 0) + 1);
                        }
                    }
                }
            }
        } catch (JSONException e) {
            // not the JSON array we expect (error page, error object, truncated body ...): we do NOT know
            // that the day has no results, so do not report it as MISSING (and never cache it)
            Log.w(TAG, "Unreadable exposure reply for " + day + ": " + abbreviate(json), e);
            return new DaySummary(day, DayStatus.UNAVAILABLE, 0, new ArrayList<>());
        }

        if (groupsWithResults == 0 || buffersByConfig.isEmpty()) {
            // If a day you KNOW has results lands here, this log line shows exactly what the server sent
            Log.i(TAG, "No usable results parsed for " + day + " (groupsWithResults=" + groupsWithResults
                    + "), raw reply: " + abbreviate(json));
            return new DaySummary(day, DayStatus.MISSING, 0, new ArrayList<>());
        }

        List<ConfigSummary> configs = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : buffersByConfig.entrySet()) {
            String[] parts = entry.getKey().split("\\|", 2);
            String dataset = parts[0];
            String calcType = parts.length > 1 ? parts[1] : dataset;
            List<String> sortedBuffers = new ArrayList<>(entry.getValue());
            sortedBuffers.sort(ExposureOverviewViewModel::compareDistanceKeys);
            int segCount = countByConfig.getOrDefault(entry.getKey(), groupsWithResults);
            configs.add(new ConfigSummary(dataset, calcType, sortedBuffers, segCount));
        }

        return new DaySummary(day, DayStatus.CALCULATED, groupsWithResults, configs, partial);
    }

    private static String abbreviate(String text) {
        if (text == null) return "null";
        return text.length() <= 600 ? text : text.substring(0, 600) + "…(" + text.length() + " chars)";
    }

    private void collectLeafPaths(JSONObject node, List<String> path, List<List<String>> out) {
        Iterator<String> keys = node.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if ("collapse".equals(key) || "display_order".equals(key)) continue;
            Object child = node.opt(key);
            if (child == null || child == JSONObject.NULL || child instanceof JSONArray) continue;

            List<String> next = new ArrayList<>(path);
            next.add(key);
            if (child instanceof JSONObject) {
                collectLeafPaths((JSONObject) child, next, out);
            } else {
                out.add(next);
            }
        }
    }

    /**
     * Only CALCULATED days are cached. MISSING / UNAVAILABLE / RUNNING are never stored: they are cheap to
     * re-check, and caching them was the main reason a day with results could keep showing "Not calculated"
     * (one empty or failed reply was remembered for good for every day except the latest one).
     */
    private void writeCachedDay(DaySummary summary) {
        if (summary.status != DayStatus.CALCULATED) {
            // also drop any older entry so a stale CALCULATED result cannot outlive a newer MISSING answer
            if (summary.status == DayStatus.MISSING) {
                cachePrefs.edit().remove(summary.date.toString()).apply();
            }
            return;
        }
        if (summary.partial) return;   // some windows failed: retry next time instead of remembering a gap
        try {
            JSONObject root = new JSONObject();
            root.put("v", CACHE_VERSION);
            root.put("host", host);
            root.put("fetchedAt", System.currentTimeMillis());
            root.put("status", summary.status.name());
            root.put("count", summary.tripOrStayCount);
            JSONArray cfgArr = new JSONArray();
            for (ConfigSummary cfg : summary.configs) {
                JSONObject obj = new JSONObject();
                obj.put("dataset", cfg.dataset);
                obj.put("calcType", cfg.calcType);
                obj.put("segmentCount", cfg.segmentCount);
                JSONArray bufArr = new JSONArray();
                for (String b : cfg.buffers) bufArr.put(b);
                obj.put("buffers", bufArr);
                cfgArr.put(obj);
            }
            root.put("configs", cfgArr);
            // the key stays the plain date string: ExposureCalculationAgentRepository.invalidateCacheForRange
            // removes entries by that key after every calculation, wherever in the app it was started
            cachePrefs.edit().putString(summary.date.toString(), root.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    @Nullable
    private DaySummary readCachedDay(LocalDate day) {
        return readCachedDay(day, false);
    }

    /**
     * @param allowStale true to also accept an entry older than CACHE_TTL_MS (used only when the live
     *                   request failed, where an old result beats no result)
     * @return the cached day, or null if there is none, it is from another server / an old cache version,
     *         it is not a CALCULATED result (entries written by older builds could be MISSING), or it expired
     */
    @Nullable
    private DaySummary readCachedDay(LocalDate day, boolean allowStale) {
        String raw = cachePrefs.getString(day.toString(), null);
        if (raw == null) return null;
        try {
            JSONObject root = new JSONObject(raw);
            if (root.optInt("v", 0) != CACHE_VERSION) return null;
            if (!host.equals(root.optString("host", ""))) return null;
            DayStatus status = DayStatus.valueOf(root.optString("status", DayStatus.MISSING.name()));
            if (status != DayStatus.CALCULATED) return null;
            long age = System.currentTimeMillis() - root.optLong("fetchedAt", 0L);
            if (!allowStale && age > CACHE_TTL_MS) return null;

            int count = root.optInt("count", 0);
            JSONArray cfgArr = root.optJSONArray("configs");
            List<ConfigSummary> configs = new ArrayList<>();
            if (cfgArr != null) {
                for (int i = 0; i < cfgArr.length(); i++) {
                    JSONObject obj = cfgArr.optJSONObject(i);
                    if (obj == null) continue;
                    List<String> buffers = new ArrayList<>();
                    JSONArray bufArr = obj.optJSONArray("buffers");
                    if (bufArr != null) {
                        for (int j = 0; j < bufArr.length(); j++) {
                            buffers.add(bufArr.optString(j));
                        }
                    }
                    configs.add(new ConfigSummary(
                            obj.optString("dataset"),
                            obj.optString("calcType"),
                            buffers,
                            obj.optInt("segmentCount", count)));
                }
            }
            if (configs.isEmpty()) return null;   // a CALCULATED day always has at least one config
            return new DaySummary(day, status, count, configs);
        } catch (Exception e) {
            return null;
        }
    }

    private List<LocalDate> getSortedDatesInMonth(YearMonth month) {
        List<LocalDate> days = new ArrayList<>();
        if (cachedTrajectoryDates == null) return days;
        for (Map.Entry<YearMonthCompositeKey, List<Integer>> entry : cachedTrajectoryDates.entrySet()) {
            YearMonthCompositeKey key = entry.getKey();
            if (key.year() == month.getYear() && key.month() == month.getMonthValue()) {
                for (Integer dom : entry.getValue()) {
                    if (dom != null && dom >= 1 && dom <= month.lengthOfMonth()) {
                        days.add(month.atDay(dom));
                    }
                }
            }
        }
        days.sort(Comparator.reverseOrder());
        return days;
    }

    @Nullable
    private LocalDate findLatestRecordedDate(Map<YearMonthCompositeKey, List<Integer>> map) {
        LocalDate latest = null;
        for (Map.Entry<YearMonthCompositeKey, List<Integer>> entry : map.entrySet()) {
            YearMonth ym = YearMonth.of(entry.getKey().year(), entry.getKey().month());
            for (Integer dom : entry.getValue()) {
                if (dom == null || dom < 1 || dom > ym.lengthOfMonth()) continue;
                LocalDate d = ym.atDay(dom);
                if (latest == null || d.isAfter(latest)) {
                    latest = d;
                }
            }
        }
        return latest;
    }

    private static double distanceInMetres(String key) {
        Matcher m = DISTANCE_VALUE.matcher(key);
        if (!m.find()) return Double.MAX_VALUE;
        double value = Double.parseDouble(m.group(1));
        String unit = m.group(2);
        return (unit != null && unit.equalsIgnoreCase("km")) ? value * 1000.0 : value;
    }

    private static int compareDistanceKeys(String a, String b) {
        int cmp = Double.compare(distanceInMetres(a), distanceInMetres(b));
        return cmp != 0 ? cmp : a.compareToIgnoreCase(b);
    }
}