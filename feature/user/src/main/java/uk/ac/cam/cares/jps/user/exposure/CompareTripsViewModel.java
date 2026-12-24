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

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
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
import java.util.concurrent.ConcurrentHashMap;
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
public class CompareTripsViewModel extends ViewModel {

    private static final String TAG = "CompareTripsVM";
    public static final int MAX_SELECTED_TRIPS = 4;
    private static final long GAP_BETWEEN_DAYS_MS = 200L;
    private static final long GAP_BETWEEN_SESSIONS_MS = 200L;
    private static final long RETRY_BACKOFF_MS = 1200L;
    private static final int CACHE_SCHEMA_VERSION = 2;

    private static final String PREFS_EXPOSURE_CACHE = "compare_trips_cache";
    private static final String PREFS_TRAJ_META_CACHE = "compare_trips_traj_cache";
    private static final String KEY_SAVED_SELECTED_DATES = "__saved_selected_dates";

    private static final Pattern STRICT_DISTANCE_KEY =
            Pattern.compile("^\\s*\\d+(?:\\.\\d+)?\\s*(?:km|m)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DISTANCE_VALUE =
            Pattern.compile("^\\s*(\\d+(?:\\.\\d+)?)\\s*(km|m)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern VALUE_WITH_UNIT =
            Pattern.compile("^([-+]?\\d+(?:\\.\\d+)?(?:[eE][-+]?\\d+)?)\\s+(.+)$");
    private static final Pattern PERCENTILE_SUFFIX =
            Pattern.compile("\\s*\\(percentile:[^)]*\\)\\s*$");
    private static final Pattern FIRST_NUMBER =
            Pattern.compile("[-+]?\\d+(?:,\\d{3})*(?:\\.\\d+)?(?:[eE][-+]?\\d+)?");
    private static final Pattern TRAILING_INT =
            Pattern.compile("(\\d+)$");

    public static final class FirstSegmentConfig {
        public final String dataset;
        public final String calcType;
        public final String buffers;

        FirstSegmentConfig(String dataset, String calcType, String buffers) {
            this.dataset = dataset;
            this.calcType = calcType;
            this.buffers = buffers;
        }
    }

    public static final class MetricEntry {
        public final String dataset;
        public final String calcType;
        public final String buffer;
        @Nullable public final Double numericValue;
        public final String displayValue;
        public final String unit;
        public final boolean isAverage;

        MetricEntry(String dataset, String calcType, String buffer,
                    @Nullable Double numericValue, String displayValue, String unit,
                    boolean isAverage) {
            this.dataset = dataset;
            this.calcType = calcType;
            this.buffer = buffer;
            this.numericValue = numericValue;
            this.displayValue = displayValue;
            this.unit = unit;
            this.isAverage = isAverage;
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

    private static final class DayMeta {
        final long durationMs;
        final int distanceMeters;
        final String modeLabel;
        final int tripCount;
        final int sessionCount;

        DayMeta(long durationMs, int distanceMeters, String modeLabel,
                int tripCount, int sessionCount) {
            this.durationMs = durationMs;
            this.distanceMeters = distanceMeters;
            this.modeLabel = modeLabel;
            this.tripCount = tripCount;
            this.sessionCount = sessionCount;
        }
    }

    private static final class DayTrajectoryInfo {
        final DayMeta meta;
        final long firstSegStartMs;
        final long firstSegEndMs;
        final List<SessionWindow> sessions;

        DayTrajectoryInfo(DayMeta meta, long firstSegStartMs, long firstSegEndMs,
                          List<SessionWindow> sessions) {
            this.meta = meta;
            this.firstSegStartMs = firstSegStartMs;
            this.firstSegEndMs = firstSegEndMs;
            this.sessions = sessions;
        }
    }

    public static final class ComparableTrip {
        public final String id;
        public final LocalDate date;
        public final int tripCount;
        public final int sessionCount;
        public final String title;
        public final String dateLabel;
        public final String durationLabel;
        public final String distanceLabel;
        public final String modeLabel;
        public final List<FirstSegmentConfig> firstSegmentConfigs;
        public final List<MetricEntry> metrics;
        public final boolean isLoadingMetrics;
        public final int sessionsLoaded;
        public final int sessionsTotal;
        @Nullable public final String metricsError;

        ComparableTrip(String id, LocalDate date, int tripCount, int sessionCount,
                       String title, String dateLabel, String durationLabel,
                       String distanceLabel, String modeLabel,
                       List<FirstSegmentConfig> firstSegmentConfigs,
                       List<MetricEntry> metrics,
                       boolean isLoadingMetrics,
                       int sessionsLoaded,
                       int sessionsTotal,
                       @Nullable String metricsError) {
            this.id = id;
            this.date = date;
            this.tripCount = tripCount;
            this.sessionCount = sessionCount;
            this.title = title;
            this.dateLabel = dateLabel;
            this.durationLabel = durationLabel;
            this.distanceLabel = distanceLabel;
            this.modeLabel = modeLabel;
            this.firstSegmentConfigs = firstSegmentConfigs != null
                    ? firstSegmentConfigs : Collections.emptyList();
            this.metrics = metrics != null ? metrics : Collections.emptyList();
            this.isLoadingMetrics = isLoadingMetrics;
            this.sessionsLoaded = sessionsLoaded;
            this.sessionsTotal = sessionsTotal;
            this.metricsError = metricsError;
        }

        public boolean hasCalculations() {
            return !firstSegmentConfigs.isEmpty() || !metrics.isEmpty();
        }

        /** True if the card has any numbers to show (fresh OR stale while refreshing). */
        public boolean hasMetrics() {
            return !metrics.isEmpty();
        }

        public boolean hasLoadedMetrics() {
            return !isLoadingMetrics && !metrics.isEmpty();
        }

        public ComparableTrip withSessionProgress(int loaded, int total) {
            return new ComparableTrip(
                    id, date, tripCount, sessionCount, title, dateLabel,
                    durationLabel, distanceLabel, modeLabel, firstSegmentConfigs,
                    metrics, true, loaded, total, null);
        }

        public ComparableTrip withLoadedMetrics(List<MetricEntry> newMetrics,
                                                int totalSessions,
                                                @Nullable String error) {
            return new ComparableTrip(
                    id, date, tripCount, sessionCount, title, dateLabel,
                    durationLabel, distanceLabel, modeLabel, firstSegmentConfigs,
                    newMetrics, false, totalSessions, totalSessions, error);
        }

        public String firstSegmentCalcSummary() {
            int count = firstSegmentConfigs.size();
            if (count == 0 && !metrics.isEmpty()) {
                Set<String> unique = new LinkedHashSet<>();
                for (MetricEntry m : metrics) {
                    unique.add(m.dataset + "|" + m.calcType);
                }
                count = unique.size();
            }
            return count == 1 ? "1 calculation" : count + " calculations";
        }

        public String formattedSummaryLine() {
            List<String> parts = new ArrayList<>();
            if (sessionCount > 0) {
                parts.add(sessionCount == 1 ? "1 session" : sessionCount + " sessions");
            } else if (tripCount > 0) {
                parts.add(tripCount == 1 ? "1 trip" : tripCount + " trips");
            }
            if (!durationLabel.isEmpty()) parts.add(durationLabel);
            if (!distanceLabel.isEmpty()) parts.add(distanceLabel);
            if (!modeLabel.isEmpty()) parts.add(modeLabel);
            return String.join(" · ", parts);
        }

        @Nullable
        public MetricEntry findMetric(String dataset, String calcType, String buffer) {
            for (MetricEntry m : metrics) {
                if (m.dataset.equals(dataset) && m.calcType.equals(calcType) && m.buffer.equals(buffer)) {
                    return m;
                }
            }
            return null;
        }

        public List<String> datasetNames() {
            Set<String> names = new LinkedHashSet<>();
            for (MetricEntry m : metrics) {
                names.add(m.dataset);
            }
            if (names.isEmpty()) {
                for (FirstSegmentConfig cfg : firstSegmentConfigs) {
                    names.add(cfg.dataset);
                }
            }
            return new ArrayList<>(names);
        }
    }

    private static final class MetricAccumulator {
        final String dataset;
        final String calcType;
        final String buffer;
        final boolean isAverage;
        String unit = "";
        String fallbackDisplay = "";
        final List<Double> values = new ArrayList<>();

        MetricAccumulator(String dataset, String calcType, String buffer, boolean isAverage) {
            this.dataset = dataset;
            this.calcType = calcType;
            this.buffer = buffer;
            this.isAverage = isAverage;
        }

        void add(MetricEntry entry) {
            if (unit.isEmpty() && !entry.unit.isEmpty()) unit = entry.unit;
            if (fallbackDisplay.isEmpty() && !entry.displayValue.isEmpty()) fallbackDisplay = entry.displayValue;
            if (entry.numericValue != null) {
                values.add(entry.numericValue);
            }
        }

        MetricEntry build() {
            if (values.isEmpty()) {
                return new MetricEntry(dataset, calcType, buffer, null,
                        fallbackDisplay.isEmpty() ? "–" : fallbackDisplay, unit, isAverage);
            }
            double total = 0.0;
            for (double v : values) total += v;
            double aggregated = isAverage ? (total / values.size()) : total;
            return new MetricEntry(dataset, calcType, buffer, aggregated,
                    formatAggregatedNumber(aggregated), unit, isAverage);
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

    private final DatesWithTrajectoryRepository datesRepository;
    private final ExposureFeatureInfoRepository exposureInfoRepository;
    private final TrajectoryRepository trajectoryRepository;
    private final SharedPreferences exposureCachePrefs;
    private final SharedPreferences trajMetaCachePrefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final MutableLiveData<YearMonth> _pickerMonth = new MutableLiveData<>();
    public final LiveData<YearMonth> pickerMonth = _pickerMonth;

    private final MutableLiveData<List<ComparableTrip>> _pickerTrips = new MutableLiveData<>(new ArrayList<>());
    public final LiveData<List<ComparableTrip>> pickerTrips = _pickerTrips;

    private final MutableLiveData<Boolean> _isPickerLoading = new MutableLiveData<>(false);
    public final LiveData<Boolean> isPickerLoading = _isPickerLoading;

    private final MutableLiveData<String> _pickerError = new MutableLiveData<>(null);
    public final LiveData<String> pickerError = _pickerError;

    private final MutableLiveData<List<ComparableTrip>> _selectedTrips = new MutableLiveData<>(new ArrayList<>());
    public final LiveData<List<ComparableTrip>> selectedTrips = _selectedTrips;

    private final MutableLiveData<List<String>> _datasets = new MutableLiveData<>(new ArrayList<>());
    public final LiveData<List<String>> datasets = _datasets;

    private final MutableLiveData<String> _selectedDataset = new MutableLiveData<>(null);
    public final LiveData<String> selectedDataset = _selectedDataset;

    private final MutableLiveData<List<String>> _buffers = new MutableLiveData<>(new ArrayList<>());
    public final LiveData<List<String>> buffers = _buffers;

    private final MutableLiveData<String> _selectedBuffer = new MutableLiveData<>(null);
    public final LiveData<String> selectedBuffer = _selectedBuffer;

    private Map<YearMonthCompositeKey, List<Integer>> cachedTrajectoryDates;
    @Nullable private LocalDate latestRecordedDate;
    private int pickerGeneration = 0;
    private long lastLoadedCalcMs = 0L;

    // Session-by-session fetch state for selected dates
    private final Map<LocalDate, DayTrajectoryInfo> trajectoryCacheByDay = new ConcurrentHashMap<>();
    private final Map<LocalDate, List<MetricEntry>> dayMetricsCache = new ConcurrentHashMap<>();
    private final Map<LocalDate, Long> dayLoadedAtMs = new ConcurrentHashMap<>();
    private final Queue<LocalDate> sessionDayQueue = new ArrayDeque<>();
    private final Set<LocalDate> activeOrQueuedSessionDays = new HashSet<>();
    private final Set<LocalDate> silentFetchDays = ConcurrentHashMap.newKeySet();
    private final Set<LocalDate> verifiedThisSessionDays = ConcurrentHashMap.newKeySet();
    private boolean sessionWorkerRunning = false;
    private boolean userPickedDataset = false;
    private boolean userPickedBuffer = false;

    private final SharedPreferences.OnSharedPreferenceChangeListener cacheListener =
            (prefs, key) -> {
                if ("__last_calc_ms".equals(key)) {
                    mainHandler.post(this::refreshIfInvalidated);
                }
            };

    @Inject
    CompareTripsViewModel(
            DatesWithTrajectoryRepository datesRepository,
            ExposureFeatureInfoRepository exposureInfoRepository,
            TrajectoryRepository trajectoryRepository,
            @ApplicationContext Context context) {
        this.datesRepository = datesRepository;
        this.exposureInfoRepository = exposureInfoRepository;
        this.trajectoryRepository = trajectoryRepository;
        this.exposureCachePrefs = context.getSharedPreferences(PREFS_EXPOSURE_CACHE, Context.MODE_PRIVATE);
        this.trajMetaCachePrefs = context.getSharedPreferences(PREFS_TRAJ_META_CACHE, Context.MODE_PRIVATE);
        this.exposureCachePrefs.registerOnSharedPreferenceChangeListener(cacheListener);
    }

    @Override
    protected void onCleared() {
        exposureCachePrefs.unregisterOnSharedPreferenceChangeListener(cacheListener);
        super.onCleared();
    }

    public void initIfNeeded() {
        if (cachedTrajectoryDates != null) return;
        restoreSavedSelectedDates();
        loadDatesAndInitialMonth();
    }

    private boolean isDayInvalidated(LocalDate day) {
        long calcMs = exposureCachePrefs.getLong("__calc_ms|" + day, 0L);
        long loadedMs = dayLoadedAtMs.getOrDefault(day,
                exposureCachePrefs.getLong("__loaded_ms|" + day, 0L));
        if (calcMs > loadedMs) return true;
        return !exposureCachePrefs.contains(day.toString())
                && exposureCachePrefs.getLong("__last_calc_ms", 0L) > lastLoadedCalcMs;
    }

    public void refreshIfInvalidated() {
        if (cachedTrajectoryDates == null) return;
        long latestCalcMs = exposureCachePrefs.getLong("__last_calc_ms", 0L);
        if (latestCalcMs <= lastLoadedCalcMs) return;

        for (LocalDate d : new ArrayList<>(dayMetricsCache.keySet())) {
            if (isDayInvalidated(d)) {
                dayMetricsCache.remove(d);
                trajectoryCacheByDay.remove(d);
                dayLoadedAtMs.remove(d);
                verifiedThisSessionDays.remove(d);
            }
        }
        for (LocalDate d : new ArrayList<>(trajectoryCacheByDay.keySet())) {
            if (isDayInvalidated(d)) {
                trajectoryCacheByDay.remove(d);
                verifiedThisSessionDays.remove(d);
            }
        }

        List<ComparableTrip> currentSel = new ArrayList<>(nonNull(_selectedTrips.getValue()));
        boolean selUpdated = false;
        for (int i = 0; i < currentSel.size(); i++) {
            ComparableTrip t = currentSel.get(i);
            if (isDayInvalidated(t.date)) {
                dayMetricsCache.remove(t.date);
                trajectoryCacheByDay.remove(t.date);
                dayLoadedAtMs.remove(t.date);
                verifiedThisSessionDays.remove(t.date);
                // Keep the old numbers on screen while the refresh runs
                currentSel.set(i, t.withSessionProgress(0, Math.max(1, t.sessionCount)));
                selUpdated = true;
            }
        }
        if (selUpdated) {
            _selectedTrips.setValue(currentSel);
            recomputeAvailableFilters(currentSel);
            ensureSelectedDaysLoaded(false);
        }

        YearMonth current = _pickerMonth.getValue();
        if (current != null) {
            loadPickerMonth(current, false);
        }
        lastLoadedCalcMs = latestCalcMs;
    }

    public void previousPickerMonth() {
        YearMonth current = _pickerMonth.getValue();
        if (current != null) {
            loadPickerMonth(current.minusMonths(1), false);
        }
    }

    public void nextPickerMonth() {
        YearMonth current = _pickerMonth.getValue();
        if (current != null && current.isBefore(YearMonth.now())) {
            loadPickerMonth(current.plusMonths(1), false);
        }
    }

    public void refreshPickerMonth() {
        YearMonth current = _pickerMonth.getValue();
        if (current != null) {
            loadPickerMonth(current, true);
        }
    }

    public void toggleTripSelection(ComparableTrip item) {
        List<ComparableTrip> current = new ArrayList<>(nonNull(_selectedTrips.getValue()));
        int existingIdx = indexOfTrip(current, item.id);
        if (existingIdx >= 0) {
            current.remove(existingIdx);
            if (current.isEmpty()) {
                userPickedDataset = false;
                userPickedBuffer = false;
            }
            saveSelectedDates(current);
            _selectedTrips.setValue(current);
            recomputeAvailableFilters(current);
            return;
        }
        if (current.size() >= MAX_SELECTED_TRIPS) return;
        if (!item.hasCalculations()) return;

        ComparableTrip toAdd = item;
        boolean invalidated = isDayInvalidated(item.date);
        // Stale data is fine to show first: it is replaced once the refresh finishes
        List<MetricEntry> cachedMetrics = dayMetricsCache.get(item.date);
        if (cachedMetrics == null || cachedMetrics.isEmpty()) {
            cachedMetrics = loadCachedMetricsIfAvailable(item.date);
            if (cachedMetrics != null && !cachedMetrics.isEmpty()) {
                dayMetricsCache.put(item.date, cachedMetrics);
            }
        }
        if (cachedMetrics == null || cachedMetrics.isEmpty()) {
            cachedMetrics = item.metrics.isEmpty() ? null : item.metrics;
        }

        if (cachedMetrics != null && !cachedMetrics.isEmpty()) {
            boolean needsRefresh = invalidated || item.date.equals(latestRecordedDate);
            ComparableTrip withOld = item.withLoadedMetrics(cachedMetrics, item.sessionCount, null);
            // Stale (invalidated / current day): keep numbers visible, flag as updating
            toAdd = needsRefresh
                    ? withOld.withSessionProgress(0, Math.max(1, item.sessionCount))
                    : withOld;
        } else {
            dayMetricsCache.remove(item.date);
            toAdd = item.withSessionProgress(0, Math.max(1, item.sessionCount));
        }

        current.add(toAdd);
        saveSelectedDates(current);
        _selectedTrips.setValue(current);
        recomputeAvailableFilters(current);
        ensureSelectedDaysLoaded(false);
    }

    public void removeSelectedTrip(String id) {
        List<ComparableTrip> current = new ArrayList<>(nonNull(_selectedTrips.getValue()));
        int idx = indexOfTrip(current, id);
        if (idx >= 0) {
            current.remove(idx);
            if (current.isEmpty()) {
                userPickedDataset = false;
                userPickedBuffer = false;
            }
            saveSelectedDates(current);
            _selectedTrips.setValue(current);
            recomputeAvailableFilters(current);
        }
    }

    public void makeBaseline(String id) {
        List<ComparableTrip> current = new ArrayList<>(nonNull(_selectedTrips.getValue()));
        int idx = indexOfTrip(current, id);
        if (idx > 0) {
            ComparableTrip chosen = current.remove(idx);
            current.add(0, chosen);
            saveSelectedDates(current);
            _selectedTrips.setValue(current);
        }
    }

    private void saveSelectedDates(List<ComparableTrip> selected) {
        if (selected == null || selected.isEmpty()) {
            trajMetaCachePrefs.edit().remove(KEY_SAVED_SELECTED_DATES).apply();
            return;
        }
        List<String> ids = new ArrayList<>(selected.size());
        for (ComparableTrip t : selected) {
            ids.add(t.date.toString());
        }
        trajMetaCachePrefs.edit()
                .putString(KEY_SAVED_SELECTED_DATES, String.join(",", ids))
                .apply();
    }

    private void restoreSavedSelectedDates() {
        if (!nonNull(_selectedTrips.getValue()).isEmpty()) return;
        String raw = trajMetaCachePrefs.getString(KEY_SAVED_SELECTED_DATES, null);
        if (raw == null || raw.isBlank()) return;

        DateTimeFormatter titleFmt = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.getDefault());
        DateTimeFormatter shortFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault());
        List<ComparableTrip> restored = new ArrayList<>();

        for (String token : raw.split(",")) {
            String trimmed = token.trim();
            if (trimmed.isEmpty() || restored.size() >= MAX_SELECTED_TRIPS) continue;
            LocalDate day;
            try {
                day = LocalDate.parse(trimmed);
            } catch (Exception ignored) {
                continue;
            }

            CachedPickerDay cachedPicker = readCachedPickerDay(day);
            if (cachedPicker != null) {
                trajectoryCacheByDay.put(day, cachedPicker.trajInfo);
            }

            boolean invalidated = isDayInvalidated(day);
            List<MetricEntry> cachedMetrics = invalidated ? null : loadCachedMetricsIfAvailable(day);
            if (cachedMetrics != null && !cachedMetrics.isEmpty()) {
                dayMetricsCache.put(day, cachedMetrics);
            }

            if (cachedPicker != null) {
                ComparableTrip trip = buildPickerTrip(day, cachedPicker.trajInfo, cachedPicker.configs, cachedMetrics);
                if (cachedMetrics == null || cachedMetrics.isEmpty()) {
                    trip = trip.withSessionProgress(0, Math.max(1, trip.sessionCount));
                }
                restored.add(trip);
            } else {
                boolean hasMetrics = cachedMetrics != null && !cachedMetrics.isEmpty();
                restored.add(new ComparableTrip(
                        day.toString(),
                        day,
                        0,
                        0,
                        day.format(titleFmt),
                        day.format(shortFmt),
                        "",
                        "",
                        "",
                        Collections.emptyList(),
                        hasMetrics ? cachedMetrics : Collections.emptyList(),
                        !hasMetrics,
                        0,
                        1,
                        null));
            }
        }

        if (!restored.isEmpty()) {
            _selectedTrips.setValue(restored);
            recomputeAvailableFilters(restored);
            ensureSelectedDaysLoaded(false);
        }
    }

    public void retryTrip(String id) {
        List<ComparableTrip> current = new ArrayList<>(nonNull(_selectedTrips.getValue()));
        int idx = indexOfTrip(current, id);
        if (idx < 0) return;
        ComparableTrip t = current.get(idx);
        verifiedThisSessionDays.remove(t.date);
        current.set(idx, t.withSessionProgress(0, Math.max(1, t.sessionCount)));
        _selectedTrips.setValue(current);
        enqueueSessionFetch(t.date, false);
    }

    public void refreshSelectedTrips() {
        List<ComparableTrip> current = new ArrayList<>(nonNull(_selectedTrips.getValue()));
        if (current.isEmpty()) {
            refreshPickerMonth();
            return;
        }

        SharedPreferences.Editor expEd = exposureCachePrefs.edit();
        SharedPreferences.Editor trajEd = trajMetaCachePrefs.edit();
        List<LocalDate> toFetch = new ArrayList<>();

        for (int i = 0; i < current.size(); i++) {
            ComparableTrip t = current.get(i);
            if (t.isLoadingMetrics && !silentFetchDays.contains(t.date)) continue;
            // dayMetricsCache + the prefs JSON stay as the stale fallback until new data lands
            trajectoryCacheByDay.remove(t.date);
            dayLoadedAtMs.remove(t.date);
            verifiedThisSessionDays.remove(t.date);
            expEd.remove("__loaded_ms|" + t.date);
            trajEd.remove("day|" + t.date);
            current.set(i, t.withSessionProgress(0, Math.max(1, t.sessionCount)));
            toFetch.add(t.date);
        }
        expEd.apply();
        trajEd.apply();

        if (toFetch.isEmpty()) return;
        lastLoadedCalcMs = exposureCachePrefs.getLong("__last_calc_ms", lastLoadedCalcMs);
        _selectedTrips.setValue(current);
        recomputeAvailableFilters(current);
        for (LocalDate day : toFetch) {
            enqueueSessionFetch(day, false);
        }
    }

    public void setDataset(String dataset) {
        if (dataset == null || dataset.equals(_selectedDataset.getValue())) return;
        userPickedDataset = true;
        userPickedBuffer = false;
        _selectedDataset.setValue(dataset);
        recomputeBuffersForActiveDataset(nonNull(_selectedTrips.getValue()), dataset);
    }

    public void setBuffer(String buffer) {
        if (buffer != null && !buffer.equals(_selectedBuffer.getValue())) {
            userPickedBuffer = true;
            _selectedBuffer.setValue(buffer);
        }
    }

    private void loadDatesAndInitialMonth() {
        _isPickerLoading.setValue(true);
        _pickerError.setValue(null);
        String zoneId = ZoneId.systemDefault().getId();
        datesRepository.getDatesWithTrajectory(zoneId, new RepositoryCallback<>() {
            @Override
            public void onSuccess(Map<YearMonthCompositeKey, List<Integer>> result) {
                cachedTrajectoryDates = result;
                latestRecordedDate = findLatestRecordedDate(result);
                YearMonth initialMonth = latestRecordedDate != null
                        ? YearMonth.from(latestRecordedDate)
                        : YearMonth.now();
                loadPickerMonth(initialMonth, false);
            }

            @Override
            public void onFailure(Throwable throwable) {
                _isPickerLoading.postValue(false);
                _pickerError.postValue("Could not load trajectory dates.");
            }
        });
    }

    /**
     * Loads the picker list for a month by fetching each uncached day's trajectory
     * and checking ONLY its first segment via /timeline (matching Calculated Exposures).
     */
    private void loadPickerMonth(YearMonth month, boolean forceRefresh) {
        int generation = ++pickerGeneration;
        lastLoadedCalcMs = exposureCachePrefs.getLong("__last_calc_ms", 0L);
        _pickerMonth.setValue(month);
        _isPickerLoading.setValue(true);
        _pickerError.setValue(null);

        List<LocalDate> trajectoryDays = getSortedTrajectoryDatesInMonth(month);
        if (trajectoryDays.isEmpty()) {
            _pickerTrips.setValue(new ArrayList<>());
            _isPickerLoading.setValue(false);
            return;
        }

        ZoneId zone = ZoneId.systemDefault();
        Map<LocalDate, ComparableTrip> pickerMap = new LinkedHashMap<>();
        Queue<LocalDate> toFetch = new ArrayDeque<>();

        for (LocalDate day : trajectoryDays) {
            boolean isLatestDay = day.equals(latestRecordedDate);
            if (!forceRefresh && !isLatestDay && !isDayInvalidated(day)) {
                CachedPickerDay cached = readCachedPickerDay(day);
                if (cached != null) {
                    trajectoryCacheByDay.put(day, cached.trajInfo);
                    List<MetricEntry> cachedDayMetrics = loadCachedMetricsIfAvailable(day);
                    if (cachedDayMetrics != null && !cachedDayMetrics.isEmpty()) {
                        dayMetricsCache.put(day, cachedDayMetrics);
                    }
                    pickerMap.put(day, buildPickerTrip(day, cached.trajInfo, cached.configs, cachedDayMetrics));
                    continue;
                }
            }
            toFetch.add(day);
        }

        publishPickerSnapshot(pickerMap, generation);
        if (toFetch.isEmpty()) {
            finishPickerMonthLoad(pickerMap, generation);
            return;
        }
        fetchNextPickerDay(toFetch, pickerMap, zone, generation, forceRefresh);
    }

    private void fetchNextPickerDay(
            Queue<LocalDate> toFetch,
            Map<LocalDate, ComparableTrip> pickerMap,
            ZoneId zone,
            int generation,
            boolean forceRefresh) {
        if (generation != pickerGeneration) return;
        LocalDate day = toFetch.poll();
        if (day == null) {
            finishPickerMonthLoad(pickerMap, generation);
            return;
        }

        long lb = day.atStartOfDay(zone).toInstant().toEpochMilli();
        long ub = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1;

        trajectoryRepository.getTrajectory(lb, ub, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String trajectoryJson) {
                if (generation != pickerGeneration) return;
                DayTrajectoryInfo trajInfo = parseDayTrajectory(trajectoryJson);
                trajectoryCacheByDay.put(day, trajInfo);

                if (trajInfo.firstSegStartMs <= 0 || trajInfo.firstSegEndMs <= trajInfo.firstSegStartMs) {
                    List<FirstSegmentConfig> emptyConfigs = Collections.emptyList();
                    writeCachedPickerDay(day, trajInfo, emptyConfigs);
                    pickerMap.put(day, buildPickerTrip(day, trajInfo, emptyConfigs, null));
                    publishPickerSnapshot(pickerMap, generation);
                    scheduleNextPickerDay(toFetch, pickerMap, zone, generation, forceRefresh);
                    return;
                }

                // Check ONLY the first segment to list calculation types & count
                fetchFirstSegmentConfigs(day, trajInfo, 1, new FirstSegmentCallback() {
                    @Override
                    public void onComplete(List<FirstSegmentConfig> configs, boolean cacheable) {
                        if (generation != pickerGeneration) return;
                        if (cacheable) {
                            writeCachedPickerDay(day, trajInfo, configs);
                        }
                        List<MetricEntry> cachedMetrics = forceRefresh
                                ? null
                                : loadCachedMetricsIfAvailable(day);
                        if (cachedMetrics != null && !cachedMetrics.isEmpty()) {
                            dayMetricsCache.put(day, cachedMetrics);
                        }
                        pickerMap.put(day, buildPickerTrip(day, trajInfo, configs, cachedMetrics));
                        publishPickerSnapshot(pickerMap, generation);
                        scheduleNextPickerDay(toFetch, pickerMap, zone, generation, forceRefresh);
                    }
                });
            }

            @Override
            public void onFailure(Throwable throwable) {
                if (generation != pickerGeneration) return;
                Log.w(TAG, "Failed to fetch trajectory for " + day, throwable);
                scheduleNextPickerDay(toFetch, pickerMap, zone, generation, forceRefresh);
            }
        });
    }

    private void scheduleNextPickerDay(
            Queue<LocalDate> toFetch,
            Map<LocalDate, ComparableTrip> pickerMap,
            ZoneId zone,
            int generation,
            boolean forceRefresh) {
        if (generation != pickerGeneration) return;
        if (toFetch.isEmpty()) {
            finishPickerMonthLoad(pickerMap, generation);
        } else {
            mainHandler.postDelayed(() ->
                            fetchNextPickerDay(toFetch, pickerMap, zone, generation, forceRefresh),
                    GAP_BETWEEN_DAYS_MS);
        }
    }

    private interface FirstSegmentCallback {
        void onComplete(List<FirstSegmentConfig> configs, boolean cacheable);
    }

    private void fetchFirstSegmentConfigs(
            LocalDate day,
            DayTrajectoryInfo trajInfo,
            int attempt,
            FirstSegmentCallback callback) {
        exposureInfoRepository.getTimelineResults(
                trajInfo.firstSegStartMs,
                trajInfo.firstSegEndMs,
                new RepositoryCallback<>() {
                    @Override
                    public void onSuccess(String result) {
                        List<FirstSegmentConfig> configs = parseFirstSegmentConfigs(result);
                        callback.onComplete(configs, true);
                    }

                    @Override
                    public void onFailure(Throwable throwable) {
                        if (attempt < 2) {
                            mainHandler.postDelayed(() ->
                                            fetchFirstSegmentConfigs(day, trajInfo, attempt + 1, callback),
                                    RETRY_BACKOFF_MS);
                        } else {
                            Log.w(TAG, "First-segment query failed for " + day, throwable);
                            callback.onComplete(Collections.emptyList(), false);
                        }
                    }
                });
    }

    private void publishPickerSnapshot(Map<LocalDate, ComparableTrip> pickerMap, int generation) {
        if (generation != pickerGeneration) return;
        List<ComparableTrip> list = new ArrayList<>(pickerMap.values());
        list.sort((a, b) -> b.date.compareTo(a.date));
        _pickerTrips.postValue(list);
    }

    private void finishPickerMonthLoad(Map<LocalDate, ComparableTrip> pickerMap, int generation) {
        if (generation != pickerGeneration) return;
        List<ComparableTrip> daysList = new ArrayList<>(pickerMap.values());
        daysList.sort((a, b) -> b.date.compareTo(a.date));
        _pickerTrips.postValue(daysList);
        _isPickerLoading.postValue(false);
    }

    /**
     * Ensures every currently selected date has its session-aggregated exposure metrics loaded.
     * Queries are executed sequentially, one session at a time, to keep Ontop queries small.
     */
    private void ensureSelectedDaysLoaded(boolean forceRefresh) {
        List<ComparableTrip> current = nonNull(_selectedTrips.getValue());
        for (ComparableTrip trip : current) {
            boolean invalidated = isDayInvalidated(trip.date);

            if (trip.hasLoadedMetrics() && !forceRefresh && !invalidated) {
                if (trip.date.equals(latestRecordedDate) || !verifiedThisSessionDays.contains(trip.date)) {
                    enqueueSessionFetch(trip.date, true);
                }
                continue;
            }

            if (!forceRefresh && !trip.date.equals(latestRecordedDate) && !invalidated) {
                List<MetricEntry> mem = dayMetricsCache.get(trip.date);
                if (mem == null || mem.isEmpty()) {
                    mem = loadCachedMetricsIfAvailable(trip.date);
                    if (mem != null && !mem.isEmpty()) {
                        dayMetricsCache.put(trip.date, mem);
                    }
                }
                if (mem != null && !mem.isEmpty()) {
                    applyLoadedMetricsToLists(trip.date, mem, trip.sessionCount, null);
                    if (!verifiedThisSessionDays.contains(trip.date)) {
                        enqueueSessionFetch(trip.date, true);
                    }
                    continue;
                }
            }

            verifiedThisSessionDays.remove(trip.date);
            enqueueSessionFetch(trip.date, false);
        }
    }

    private void enqueueSessionFetch(LocalDate day, boolean silent) {
        synchronized (sessionDayQueue) {
            if (!silent) {
                silentFetchDays.remove(day);
            } else if (!activeOrQueuedSessionDays.contains(day)) {
                silentFetchDays.add(day);
            }
            if (!activeOrQueuedSessionDays.contains(day)) {
                activeOrQueuedSessionDays.add(day);
                sessionDayQueue.add(day);
            }
            if (!sessionWorkerRunning) {
                sessionWorkerRunning = true;
                processNextSessionDay();
            }
        }
    }

    private void processNextSessionDay() {
        LocalDate day;
        synchronized (sessionDayQueue) {
            day = sessionDayQueue.poll();
            if (day == null) {
                sessionWorkerRunning = false;
                return;
            }
        }

        // Skip if user unselected the date before it started
        if (!isDaySelected(day)) {
            finishSessionDay(day);
            return;
        }

        boolean silent = silentFetchDays.contains(day);
        boolean isLatest = day.equals(latestRecordedDate);
        DayTrajectoryInfo trajInfo = (silent || isLatest) ? null : trajectoryCacheByDay.get(day);
        if (trajInfo == null) {
            ZoneId zone = ZoneId.systemDefault();
            long lb = day.atStartOfDay(zone).toInstant().toEpochMilli();
            long ub = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1;
            trajectoryRepository.getTrajectory(lb, ub, new RepositoryCallback<>() {
                @Override
                public void onSuccess(String result) {
                    DayTrajectoryInfo parsed = parseDayTrajectory(result);
                    trajectoryCacheByDay.put(day, parsed);
                    startSessionsForDay(day, parsed);
                }

                @Override
                public void onFailure(Throwable throwable) {
                    if (!silentFetchDays.contains(day)) {
                        applyLoadedMetricsToLists(day, Collections.emptyList(), 0,
                                "Could not load trajectory sessions");
                    }
                    finishSessionDay(day);
                }
            });
        } else {
            startSessionsForDay(day, trajInfo);
        }
    }

    private void startSessionsForDay(LocalDate day, DayTrajectoryInfo trajInfo) {
        List<SessionWindow> querySessions = buildQueryableSessions(trajInfo.sessions);
        if (querySessions.isEmpty()) {
            if (!silentFetchDays.contains(day)) {
                applyLoadedMetricsToLists(day, Collections.emptyList(), 0,
                        "No trip sessions found on this day");
            }
            finishSessionDay(day);
            return;
        }

        List<JSONObject> mergedTripGroups = new ArrayList<>();
        Set<String> seenGroupKeys = new HashSet<>();
        fetchSessionAtIndex(day, querySessions, 0, mergedTripGroups, seenGroupKeys, 0);
    }

    private void fetchSessionAtIndex(
            LocalDate day,
            List<SessionWindow> sessions,
            int index,
            List<JSONObject> mergedTripGroups,
            Set<String> seenGroupKeys,
            int failedSessions) {
        if (!isDaySelected(day)) {
            finishSessionDay(day);
            return;
        }

        if (index >= sessions.size()) {
            finalizeDaySessions(day, sessions.size(), mergedTripGroups, failedSessions);
            finishSessionDay(day);
            return;
        }

        if (!silentFetchDays.contains(day)) {
            updateSessionProgressInSelected(day, index, sessions.size());
        }

        SessionWindow session = sessions.get(index);
        fetchSingleSessionWithRetry(session, 1, new RepositoryCallback<String>() {
            @Override
            public void onSuccess(String json) {
                collectTripGroupsFromTimelineJson(json, mergedTripGroups, seenGroupKeys);
                mainHandler.postDelayed(() ->
                                fetchSessionAtIndex(day, sessions, index + 1, mergedTripGroups,
                                        seenGroupKeys, failedSessions),
                        GAP_BETWEEN_SESSIONS_MS);
            }

            @Override
            public void onFailure(Throwable throwable) {
                Log.w(TAG, "Session query failed for " + day + " session " + session.sessionId, throwable);
                mainHandler.postDelayed(() ->
                                fetchSessionAtIndex(day, sessions, index + 1, mergedTripGroups,
                                        seenGroupKeys, failedSessions + 1),
                        GAP_BETWEEN_SESSIONS_MS);
            }
        });
    }

    private void fetchSingleSessionWithRetry(
            SessionWindow session,
            int attempt,
            RepositoryCallback<String> callback) {
        exposureInfoRepository.getTimelineResults(
                session.startMs,
                session.endMs,
                new RepositoryCallback<>() {
                    @Override
                    public void onSuccess(String result) {
                        callback.onSuccess(result);
                    }

                    @Override
                    public void onFailure(Throwable throwable) {
                        if (attempt < 2) {
                            mainHandler.postDelayed(() ->
                                            fetchSingleSessionWithRetry(session, attempt + 1, callback),
                                    RETRY_BACKOFF_MS);
                        } else {
                            callback.onFailure(throwable);
                        }
                    }
                });
    }

    private void finalizeDaySessions(
            LocalDate day,
            int totalSessions,
            List<JSONObject> mergedTripGroups,
            int failedSessions) {
        boolean silent = silentFetchDays.contains(day);
        List<MetricEntry> oldMetrics = dayMetricsCache.get(day);
        if (oldMetrics == null || oldMetrics.isEmpty()) {
            oldMetrics = findMetricsInSelected(day);
        }
        boolean haveOld = oldMetrics != null && !oldMetrics.isEmpty();

        if (failedSessions == totalSessions && mergedTripGroups.isEmpty()) {
            if (!silent) {
                // Keep the old numbers (no error) if we have any; otherwise show the retry error
                applyLoadedMetricsToLists(day, haveOld ? oldMetrics : Collections.emptyList(),
                        totalSessions, haveOld ? null : "Could not load sessions · tap Retry");
            }
            return;
        }
        if (failedSessions > 0 && haveOld) {
            // A partial result would show smaller totals than the old complete ones
            if (!silent) {
                applyLoadedMetricsToLists(day, oldMetrics, totalSessions, null);
            }
            return;
        }

        JSONArray arr = new JSONArray();
        for (JSONObject g : mergedTripGroups) {
            arr.put(g);
        }
        String mergedJson = arr.toString();
        List<MetricEntry> aggregated = parseAggregatedMetricsFromTimelineJson(mergedJson);

        if (aggregated.isEmpty()) {
            // Nothing new (e.g. current day still being processed): keep what we had
            if (!silent) {
                applyLoadedMetricsToLists(day, haveOld ? oldMetrics : Collections.emptyList(),
                        totalSessions, null);
            }
            return;
        }

        List<MetricEntry> previousMetrics = dayMetricsCache.get(day);
        if (previousMetrics == null) {
            previousMetrics = findMetricsInSelected(day);
        }

        long loadedNow = System.currentTimeMillis();
        if (failedSessions == 0 && !aggregated.isEmpty()) {
            exposureCachePrefs.edit()
                    .putString(day.toString(), mergedJson)
                    .putLong("__loaded_ms|" + day, loadedNow)
                    .apply();
            verifiedThisSessionDays.add(day);
        }
        if (!aggregated.isEmpty()) {
            dayMetricsCache.put(day, aggregated);
            dayLoadedAtMs.put(day, loadedNow);
        }

        if (silent && !metricsDiffer(previousMetrics, aggregated)) {
            return;
        }

        String partialNote = failedSessions > 0
                ? String.format(Locale.getDefault(), "Loaded %d/%d sessions",
                totalSessions - failedSessions, totalSessions)
                : null;
        applyLoadedMetricsToLists(day, aggregated, totalSessions, partialNote);
    }

    private void finishSessionDay(LocalDate day) {
        synchronized (sessionDayQueue) {
            activeOrQueuedSessionDays.remove(day);
            silentFetchDays.remove(day);
        }
        mainHandler.postDelayed(this::processNextSessionDay, GAP_BETWEEN_SESSIONS_MS);
    }

    @Nullable
    private List<MetricEntry> findMetricsInSelected(LocalDate day) {
        String id = day.toString();
        for (ComparableTrip t : nonNull(_selectedTrips.getValue())) {
            if (t.id.equals(id) && !t.metrics.isEmpty()) {
                return t.metrics;
            }
        }
        return null;
    }

    private static boolean metricsDiffer(
            @Nullable List<MetricEntry> prev,
            @Nullable List<MetricEntry> next) {
        if (prev == null || prev.isEmpty()) return next != null && !next.isEmpty();
        if (next == null || prev.size() != next.size()) return true;

        Map<String, MetricEntry> prevMap = new HashMap<>(prev.size());
        for (MetricEntry m : prev) {
            prevMap.put(m.dataset + "|" + m.calcType + "|" + m.buffer, m);
        }
        for (MetricEntry m : next) {
            MetricEntry old = prevMap.get(m.dataset + "|" + m.calcType + "|" + m.buffer);
            if (old == null) return true;
            if (!strEquals(old.displayValue, m.displayValue)) return true;
            if (!strEquals(old.unit, m.unit)) return true;
            if (old.numericValue == null && m.numericValue != null) return true;
            if (old.numericValue != null && m.numericValue == null) return true;
            if (old.numericValue != null
                    && Math.abs(old.numericValue - m.numericValue) > 1e-6) {
                return true;
            }
        }
        return false;
    }

    private static boolean strEquals(@Nullable String a, @Nullable String b) {
        return a == null ? b == null : a.equals(b);
    }

    private boolean isDaySelected(LocalDate day) {
        String id = day.toString();
        for (ComparableTrip t : nonNull(_selectedTrips.getValue())) {
            if (t.id.equals(id)) return true;
        }
        return false;
    }

    private void updateSessionProgressInSelected(LocalDate day, int loaded, int total) {
        List<ComparableTrip> current = _selectedTrips.getValue();
        if (current == null || current.isEmpty()) return;
        String id = day.toString();
        boolean changed = false;
        List<ComparableTrip> updated = new ArrayList<>(current.size());
        for (ComparableTrip item : current) {
            if (item.id.equals(id)) {
                updated.add(item.withSessionProgress(loaded, total));
                changed = true;
            } else {
                updated.add(item);
            }
        }
        if (changed) {
            _selectedTrips.postValue(updated);
        }
    }

    private void applyLoadedMetricsToLists(
            LocalDate day,
            List<MetricEntry> metrics,
            int totalSessions,
            @Nullable String error) {
        String id = day.toString();

        List<ComparableTrip> picker = _pickerTrips.getValue();
        if (picker != null && !picker.isEmpty()) {
            boolean changed = false;
            List<ComparableTrip> nextPicker = new ArrayList<>(picker.size());
            for (ComparableTrip item : picker) {
                if (item.id.equals(id)) {
                    boolean keepOld = metrics.isEmpty() && !item.metrics.isEmpty();
                    nextPicker.add(item.withLoadedMetrics(keepOld ? item.metrics : metrics,
                            totalSessions, keepOld ? null : error));
                    changed = true;
                } else {
                    nextPicker.add(item);
                }
            }
            if (changed) {
                _pickerTrips.postValue(nextPicker);
            }
        }

        List<ComparableTrip> selected = _selectedTrips.getValue();
        if (selected != null && !selected.isEmpty()) {
            boolean changed = false;
            List<ComparableTrip> nextSelected = new ArrayList<>(selected.size());
            for (ComparableTrip item : selected) {
                if (item.id.equals(id)) {
                    boolean keepOld = metrics.isEmpty() && !item.metrics.isEmpty();
                    nextSelected.add(item.withLoadedMetrics(keepOld ? item.metrics : metrics,
                            totalSessions, keepOld ? null : error));
                    changed = true;
                } else {
                    nextSelected.add(item);
                }
            }
            if (changed) {
                _selectedTrips.postValue(nextSelected);
                recomputeAvailableFilters(nextSelected);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Parsing & Aggregation Helpers
    // -------------------------------------------------------------------------

    private ComparableTrip buildPickerTrip(
            LocalDate day,
            DayTrajectoryInfo trajInfo,
            List<FirstSegmentConfig> configs,
            @Nullable List<MetricEntry> cachedMetrics) {
        DateTimeFormatter titleFmt = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.getDefault());
        DateTimeFormatter shortFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault());
        return new ComparableTrip(
                day.toString(),
                day,
                trajInfo.meta.tripCount,
                trajInfo.meta.sessionCount,
                day.format(titleFmt),
                day.format(shortFmt),
                formatDurationMs(trajInfo.meta.durationMs),
                formatDistance(trajInfo.meta.distanceMeters),
                trajInfo.meta.modeLabel,
                configs,
                cachedMetrics != null ? cachedMetrics : Collections.emptyList(),
                false,
                trajInfo.meta.sessionCount,
                trajInfo.meta.sessionCount,
                null);
    }

    private DayTrajectoryInfo parseDayTrajectory(@Nullable String trajectoryJson) {
        if (trajectoryJson == null || trajectoryJson.isBlank()) {
            return new DayTrajectoryInfo(new DayMeta(0L, 0, "", 0, 0), 0L, 0L, Collections.emptyList());
        }
        try {
            JSONObject root = new JSONObject(trajectoryJson);
            JSONArray features = root.optJSONArray("features");
            if (features == null || features.length() == 0) {
                return new DayTrajectoryInfo(new DayMeta(0L, 0, "", 0, 0), 0L, 0L, Collections.emptyList());
            }

            Map<String, long[]> sessionBounds = new LinkedHashMap<>();
            Map<String, Boolean> sessionHasTrip = new HashMap<>();
            Map<Integer, long[]> tripBounds = new HashMap<>();
            Set<Integer> distinctTrips = new HashSet<>();
            int totalDistanceMeters = 0;
            Map<String, Long> modeDurations = new HashMap<>();

            long firstTripSegStart = 0L;
            long firstTripSegEnd = 0L;
            long firstNonStillStart = 0L;
            long firstNonStillEnd = 0L;
            long firstAnyStart = 0L;
            long firstAnyEnd = 0L;

            for (int i = 0; i < features.length(); i++) {
                JSONObject feature = features.optJSONObject(i);
                if (feature == null) continue;
                JSONObject props = feature.optJSONObject("properties");
                if (props == null) continue;

                long start = parseTimestampMs(props.opt("start_time"));
                long end = parseTimestampMs(props.opt("end_time"));
                int tripIdx = props.optInt("trip", -1);
                int dist = Math.max(0, props.optInt("distance_traveled", 0));
                String activity = props.optString("activity_type", "");
                String sessionId = props.optString("session_id", "");
                if (sessionId.isEmpty()) {
                    sessionId = tripIdx > 0 ? "trip_" + tripIdx : "session_default";
                }

                boolean isValidWindow = start > 0 && end > start;
                boolean isStill = "still".equalsIgnoreCase(activity);
                boolean isTripSegment = tripIdx > 0 && !isStill;

                if (isValidWindow) {
                    if (firstAnyStart == 0L || start < firstAnyStart) {
                        firstAnyStart = start;
                        firstAnyEnd = end;
                    }
                    if (!isStill && (firstNonStillStart == 0L || start < firstNonStillStart)) {
                        firstNonStillStart = start;
                        firstNonStillEnd = end;
                    }
                    if (isTripSegment && (firstTripSegStart == 0L || start < firstTripSegStart)) {
                        firstTripSegStart = start;
                        firstTripSegEnd = end;
                    }

                    long[] sBounds = sessionBounds.get(sessionId);
                    if (sBounds == null) {
                        sessionBounds.put(sessionId, new long[]{start, end});
                    } else {
                        sBounds[0] = Math.min(sBounds[0], start);
                        sBounds[1] = Math.max(sBounds[1], end);
                    }
                    boolean prevTrip = Boolean.TRUE.equals(sessionHasTrip.get(sessionId));
                    sessionHasTrip.put(sessionId, prevTrip || isTripSegment);
                }

                if (tripIdx > 0) {
                    distinctTrips.add(tripIdx);
                    if (isValidWindow) {
                        long[] bounds = tripBounds.get(tripIdx);
                        if (bounds == null) {
                            tripBounds.put(tripIdx, new long[]{start, end});
                        } else {
                            bounds[0] = Math.min(bounds[0], start);
                            bounds[1] = Math.max(bounds[1], end);
                        }
                    }
                    if (!isStill) {
                        totalDistanceMeters += dist;
                    }
                    if (isValidWindow && !activity.isEmpty() && !isStill && !"unknown".equalsIgnoreCase(activity)) {
                        long segMs = Math.max(1L, end - start);
                        modeDurations.put(activity, modeDurations.getOrDefault(activity, 0L) + segMs);
                    }
                }
            }

            List<SessionWindow> sessions = new ArrayList<>();
            for (Map.Entry<String, long[]> e : sessionBounds.entrySet()) {
                long[] b = e.getValue();
                boolean hasTrip = Boolean.TRUE.equals(sessionHasTrip.get(e.getKey()));
                sessions.add(new SessionWindow(e.getKey(), b[0], b[1], hasTrip));
            }
            sessions.sort(Comparator.comparingLong(s -> s.startMs));

            long totalDurationMs = 0L;
            if (!tripBounds.isEmpty()) {
                for (long[] bounds : tripBounds.values()) {
                    totalDurationMs += Math.max(0L, bounds[1] - bounds[0]);
                }
            } else {
                for (SessionWindow sw : sessions) {
                    if (sw.hasTrip) totalDurationMs += Math.max(0L, sw.endMs - sw.startMs);
                }
            }

            long chosenFirstStart = firstTripSegStart > 0 ? firstTripSegStart
                    : (firstNonStillStart > 0 ? firstNonStillStart : firstAnyStart);
            long chosenFirstEnd = firstTripSegStart > 0 ? firstTripSegEnd
                    : (firstNonStillStart > 0 ? firstNonStillEnd : firstAnyEnd);

            List<SessionWindow> tripSessions = buildQueryableSessions(sessions);
            DayMeta meta = new DayMeta(
                    totalDurationMs,
                    totalDistanceMeters,
                    pickDominantMode(modeDurations),
                    distinctTrips.size(),
                    tripSessions.size());

            return new DayTrajectoryInfo(meta, chosenFirstStart, chosenFirstEnd, sessions);
        } catch (JSONException e) {
            Log.w(TAG, "Failed to parse trajectory JSON", e);
            return new DayTrajectoryInfo(new DayMeta(0L, 0, "", 0, 0), 0L, 0L, Collections.emptyList());
        }
    }

    /**
     * Length of the time windows the day's exposure was calculated over, with overlaps counted once.
     * GPS gaps inside a window are included. 0 if the day's sessions are not loaded.
     */
    public long getCalculatedMs(LocalDate day) {
        DayTrajectoryInfo info = trajectoryCacheByDay.get(day);
        if (info == null) return 0L;
        List<SessionWindow> windows = new ArrayList<>(buildQueryableSessions(info.sessions));
        windows.sort(Comparator.comparingLong(w -> w.startMs));
        long total = 0L;
        long countedUntil = 0L;
        for (SessionWindow w : windows) {
            total += Math.max(0L, w.endMs - Math.max(w.startMs, countedUntil));
            countedUntil = Math.max(countedUntil, w.endMs);
        }
        return total;
    }

    private List<SessionWindow> buildQueryableSessions(List<SessionWindow> allSessions) {
        List<SessionWindow> tripOnly = new ArrayList<>();
        for (SessionWindow sw : allSessions) {
            if (sw.endMs > sw.startMs && sw.hasTrip) {
                tripOnly.add(sw);
            }
        }
        if (!tripOnly.isEmpty()) {
            return tripOnly;
        }
        List<SessionWindow> valid = new ArrayList<>();
        for (SessionWindow sw : allSessions) {
            if (sw.endMs > sw.startMs) {
                valid.add(sw);
            }
        }
        return valid;
    }

    private List<FirstSegmentConfig> parseFirstSegmentConfigs(@Nullable String json) {
        if (json == null || json.isBlank()) return Collections.emptyList();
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

                    List<Leaf> leaves = new ArrayList<>();
                    collectLeaves(root, new ArrayList<>(), leaves);
                    for (Leaf leaf : leaves) {
                        int distanceIdx = -1;
                        for (int k = 0; k < leaf.path.size(); k++) {
                            String part = leaf.path.get(k);
                            if ("-".equals(part) || STRICT_DISTANCE_KEY.matcher(part).matches()) {
                                distanceIdx = k;
                                break;
                            }
                        }
                        String calcType;
                        String buffer;
                        if (distanceIdx < 0) {
                            calcType = String.join(" · ", leaf.path);
                            buffer = "Direct";
                        } else {
                            calcType = String.join(" · ", leaf.path.subList(0, distanceIdx));
                            String rawBuf = leaf.path.get(distanceIdx).trim();
                            buffer = "-".equals(rawBuf) ? "Direct" : rawBuf;
                        }
                        if (calcType.isEmpty()) calcType = dataset;
                        String configKey = dataset + "|" + calcType;
                        buffersByConfig.computeIfAbsent(configKey, x -> new LinkedHashSet<>()).add(buffer);
                    }
                }
            }
        } catch (JSONException e) {
            Log.w(TAG, "Could not parse first-segment configs", e);
            return Collections.emptyList();
        }

        List<FirstSegmentConfig> out = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : buffersByConfig.entrySet()) {
            String[] parts = entry.getKey().split("\\|", 2);
            String dataset = parts[0];
            String calcType = parts.length > 1 ? parts[1] : dataset;
            List<String> sortedBufs = new ArrayList<>(entry.getValue());
            sortedBufs.sort(CompareTripsViewModel::compareDistanceKeys);
            out.add(new FirstSegmentConfig(dataset, calcType, String.join(", ", sortedBufs)));
        }
        return out;
    }

    private void collectTripGroupsFromTimelineJson(
            @Nullable String json,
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
                    continue; // skip stays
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

    private List<MetricEntry> parseAggregatedMetricsFromTimelineJson(@Nullable String json) {
        if (json == null || json.isBlank()) return Collections.emptyList();
        Map<String, MetricAccumulator> accumulators = new LinkedHashMap<>();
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
                List<MetricEntry> groupMetrics = parseGroupMetrics(results);
                for (MetricEntry entry : groupMetrics) {
                    String accKey = entry.dataset + "|" + entry.calcType + "|" + entry.buffer;
                    MetricAccumulator acc = accumulators.get(accKey);
                    if (acc == null) {
                        acc = new MetricAccumulator(
                                entry.dataset, entry.calcType, entry.buffer, entry.isAverage);
                        accumulators.put(accKey, acc);
                    }
                    acc.add(entry);
                }
            }
        } catch (JSONException ignored) {
        }

        List<MetricEntry> out = new ArrayList<>(accumulators.size());
        for (MetricAccumulator acc : accumulators.values()) {
            out.add(acc.build());
        }
        return out;
    }

    @Nullable
    private List<MetricEntry> loadCachedMetricsIfAvailable(LocalDate day) {
        String cachedJson = exposureCachePrefs.getString(day.toString(), null);
        if (cachedJson == null || cachedJson.isBlank()) return null;
        List<MetricEntry> parsed = parseAggregatedMetricsFromTimelineJson(cachedJson);
        return parsed.isEmpty() ? null : parsed;
    }

    // -------------------------------------------------------------------------
    // Picker SharedPreferences Cache (stored under "day|<YYYY-MM-DD>")
    // -------------------------------------------------------------------------

    private static final class CachedPickerDay {
        final DayTrajectoryInfo trajInfo;
        final List<FirstSegmentConfig> configs;

        CachedPickerDay(DayTrajectoryInfo trajInfo, List<FirstSegmentConfig> configs) {
            this.trajInfo = trajInfo;
            this.configs = configs;
        }
    }

    private void writeCachedPickerDay(
            LocalDate day,
            DayTrajectoryInfo trajInfo,
            List<FirstSegmentConfig> configs) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("v", CACHE_SCHEMA_VERSION);
            obj.put("firstSegChecked", true);
            obj.put("dur", trajInfo.meta.durationMs);
            obj.put("dist", trajInfo.meta.distanceMeters);
            obj.put("mode", trajInfo.meta.modeLabel);
            obj.put("tripCount", trajInfo.meta.tripCount);
            obj.put("sessionCount", trajInfo.meta.sessionCount);
            obj.put("firstStart", trajInfo.firstSegStartMs);
            obj.put("firstEnd", trajInfo.firstSegEndMs);

            JSONArray sessArr = new JSONArray();
            for (SessionWindow sw : trajInfo.sessions) {
                JSONObject sObj = new JSONObject();
                sObj.put("id", sw.sessionId);
                sObj.put("start", sw.startMs);
                sObj.put("end", sw.endMs);
                sObj.put("hasTrip", sw.hasTrip);
                sessArr.put(sObj);
            }
            obj.put("sessions", sessArr);

            JSONArray cfgArr = new JSONArray();
            for (FirstSegmentConfig cfg : configs) {
                JSONObject cObj = new JSONObject();
                cObj.put("dataset", cfg.dataset);
                cObj.put("calcType", cfg.calcType);
                cObj.put("buffers", cfg.buffers);
                cfgArr.put(cObj);
            }
            obj.put("configs", cfgArr);

            trajMetaCachePrefs.edit().putString("day|" + day, obj.toString()).apply();
        } catch (JSONException e) {
            Log.w(TAG, "Failed to write picker cache for " + day, e);
        }
    }

    @Nullable
    private CachedPickerDay readCachedPickerDay(LocalDate day) {
        String raw = trajMetaCachePrefs.getString("day|" + day, null);
        if (raw == null || raw.isBlank()) return null;
        try {
            JSONObject obj = new JSONObject(raw);
            if (obj.optInt("v", 1) != CACHE_SCHEMA_VERSION || !obj.optBoolean("firstSegChecked", false)) {
                return null;
            }
            DayMeta meta = new DayMeta(
                    obj.optLong("dur", 0L),
                    obj.optInt("dist", 0),
                    obj.optString("mode", ""),
                    obj.optInt("tripCount", 0),
                    obj.optInt("sessionCount", 0));

            List<SessionWindow> sessions = new ArrayList<>();
            JSONArray sessArr = obj.optJSONArray("sessions");
            if (sessArr != null) {
                for (int i = 0; i < sessArr.length(); i++) {
                    JSONObject sObj = sessArr.optJSONObject(i);
                    if (sObj == null) continue;
                    sessions.add(new SessionWindow(
                            sObj.optString("id", ""),
                            sObj.optLong("start", 0L),
                            sObj.optLong("end", 0L),
                            sObj.optBoolean("hasTrip", false)));
                }
            }

            List<FirstSegmentConfig> configs = new ArrayList<>();
            JSONArray cfgArr = obj.optJSONArray("configs");
            if (cfgArr != null) {
                for (int i = 0; i < cfgArr.length(); i++) {
                    JSONObject cObj = cfgArr.optJSONObject(i);
                    if (cObj == null) continue;
                    configs.add(new FirstSegmentConfig(
                            cObj.optString("dataset", ""),
                            cObj.optString("calcType", ""),
                            cObj.optString("buffers", "")));
                }
            }

            DayTrajectoryInfo trajInfo = new DayTrajectoryInfo(
                    meta,
                    obj.optLong("firstStart", 0L),
                    obj.optLong("firstEnd", 0L),
                    sessions);
            return new CachedPickerDay(trajInfo, configs);
        } catch (Exception e) {
            return null;
        }
    }

    private static String pickDominantMode(Map<String, Long> durations) {
        if (durations.isEmpty()) return "";
        String bestKey = null;
        long bestVal = -1L;
        for (Map.Entry<String, Long> e : durations.entrySet()) {
            if (e.getValue() > bestVal) {
                bestVal = e.getValue();
                bestKey = e.getKey();
            }
        }
        if (bestKey == null) return "";
        switch (bestKey.toLowerCase(Locale.ROOT)) {
            case "walking":
            case "walk":
                return "Walk";
            case "bike":
            case "bicycle":
            case "on_bicycle":
                return "Bike";
            case "vehicle":
            case "in_vehicle":
                return "Vehicle";
            default:
                return Character.toUpperCase(bestKey.charAt(0)) + bestKey.substring(1);
        }
    }

    private void recomputeAvailableFilters(List<ComparableTrip> days) {
        Set<String> datasetSet = new LinkedHashSet<>();
        for (ComparableTrip day : days) {
            if (day.metrics.isEmpty()) continue;
            for (MetricEntry m : day.metrics) {
                datasetSet.add(m.dataset);
            }
        }
        List<String> dsList = new ArrayList<>(datasetSet);
        _datasets.postValue(dsList);

        String activeDataset = _selectedDataset.getValue();
        if (!userPickedDataset || activeDataset == null || !dsList.contains(activeDataset)) {
            activeDataset = pickBestDefaultDataset(days, dsList);
            _selectedDataset.postValue(activeDataset);
        }
        recomputeBuffersForActiveDataset(days, activeDataset);
    }

    private void recomputeBuffersForActiveDataset(List<ComparableTrip> days, @Nullable String activeDataset) {
        if (activeDataset == null) {
            _buffers.postValue(Collections.emptyList());
            _selectedBuffer.postValue(null);
            return;
        }
        Set<String> bufferSet = new LinkedHashSet<>();
        for (ComparableTrip day : days) {
            if (day.metrics.isEmpty()) continue;
            for (MetricEntry m : day.metrics) {
                if (m.dataset.equals(activeDataset)) {
                    bufferSet.add(m.buffer);
                }
            }
        }
        List<String> bufferList = new ArrayList<>(bufferSet);
        bufferList.sort(CompareTripsViewModel::compareDistanceKeys);
        _buffers.postValue(bufferList);

        String activeBuffer = _selectedBuffer.getValue();
        if (!userPickedBuffer || activeBuffer == null || !bufferList.contains(activeBuffer)) {
            _selectedBuffer.postValue(pickBestDefaultBuffer(days, activeDataset, bufferList));
        }
    }

    @Nullable
    private static String pickBestDefaultDataset(List<ComparableTrip> days, List<String> dsList) {
        if (dsList.isEmpty()) return null;
        String bestDs = dsList.get(0);
        int bestHasNonGeom = -1;
        int bestTrips = -1;
        int bestNonGeomTrips = -1;

        for (String ds : dsList) {
            int tripsWithValid = 0;
            int tripsWithNonGeom = 0;
            for (ComparableTrip day : days) {
                if (day.metrics.isEmpty()) continue;
                boolean hasValid = false;
                boolean hasNonGeom = false;
                for (MetricEntry m : day.metrics) {
                    if (!m.dataset.equals(ds) || m.numericValue == null) continue;
                    hasValid = true;
                    if (!isGeometryOnlyCalcType(m.calcType)) {
                        hasNonGeom = true;
                    }
                }
                if (hasValid) tripsWithValid++;
                if (hasNonGeom) tripsWithNonGeom++;
            }
            int nonGeomFlag = tripsWithNonGeom > 0 ? 1 : 0;
            if (nonGeomFlag > bestHasNonGeom
                    || (nonGeomFlag == bestHasNonGeom && tripsWithValid > bestTrips)
                    || (nonGeomFlag == bestHasNonGeom && tripsWithValid == bestTrips && tripsWithNonGeom > bestNonGeomTrips)) {
                bestDs = ds;
                bestHasNonGeom = nonGeomFlag;
                bestTrips = tripsWithValid;
                bestNonGeomTrips = tripsWithNonGeom;
            }
        }
        return bestDs;
    }

    @Nullable
    private static String pickBestDefaultBuffer(List<ComparableTrip> days,
                                                String activeDataset,
                                                List<String> bufferList) {
        if (bufferList.isEmpty()) return null;
        String bestBuf = bufferList.get(0);
        int bestHasNonGeom = -1;
        int bestTrips = -1;
        int bestNonGeomTrips = -1;
        int bestDistinctNonGeom = -1;

        for (String buf : bufferList) {
            int tripsWithValid = 0;
            int tripsWithNonGeom = 0;
            Set<String> distinctNonGeom = new HashSet<>();
            for (ComparableTrip day : days) {
                if (day.metrics.isEmpty()) continue;
                boolean hasValid = false;
                boolean hasNonGeom = false;
                for (MetricEntry m : day.metrics) {
                    if (!m.dataset.equals(activeDataset) || !m.buffer.equals(buf) || m.numericValue == null) {
                        continue;
                    }
                    hasValid = true;
                    if (!isGeometryOnlyCalcType(m.calcType)) {
                        hasNonGeom = true;
                        distinctNonGeom.add(m.calcType);
                    }
                }
                if (hasValid) tripsWithValid++;
                if (hasNonGeom) tripsWithNonGeom++;
            }
            int nonGeomFlag = tripsWithNonGeom > 0 ? 1 : 0;
            if (nonGeomFlag > bestHasNonGeom
                    || (nonGeomFlag == bestHasNonGeom && tripsWithValid > bestTrips)
                    || (nonGeomFlag == bestHasNonGeom && tripsWithValid == bestTrips && tripsWithNonGeom > bestNonGeomTrips)
                    || (nonGeomFlag == bestHasNonGeom && tripsWithValid == bestTrips
                    && tripsWithNonGeom == bestNonGeomTrips && distinctNonGeom.size() > bestDistinctNonGeom)) {
                bestBuf = buf;
                bestHasNonGeom = nonGeomFlag;
                bestTrips = tripsWithValid;
                bestNonGeomTrips = tripsWithNonGeom;
                bestDistinctNonGeom = distinctNonGeom.size();
            }
        }
        return bestBuf;
    }

    private static boolean isGeometryOnlyCalcType(@Nullable String calcType) {
        if (calcType == null) return false;
        String norm = calcType.toLowerCase(Locale.ROOT).replaceAll("[\\s_]+", "");
        return "trajectoryarea".equals(norm) || "trajectoryrasterarea".equals(norm);
    }

    private List<MetricEntry> parseGroupMetrics(JSONObject results) {
        List<MetricEntry> out = new ArrayList<>();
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
                Double numeric = parseFlexibleNumber(cleaned);

                out.add(new MetricEntry(
                        dataset, calcType, buffer, numeric, cleaned, unit, isAverageCalcType(calcType)));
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

    private List<LocalDate> getSortedTrajectoryDatesInMonth(YearMonth month) {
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

    private static boolean isAverageCalcType(String calcType) {
        String lower = calcType.toLowerCase(Locale.ROOT);
        return lower.contains("average")
                || lower.contains("avg")
                || lower.contains("mean")
                || lower.contains("ndvi")
                || lower.contains("gvi")
                || lower.contains("utci")
                || lower.contains("index")
                || lower.contains("rate");
    }

    private static String formatAggregatedNumber(double value) {
        if (Math.abs(value - Math.rint(value)) < 1e-6) {
            return String.format(Locale.getDefault(), "%d", Math.round(value));
        }
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.getDefault());
        String pattern = Math.abs(value) < 10.0 ? "0.###" : "#,##0.##";
        return new DecimalFormat(pattern, symbols).format(value);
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

    private static String formatDurationMs(long durationMs) {
        if (durationMs <= 0) return "";
        long mins = Math.max(1L, Math.round(durationMs / 60000.0));
        if (mins < 60) return mins + " min";
        long hrs = mins / 60;
        long rem = mins % 60;
        return rem == 0 ? hrs + "h" : hrs + "h " + rem + "m";
    }

    private static String formatDistance(int meters) {
        if (meters <= 0) return "";
        if (meters >= 1000) {
            return String.format(Locale.getDefault(), "%.1f km", meters / 1000.0);
        }
        return meters + " m";
    }

    private static int indexOfTrip(List<ComparableTrip> list, String id) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    private static <T> List<T> nonNull(@Nullable List<T> list) {
        return list == null ? Collections.emptyList() : list;
    }

    private static double distanceInMetres(String key) {
        Matcher m = DISTANCE_VALUE.matcher(key);
        if (!m.find()) return Double.MAX_VALUE;
        double value = Double.parseDouble(m.group(1));
        String unit = m.group(2);
        return (unit != null && unit.equalsIgnoreCase("km")) ? value * 1000.0 : value;
    }

    public static int compareDistanceKeys(String a, String b) {
        int cmp = Double.compare(distanceInMetres(a), distanceInMetres(b));
        return cmp != 0 ? cmp : a.compareToIgnoreCase(b);
    }
}