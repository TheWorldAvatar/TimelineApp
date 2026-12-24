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

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.time.temporal.WeekFields;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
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
import uk.ac.cam.cares.jps.data.ExposureFeatureInfoRepository;
import uk.ac.cam.cares.jps.data.TrajectoryRepository;
import uk.ac.cam.cares.jps.model.YearMonthCompositeKey;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

@HiltViewModel
public class WeeklyTrendsViewModel extends ViewModel {

    private static final String TAG = "WeeklyTrendsVM";
    private static final String PREFS_EXPOSURE_CACHE = "compare_trips_cache";
    private static final String PREFS_TRAJ_META_CACHE = "compare_trips_traj_cache";
    private static final String KEY_LAST_CALC_MS = "__last_calc_ms";
    private static final String PREFIX_CALC_MS = "__calc_ms|";
    private static final String PREFIX_TRENDS_LOADED_MS = "__trends_loaded_ms|";
    private static final int TRAJ_CACHE_SCHEMA_VERSION = 2;

    private static final int MAX_CONCURRENT_REQUESTS = 1;
    private static final int MAX_ATTEMPTS_PER_REQUEST = 2;
    private static final long RETRY_BACKOFF_MS = 8_000L;
    private static final long GAP_BETWEEN_SESSIONS_MS = 250L;
    private static final long GAP_BETWEEN_DAYS_MS = 300L;

    private static final Pattern STRICT_DISTANCE_KEY =
            Pattern.compile("^\\s*\\d+(?:\\.\\d+)?\\s*(?:km|m)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern VALUE_WITH_UNIT =
            Pattern.compile("^([-+]?\\d+(?:\\.\\d+)?(?:[eE][-+]?\\d+)?)\\s+(.+)$");
    private static final Pattern PERCENTILE_SUFFIX =
            Pattern.compile("\\s*\\(percentile:[^)]*\\)\\s*$");
    private static final Pattern FIRST_NUMBER =
            Pattern.compile("[-+]?\\d+(?:,\\d{3})*(?:\\.\\d+)?(?:[eE][-+]?\\d+)?");
    private static final Pattern TRAILING_INT = Pattern.compile("(\\d+)$");

    public enum TimeWindow {
        ONE_MONTH(1, "1M"),
        THREE_MONTHS(3, "3M"),
        SIX_MONTHS(6, "6M"),
        ONE_YEAR(12, "1Y");

        public final int months;
        public final String label;

        TimeWindow(int months, String label) {
            this.months = months;
            this.label = label;
        }
    }

    public enum AggregationMode {
        MEAN, TOTAL, MIN, MAX
    }

    public static final class DayMetricValue {
        public final String dataset;
        public final String calcType;
        public final String buffer;
        public final double value;
        public final String unit;
        public final boolean isAverage;

        DayMetricValue(String dataset, String calcType, String buffer,
                       double value, String unit, boolean isAverage) {
            this.dataset = dataset;
            this.calcType = calcType;
            this.buffer = buffer;
            this.value = value;
            this.unit = unit;
            this.isAverage = isAverage;
        }
    }

    public static final class DayExposure {
        public final LocalDate date;
        public final int tripCount;
        public final List<DayMetricValue> metrics;

        DayExposure(LocalDate date, int tripCount, List<DayMetricValue> metrics) {
            this.date = date;
            this.tripCount = tripCount;
            this.metrics = metrics;
        }

        @Nullable
        public DayMetricValue find(String dataset, String calcType, String buffer) {
            for (DayMetricValue m : metrics) {
                if (m.dataset.equals(dataset)
                        && m.calcType.equals(calcType)
                        && m.buffer.equals(buffer)) {
                    return m;
                }
            }
            return null;
        }
    }

    public static final class WeekPoint {
        public final String weekKey;       // e.g. "2026-W47"
        public final String weekLabel;     // e.g. "W47"
        public final String dateRange;     // e.g. "16 Nov – 22 Nov"
        public final LocalDate weekStart;
        public final double displayValue;
        public final double minValue;
        public final double maxValue;
        public final String unit;
        public final int calculatedDays;
        public final int totalTrips;
        public final List<DayExposure> days;
        public final boolean hasData;

        WeekPoint(String weekKey, String weekLabel, String dateRange, LocalDate weekStart,
                  double displayValue, double minValue, double maxValue, String unit,
                  int calculatedDays, int totalTrips, List<DayExposure> days) {
            this.weekKey = weekKey;
            this.weekLabel = weekLabel;
            this.dateRange = dateRange;
            this.weekStart = weekStart;
            this.displayValue = displayValue;
            this.minValue = minValue;
            this.maxValue = maxValue;
            this.unit = unit;
            this.calculatedDays = calculatedDays;
            this.totalTrips = totalTrips;
            this.days = days;
            this.hasData = calculatedDays > 0;
        }
    }

    private static final class SessionWindow {
        final String sessionId;
        final long startMs;
        final long endMs;
        final boolean hasTrip;

        SessionWindow(String sessionId, long startMs, long endMs, boolean hasTrip) {
            this.sessionId = sessionId;
            this.startMs = startMs;
            this.endMs = endMs;
            this.hasTrip = hasTrip;
        }
    }

    private static final class Leaf {
        final List<String> path;
        final String value;

        Leaf(List<String> path, String value) {
            this.path = path;
            this.value = value;
        }
    }

    private static final class DayAccumulator {
        final String dataset;
        final String calcType;
        final String buffer;
        final boolean isAverage;
        String unit = "";
        double sum = 0.0;
        int count = 0;

        DayAccumulator(String dataset, String calcType, String buffer, boolean isAverage) {
            this.dataset = dataset;
            this.calcType = calcType;
            this.buffer = buffer;
            this.isAverage = isAverage;
        }

        void add(double v, String u) {
            if (unit.isEmpty() && u != null && !u.isEmpty()) unit = u;
            sum += v;
            count++;
        }

        DayMetricValue build() {
            double val = isAverage ? (sum / Math.max(1, count)) : sum;
            return new DayMetricValue(dataset, calcType, buffer, val, unit, isAverage);
        }
    }

    private static final class MetricScore {
        int daysCovered = 0;
        int tripsCovered = 0;
    }

    private final DatesWithTrajectoryRepository datesRepository;
    private final TrajectoryRepository trajectoryRepository;
    private final ExposureFeatureInfoRepository exposureInfoRepository;
    private final SharedPreferences exposureCachePrefs;
    private final SharedPreferences trajMetaCachePrefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final MutableLiveData<Boolean> _isLoading = new MutableLiveData<>(false);
    private final MutableLiveData<String> _error = new MutableLiveData<>();
    private final MutableLiveData<TimeWindow> _timeWindow = new MutableLiveData<>(TimeWindow.ONE_MONTH);
    private final MutableLiveData<AggregationMode> _aggregation = new MutableLiveData<>(AggregationMode.MEAN);
    private final MutableLiveData<List<String>> _datasets = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<String> _selectedDataset = new MutableLiveData<>();
    private final MutableLiveData<List<String>> _calcTypes = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<String> _selectedCalcType = new MutableLiveData<>();
    private final MutableLiveData<List<String>> _buffers = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<String> _selectedBuffer = new MutableLiveData<>();
    private final MutableLiveData<List<WeekPoint>> _weekPoints = new MutableLiveData<>(new ArrayList<>());

    public final LiveData<Boolean> isLoading = _isLoading;
    public final LiveData<String> error = _error;
    public final LiveData<TimeWindow> timeWindow = _timeWindow;
    public final LiveData<AggregationMode> aggregation = _aggregation;
    public final LiveData<List<String>> datasets = _datasets;
    public final LiveData<String> selectedDataset = _selectedDataset;
    public final LiveData<List<String>> calcTypes = _calcTypes;
    public final LiveData<String> selectedCalcType = _selectedCalcType;
    public final LiveData<List<String>> buffers = _buffers;
    public final LiveData<String> selectedBuffer = _selectedBuffer;
    public final LiveData<List<WeekPoint>> weekPoints = _weekPoints;

    private Map<YearMonthCompositeKey, List<Integer>> cachedTrajectoryDates;
    private LocalDate latestRecordedDate;
    private final List<DayExposure> loadedDays = new ArrayList<>();
    private final Set<LocalDate> invalidatedDays = Collections.synchronizedSet(new HashSet<>());
    private final Set<LocalDate> verifiedThisSessionDays = Collections.synchronizedSet(new HashSet<>());
    private int loadGeneration = 0;
    private long lastLoadedCalcMs = 0L;

    @Nullable
    private String activeDataset;
    @Nullable
    private String activeCalcType;
    @Nullable
    private String activeBuffer;
    private boolean userPickedDataset = false;
    private boolean userPickedCalcType = false;
    private boolean userPickedBuffer = false;
    private TimeWindow activeTimeWindow = TimeWindow.ONE_MONTH;
    private AggregationMode activeAggregation = AggregationMode.MEAN;

    private final SharedPreferences.OnSharedPreferenceChangeListener exposurePrefsListener =
            (prefs, key) -> {
                if (key == null) return;
                if (key.startsWith(PREFIX_CALC_MS)) {
                    try {
                        LocalDate day = LocalDate.parse(key.substring(PREFIX_CALC_MS.length()));
                        invalidatedDays.add(day);
                        verifiedThisSessionDays.remove(day);
                    } catch (Exception ignored) {
                    }
                }
            };

    @Inject
    public WeeklyTrendsViewModel(
            DatesWithTrajectoryRepository datesRepository,
            TrajectoryRepository trajectoryRepository,
            ExposureFeatureInfoRepository exposureInfoRepository,
            @ApplicationContext Context context) {
        this.datesRepository = datesRepository;
        this.trajectoryRepository = trajectoryRepository;
        this.exposureInfoRepository = exposureInfoRepository;
        this.exposureCachePrefs = context.getSharedPreferences(PREFS_EXPOSURE_CACHE, Context.MODE_PRIVATE);
        this.trajMetaCachePrefs = context.getSharedPreferences(PREFS_TRAJ_META_CACHE, Context.MODE_PRIVATE);
        this.exposureCachePrefs.registerOnSharedPreferenceChangeListener(exposurePrefsListener);
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        loadGeneration++;
        mainHandler.removeCallbacksAndMessages(null);
        exposureCachePrefs.unregisterOnSharedPreferenceChangeListener(exposurePrefsListener);
    }

    public void initIfNeeded() {
        if (cachedTrajectoryDates != null) return;
        loadDatesAndFetchWindow(false);
    }

    public void refresh() {
        verifiedThisSessionDays.clear();
        loadDatesAndFetchWindow(true);
    }

    public void refreshIfInvalidated() {
        if (cachedTrajectoryDates == null) return;
        long latestCalcMs = exposureCachePrefs.getLong(KEY_LAST_CALC_MS, 0L);
        if (latestCalcMs > lastLoadedCalcMs || !invalidatedDays.isEmpty()) {
            loadDatesAndFetchWindow(false);
        }
    }

    public void setTimeWindow(TimeWindow window) {
        if (window == null || window == activeTimeWindow) return;
        activeTimeWindow = window;
        _timeWindow.setValue(window);
        if (cachedTrajectoryDates != null) {
            fetchDaysInWindow(window, false, ++loadGeneration);
        }
    }

    public void setAggregation(AggregationMode mode) {
        if (mode == null || mode == activeAggregation) return;
        activeAggregation = mode;
        _aggregation.setValue(mode);
        rebuildWeeklySeries(activeDataset, activeCalcType, activeBuffer, activeAggregation);
    }

    public void setSelectedDataset(String dataset) {
        if (dataset == null || dataset.equals(activeDataset)) return;
        userPickedDataset = true;
        userPickedCalcType = false;
        userPickedBuffer = false;
        activeDataset = dataset;
        activeCalcType = null;
        activeBuffer = null;
        _selectedDataset.setValue(dataset);
        recomputeCalcTypesAndBuffers(dataset, false);
        rebuildWeeklySeries(activeDataset, activeCalcType, activeBuffer, activeAggregation);
    }

    public void setSelectedCalcType(String calcType) {
        if (calcType == null || calcType.equals(activeCalcType)) return;
        userPickedCalcType = true;
        userPickedBuffer = false;
        activeCalcType = calcType;
        activeBuffer = null;
        _selectedCalcType.setValue(calcType);
        recomputeBuffers(activeDataset, calcType, false);
        rebuildWeeklySeries(activeDataset, activeCalcType, activeBuffer, activeAggregation);
    }

    public void setSelectedBuffer(String buffer) {
        if (buffer == null || buffer.equals(activeBuffer)) return;
        userPickedBuffer = true;
        activeBuffer = buffer;
        _selectedBuffer.setValue(buffer);
        rebuildWeeklySeries(activeDataset, activeCalcType, activeBuffer, activeAggregation);
    }

    private boolean isDayInvalidated(LocalDate day) {
        if (invalidatedDays.contains(day)) return true;
        long calcMs = exposureCachePrefs.getLong(PREFIX_CALC_MS + day, 0L);
        long loadedMs = trajMetaCachePrefs.getLong(PREFIX_TRENDS_LOADED_MS + day, 0L);
        return calcMs > loadedMs;
    }

    private void loadDatesAndFetchWindow(boolean forceRefresh) {
        int gen = ++loadGeneration;
        mainHandler.removeCallbacksAndMessages(null);
        _isLoading.setValue(true);
        _error.setValue(null);
        datesRepository.getDatesWithTrajectory(ZoneId.systemDefault().getId(), new RepositoryCallback<>() {
            @Override
            public void onSuccess(Map<YearMonthCompositeKey, List<Integer>> result) {
                if (gen != loadGeneration) return;
                cachedTrajectoryDates = result;
                latestRecordedDate = findLatestRecordedDate(result);
                fetchDaysInWindow(activeTimeWindow, forceRefresh, gen);
            }

            @Override
            public void onFailure(Throwable throwable) {
                if (gen != loadGeneration) return;
                _isLoading.postValue(false);
                _error.postValue("Could not load trajectory dates.");
            }
        });
    }

    private void fetchDaysInWindow(TimeWindow window, boolean forceRefresh, int gen) {
        mainHandler.removeCallbacksAndMessages(null);
        lastLoadedCalcMs = exposureCachePrefs.getLong(KEY_LAST_CALC_MS, 0L);
        LocalDate anchor = latestRecordedDate != null ? latestRecordedDate : LocalDate.now();
        LocalDate cutoff = anchor.minusMonths(window.months)
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));

        List<LocalDate> windowDates = new ArrayList<>();
        if (cachedTrajectoryDates != null) {
            for (Map.Entry<YearMonthCompositeKey, List<Integer>> entry : cachedTrajectoryDates.entrySet()) {
                YearMonth ym = YearMonth.of(entry.getKey().year(), entry.getKey().month());
                for (Integer dom : entry.getValue()) {
                    if (dom == null || dom < 1 || dom > ym.lengthOfMonth()) continue;
                    LocalDate d = ym.atDay(dom);
                    if (!d.isBefore(cutoff) && !d.isAfter(anchor)) {
                        windowDates.add(d);
                    }
                }
            }
        }
        windowDates.sort(Comparator.naturalOrder());

        if (windowDates.isEmpty()) {
            loadedDays.clear();
            activeDataset = null;
            activeCalcType = null;
            activeBuffer = null;
            userPickedDataset = false;
            userPickedCalcType = false;
            userPickedBuffer = false;
            _datasets.postValue(new ArrayList<>());
            _selectedDataset.postValue(null);
            _calcTypes.postValue(new ArrayList<>());
            _selectedCalcType.postValue(null);
            _buffers.postValue(new ArrayList<>());
            _selectedBuffer.postValue(null);
            _weekPoints.postValue(new ArrayList<>());
            _isLoading.postValue(false);
            return;
        }

        ZoneId zone = ZoneId.systemDefault();
        Map<LocalDate, String> dayJsons = new LinkedHashMap<>();
        Map<LocalDate, String> cachedSignatures = new HashMap<>();
        Queue<LocalDate> priorityQueue = new ArrayDeque<>();
        Queue<LocalDate> silentQueue = new ArrayDeque<>();

        for (LocalDate day : windowDates) {
            boolean isLatest = day.equals(latestRecordedDate);
            String cached = exposureCachePrefs.getString(day.toString(), null);
            boolean hasCache = hasParsedTripMetrics(cached);
            boolean invalidated = isDayInvalidated(day);

            if (hasCache) {
                dayJsons.put(day, cached);
                cachedSignatures.put(day, buildDayMetricsSignature(cached));
            }

            if (forceRefresh || invalidated || !hasCache) {
                priorityQueue.add(day);
            } else if (isLatest || !verifiedThisSessionDays.contains(day)) {
                silentQueue.add(day);
            }
        }

        boolean hasPriorityWork = !priorityQueue.isEmpty();
        _isLoading.postValue(hasPriorityWork);

        if (!dayJsons.isEmpty()) {
            parseAndPublish(snapshotMap(dayJsons), gen, !hasPriorityWork);
        }

        if (priorityQueue.isEmpty() && silentQueue.isEmpty()) {
            return;
        }

        final int totalPriority = priorityQueue.size();
        final int[] completedPriority = {0};
        final int[] failedPriority = {0};
        int totalTasks = priorityQueue.size() + silentQueue.size();
        int workers = Math.min(MAX_CONCURRENT_REQUESTS, totalTasks);
        for (int i = 0; i < workers; i++) {
            fetchNextDay(priorityQueue, silentQueue, dayJsons, cachedSignatures,
                    totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen);
        }
    }

    private void fetchNextDay(Queue<LocalDate> priorityQueue,
                              Queue<LocalDate> silentQueue,
                              Map<LocalDate, String> dayJsons,
                              Map<LocalDate, String> cachedSignatures,
                              int totalPriority,
                              int[] completedPriority,
                              int[] failedPriority,
                              ZoneId zone,
                              boolean forceRefresh,
                              int gen) {
        if (gen != loadGeneration) return;
        final LocalDate day;
        final boolean isSilent;
        synchronized (priorityQueue) {
            LocalDate p = priorityQueue.poll();
            if (p != null) {
                day = p;
                isSilent = false;
            } else {
                day = silentQueue.poll();
                isSilent = true;
            }
        }
        if (day == null) return;

        boolean isLatest = day.equals(latestRecordedDate);
        boolean mustInvalidate = forceRefresh || isSilent || isLatest || isDayInvalidated(day);
        List<SessionWindow> cachedSessions = (!forceRefresh && !isLatest && !isDayInvalidated(day))
                ? readCachedDaySessions(day) : null;
        if (cachedSessions != null) {
            fetchDayViaSessions(day, cachedSessions, mustInvalidate, isSilent,
                    priorityQueue, silentQueue, dayJsons, cachedSignatures,
                    totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen);
            return;
        }

        long lb = day.atStartOfDay(zone).toInstant().toEpochMilli();
        long ub = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1;
        trajectoryRepository.getTrajectory(lb, ub, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String trajectoryJson) {
                if (gen != loadGeneration) return;
                List<SessionWindow> sessions = parseDaySessions(trajectoryJson);
                fetchDayViaSessions(day, sessions, mustInvalidate, isSilent,
                        priorityQueue, silentQueue, dayJsons, cachedSignatures,
                        totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen);
            }

            @Override
            public void onFailure(Throwable throwable) {
                if (gen != loadGeneration) return;
                Log.w(TAG, "Trajectory fetch failed for " + day + ", falling back to day timeline query", throwable);
                fetchFullDayFallback(day, lb, ub, mustInvalidate, isSilent,
                        priorityQueue, silentQueue, dayJsons, cachedSignatures,
                        totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen);
            }
        });
    }

    private void fetchDayViaSessions(LocalDate day,
                                     List<SessionWindow> allSessions,
                                     boolean mustInvalidate,
                                     boolean isSilent,
                                     Queue<LocalDate> priorityQueue,
                                     Queue<LocalDate> silentQueue,
                                     Map<LocalDate, String> dayJsons,
                                     Map<LocalDate, String> cachedSignatures,
                                     int totalPriority,
                                     int[] completedPriority,
                                     int[] failedPriority,
                                     ZoneId zone,
                                     boolean forceRefresh,
                                     int gen) {
        if (gen != loadGeneration) return;
        List<SessionWindow> querySessions = buildQueryableSessions(allSessions);
        if (querySessions.isEmpty()) {
            finishDayFetch(day, null, false, isSilent,
                    priorityQueue, silentQueue, dayJsons, cachedSignatures,
                    totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen);
            return;
        }

        List<JSONObject> mergedTripGroups = new ArrayList<>();
        Set<String> seenGroupKeys = new HashSet<>();
        fetchSessionAtIndex(day, querySessions, 0, mergedTripGroups, seenGroupKeys, 0,
                mustInvalidate, isSilent, priorityQueue, silentQueue, dayJsons, cachedSignatures,
                totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen);
    }

    private void fetchSessionAtIndex(LocalDate day,
                                     List<SessionWindow> sessions,
                                     int index,
                                     List<JSONObject> mergedTripGroups,
                                     Set<String> seenGroupKeys,
                                     int failedSessions,
                                     boolean mustInvalidate,
                                     boolean isSilent,
                                     Queue<LocalDate> priorityQueue,
                                     Queue<LocalDate> silentQueue,
                                     Map<LocalDate, String> dayJsons,
                                     Map<LocalDate, String> cachedSignatures,
                                     int totalPriority,
                                     int[] completedPriority,
                                     int[] failedPriority,
                                     ZoneId zone,
                                     boolean forceRefresh,
                                     int gen) {
        if (gen != loadGeneration) return;
        if (index >= sessions.size()) {
            if (failedSessions == sessions.size() && mergedTripGroups.isEmpty()) {
                finishDayFetch(day, null, true, isSilent,
                        priorityQueue, silentQueue, dayJsons, cachedSignatures,
                        totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen);
                return;
            }
            JSONArray arr = new JSONArray();
            for (JSONObject g : mergedTripGroups) {
                arr.put(g);
            }
            String mergedJson = arr.toString();
            if (failedSessions == 0 && hasParsedTripMetrics(mergedJson)) {
                exposureCachePrefs.edit().putString(day.toString(), mergedJson).apply();
            }
            finishDayFetch(day, mergedJson, failedSessions > 0 && mergedTripGroups.isEmpty(), isSilent,
                    priorityQueue, silentQueue, dayJsons, cachedSignatures,
                    totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen);
            return;
        }

        SessionWindow session = sessions.get(index);
        if (!mustInvalidate) {
            String cachedSeg = exposureInfoRepository.getCachedTimelineResults(session.startMs, session.endMs);
            if (cachedSeg != null) {
                collectTripGroupsFromTimelineJson(cachedSeg, mergedTripGroups, seenGroupKeys);
                fetchSessionAtIndex(day, sessions, index + 1, mergedTripGroups, seenGroupKeys,
                        failedSessions, mustInvalidate, isSilent,
                        priorityQueue, silentQueue, dayJsons, cachedSignatures,
                        totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen);
                return;
            }
        } else {
            exposureInfoRepository.invalidate(session.startMs, session.endMs);
        }

        fetchWindowWithRetry(session.startMs, session.endMs, 1, gen, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String json) {
                if (gen != loadGeneration) return;
                collectTripGroupsFromTimelineJson(json, mergedTripGroups, seenGroupKeys);
                mainHandler.postDelayed(() -> fetchSessionAtIndex(
                                day, sessions, index + 1, mergedTripGroups, seenGroupKeys,
                                failedSessions, mustInvalidate, isSilent,
                                priorityQueue, silentQueue, dayJsons, cachedSignatures,
                                totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen),
                        GAP_BETWEEN_SESSIONS_MS);
            }

            @Override
            public void onFailure(Throwable throwable) {
                if (gen != loadGeneration) return;
                Log.w(TAG, "Session exposure query failed for " + day + " (" + session.sessionId + ")", throwable);
                mainHandler.postDelayed(() -> fetchSessionAtIndex(
                                day, sessions, index + 1, mergedTripGroups, seenGroupKeys,
                                failedSessions + 1, mustInvalidate, isSilent,
                                priorityQueue, silentQueue, dayJsons, cachedSignatures,
                                totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen),
                        GAP_BETWEEN_SESSIONS_MS);
            }
        });
    }

    private void fetchFullDayFallback(LocalDate day,
                                      long lb,
                                      long ub,
                                      boolean mustInvalidate,
                                      boolean isSilent,
                                      Queue<LocalDate> priorityQueue,
                                      Queue<LocalDate> silentQueue,
                                      Map<LocalDate, String> dayJsons,
                                      Map<LocalDate, String> cachedSignatures,
                                      int totalPriority,
                                      int[] completedPriority,
                                      int[] failedPriority,
                                      ZoneId zone,
                                      boolean forceRefresh,
                                      int gen) {
        if (mustInvalidate) {
            exposureInfoRepository.invalidate(lb, ub);
        }
        fetchWindowWithRetry(lb, ub, 1, gen, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                if (gen != loadGeneration) return;
                if (hasParsedTripMetrics(result)) {
                    exposureCachePrefs.edit().putString(day.toString(), result).apply();
                }
                finishDayFetch(day, result, false, isSilent,
                        priorityQueue, silentQueue, dayJsons, cachedSignatures,
                        totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen);
            }

            @Override
            public void onFailure(Throwable throwable) {
                if (gen != loadGeneration) return;
                Log.w(TAG, "Full-day exposure query failed for " + day, throwable);
                finishDayFetch(day, null, true, isSilent,
                        priorityQueue, silentQueue, dayJsons, cachedSignatures,
                        totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen);
            }
        });
    }

    private void fetchWindowWithRetry(long lb,
                                      long ub,
                                      int attempt,
                                      int gen,
                                      RepositoryCallback<String> callback) {
        if (gen != loadGeneration) return;
        exposureInfoRepository.getTimelineResults(lb, ub, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                if (gen != loadGeneration) return;
                callback.onSuccess(result);
            }

            @Override
            public void onFailure(Throwable throwable) {
                if (gen != loadGeneration) return;
                if (attempt < MAX_ATTEMPTS_PER_REQUEST) {
                    mainHandler.postDelayed(
                            () -> fetchWindowWithRetry(lb, ub, attempt + 1, gen, callback),
                            RETRY_BACKOFF_MS);
                } else {
                    callback.onFailure(throwable);
                }
            }
        });
    }

    private void finishDayFetch(LocalDate day,
                                @Nullable String json,
                                boolean dayFailed,
                                boolean isSilent,
                                Queue<LocalDate> priorityQueue,
                                Queue<LocalDate> silentQueue,
                                Map<LocalDate, String> dayJsons,
                                Map<LocalDate, String> cachedSignatures,
                                int totalPriority,
                                int[] completedPriority,
                                int[] failedPriority,
                                ZoneId zone,
                                boolean forceRefresh,
                                int gen) {
        if (gen != loadGeneration) return;

        boolean metricsChanged = false;
        boolean hasMetrics = hasParsedTripMetrics(json);
        if (!dayFailed && json != null && !json.isBlank()) {
            String newSig = buildDayMetricsSignature(json);
            String prevSig;
            synchronized (cachedSignatures) {
                prevSig = cachedSignatures.get(day);
                metricsChanged = !strEquals(newSig, prevSig);
                if (metricsChanged) {
                    cachedSignatures.put(day, newSig);
                }
            }
            if (hasMetrics) {
                synchronized (dayJsons) {
                    dayJsons.put(day, json);
                }
            }
        }

        if (!dayFailed) {
            invalidatedDays.remove(day);
            verifiedThisSessionDays.add(day);
            trajMetaCachePrefs.edit()
                    .putLong(PREFIX_TRENDS_LOADED_MS + day, System.currentTimeMillis())
                    .apply();
        }

        boolean priorityDone;
        int failedCount;
        boolean hasMoreWork;
        synchronized (priorityQueue) {
            if (!isSilent) {
                completedPriority[0]++;
                if (dayFailed) failedPriority[0]++;
            }
            priorityDone = completedPriority[0] >= totalPriority;
            failedCount = failedPriority[0];
            hasMoreWork = !priorityQueue.isEmpty() || !silentQueue.isEmpty();
        }

        if (!isSilent) {
            if (priorityDone) {
                parseAndPublish(snapshotMap(dayJsons), gen, true);
                if (failedCount > 0 && loadedDays.isEmpty()) {
                    _error.postValue("Could not load exposure results for " + failedCount + " day(s). Tap refresh to retry.");
                }
            } else if (hasMetrics && metricsChanged) {
                parseAndPublish(snapshotMap(dayJsons), gen, false);
            }
        } else if (hasMetrics && metricsChanged) {
            parseAndPublish(snapshotMap(dayJsons), gen, true);
        }

        if (hasMoreWork) {
            mainHandler.postDelayed(
                    () -> fetchNextDay(priorityQueue, silentQueue, dayJsons, cachedSignatures,
                            totalPriority, completedPriority, failedPriority, zone, forceRefresh, gen),
                    GAP_BETWEEN_DAYS_MS);
        }
    }

    private static Map<LocalDate, String> snapshotMap(Map<LocalDate, String> src) {
        synchronized (src) {
            return new LinkedHashMap<>(src);
        }
    }

    private String buildDayMetricsSignature(@Nullable String json) {
        if (json == null || json.isBlank()) return "";
        try {
            JSONArray groups = new JSONArray(json);
            List<String> tokens = new ArrayList<>();
            for (int i = 0; i < groups.length(); i++) {
                JSONObject group = groups.optJSONObject(i);
                if (group == null) continue;
                String key = group.optString("key", "");
                int tripIdx = resolveTripIndex(group, key);
                if (tripIdx <= 0 && !key.toLowerCase(Locale.ROOT).startsWith("trip")) continue;
                JSONObject results = group.optJSONObject("results");
                if (results == null || results.length() == 0) continue;
                List<DayMetricValue> parsed = parseGroupResults(results);
                for (DayMetricValue m : parsed) {
                    tokens.add(tripIdx + "|" + m.dataset + "|" + m.calcType + "|"
                            + m.buffer + "|" + String.format(Locale.US, "%.6f", m.value) + "|" + m.unit);
                }
            }
            Collections.sort(tokens);
            return String.join(";", tokens);
        } catch (JSONException ignored) {
            return json;
        }
    }

    private static boolean strEquals(@Nullable String a, @Nullable String b) {
        return a == null ? b == null : a.equals(b);
    }

    private void parseAndPublish(Map<LocalDate, String> dayJsons, int gen, boolean finalPass) {
        if (gen != loadGeneration) return;
        loadedDays.clear();

        List<LocalDate> sortedDates = new ArrayList<>(dayJsons.keySet());
        sortedDates.sort(Comparator.naturalOrder());

        Set<String> allDatasets = new LinkedHashSet<>();

        for (LocalDate day : sortedDates) {
            String json = dayJsons.get(day);
            if (json == null || json.isBlank()) continue;

            Map<String, DayAccumulator> accMap = new LinkedHashMap<>();
            int tripCount = 0;

            try {
                JSONArray groups = new JSONArray(json);
                for (int i = 0; i < groups.length(); i++) {
                    JSONObject group = groups.optJSONObject(i);
                    if (group == null) continue;
                    String key = group.optString("key", "");
                    int tripIdx = resolveTripIndex(group, key);
                    if (tripIdx <= 0 && !key.toLowerCase(Locale.ROOT).startsWith("trip")) continue;

                    JSONObject results = group.optJSONObject("results");
                    if (results == null || results.length() == 0) continue;

                    List<DayMetricValue> parsed = parseGroupResults(results);
                    if (parsed.isEmpty()) continue;

                    tripCount++;
                    for (DayMetricValue m : parsed) {
                        allDatasets.add(m.dataset);
                        String accKey = m.dataset + "|" + m.calcType + "|" + m.buffer;
                        DayAccumulator acc = accMap.get(accKey);
                        if (acc == null) {
                            acc = new DayAccumulator(m.dataset, m.calcType, m.buffer, m.isAverage);
                            accMap.put(accKey, acc);
                        }
                        acc.add(m.value, m.unit);
                    }
                }
            } catch (JSONException ignored) {
            }

            if (tripCount > 0 && !accMap.isEmpty()) {
                List<DayMetricValue> metrics = new ArrayList<>(accMap.size());
                for (DayAccumulator acc : accMap.values()) {
                    metrics.add(acc.build());
                }
                loadedDays.add(new DayExposure(day, tripCount, metrics));
            }
        }

        List<String> datasetList = new ArrayList<>(allDatasets);
        _datasets.postValue(datasetList);

        if (!userPickedDataset || activeDataset == null || !datasetList.contains(activeDataset)) {
            activeDataset = pickBestDefaultDataset(datasetList);
        }
        _selectedDataset.postValue(activeDataset);

        recomputeCalcTypesAndBuffers(activeDataset, true);
        rebuildWeeklySeries(activeDataset, activeCalcType, activeBuffer, activeAggregation);
        if (finalPass) {
            _isLoading.postValue(false);
        }
    }

    private void recomputeCalcTypesAndBuffers(@Nullable String dataset, boolean asyncPost) {
        if (dataset == null) {
            activeCalcType = null;
            activeBuffer = null;
            if (asyncPost) {
                _calcTypes.postValue(Collections.emptyList());
                _selectedCalcType.postValue(null);
                _buffers.postValue(Collections.emptyList());
                _selectedBuffer.postValue(null);
            } else {
                _calcTypes.setValue(Collections.emptyList());
                _selectedCalcType.setValue(null);
                _buffers.setValue(Collections.emptyList());
                _selectedBuffer.setValue(null);
            }
            return;
        }

        Set<String> types = new LinkedHashSet<>();
        for (DayExposure d : loadedDays) {
            for (DayMetricValue m : d.metrics) {
                if (m.dataset.equals(dataset)) types.add(m.calcType);
            }
        }
        List<String> typeList = new ArrayList<>(types);

        if (!userPickedCalcType || activeCalcType == null || !typeList.contains(activeCalcType)) {
            activeCalcType = pickBestDefaultCalcType(dataset, typeList);
        }

        if (asyncPost) {
            _calcTypes.postValue(typeList);
            _selectedCalcType.postValue(activeCalcType);
        } else {
            _calcTypes.setValue(typeList);
            _selectedCalcType.setValue(activeCalcType);
        }
        recomputeBuffers(dataset, activeCalcType, asyncPost);
    }

    private void recomputeBuffers(@Nullable String dataset, @Nullable String calcType, boolean asyncPost) {
        if (dataset == null || calcType == null) {
            activeBuffer = null;
            if (asyncPost) {
                _buffers.postValue(Collections.emptyList());
                _selectedBuffer.postValue(null);
            } else {
                _buffers.setValue(Collections.emptyList());
                _selectedBuffer.setValue(null);
            }
            return;
        }

        Set<String> bufSet = new LinkedHashSet<>();
        for (DayExposure d : loadedDays) {
            for (DayMetricValue m : d.metrics) {
                if (m.dataset.equals(dataset) && m.calcType.equals(calcType)) {
                    bufSet.add(m.buffer);
                }
            }
        }
        List<String> bufList = new ArrayList<>(bufSet);
        bufList.sort(CompareTripsViewModel::compareDistanceKeys);

        if (!userPickedBuffer || activeBuffer == null || !bufList.contains(activeBuffer)) {
            activeBuffer = pickBestDefaultBuffer(dataset, calcType, bufList);
        }

        if (asyncPost) {
            _buffers.postValue(bufList);
            _selectedBuffer.postValue(activeBuffer);
        } else {
            _buffers.setValue(bufList);
            _selectedBuffer.setValue(activeBuffer);
        }
    }

    @Nullable
    private String pickBestDefaultDataset(List<String> datasetList) {
        if (datasetList.isEmpty()) return null;
        String bestDs = datasetList.get(0);
        int bestNonGeomFlag = -1;
        int bestDays = -1;
        int bestTrips = -1;

        for (String ds : datasetList) {
            Map<String, MetricScore> comboScores = scoreCombosForDataset(ds);
            for (Map.Entry<String, MetricScore> entry : comboScores.entrySet()) {
                String calcType = entry.getKey().split("\\|", 2)[0];
                MetricScore sc = entry.getValue();
                int nonGeom = isGeometryOnlyCalcType(calcType) ? 0 : 1;
                if (isBetterSelection(nonGeom, sc.daysCovered, sc.tripsCovered,
                        bestNonGeomFlag, bestDays, bestTrips)) {
                    bestDs = ds;
                    bestNonGeomFlag = nonGeom;
                    bestDays = sc.daysCovered;
                    bestTrips = sc.tripsCovered;
                }
            }
        }
        return bestDs;
    }

    @Nullable
    private String pickBestDefaultCalcType(String dataset, List<String> typeList) {
        if (typeList.isEmpty()) return null;
        Map<String, MetricScore> comboScores = scoreCombosForDataset(dataset);
        String bestType = typeList.get(0);
        int bestNonGeomFlag = -1;
        int bestDays = -1;
        int bestTrips = -1;

        for (String ct : typeList) {
            int nonGeom = isGeometryOnlyCalcType(ct) ? 0 : 1;
            for (Map.Entry<String, MetricScore> entry : comboScores.entrySet()) {
                String[] parts = entry.getKey().split("\\|", 2);
                if (!parts[0].equals(ct)) continue;
                MetricScore sc = entry.getValue();
                if (isBetterSelection(nonGeom, sc.daysCovered, sc.tripsCovered,
                        bestNonGeomFlag, bestDays, bestTrips)) {
                    bestType = ct;
                    bestNonGeomFlag = nonGeom;
                    bestDays = sc.daysCovered;
                    bestTrips = sc.tripsCovered;
                }
            }
        }
        return bestType;
    }

    @Nullable
    private String pickBestDefaultBuffer(String dataset, String calcType, List<String> bufList) {
        if (bufList.isEmpty()) return null;
        String bestBuf = bufList.get(0);
        int bestDays = -1;
        int bestTrips = -1;

        for (String buf : bufList) {
            int days = 0;
            int trips = 0;
            for (DayExposure d : loadedDays) {
                if (d.find(dataset, calcType, buf) != null) {
                    days++;
                    trips += d.tripCount;
                }
            }
            if (days > bestDays || (days == bestDays && trips > bestTrips)) {
                bestBuf = buf;
                bestDays = days;
                bestTrips = trips;
            }
        }
        return bestBuf;
    }

    private Map<String, MetricScore> scoreCombosForDataset(String dataset) {
        Map<String, MetricScore> scores = new LinkedHashMap<>();
        for (DayExposure d : loadedDays) {
            Set<String> seenToday = new HashSet<>();
            for (DayMetricValue m : d.metrics) {
                if (!m.dataset.equals(dataset)) continue;
                String key = m.calcType + "|" + m.buffer;
                if (!seenToday.add(key)) continue;
                MetricScore sc = scores.computeIfAbsent(key, k -> new MetricScore());
                sc.daysCovered++;
                sc.tripsCovered += d.tripCount;
            }
        }
        return scores;
    }

    private static boolean isBetterSelection(int nonGeom, int days, int trips,
                                             int bestNonGeom, int bestDays, int bestTrips) {
        if (nonGeom != bestNonGeom) return nonGeom > bestNonGeom;
        if (days != bestDays) return days > bestDays;
        return trips > bestTrips;
    }

    private static boolean isGeometryOnlyCalcType(@Nullable String calcType) {
        if (calcType == null) return false;
        String norm = calcType.toLowerCase(Locale.ROOT).replaceAll("[\\s_]+", "");
        return "trajectoryarea".equals(norm) || "trajectoryrasterarea".equals(norm);
    }

    private void rebuildWeeklySeries(@Nullable String dataset,
                                     @Nullable String calcType,
                                     @Nullable String buffer,
                                     AggregationMode mode) {
        if (dataset == null || calcType == null || buffer == null || loadedDays.isEmpty()) {
            _weekPoints.postValue(new ArrayList<>());
            return;
        }

        Map<LocalDate, List<DayExposure>> byWeekMonday = new LinkedHashMap<>();
        for (DayExposure day : loadedDays) {
            LocalDate monday = day.date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            byWeekMonday.computeIfAbsent(monday, k -> new ArrayList<>()).add(day);
        }

        List<LocalDate> sortedMondays = new ArrayList<>(byWeekMonday.keySet());
        sortedMondays.sort(Comparator.naturalOrder());

        WeekFields iso = WeekFields.ISO;
        DateTimeFormatter rangeFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault());
        Map<LocalDate, WeekPoint> populatedByMonday = new LinkedHashMap<>();
        LocalDate firstDataMonday = null;
        LocalDate lastDataMonday = null;

        for (LocalDate monday : sortedMondays) {
            List<DayExposure> weekDays = byWeekMonday.get(monday);
            if (weekDays == null || weekDays.isEmpty()) continue;

            List<Double> vals = new ArrayList<>();
            String unit = "";
            int totalTrips = 0;

            for (DayExposure d : weekDays) {
                totalTrips += d.tripCount;
                DayMetricValue match = d.find(dataset, calcType, buffer);
                if (match != null) {
                    vals.add(match.value);
                    if (unit.isEmpty() && !match.unit.isEmpty()) unit = match.unit;
                }
            }
            if (vals.isEmpty()) continue;

            double sum = 0.0;
            double min = Double.MAX_VALUE;
            double max = -Double.MAX_VALUE;
            for (double v : vals) {
                sum += v;
                if (v < min) min = v;
                if (v > max) max = v;
            }
            double mean = sum / vals.size();
            double displayValue;
            switch (mode) {
                case TOTAL:
                    displayValue = sum;
                    break;
                case MIN:
                    displayValue = min;
                    break;
                case MAX:
                    displayValue = max;
                    break;
                case MEAN:
                default:
                    displayValue = mean;
                    break;
            }

            int weekNum = monday.get(iso.weekOfWeekBasedYear());
            int weekYear = monday.get(iso.weekBasedYear());
            String weekKey = String.format(Locale.US, "%d-W%02d", weekYear, weekNum);
            String weekLabel = String.format(Locale.US, "W%02d", weekNum);
            LocalDate sunday = monday.plusDays(6);
            String dateRange = monday.format(rangeFmt) + " – " + sunday.format(rangeFmt);

            populatedByMonday.put(monday, new WeekPoint(
                    weekKey, weekLabel, dateRange, monday,
                    displayValue, min, max, unit,
                    vals.size(), totalTrips, weekDays));

            if (firstDataMonday == null || monday.isBefore(firstDataMonday)) {
                firstDataMonday = monday;
            }
            if (lastDataMonday == null || monday.isAfter(lastDataMonday)) {
                lastDataMonday = monday;
            }
        }

        if (populatedByMonday.isEmpty() || firstDataMonday == null || lastDataMonday == null) {
            _weekPoints.postValue(new ArrayList<>());
            return;
        }

        LocalDate anchor = latestRecordedDate != null ? latestRecordedDate : LocalDate.now();
        LocalDate anchorMonday = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate endMonday = lastDataMonday.isAfter(anchorMonday) ? lastDataMonday : anchorMonday;

        List<WeekPoint> points = new ArrayList<>();
        for (LocalDate monday = firstDataMonday; !monday.isAfter(endMonday); monday = monday.plusWeeks(1)) {
            WeekPoint existing = populatedByMonday.get(monday);
            if (existing != null) {
                points.add(existing);
                continue;
            }
            int weekNum = monday.get(iso.weekOfWeekBasedYear());
            int weekYear = monday.get(iso.weekBasedYear());
            String weekKey = String.format(Locale.US, "%d-W%02d", weekYear, weekNum);
            String weekLabel = String.format(Locale.US, "W%02d", weekNum);
            LocalDate sunday = monday.plusDays(6);
            String dateRange = monday.format(rangeFmt) + " – " + sunday.format(rangeFmt);
            points.add(new WeekPoint(
                    weekKey, weekLabel, dateRange, monday,
                    0.0, 0.0, 0.0, "",
                    0, 0, Collections.emptyList()));
        }

        _weekPoints.postValue(points);
    }

    private boolean hasParsedTripMetrics(@Nullable String json) {
        if (json == null || json.isBlank()) return false;
        try {
            JSONArray groups = new JSONArray(json);
            for (int i = 0; i < groups.length(); i++) {
                JSONObject group = groups.optJSONObject(i);
                if (group == null) continue;
                String key = group.optString("key", "");
                int tripIdx = resolveTripIndex(group, key);
                if (tripIdx <= 0 && !key.toLowerCase(Locale.ROOT).startsWith("trip")) continue;
                JSONObject results = group.optJSONObject("results");
                if (results == null || results.length() == 0) continue;
                if (!parseGroupResults(results).isEmpty()) {
                    return true;
                }
            }
        } catch (JSONException ignored) {
        }
        return false;
    }

    private void collectTripGroupsFromTimelineJson(@Nullable String json,
                                                   List<JSONObject> mergedTripGroups,
                                                   Set<String> seenGroupKeys) {
        if (json == null || json.isBlank()) return;
        try {
            JSONArray groups = new JSONArray(json);
            for (int i = 0; i < groups.length(); i++) {
                JSONObject group = groups.optJSONObject(i);
                if (group == null) continue;
                String key = group.optString("key", "");
                int tripIndex = resolveTripIndex(group, key);
                if (tripIndex <= 0 && !key.toLowerCase(Locale.ROOT).startsWith("trip")) {
                    continue;
                }
                JSONObject results = group.optJSONObject("results");
                if (results == null || results.length() == 0) continue;

                String dedupKey = group.optString("lowerbound", "")
                        + "|" + group.optString("upperbound", "")
                        + "|" + key;
                if (seenGroupKeys.add(dedupKey)) {
                    mergedTripGroups.add(group);
                }
            }
        } catch (JSONException e) {
            Log.w(TAG, "Failed to parse session timeline JSON", e);
        }
    }

    @Nullable
    private List<SessionWindow> readCachedDaySessions(LocalDate day) {
        String raw = trajMetaCachePrefs.getString("day|" + day, null);
        if (raw == null || raw.isBlank()) return null;
        try {
            JSONObject obj = new JSONObject(raw);
            if (obj.optInt("v", 1) != TRAJ_CACHE_SCHEMA_VERSION || !obj.optBoolean("firstSegChecked", false)) {
                return null;
            }
            JSONArray sessArr = obj.optJSONArray("sessions");
            if (sessArr == null) return null;
            List<SessionWindow> sessions = new ArrayList<>();
            for (int i = 0; i < sessArr.length(); i++) {
                JSONObject sObj = sessArr.optJSONObject(i);
                if (sObj == null) continue;
                sessions.add(new SessionWindow(
                        sObj.optString("id", ""),
                        sObj.optLong("start", 0L),
                        sObj.optLong("end", 0L),
                        sObj.optBoolean("hasTrip", false)));
            }
            return sessions;
        } catch (Exception ignored) {
            return null;
        }
    }

    private List<SessionWindow> parseDaySessions(@Nullable String trajectoryJson) {
        if (trajectoryJson == null || trajectoryJson.isBlank()) return Collections.emptyList();
        try {
            JSONObject root = new JSONObject(trajectoryJson);
            JSONArray features = root.optJSONArray("features");
            if (features == null || features.length() == 0) return Collections.emptyList();

            Map<String, long[]> sessionBounds = new LinkedHashMap<>();
            Map<String, Boolean> sessionHasTrip = new HashMap<>();

            for (int i = 0; i < features.length(); i++) {
                JSONObject feature = features.optJSONObject(i);
                if (feature == null) continue;
                JSONObject props = feature.optJSONObject("properties");
                if (props == null) continue;

                long start = parseTimestampMs(props.opt("start_time"));
                long end = parseTimestampMs(props.opt("end_time"));
                if (start <= 0L || end <= start) continue;

                int tripIdx = props.optInt("trip", -1);
                String activity = props.optString("activity_type", "");
                String sessionId = props.optString("session_id", "");
                if (sessionId.isEmpty()) {
                    sessionId = tripIdx > 0 ? "trip_" + tripIdx : "session_default";
                }
                boolean isTripSegment = tripIdx > 0 && !"still".equalsIgnoreCase(activity);

                long[] bounds = sessionBounds.get(sessionId);
                if (bounds == null) {
                    sessionBounds.put(sessionId, new long[]{start, end});
                } else {
                    bounds[0] = Math.min(bounds[0], start);
                    bounds[1] = Math.max(bounds[1], end);
                }
                boolean prevTrip = Boolean.TRUE.equals(sessionHasTrip.get(sessionId));
                sessionHasTrip.put(sessionId, prevTrip || isTripSegment);
            }

            List<SessionWindow> sessions = new ArrayList<>();
            for (Map.Entry<String, long[]> e : sessionBounds.entrySet()) {
                long[] b = e.getValue();
                boolean hasTrip = Boolean.TRUE.equals(sessionHasTrip.get(e.getKey()));
                sessions.add(new SessionWindow(e.getKey(), b[0], b[1], hasTrip));
            }
            sessions.sort(Comparator.comparingLong(s -> s.startMs));
            return sessions;
        } catch (JSONException e) {
            Log.w(TAG, "Failed to parse trajectory JSON", e);
            return Collections.emptyList();
        }
    }

    private static List<SessionWindow> buildQueryableSessions(List<SessionWindow> allSessions) {
        List<SessionWindow> tripOnly = new ArrayList<>();
        for (SessionWindow sw : allSessions) {
            if (sw.endMs > sw.startMs && sw.hasTrip) {
                tripOnly.add(sw);
            }
        }
        if (!tripOnly.isEmpty()) return tripOnly;

        List<SessionWindow> valid = new ArrayList<>();
        for (SessionWindow sw : allSessions) {
            if (sw.endMs > sw.startMs) {
                valid.add(sw);
            }
        }
        return valid;
    }

    private List<DayMetricValue> parseGroupResults(JSONObject results) {
        List<DayMetricValue> out = new ArrayList<>();
        Iterator<String> datasetKeys = results.keys();
        while (datasetKeys.hasNext()) {
            String dataset = datasetKeys.next();
            JSONObject root = results.optJSONObject(dataset);
            if (root == null) continue;

            List<Leaf> leaves = new ArrayList<>();
            collectLeaves(root, new ArrayList<>(), leaves);

            for (Leaf leaf : leaves) {
                int distanceIdx = -1;
                for (int i = 0; i < leaf.path.size(); i++) {
                    String k = leaf.path.get(i);
                    if (k.equals("-") || STRICT_DISTANCE_KEY.matcher(k).matches()) {
                        distanceIdx = i;
                        break;
                    }
                }
                String calcType;
                String buffer;
                if (distanceIdx < 0) {
                    calcType = String.join(" · ", leaf.path);
                    buffer = "-";
                } else {
                    calcType = String.join(" · ", leaf.path.subList(0, distanceIdx));
                    buffer = leaf.path.get(distanceIdx).trim();
                }
                if (calcType.isEmpty()) calcType = dataset;

                // The agent sends "<number> <unit>", e.g. "0.50 feature-hours"
                String raw = PERCENTILE_SUFFIX.matcher(leaf.value).replaceAll("").trim();
                String cleaned = raw;
                String unit = "";
                Matcher valueMatcher = VALUE_WITH_UNIT.matcher(raw);
                if (valueMatcher.matches()) {
                    cleaned = valueMatcher.group(1);
                    unit = valueMatcher.group(2);
                    if (unit.startsWith("[") && unit.endsWith("]")) {
                        unit = unit.substring(1, unit.length() - 1).trim();
                    }
                    if (unit.equals("-")) unit = "";
                }
                Double num = parseFlexibleNumber(cleaned);
                if (num != null) {
                    out.add(new DayMetricValue(dataset, calcType, buffer, num, unit, isAverageCalcType(calcType)));
                }
            }
        }
        return out;
    }

    @Nullable
    private static Double parseFlexibleNumber(@Nullable String text) {
        if (text == null) return null;
        try {
            return Double.parseDouble(text.trim());
        } catch (NumberFormatException ignored) {
        }
        Matcher m = FIRST_NUMBER.matcher(text);
        if (m.find()) {
            try {
                return Double.parseDouble(m.group().replace(",", ""));
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    private static long parseTimestampMs(@Nullable Object raw) {
        if (raw == null || raw == JSONObject.NULL) return 0L;
        if (raw instanceof Number) {
            long val = ((Number) raw).longValue();
            return val < 1_000_000_000_000L ? val * 1000L : val;
        }
        String str = String.valueOf(raw).trim();
        if (str.isEmpty() || "null".equalsIgnoreCase(str)) return 0L;
        try {
            long val = Long.parseLong(str);
            return val < 1_000_000_000_000L ? val * 1000L : val;
        } catch (NumberFormatException ignored) {
        }
        try {
            return Instant.parse(str).toEpochMilli();
        } catch (Exception ignored) {
        }
        try {
            return OffsetDateTime.parse(str).toInstant().toEpochMilli();
        } catch (Exception ignored) {
        }
        return 0L;
    }

    private void collectLeaves(JSONObject node, List<String> path, List<Leaf> out) {
        Iterator<String> keys = node.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if ("collapse".equals(key) || "display_order".equals(key)) continue;
            Object child = node.opt(key);
            if (child == null || child == JSONObject.NULL || child instanceof JSONArray) continue;
            List<String> next = new ArrayList<>(path);
            next.add(key);
            if (child instanceof JSONObject) {
                collectLeaves((JSONObject) child, next, out);
            } else {
                out.add(new Leaf(next, String.valueOf(child)));
            }
        }
    }

    private static boolean isAverageCalcType(String calcType) {
        String lower = calcType.toLowerCase(Locale.ROOT);
        return lower.contains("average") || lower.contains("avg") || lower.contains("mean")
                || lower.contains("ndvi") || lower.contains("gvi") || lower.contains("utci")
                || lower.contains("index") || lower.contains("rate");
    }

    private static int resolveTripIndex(JSONObject group, String key) {
        int tripIndex = group.optInt("trip", 0);
        if (tripIndex > 0) return tripIndex;
        if (key != null) {
            Matcher m = TRAILING_INT.matcher(key);
            if (m.find()) {
                try {
                    return Integer.parseInt(m.group(1));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return tripIndex;
    }

    @Nullable
    private static LocalDate findLatestRecordedDate(Map<YearMonthCompositeKey, List<Integer>> map) {
        LocalDate latest = null;
        for (Map.Entry<YearMonthCompositeKey, List<Integer>> entry : map.entrySet()) {
            YearMonth ym = YearMonth.of(entry.getKey().year(), entry.getKey().month());
            for (Integer dom : entry.getValue()) {
                if (dom == null || dom < 1 || dom > ym.lengthOfMonth()) continue;
                LocalDate d = ym.atDay(dom);
                if (latest == null || d.isAfter(latest)) latest = d;
            }
        }
        return latest;
    }

    private static int nonNull(@Nullable Integer v, int fallback) {
        return v == null ? fallback : v;
    }
}