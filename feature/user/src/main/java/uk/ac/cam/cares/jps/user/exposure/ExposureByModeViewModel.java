package uk.ac.cam.cares.jps.user.exposure;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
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
public class ExposureByModeViewModel extends ViewModel {

    private static final String TAG = "ExposureByModeVM";
    private static final String PREFS_MODE_SETTINGS = "mode_breakdown_prefs";
    private static final String PREFS_MODE_CACHE = "mode_breakdown_cache";
    private static final String KEY_RANGE = "selected_range";
    private static final String KEY_DATASET = "selected_dataset";
    private static final String KEY_METRIC_KEY = "selected_metric_key";
    private static final String KEY_MODE_FILTER = "selected_mode_filter";

    private static final long OVERLAP_TOLERANCE_MS = 30_000L;
    private static final Pattern STRICT_DISTANCE_KEY =
            Pattern.compile("^\\s*\\d+(?:\\.\\d+)?\\s*(?:km|m)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern UNIT_BRACKET = Pattern.compile("\\s*\\[(.*?)]\\s*$");
    private static final Pattern FIRST_NUMBER =
            Pattern.compile("[-+]?\\d+(?:,\\d{3})*(?:\\.\\d+)?(?:[eE][-+]?\\d+)?");
    private static final DateTimeFormatter DATE_TITLE_FMT =
            DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.getDefault());
    private static final DateTimeFormatter DATE_SHORT_FMT =
            DateTimeFormatter.ofPattern("d MMM", Locale.getDefault());
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault());

    public enum RangeScope {
        DAY(1, "Day"),
        SEVEN_DAYS(7, "7 Days"),
        THIRTY_DAYS(30, "30 Days");

        public final int days;
        public final String label;

        RangeScope(int days, String label) {
            this.days = days;
            this.label = label;
        }
    }

    public static final class MetricOption {
        public final String dataset;
        public final String calcType;
        public final String buffer;
        public final String unit;
        public final boolean isAverage;

        public MetricOption(String dataset, String calcType, String buffer, String unit, boolean isAverage) {
            this.dataset = dataset;
            this.calcType = calcType;
            this.buffer = buffer;
            this.unit = unit;
            this.isAverage = isAverage;
        }

        public String key() {
            return dataset + "|" + calcType + "|" + buffer;
        }

        public String shortLabel() {
            return calcType + " · " + buffer;
        }
    }

    public static final class ModeStat {
        public final String modeKey;
        public final String label;
        public final int color;
        public final int segmentCount;
        public final double exposureSharePct;
        public final double timeSharePct;
        public final double attributedValue;
        public final long totalDurationMs;
        public final int totalDistanceMeters;
        public final double ratePerMin;
        public final double ratePerKm;
        public final double peakValue;
        public final double intensityMultiplier;
        public final boolean isAverage;
        public final String unit;

        ModeStat(String modeKey, String label, int color, int segmentCount,
                 double exposureSharePct, double timeSharePct, double attributedValue,
                 long totalDurationMs, int totalDistanceMeters, double ratePerMin,
                 double ratePerKm, double peakValue, double intensityMultiplier,
                 boolean isAverage, String unit) {
            this.modeKey = modeKey;
            this.label = label;
            this.color = color;
            this.segmentCount = segmentCount;
            this.exposureSharePct = exposureSharePct;
            this.timeSharePct = timeSharePct;
            this.attributedValue = attributedValue;
            this.totalDurationMs = totalDurationMs;
            this.totalDistanceMeters = totalDistanceMeters;
            this.ratePerMin = ratePerMin;
            this.ratePerKm = ratePerKm;
            this.peakValue = peakValue;
            this.intensityMultiplier = intensityMultiplier;
            this.isAverage = isAverage;
            this.unit = unit;
        }
    }

    public static final class JoinedSegmentItem {
        public final String id;
        public final LocalDate date;
        public final String title;
        public final String timeRange;
        public final String modeKey;
        public final String modeLabel;
        public final int modeColor;
        public final long durationMs;
        public final int distanceMeters;
        public final double value;
        public final double ratePerMin;
        public final double ratePerKm;
        public final boolean isAverage;
        public final String unit;

        JoinedSegmentItem(String id, LocalDate date, String title, String timeRange,
                          String modeKey, String modeLabel, int modeColor,
                          long durationMs, int distanceMeters, double value,
                          double ratePerMin, double ratePerKm, boolean isAverage, String unit) {
            this.id = id;
            this.date = date;
            this.title = title;
            this.timeRange = timeRange;
            this.modeKey = modeKey;
            this.modeLabel = modeLabel;
            this.modeColor = modeColor;
            this.durationMs = durationMs;
            this.distanceMeters = distanceMeters;
            this.value = value;
            this.ratePerMin = ratePerMin;
            this.ratePerKm = ratePerKm;
            this.isAverage = isAverage;
            this.unit = unit;
        }
    }

    public static final class BreakdownSnapshot {
        public final String scopeTitle;
        public final String scopeMeta;
        public final boolean canGoPrev;
        public final boolean canGoNext;
        public final List<String> datasets;
        public final String selectedDataset;
        public final List<MetricOption> metricOptions;
        @Nullable public final MetricOption selectedMetric;
        public final String insightText;
        public final List<ModeStat> modeStats;
        public final List<JoinedSegmentItem> segments;
        @Nullable public final String activeModeFilter;

        BreakdownSnapshot(String scopeTitle, String scopeMeta, boolean canGoPrev, boolean canGoNext,
                          List<String> datasets, String selectedDataset,
                          List<MetricOption> metricOptions, @Nullable MetricOption selectedMetric,
                          String insightText, List<ModeStat> modeStats,
                          List<JoinedSegmentItem> segments, @Nullable String activeModeFilter) {
            this.scopeTitle = scopeTitle;
            this.scopeMeta = scopeMeta;
            this.canGoPrev = canGoPrev;
            this.canGoNext = canGoNext;
            this.datasets = datasets;
            this.selectedDataset = selectedDataset;
            this.metricOptions = metricOptions;
            this.selectedMetric = selectedMetric;
            this.insightText = insightText;
            this.modeStats = modeStats;
            this.segments = segments;
            this.activeModeFilter = activeModeFilter;
        }
    }

    private static final class RawTrajSegment {
        final long startMs;
        final long endMs;
        final int trip;
        final int distanceMeters;
        final String modeKey;
        final String sessionId;

        RawTrajSegment(long startMs, long endMs, int trip, int distanceMeters, String modeKey, String sessionId) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.trip = trip;
            this.distanceMeters = distanceMeters;
            this.modeKey = modeKey;
            this.sessionId = sessionId;
        }
    }

    private static final class JoinedDayRecord {
        final LocalDate date;
        final List<RawTrajSegment> trajSegments;
        final List<JoinedSegmentRaw> joinedRows;

        JoinedDayRecord(LocalDate date, List<RawTrajSegment> trajSegments, List<JoinedSegmentRaw> joinedRows) {
            this.date = date;
            this.trajSegments = trajSegments;
            this.joinedRows = joinedRows;
        }
    }

    private static final class JoinedSegmentRaw {
        final LocalDate date;
        final String id;
        final String title;
        final long startMs;
        final long endMs;
        final String modeKey;
        final int distanceMeters;
        final Map<String, MetricValue> valuesByMetricKey;

        JoinedSegmentRaw(LocalDate date, String id, String title, long startMs, long endMs,
                         String modeKey, int distanceMeters, Map<String, MetricValue> valuesByMetricKey) {
            this.date = date;
            this.id = id;
            this.title = title;
            this.startMs = startMs;
            this.endMs = endMs;
            this.modeKey = modeKey;
            this.distanceMeters = distanceMeters;
            this.valuesByMetricKey = valuesByMetricKey;
        }
    }

    private static final class MetricValue {
        final String dataset;
        final String calcType;
        final String buffer;
        final String unit;
        final boolean isAverage;
        final double value;

        MetricValue(String dataset, String calcType, String buffer, String unit, boolean isAverage, double value) {
            this.dataset = dataset;
            this.calcType = calcType;
            this.buffer = buffer;
            this.unit = unit;
            this.isAverage = isAverage;
            this.value = value;
        }

        String key() {
            return dataset + "|" + calcType + "|" + buffer;
        }
    }

    private final DatesWithTrajectoryRepository datesRepository;
    private final TrajectoryRepository trajectoryRepository;
    private final ExposureFeatureInfoRepository exposureRepository;
    private final SharedPreferences settingsPrefs;
    private final SharedPreferences cachePrefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final MutableLiveData<RangeScope> _rangeScope = new MutableLiveData<>(RangeScope.DAY);
    public final LiveData<RangeScope> rangeScope = _rangeScope;

    private final MutableLiveData<Boolean> _isLoading = new MutableLiveData<>(false);
    public final LiveData<Boolean> isLoading = _isLoading;

    private final MutableLiveData<String> _statusText = new MutableLiveData<>("");
    public final LiveData<String> statusText = _statusText;

    private final MutableLiveData<BreakdownSnapshot> _snapshot = new MutableLiveData<>();
    public final LiveData<BreakdownSnapshot> snapshot = _snapshot;

    private final List<LocalDate> sortedAvailableDates = new ArrayList<>();
    private final Map<LocalDate, JoinedDayRecord> loadedDays = new HashMap<>();

    private LocalDate anchorDate;
    private RangeScope selectedScope = RangeScope.DAY;
    private String selectedDataset = "";
    private String selectedMetricKey = "";
    @Nullable private String selectedModeFilter = null;
    private int activeLoadGeneration = 0;

    @Inject
    public ExposureByModeViewModel(
            DatesWithTrajectoryRepository datesRepository,
            TrajectoryRepository trajectoryRepository,
            ExposureFeatureInfoRepository exposureRepository,
            @ApplicationContext Context context) {
        this.datesRepository = datesRepository;
        this.trajectoryRepository = trajectoryRepository;
        this.exposureRepository = exposureRepository;
        this.settingsPrefs = context.getSharedPreferences(PREFS_MODE_SETTINGS, Context.MODE_PRIVATE);
        this.cachePrefs = context.getSharedPreferences(PREFS_MODE_CACHE, Context.MODE_PRIVATE);
        restorePreferences();
    }

    private void restorePreferences() {
        String savedRange = settingsPrefs.getString(KEY_RANGE, RangeScope.DAY.name());
        try {
            selectedScope = RangeScope.valueOf(savedRange);
        } catch (IllegalArgumentException ignored) {
            selectedScope = RangeScope.DAY;
        }
        _rangeScope.setValue(selectedScope);
        selectedDataset = settingsPrefs.getString(KEY_DATASET, "");
        selectedMetricKey = settingsPrefs.getString(KEY_METRIC_KEY, "");
        String savedMode = settingsPrefs.getString(KEY_MODE_FILTER, "");
        selectedModeFilter = savedMode.isEmpty() ? null : savedMode;
    }

    private void savePreferences() {
        settingsPrefs.edit()
                .putString(KEY_RANGE, selectedScope.name())
                .putString(KEY_DATASET, selectedDataset != null ? selectedDataset : "")
                .putString(KEY_METRIC_KEY, selectedMetricKey != null ? selectedMetricKey : "")
                .putString(KEY_MODE_FILTER, selectedModeFilter != null ? selectedModeFilter : "")
                .apply();
    }

    public void loadIfNeeded() {
        if (!sortedAvailableDates.isEmpty() && _snapshot.getValue() != null) {
            return;
        }
        loadAvailableDates(false);
    }

    public void refresh() {
        loadedDays.clear();
        loadAvailableDates(true);
    }

    public void setRangeScope(RangeScope scope) {
        if (scope == null || selectedScope == scope) return;
        selectedScope = scope;
        _rangeScope.setValue(scope);
        savePreferences();
        loadScopeDays(false);
    }

    public void previousPeriod() {
        if (sortedAvailableDates.isEmpty() || anchorDate == null) return;
        if (selectedScope == RangeScope.DAY) {
            int idx = sortedAvailableDates.indexOf(anchorDate);
            if (idx > 0) {
                anchorDate = sortedAvailableDates.get(idx - 1);
                loadScopeDays(false);
            }
        } else {
            LocalDate shifted = anchorDate.minusDays(selectedScope.days);
            if (!shifted.isBefore(sortedAvailableDates.get(0))) {
                anchorDate = shifted;
                loadScopeDays(false);
            } else if (!anchorDate.equals(sortedAvailableDates.get(0))) {
                anchorDate = sortedAvailableDates.get(0);
                loadScopeDays(false);
            }
        }
    }

    public void nextPeriod() {
        if (sortedAvailableDates.isEmpty() || anchorDate == null) return;
        LocalDate latest = sortedAvailableDates.get(sortedAvailableDates.size() - 1);
        if (selectedScope == RangeScope.DAY) {
            int idx = sortedAvailableDates.indexOf(anchorDate);
            if (idx >= 0 && idx < sortedAvailableDates.size() - 1) {
                anchorDate = sortedAvailableDates.get(idx + 1);
                loadScopeDays(false);
            }
        } else {
            LocalDate shifted = anchorDate.plusDays(selectedScope.days);
            if (shifted.isAfter(latest)) shifted = latest;
            if (!shifted.equals(anchorDate)) {
                anchorDate = shifted;
                loadScopeDays(false);
            }
        }
    }

    public void selectDataset(String dataset) {
        if (dataset == null || dataset.equals(selectedDataset)) return;
        selectedDataset = dataset;
        selectedMetricKey = "";
        savePreferences();
        recomputeSnapshot();
    }

    public void selectMetricKey(String metricKey) {
        if (metricKey == null || metricKey.equals(selectedMetricKey)) return;
        selectedMetricKey = metricKey;
        savePreferences();
        recomputeSnapshot();
    }

    public void toggleModeFilter(@Nullable String modeKey) {
        if (modeKey == null || modeKey.equals(selectedModeFilter)) {
            selectedModeFilter = null;
        } else {
            selectedModeFilter = modeKey;
        }
        savePreferences();
        recomputeSnapshot();
    }

    private void loadAvailableDates(boolean forceRefresh) {
        _isLoading.setValue(true);
        _statusText.setValue("Loading recorded days…");
        String tz = ZoneId.systemDefault().getId();
        datesRepository.getDatesWithTrajectory(tz, new RepositoryCallback<>() {
            @Override
            public void onSuccess(Map<YearMonthCompositeKey, List<Integer>> result) {
                Set<LocalDate> unique = new HashSet<>();
                if (result != null) {
                    for (Map.Entry<YearMonthCompositeKey, List<Integer>> e : result.entrySet()) {
                        YearMonthCompositeKey ym = e.getKey();
                        for (Integer day : e.getValue()) {
                            try {
                                unique.add(LocalDate.of(ym.year(), ym.month(), day));
                            } catch (Exception ignored) {
                            }
                        }
                    }
                }
                List<LocalDate> sorted = new ArrayList<>(unique);
                Collections.sort(sorted);
                mainHandler.post(() -> {
                    sortedAvailableDates.clear();
                    sortedAvailableDates.addAll(sorted);
                    if (sortedAvailableDates.isEmpty()) {
                        _isLoading.setValue(false);
                        _statusText.setValue("");
                        recomputeSnapshot();
                        return;
                    }
                    if (anchorDate == null || !sortedAvailableDates.contains(anchorDate)) {
                        anchorDate = sortedAvailableDates.get(sortedAvailableDates.size() - 1);
                    }
                    loadScopeDays(forceRefresh);
                });
            }

            @Override
            public void onFailure(Throwable error) {
                mainHandler.post(() -> {
                    _isLoading.setValue(false);
                    _statusText.setValue("Could not load trajectory dates");
                    recomputeSnapshot();
                });
            }
        });
    }

    private List<LocalDate> activeDatesForScope() {
        if (anchorDate == null || sortedAvailableDates.isEmpty()) {
            return Collections.emptyList();
        }
        if (selectedScope == RangeScope.DAY) {
            return Collections.singletonList(anchorDate);
        }
        LocalDate start = anchorDate.minusDays(selectedScope.days - 1L);
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate d : sortedAvailableDates) {
            if (!d.isBefore(start) && !d.isAfter(anchorDate)) {
                out.add(d);
            }
        }
        return out;
    }

    private void loadScopeDays(boolean forceRefresh) {
        List<LocalDate> targetDays = activeDatesForScope();
        if (targetDays.isEmpty()) {
            _isLoading.setValue(false);
            recomputeSnapshot();
            return;
        }
        final int generation = ++activeLoadGeneration;
        recomputeSnapshot();

        List<LocalDate> toFetch = new ArrayList<>();
        for (LocalDate d : targetDays) {
            if (forceRefresh || !loadedDays.containsKey(d)) {
                toFetch.add(d);
            }
        }
        if (toFetch.isEmpty()) {
            _isLoading.setValue(false);
            _statusText.setValue("");
            return;
        }

        _isLoading.setValue(true);
        fetchDaysSequentially(toFetch, 0, generation, forceRefresh);
    }

    private void fetchDaysSequentially(List<LocalDate> days, int index, int generation, boolean forceRefresh) {
        if (generation != activeLoadGeneration) return;
        if (index >= days.size()) {
            _isLoading.postValue(false);
            _statusText.postValue("");
            recomputeSnapshot();
            return;
        }
        LocalDate day = days.get(index);
        _statusText.postValue(String.format(Locale.getDefault(),
                "Joining trajectory & exposure (%d/%d)…", index + 1, days.size()));

        ZoneId zone = ZoneId.systemDefault();
        long dayStartMs = day.atStartOfDay(zone).toInstant().toEpochMilli();
        long dayEndMs = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L;

        trajectoryRepository.getTrajectory(dayStartMs, dayEndMs, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String trajJson) {
                List<RawTrajSegment> segments = parseTrajectorySegments(trajJson);
                if (hasUnknownActivities(segments)) {
                    trajectoryRepository.getActivityTrajectory(dayStartMs, dayEndMs, new RepositoryCallback<>() {
                        @Override
                        public void onSuccess(String actJson) {
                            List<RawTrajSegment> enriched = enrichWithActivityGeoJson(segments, actJson);
                            fetchExposureForDay(day, dayStartMs, dayEndMs, enriched, forceRefresh,
                                    () -> mainHandler.post(() ->
                                            fetchDaysSequentially(days, index + 1, generation, forceRefresh)));
                        }

                        @Override
                        public void onFailure(Throwable ignored) {
                            fetchExposureForDay(day, dayStartMs, dayEndMs, segments, forceRefresh,
                                    () -> mainHandler.post(() ->
                                            fetchDaysSequentially(days, index + 1, generation, forceRefresh)));
                        }
                    });
                } else {
                    fetchExposureForDay(day, dayStartMs, dayEndMs, segments, forceRefresh,
                            () -> mainHandler.post(() ->
                                    fetchDaysSequentially(days, index + 1, generation, forceRefresh)));
                }
            }

            @Override
            public void onFailure(Throwable error) {
                Log.w(TAG, "Failed trajectory for " + day, error);
                mainHandler.post(() -> fetchDaysSequentially(days, index + 1, generation, forceRefresh));
            }
        });
    }

    private void fetchExposureForDay(
            LocalDate day,
            long dayStartMs,
            long dayEndMs,
            List<RawTrajSegment> segments,
            boolean forceRefresh,
            Runnable onDone) {
        if (!forceRefresh) {
            String cachedRaw = cachePrefs.getString(day.toString(), null);
            if (cachedRaw == null) {
                cachedRaw = exposureRepository.getCachedTimelineResults(dayStartMs, dayEndMs);
            }
            if (cachedRaw != null && !cachedRaw.isEmpty()) {
                JoinedDayRecord record = joinDayData(day, segments, cachedRaw);
                loadedDays.put(day, record);
                recomputeSnapshot();
                onDone.run();
                return;
            }
        }

        // Collect distinct session windows so /timeline returns trip & stay exposures
        List<long[]> windows = buildSessionWindows(segments, dayStartMs, dayEndMs);
        List<JSONObject> allGroups = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        fetchSessionExposureRecursive(day, windows, 0, allGroups, seenKeys, segments, onDone);
    }

    private void fetchSessionExposureRecursive(
            LocalDate day,
            List<long[]> windows,
            int idx,
            List<JSONObject> allGroups,
            Set<String> seenKeys,
            List<RawTrajSegment> segments,
            Runnable onDone) {
        if (idx >= windows.size()) {
            JSONArray merged = new JSONArray();
            for (JSONObject g : allGroups) merged.put(g);
            String json = merged.toString();
            if (!allGroups.isEmpty()) {
                cachePrefs.edit().putString(day.toString(), json).apply();
            }
            loadedDays.put(day, joinDayData(day, segments, json));
            recomputeSnapshot();
            onDone.run();
            return;
        }
        long[] win = windows.get(idx);
        String cachedSession = exposureRepository.getCachedTimelineResults(win[0], win[1]);
        if (cachedSession != null && !cachedSession.isEmpty()) {
            collectGroups(cachedSession, allGroups, seenKeys);
            fetchSessionExposureRecursive(day, windows, idx + 1, allGroups, seenKeys, segments, onDone);
            return;
        }

        exposureRepository.getTimelineResults(win[0], win[1], new RepositoryCallback<>() {
            @Override
            public void onSuccess(String resultJson) {
                collectGroups(resultJson, allGroups, seenKeys);
                fetchSessionExposureRecursive(day, windows, idx + 1, allGroups, seenKeys, segments, onDone);
            }

            @Override
            public void onFailure(Throwable error) {
                Log.w(TAG, "Exposure fetch failed for " + day + " window " + idx, error);
                fetchSessionExposureRecursive(day, windows, idx + 1, allGroups, seenKeys, segments, onDone);
            }
        });
    }

    private JoinedDayRecord joinDayData(LocalDate day, List<RawTrajSegment> trajSegments, String timelineJson) {
        List<JoinedSegmentRaw> joined = new ArrayList<>();
        if (timelineJson == null || timelineJson.isBlank()) {
            return new JoinedDayRecord(day, trajSegments, joined);
        }
        try {
            JSONArray groups = new JSONArray(timelineJson);
            for (int i = 0; i < groups.length(); i++) {
                JSONObject group = groups.optJSONObject(i);
                if (group == null) continue;
                JSONObject results = group.optJSONObject("results");
                if (results == null || results.length() == 0) continue;

                String key = group.optString("key", "");
                int groupTrip = group.optInt("trip", -1);
                long groupStart = parseTimestampMs(group.opt("lowerbound"));
                long groupEnd = parseTimestampMs(group.opt("upperbound"));
                if (groupEnd <= groupStart) continue;

                Map<String, MetricValue> groupMetrics = parseGroupResults(results);
                if (groupMetrics.isEmpty()) continue;

                // Match overlapping trajectory segments sharing trip index (or any overlapping segment as fallback)
                List<RawTrajSegment> matches = new ArrayList<>();
                for (RawTrajSegment seg : trajSegments) {
                    if (groupTrip >= 0 && seg.trip != groupTrip) continue;
                    if (overlapMs(groupStart, groupEnd, seg.startMs, seg.endMs) > 0
                            || (seg.endMs >= groupStart - OVERLAP_TOLERANCE_MS
                            && seg.startMs <= groupEnd + OVERLAP_TOLERANCE_MS)) {
                        matches.add(seg);
                    }
                }
                if (matches.isEmpty()) {
                    for (RawTrajSegment seg : trajSegments) {
                        if (overlapMs(groupStart, groupEnd, seg.startMs, seg.endMs) > 0) {
                            matches.add(seg);
                        }
                    }
                }

                if (matches.isEmpty()) {
                    String fallbackMode = (groupTrip == 0 || key.startsWith("stay")) ? "still" : "unknown";
                    String title = formatGroupTitle(key, groupTrip, fallbackMode);
                    joined.add(new JoinedSegmentRaw(
                            day, day + "_" + i, title, groupStart, groupEnd, fallbackMode, 0, groupMetrics));
                } else {
                    // Aggregate overlap duration per mode inside this trip/stay group
                    Map<String, Long> durByMode = new LinkedHashMap<>();
                    Map<String, Integer> distByMode = new LinkedHashMap<>();
                    long totalMatchedMs = 0L;
                    for (RawTrajSegment seg : matches) {
                        long ov = overlapMs(groupStart, groupEnd, seg.startMs, seg.endMs);
                        if (ov <= 0) ov = Math.max(1L, seg.endMs - seg.startMs);
                        durByMode.put(seg.modeKey, durByMode.getOrDefault(seg.modeKey, 0L) + ov);
                        distByMode.put(seg.modeKey, distByMode.getOrDefault(seg.modeKey, 0) + seg.distanceMeters);
                        totalMatchedMs += ov;
                    }
                    long groupDurMs = Math.max(1L, groupEnd - groupStart);
                    for (Map.Entry<String, Long> entry : durByMode.entrySet()) {
                        String modeKey = entry.getKey();
                        long partDur = durByMode.size() == 1
                                ? groupDurMs
                                : Math.max(60_000L, entry.getValue());
                        double fraction = totalMatchedMs > 0
                                ? (double) entry.getValue() / totalMatchedMs
                                : 1.0 / durByMode.size();
                        Map<String, MetricValue> partMetrics = new LinkedHashMap<>();
                        for (Map.Entry<String, MetricValue> mEntry : groupMetrics.entrySet()) {
                            MetricValue mv = mEntry.getValue();
                            double val = mv.isAverage ? mv.value : (mv.value * fraction);
                            partMetrics.put(mEntry.getKey(), new MetricValue(
                                    mv.dataset, mv.calcType, mv.buffer, mv.unit, mv.isAverage, val));
                        }
                        String title = formatGroupTitle(key, groupTrip, modeKey);
                        joined.add(new JoinedSegmentRaw(
                                day,
                                day + "_" + i + "_" + modeKey,
                                title,
                                groupStart,
                                groupStart + partDur,
                                modeKey,
                                distByMode.getOrDefault(modeKey, 0),
                                partMetrics));
                    }
                }
            }
        } catch (JSONException e) {
            Log.w(TAG, "Error joining /timeline for " + day, e);
        }
        return new JoinedDayRecord(day, trajSegments, joined);
    }

    private void recomputeSnapshot() {
        List<LocalDate> scopeDays = activeDatesForScope();
        List<JoinedSegmentRaw> allSegments = new ArrayList<>();
        Map<String, Long> modeTotalDurMs = new HashMap<>();
        Map<String, Integer> modeTotalDistM = new HashMap<>();

        for (LocalDate d : scopeDays) {
            JoinedDayRecord rec = loadedDays.get(d);
            if (rec == null) continue;
            allSegments.addAll(rec.joinedRows);
            for (RawTrajSegment seg : rec.trajSegments) {
                long dur = Math.max(0L, seg.endMs - seg.startMs);
                modeTotalDurMs.put(seg.modeKey, modeTotalDurMs.getOrDefault(seg.modeKey, 0L) + dur);
                modeTotalDistM.put(seg.modeKey, modeTotalDistM.getOrDefault(seg.modeKey, 0) + seg.distanceMeters);
            }
        }

        // Discover available datasets and metrics across loaded segments
        Map<String, List<MetricOption>> optionsByDataset = new LinkedHashMap<>();
        Set<String> seenKeys = new HashSet<>();
        for (JoinedSegmentRaw seg : allSegments) {
            for (MetricValue mv : seg.valuesByMetricKey.values()) {
                if (seenKeys.add(mv.key())) {
                    optionsByDataset.computeIfAbsent(mv.dataset, k -> new ArrayList<>())
                            .add(new MetricOption(mv.dataset, mv.calcType, mv.buffer, mv.unit, mv.isAverage));
                }
            }
        }

        List<String> datasets = new ArrayList<>(optionsByDataset.keySet());
        if (!datasets.contains(selectedDataset)) {
            selectedDataset = datasets.isEmpty() ? "" : datasets.get(0);
        }
        List<MetricOption> metricOptions = optionsByDataset.getOrDefault(selectedDataset, Collections.emptyList());
        MetricOption selectedMetric = null;
        for (MetricOption opt : metricOptions) {
            if (opt.key().equals(selectedMetricKey)) {
                selectedMetric = opt;
                break;
            }
        }
        if (selectedMetric == null && !metricOptions.isEmpty()) {
            selectedMetric = metricOptions.get(0);
            selectedMetricKey = selectedMetric.key();
        }

        // Aggregate per mode for the chosen metric
        List<ModeStat> modeStats = new ArrayList<>();
        List<JoinedSegmentItem> segmentItems = new ArrayList<>();
        String insightText = "";

        if (selectedMetric != null) {
            String mKey = selectedMetric.key();
            boolean isAvg = selectedMetric.isAverage;
            String unit = selectedMetric.unit;

            Map<String, List<JoinedSegmentRaw>> rowsByMode = new LinkedHashMap<>();
            for (JoinedSegmentRaw seg : allSegments) {
                if (!seg.valuesByMetricKey.containsKey(mKey)) continue;
                rowsByMode.computeIfAbsent(seg.modeKey, k -> new ArrayList<>()).add(seg);
            }

            // Use matched segment duration if raw trajectory totals weren't recorded for that mode
            for (Map.Entry<String, List<JoinedSegmentRaw>> e : rowsByMode.entrySet()) {
                String mode = e.getKey();
                if (modeTotalDurMs.getOrDefault(mode, 0L) <= 0L) {
                    long sumD = 0L;
                    int sumDist = 0;
                    for (JoinedSegmentRaw seg : e.getValue()) {
                        sumD += Math.max(60_000L, seg.endMs - seg.startMs);
                        sumDist += seg.distanceMeters;
                    }
                    modeTotalDurMs.put(mode, sumD);
                    modeTotalDistM.put(mode, sumDist);
                }
            }

            long grandDurationMs = 0L;
            double grandWeightOrSum = 0.0;
            Map<String, Double> numeratorByMode = new HashMap<>();
            Map<String, Double> displayValByMode = new HashMap<>();
            Map<String, Double> peakByMode = new HashMap<>();

            for (Map.Entry<String, List<JoinedSegmentRaw>> e : rowsByMode.entrySet()) {
                String mode = e.getKey();
                long durMs = Math.max(60_000L, modeTotalDurMs.getOrDefault(mode, 0L));
                grandDurationMs += durMs;

                double sumVal = 0.0;
                double weightedSum = 0.0;
                double segMinTotal = 0.0;
                double peak = Double.NEGATIVE_INFINITY;
                for (JoinedSegmentRaw seg : e.getValue()) {
                    MetricValue mv = seg.valuesByMetricKey.get(mKey);
                    if (mv == null) continue;
                    double mins = Math.max(1.0, (seg.endMs - seg.startMs) / 60_000.0);
                    sumVal += mv.value;
                    weightedSum += mv.value * mins;
                    segMinTotal += mins;
                    peak = Math.max(peak, mv.value);
                }
                if (isAvg) {
                    numeratorByMode.put(mode, weightedSum);
                    displayValByMode.put(mode, segMinTotal > 0 ? weightedSum / segMinTotal : 0.0);
                    grandWeightOrSum += weightedSum;
                } else {
                    numeratorByMode.put(mode, sumVal);
                    displayValByMode.put(mode, sumVal);
                    grandWeightOrSum += sumVal;
                }
                peakByMode.put(mode, peak == Double.NEGATIVE_INFINITY ? 0.0 : peak);
            }

            double overallPerMin = (grandDurationMs > 0 && grandWeightOrSum > 0)
                    ? grandWeightOrSum / (grandDurationMs / 60_000.0)
                    : 0.0;

            for (Map.Entry<String, List<JoinedSegmentRaw>> e : rowsByMode.entrySet()) {
                String mode = e.getKey();
                long durMs = Math.max(60_000L, modeTotalDurMs.getOrDefault(mode, 0L));
                double mins = durMs / 60_000.0;
                int distM = modeTotalDistM.getOrDefault(mode, 0);
                double km = distM / 1000.0;

                double modeNum = numeratorByMode.getOrDefault(mode, 0.0);
                double expShare = grandWeightOrSum > 0 ? (modeNum / grandWeightOrSum) * 100.0 : 0.0;
                double timeShare = grandDurationMs > 0 ? (durMs / (double) grandDurationMs) * 100.0 : 0.0;
                double attrVal = displayValByMode.getOrDefault(mode, 0.0);
                double ratePerMin = isAvg ? attrVal : (mins > 0 ? modeNum / mins : 0.0);
                double ratePerKm = (!isAvg && km > 0.05) ? modeNum / km : 0.0;
                double modeIntensity = mins > 0 ? modeNum / mins : 0.0;
                double mult = overallPerMin > 1e-9 ? modeIntensity / overallPerMin : 1.0;

                modeStats.add(new ModeStat(
                        mode,
                        modeLabel(mode),
                        modeColor(mode),
                        e.getValue().size(),
                        expShare,
                        timeShare,
                        attrVal,
                        durMs,
                        distM,
                        ratePerMin,
                        ratePerKm,
                        peakByMode.getOrDefault(mode, 0.0),
                        mult,
                        isAvg,
                        unit));
            }

            modeStats.sort((a, b) -> Double.compare(b.exposureSharePct, a.exposureSharePct));

            if (!modeStats.isEmpty()) {
                ModeStat top = modeStats.get(0);
                if (top.intensityMultiplier >= 1.2) {
                    insightText = String.format(Locale.getDefault(),
                            "%s accounts for %.0f%% of %s in %.0f%% of your time (%.1f× avg rate).",
                            top.label, top.exposureSharePct, selectedDataset,
                            top.timeSharePct, top.intensityMultiplier);
                } else {
                    insightText = String.format(Locale.getDefault(),
                            "%s leads with %.0f%% of %s across %d segment%s.",
                            top.label, top.exposureSharePct, selectedDataset,
                            top.segmentCount, top.segmentCount == 1 ? "" : "s");
                }
            }

            ZoneId zone = ZoneId.systemDefault();
            for (JoinedSegmentRaw seg : allSegments) {
                MetricValue mv = seg.valuesByMetricKey.get(mKey);
                if (mv == null) continue;
                if (selectedModeFilter != null && !selectedModeFilter.equals(seg.modeKey)) continue;
                long dur = Math.max(60_000L, seg.endMs - seg.startMs);
                double mins = dur / 60_000.0;
                double km = seg.distanceMeters / 1000.0;
                String timeRange = Instant.ofEpochMilli(seg.startMs).atZone(zone).format(TIME_FMT)
                        + " – " + Instant.ofEpochMilli(seg.endMs).atZone(zone).format(TIME_FMT);
                segmentItems.add(new JoinedSegmentItem(
                        seg.id,
                        seg.date,
                        seg.title,
                        timeRange,
                        seg.modeKey,
                        modeLabel(seg.modeKey),
                        modeColor(seg.modeKey),
                        dur,
                        seg.distanceMeters,
                        mv.value,
                        mv.isAverage ? mv.value : (mv.value / mins),
                        (!mv.isAverage && km > 0.05) ? (mv.value / km) : 0.0,
                        mv.isAverage,
                        mv.unit));
            }
            segmentItems.sort((a, b) -> {
                int byDate = b.date.compareTo(a.date);
                return byDate != 0 ? byDate : Double.compare(b.value, a.value);
            });
        }

        String scopeTitle = buildScopeTitle(scopeDays);
        String scopeMeta = buildScopeMeta(scopeDays.size(), allSegments.size(), modeTotalDurMs, modeTotalDistM);
        boolean canPrev = !sortedAvailableDates.isEmpty() && anchorDate != null
                && anchorDate.isAfter(sortedAvailableDates.get(0));
        boolean canNext = !sortedAvailableDates.isEmpty() && anchorDate != null
                && anchorDate.isBefore(sortedAvailableDates.get(sortedAvailableDates.size() - 1));

        _snapshot.postValue(new BreakdownSnapshot(
                scopeTitle, scopeMeta, canPrev, canNext, datasets, selectedDataset,
                metricOptions, selectedMetric, insightText, modeStats, segmentItems, selectedModeFilter));
    }

    private String buildScopeTitle(List<LocalDate> scopeDays) {
        if (anchorDate == null) return "No recorded days";
        if (selectedScope == RangeScope.DAY) {
            return anchorDate.format(DATE_TITLE_FMT);
        }
        LocalDate start = anchorDate.minusDays(selectedScope.days - 1L);
        return start.format(DATE_SHORT_FMT) + " – " + anchorDate.format(DATE_TITLE_FMT);
    }

    private static String buildScopeMeta(
            int dayCount,
            int segCount,
            Map<String, Long> durByMode,
            Map<String, Integer> distByMode) {
        long totalMs = 0L;
        for (Long v : durByMode.values()) totalMs += v;
        int totalDistM = 0;
        for (Integer d : distByMode.values()) totalDistM += d;
        long totalMin = Math.round(totalMs / 60_000.0);
        String durStr = totalMin >= 60 ? (totalMin / 60) + "h " + (totalMin % 60) + "m" : totalMin + " min";
        String distStr = totalDistM >= 1000
                ? String.format(Locale.getDefault(), "%.1f km", totalDistM / 1000.0)
                : totalDistM + " m";
        return String.format(Locale.getDefault(),
                "%d day%s · %d segment%s · %s · %s",
                dayCount, dayCount == 1 ? "" : "s",
                segCount, segCount == 1 ? "" : "s",
                durStr, distStr);
    }

    private static List<RawTrajSegment> parseTrajectorySegments(@Nullable String trajJson) {
        List<RawTrajSegment> out = new ArrayList<>();
        if (trajJson == null || trajJson.isBlank()) return out;
        try {
            JSONArray features = new JSONObject(trajJson).optJSONArray("features");
            if (features == null) return out;
            for (int i = 0; i < features.length(); i++) {
                JSONObject feature = features.optJSONObject(i);
                if (feature == null) continue;
                JSONObject props = feature.optJSONObject("properties");
                if (props == null) continue;
                long start = parseTimestampMs(props.opt("start_time"));
                long end = parseTimestampMs(props.opt("end_time"));
                if (start <= 0 || end <= start) continue;
                int trip = props.optInt("trip", -1);
                int dist = Math.max(0, props.optInt("distance_traveled", 0));
                String sessionId = props.optString("session_id", trip > 0 ? "trip_" + trip : "stay");
                String rawMode = props.optString("activity_type", "");
                String mode = normalizeModeKey(rawMode, trip);
                if ("unknown".equals(mode)) {
                    String propMode = extractDominantProportion(props.opt("activity_proportions"));
                    if (!propMode.isEmpty()) mode = normalizeModeKey(propMode, trip);
                }
                out.add(new RawTrajSegment(start, end, trip, dist, mode, sessionId));
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    private static boolean hasUnknownActivities(List<RawTrajSegment> segs) {
        for (RawTrajSegment s : segs) {
            if ("unknown".equals(s.modeKey) && s.trip > 0) return true;
        }
        return false;
    }

    private static List<RawTrajSegment> enrichWithActivityGeoJson(List<RawTrajSegment> base, String actJson) {
        List<RawTrajSegment> actSegs = parseTrajectorySegments(actJson);
        if (actSegs.isEmpty()) return base;
        List<RawTrajSegment> out = new ArrayList<>(base.size());
        for (RawTrajSegment seg : base) {
            if (!"unknown".equals(seg.modeKey)) {
                out.add(seg);
                continue;
            }
            String bestMode = seg.modeKey;
            long bestOverlap = 0L;
            for (RawTrajSegment a : actSegs) {
                if ("unknown".equals(a.modeKey)) continue;
                long ov = overlapMs(seg.startMs, seg.endMs, a.startMs, a.endMs);
                if (ov > bestOverlap) {
                    bestOverlap = ov;
                    bestMode = a.modeKey;
                }
            }
            out.add(new RawTrajSegment(seg.startMs, seg.endMs, seg.trip, seg.distanceMeters, bestMode, seg.sessionId));
        }
        return out;
    }

    private static List<long[]> buildSessionWindows(List<RawTrajSegment> segs, long dayStartMs, long dayEndMs) {
        Map<String, long[]> bySession = new LinkedHashMap<>();
        for (RawTrajSegment s : segs) {
            long[] b = bySession.get(s.sessionId);
            if (b == null) {
                bySession.put(s.sessionId, new long[]{s.startMs, s.endMs});
            } else {
                b[0] = Math.min(b[0], s.startMs);
                b[1] = Math.max(b[1], s.endMs);
            }
        }
        if (bySession.isEmpty()) {
            return Collections.singletonList(new long[]{dayStartMs, dayEndMs});
        }
        return new ArrayList<>(bySession.values());
    }

    private static void collectGroups(String json, List<JSONObject> out, Set<String> seenKeys) {
        if (json == null || json.isBlank()) return;
        try {
            JSONArray groups = new JSONArray(json);
            for (int i = 0; i < groups.length(); i++) {
                JSONObject g = groups.optJSONObject(i);
                if (g == null) continue;
                String dedup = g.optString("lowerbound", "") + "|" + g.optString("upperbound", "")
                        + "|" + g.optString("key", "");
                if (seenKeys.add(dedup)) {
                    out.add(g);
                }
            }
        } catch (JSONException ignored) {
        }
    }

    private static Map<String, MetricValue> parseGroupResults(JSONObject results) {
        Map<String, MetricValue> map = new LinkedHashMap<>();
        Iterator<String> datasets = results.keys();
        while (datasets.hasNext()) {
            String dataset = datasets.next();
            JSONObject root = results.optJSONObject(dataset);
            if (root == null) continue;
            List<List<String>> paths = new ArrayList<>();
            List<String> values = new ArrayList<>();
            collectLeaves(root, new ArrayList<>(), paths, values);
            for (int i = 0; i < paths.size(); i++) {
                List<String> path = paths.get(i);
                String rawVal = values.get(i);
                int distIdx = -1;
                for (int k = 0; k < path.size(); k++) {
                    String part = path.get(k);
                    if ("-".equals(part) || STRICT_DISTANCE_KEY.matcher(part).matches()) {
                        distIdx = k;
                        break;
                    }
                }
                String calcType = distIdx < 0
                        ? String.join(" ", path)
                        : String.join(" ", path.subList(0, distIdx));
                if (calcType.isEmpty()) calcType = dataset;
                String buf = distIdx < 0 ? "Direct" : path.get(distIdx).trim();
                if ("-".equals(buf)) buf = "Point";

                Double num = parseNumericValue(rawVal);
                if (num == null) continue;
                String unit = extractUnit(rawVal);
                boolean isAvg = isAverageCalc(calcType);
                MetricValue mv = new MetricValue(dataset, calcType, buf, unit, isAvg, num);
                map.put(mv.key(), mv);
            }
        }
        return map;
    }

    private static void collectLeaves(
            JSONObject node, List<String> path, List<List<String>> paths, List<String> values) {
        Iterator<String> keys = node.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            if ("collapse".equals(k) || "display_order".equals(k)) continue;
            Object child = node.opt(k);
            if (child == null || child == JSONObject.NULL || child instanceof JSONArray) continue;
            List<String> next = new ArrayList<>(path);
            next.add(k);
            if (child instanceof JSONObject) {
                collectLeaves((JSONObject) child, next, paths, values);
            } else {
                paths.add(next);
                values.add(String.valueOf(child));
            }
        }
    }

    private static String normalizeModeKey(String raw, int trip) {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (s.contains("walk")) return "walking";
        if (s.contains("car") || s.contains("bus") || s.contains("vehicle") || s.contains("transit") || s.contains("train")) {
            return "vehicle";
        }
        if (s.contains("bike") || s.contains("cycl")) return "bike";
        if (s.contains("still") || s.contains("dwell") || s.contains("stay") || trip == 0) return "still";
        return "unknown";
    }

    private static String extractDominantProportion(@Nullable Object raw) {
        if (raw == null || raw == JSONObject.NULL) return "";
        JSONObject obj = null;
        if (raw instanceof JSONObject) obj = (JSONObject) raw;
        else if (raw instanceof String) {
            try {
                obj = new JSONObject((String) raw);
            } catch (JSONException ignored) {
            }
        }
        if (obj == null) return "";
        String best = "";
        double bestVal = -1;
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            double v = obj.optDouble(k, -1);
            if (v > bestVal) {
                bestVal = v;
                best = k;
            }
        }
        return best;
    }

    private static String modeLabel(String modeKey) {
        switch (modeKey) {
            case "walking": return "Walking";
            case "vehicle": return "Vehicle";
            case "bike": return "Cycling";
            case "still": return "Dwell";
            default: return "Other";
        }
    }

    private static int modeColor(String modeKey) {
        switch (modeKey) {
            case "walking": return 0xFF16A34A;
            case "vehicle": return 0xFF2563EB;
            case "bike": return 0xFFD97706;
            case "still": return 0xFFD9483B;
            default: return 0xFF64748B;
        }
    }

    private static String formatGroupTitle(String key, int tripIdx, String modeKey) {
        String m = modeLabel(modeKey);
        if (tripIdx == 0 || (key != null && key.startsWith("stay"))) {
            return "Dwell · Stationary stay";
        }
        if (tripIdx > 0) {
            return "Trip " + tripIdx + " · " + m;
        }
        return m;
    }

    private static long overlapMs(long aStart, long aEnd, long bStart, long bEnd) {
        return Math.max(0L, Math.min(aEnd, bEnd) - Math.max(aStart, bStart));
    }

    private static long parseTimestampMs(@Nullable Object raw) {
        if (raw == null || raw == JSONObject.NULL) return 0L;
        if (raw instanceof Number) {
            long val = ((Number) raw).longValue();
            return val < 10_000_000_000L ? val * 1000L : val;
        }
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) return 0L;
        try {
            long val = Long.parseLong(s);
            return val < 10_000_000_000L ? val * 1000L : val;
        } catch (NumberFormatException ignored) {
        }
        try {
            return Instant.parse(s).toEpochMilli();
        } catch (Exception ignored) {
        }
        try {
            return OffsetDateTime.parse(s).toInstant().toEpochMilli();
        } catch (Exception ignored) {
        }
        return 0L;
    }

    @Nullable
    private static Double parseNumericValue(String raw) {
        if (raw == null) return null;
        String clean = UNIT_BRACKET.matcher(raw).replaceAll("").trim();
        Matcher m = FIRST_NUMBER.matcher(clean);
        if (!m.find()) return null;
        try {
            return Double.parseDouble(m.group().replace(",", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String extractUnit(String raw) {
        if (raw == null) return "";
        Matcher m = UNIT_BRACKET.matcher(raw);
        if (!m.find()) return "";
        String u = m.group(1);
        return u != null && !"-".equals(u.trim()) ? u.trim() : "";
    }

    private static boolean isAverageCalc(String calcType) {
        String s = calcType == null ? "" : calcType.toLowerCase(Locale.ROOT);
        return s.contains("mean") || s.contains("avg") || s.contains("average")
                || s.contains("median") || s.contains("max") || s.contains("min")
                || s.contains("ndvi") || s.contains("utci") || s.contains("pm2");
    }
}
