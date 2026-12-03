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
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import dagger.hilt.android.qualifiers.ApplicationContext;
import uk.ac.cam.cares.jps.data.DatesWithTrajectoryRepository;
import uk.ac.cam.cares.jps.data.ExposureCalculationAgentRepository;
import uk.ac.cam.cares.jps.data.ExposureFeatureInfoRepository;
import uk.ac.cam.cares.jps.data.TrajectoryRepository;
import uk.ac.cam.cares.jps.data.TripAgentRepository;
import uk.ac.cam.cares.jps.model.YearMonthCompositeKey;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

@HiltViewModel
public class ExposureOverviewViewModel extends ViewModel {

    public enum DayStatus { CALCULATED, RUNNING, MISSING, UNAVAILABLE, LOADING }

    public enum Filter { ALL, CALCULATED, MISSING }

    public static final class ConfigSummary {
        public final String dataset;
        public final String calcType;
        public final List<String> buffers;

        public ConfigSummary(String dataset, String calcType, List<String> buffers) {
            this.dataset = dataset;
            this.calcType = calcType;
            this.buffers = buffers;
        }
    }

    public static final class DaySummary {
        public final LocalDate date;
        public final DayStatus status;
        public final List<ConfigSummary> configs;

        DaySummary(LocalDate date, DayStatus status, List<ConfigSummary> configs) {
            this.date = date;
            this.status = status;
            this.configs = configs;
        }
    }

    private static final String TAG = "ExposureOverviewVM";
    private static final int CACHE_VERSION = 3;
    private static final long FINALISATION_GRACE_MS = 3L * 60 * 60 * 1000;
    private static final String CACHE_PREFS_NAME = "exposure_overview_cache";
    private static final String COMPARE_CACHE_PREFS_NAME = "compare_trips_cache";
    private static final String TRAJ_META_CACHE_PREFS_NAME = "compare_trips_traj_cache";
    private static final String KEY_LAST_CALC_MS = "__last_calc_ms";

    private static final int MAX_CONCURRENT_DAY_REQUESTS = 1;
    private static final int MAX_ATTEMPTS_PER_DAY = 2;
    private static final long RETRY_BACKOFF_MS = 8_000L;
    private static final long GAP_BETWEEN_DAYS_MS = 1_500L;
    private static final int MAX_CONSECUTIVE_FAILED_DAYS = 2;

    private static final Pattern STRICT_DISTANCE_KEY =
            Pattern.compile("^\\s*\\d+(?:\\.\\d+)?\\s*(?:km|m)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DISTANCE_VALUE =
            Pattern.compile("^\\s*(\\d+(?:\\.\\d+)?)\\s*(km|m)\\s*$", Pattern.CASE_INSENSITIVE);

    private final DatesWithTrajectoryRepository datesRepository;
    private final TrajectoryRepository trajectoryRepository;
    private final ExposureFeatureInfoRepository exposureInfoRepository;
    private final TripAgentRepository tripAgentRepository;
    private final ExposureCalculationAgentRepository exposureCalcRepository;
    private final SharedPreferences cachePrefs;
    private final SharedPreferences compareCachePrefs;
    private final SharedPreferences trajMetaCachePrefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final String host;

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
            TrajectoryRepository trajectoryRepository,
            ExposureFeatureInfoRepository exposureInfoRepository,
            TripAgentRepository tripAgentRepository,
            ExposureCalculationAgentRepository exposureCalcRepository,
            @ApplicationContext Context context) {
        this.datesRepository = datesRepository;
        this.trajectoryRepository = trajectoryRepository;
        this.exposureInfoRepository = exposureInfoRepository;
        this.tripAgentRepository = tripAgentRepository;
        this.exposureCalcRepository = exposureCalcRepository;
        this.host = context.getString(uk.ac.cam.cares.jps.utils.R.string.host_with_port);
        this.cachePrefs = context.getSharedPreferences(CACHE_PREFS_NAME, Context.MODE_PRIVATE);
        this.compareCachePrefs = context.getSharedPreferences(COMPARE_CACHE_PREFS_NAME, Context.MODE_PRIVATE);
        this.trajMetaCachePrefs = context.getSharedPreferences(TRAJ_META_CACHE_PREFS_NAME, Context.MODE_PRIVATE);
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

        tripAgentRepository.runTripAgent(lowerbound, upperbound, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String tripResult) {
                exposureCalcRepository.triggerCalculation(lowerbound, upperbound, new RepositoryCallback<>() {
                    @Override
                    public void onSuccess(String result) {
                        runningDates.remove(date);
                        long now = System.currentTimeMillis();
                        cachePrefs.edit().remove(date.toString()).apply();
                        compareCachePrefs.edit()
                                .remove(date.toString())
                                .putLong("__calc_ms|" + date, now)
                                .putLong(KEY_LAST_CALC_MS, now)
                                .apply();
                        trajMetaCachePrefs.edit()
                                .remove("day|" + date)
                                .apply();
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
                        existing != null ? existing.configs : new ArrayList<>()));
                continue;
            }
            DaySummary cached = readCachedDay(day);
            if (!forceRefresh && cached != null) {
                dayMap.put(day, cached);
                cachedHits++;
            } else {
                toFetch.add(day);
                DaySummary stale = readCachedDay(day, true);
                dayMap.put(day, stale != null
                        ? stale
                        : new DaySummary(day, DayStatus.LOADING, new ArrayList<>()));
            }
        }

        if (toFetch.isEmpty()) {
            publishDayMap(dayMap, generation, forceRefresh, cachedHits, 0);
            return;
        }

        publishSnapshot(dayMap, generation);

        MonthLoad load = new MonthLoad(generation, forceRefresh, toFetch, dayMap, cachedHits);
        int workers = Math.min(MAX_CONCURRENT_DAY_REQUESTS, toFetch.size());
        for (int i = 0; i < workers; i++) {
            load.next();
        }
    }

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
                DaySummary fallback = readCachedDay(day, true);
                finishDay(day, fallback != null ? fallback
                        : new DaySummary(day, DayStatus.UNAVAILABLE, new ArrayList<>()), true);
                return;
            }

            fetchFirstSegmentJson(day, generation, forceRefresh, new DayJsonCallback() {
                @Override
                public void onResult(@Nullable String json) {
                    DaySummary parsed = parseDayResults(day, json);
                    writeCachedDay(parsed);
                    finishDay(day, parsed, parsed.status == DayStatus.UNAVAILABLE);
                }

                @Override
                public void onFailure(Throwable error) {
                    DaySummary fallback = readCachedDay(day, true);
                    finishDay(day, fallback != null ? fallback
                            : new DaySummary(day, DayStatus.UNAVAILABLE, new ArrayList<>()), true);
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
                mainHandler.postDelayed(this::next, GAP_BETWEEN_DAYS_MS);
            }
        }
    }

    private interface DayJsonCallback {
        void onResult(@Nullable String json);
        void onFailure(Throwable error);
    }

    /**
     * Step 1: Fetch the day's trajectory segments and locate ONLY the first recorded segment
     * (preferring the first moving/trip segment, falling back to the earliest segment overall).
     * Step 2: Query exposure-feature-info-agent/timeline only for [segmentStart, segmentEnd]
     * instead of the whole day.
     */
    private void fetchFirstSegmentJson(LocalDate day, int generation, boolean bypassSegmentCache,
                                       DayJsonCallback callback) {
        ZoneId zone = ZoneId.systemDefault();
        long dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli();
        long dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1;

        trajectoryRepository.getTrajectory(dayStart, dayEnd, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String trajectoryJson) {
                if (generation != loadGeneration) return;
                long[] bounds = extractFirstSegmentBounds(trajectoryJson);
                if (bounds == null) {
                    // Trajectory had no segments with timestamps
                    callback.onResult(null);
                    return;
                }
                long segStart = bounds[0];
                long segEnd = bounds[1];

                if (!bypassSegmentCache) {
                    String cachedSegment = exposureInfoRepository.getCachedTimelineResults(segStart, segEnd);
                    if (cachedSegment != null) {
                        callback.onResult(cachedSegment);
                        return;
                    }
                } else {
                    exposureInfoRepository.invalidate(segStart, segEnd);
                }

                fetchSegmentWithRetry(day, segStart, segEnd, generation, 1, callback);
            }

            @Override
            public void onFailure(Throwable throwable) {
                if (generation != loadGeneration) return;
                Log.w(TAG, "Failed to fetch trajectory segments for " + day, throwable);
                callback.onFailure(throwable);
            }
        });
    }

    private void fetchSegmentWithRetry(LocalDate day, long segStart, long segEnd,
                                       int generation, int attempt, DayJsonCallback callback) {
        exposureInfoRepository.getTimelineResults(segStart, segEnd, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                if (generation != loadGeneration) return;
                callback.onResult(result);
            }

            @Override
            public void onFailure(Throwable throwable) {
                if (generation != loadGeneration) return;
                if (attempt < MAX_ATTEMPTS_PER_DAY) {
                    Log.w(TAG, "First-segment exposure request failed for " + day
                            + " (attempt " + attempt + "), retrying after "
                            + (RETRY_BACKOFF_MS * attempt) + " ms", throwable);
                    mainHandler.postDelayed(() -> {
                        if (generation != loadGeneration) return;
                        fetchSegmentWithRetry(day, segStart, segEnd, generation, attempt + 1, callback);
                    }, RETRY_BACKOFF_MS * attempt);
                } else {
                    Log.w(TAG, "First-segment exposure request failed for " + day
                            + " after " + attempt + " attempts", throwable);
                    callback.onFailure(throwable);
                }
            }
        });
    }

    /**
     * Picks the earliest recorded segment of the day from TrajectoryRepository GeoJSON.
     * Prefers the earliest trip segment (trip > 0 and activity != "still") so stay-only
     * segments do not hide trip-based calculations, falling back to the earliest segment overall.
     */
    @Nullable
    private static long[] extractFirstSegmentBounds(@Nullable String trajectoryJson) {
        if (trajectoryJson == null || trajectoryJson.isBlank()) return null;
        try {
            JSONObject root = new JSONObject(trajectoryJson);
            JSONArray features = root.optJSONArray("features");
            if (features == null || features.length() == 0) return null;

            long[] earliestTrip = null;
            long[] earliestAny = null;

            for (int i = 0; i < features.length(); i++) {
                JSONObject feature = features.optJSONObject(i);
                if (feature == null) continue;
                JSONObject props = feature.optJSONObject("properties");
                if (props == null) continue;

                long start = normalizeEpochMs(props.optLong("start_time", 0L));
                long end = normalizeEpochMs(props.optLong("end_time", 0L));
                if (start <= 0L || end <= 0L) continue;
                if (end < start) end = start;

                if (earliestAny == null || start < earliestAny[0]) {
                    earliestAny = new long[]{start, end};
                }

                int tripIdx = props.optInt("trip", -1);
                String activity = props.optString("activity_type", "");
                boolean isTrip = tripIdx > 0 || (!activity.isEmpty() && !"still".equalsIgnoreCase(activity));
                if (isTrip && (earliestTrip == null || start < earliestTrip[0])) {
                    earliestTrip = new long[]{start, end};
                }
            }

            return earliestTrip != null ? earliestTrip : earliestAny;
        } catch (JSONException e) {
            Log.w(TAG, "Failed to parse trajectory GeoJSON for first segment", e);
            return null;
        }
    }

    private static long normalizeEpochMs(long val) {
        if (val <= 0L) return 0L;
        return val < 1_000_000_000_000L ? val * 1000L : val;
    }

    private void refreshSingleDay(LocalDate day, int expectedGeneration,
                                  String previousSignature, boolean retryOnceIfUnchanged) {
        if (expectedGeneration != loadGeneration) return;
        fetchFirstSegmentJson(day, expectedGeneration, true, new DayJsonCallback() {
            @Override
            public void onResult(@Nullable String json) {
                if (expectedGeneration != loadGeneration) return;
                DaySummary updated = parseDayResults(day, json);
                writeCachedDay(updated);
                replaceDayInLiveList(updated);

                if (retryOnceIfUnchanged && buildDaySignature(updated).equals(previousSignature)) {
                    mainHandler.postDelayed(() ->
                            refreshSingleDay(day, loadGeneration, previousSignature, false), 3000L);
                } else if (!retryOnceIfUnchanged && updated.status != DayStatus.CALCULATED) {
                    _error.postValue("The calculation for " + day + " finished but produced no results. "
                            + "It may have failed on the server.");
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
        sb.append(summary.status.name());
        for (ConfigSummary c : summary.configs) {
            sb.append('|').append(c.dataset).append(':').append(c.calcType).append(':').append(c.buffers);
        }
        return sb.toString();
    }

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
                next.add(new DaySummary(item.date, status, item.configs));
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
        if (runningDates.contains(day)) {
            return new DaySummary(day, DayStatus.RUNNING, new ArrayList<>());
        }
        if (json == null || json.isBlank()) {
            return new DaySummary(day, DayStatus.MISSING, new ArrayList<>());
        }

        Map<String, Set<String>> buffersByConfig = new LinkedHashMap<>();
        try {
            JSONArray groups = new JSONArray(json);
            for (int i = 0; i < groups.length(); i++) {
                JSONObject group = groups.optJSONObject(i);
                if (group == null) continue;
                JSONObject results = group.optJSONObject("results");
                if (results == null || results.length() == 0) continue;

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
                    }
                }
            }
        } catch (JSONException e) {
            Log.w(TAG, "Unreadable exposure reply for " + day + ": " + abbreviate(json), e);
            return new DaySummary(day, DayStatus.UNAVAILABLE, new ArrayList<>());
        }

        if (buffersByConfig.isEmpty()) {
            return new DaySummary(day, DayStatus.MISSING, new ArrayList<>());
        }

        List<ConfigSummary> configs = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : buffersByConfig.entrySet()) {
            String[] parts = entry.getKey().split("\\|", 2);
            String dataset = parts[0];
            String calcType = parts.length > 1 ? parts[1] : dataset;
            List<String> sortedBuffers = new ArrayList<>(entry.getValue());
            sortedBuffers.sort(ExposureOverviewViewModel::compareDistanceKeys);
            configs.add(new ConfigSummary(dataset, calcType, sortedBuffers));
        }

        return new DaySummary(day, DayStatus.CALCULATED, configs);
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

    private void writeCachedDay(DaySummary summary) {
        if (summary.status != DayStatus.CALCULATED && summary.status != DayStatus.MISSING) return;
        try {
            JSONObject root = new JSONObject();
            root.put("v", CACHE_VERSION);
            root.put("host", host);
            root.put("fetchedAt", System.currentTimeMillis());
            root.put("status", summary.status.name());

            JSONArray cfgArr = new JSONArray();
            for (ConfigSummary cfg : summary.configs) {
                JSONObject obj = new JSONObject();
                obj.put("dataset", cfg.dataset);
                obj.put("calcType", cfg.calcType);
                JSONArray bufArr = new JSONArray();
                for (String b : cfg.buffers) bufArr.put(b);
                obj.put("buffers", bufArr);
                cfgArr.put(obj);
            }
            root.put("configs", cfgArr);
            cachePrefs.edit().putString(summary.date.toString(), root.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    @Nullable
    private DaySummary readCachedDay(LocalDate day) {
        return readCachedDay(day, false);
    }

    @Nullable
    private DaySummary readCachedDay(LocalDate day, boolean allowStale) {
        String raw = cachePrefs.getString(day.toString(), null);
        if (raw == null) return null;
        try {
            JSONObject root = new JSONObject(raw);
            if (root.optInt("v", 0) != CACHE_VERSION) return null;
            if (!host.equals(root.optString("host", ""))) return null;
            DayStatus status = DayStatus.valueOf(root.optString("status", DayStatus.MISSING.name()));
            if (status != DayStatus.CALCULATED && status != DayStatus.MISSING) return null;
            if (allowStale && status != DayStatus.CALCULATED) return null;
            long fetchedAt = root.optLong("fetchedAt", 0L);
            long dayEnd = day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
            if (!allowStale && fetchedAt < dayEnd + FINALISATION_GRACE_MS) return null;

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
                            buffers));
                }
            }
            if (status == DayStatus.MISSING) return new DaySummary(day, status, new ArrayList<>());
            if (configs.isEmpty()) return null;
            return new DaySummary(day, status, configs);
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