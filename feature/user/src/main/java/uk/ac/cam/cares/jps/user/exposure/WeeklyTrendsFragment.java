package uk.ac.cam.cares.jps.user.exposure;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.color.MaterialColors;

import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import dagger.hilt.android.AndroidEntryPoint;
import uk.ac.cam.cares.jps.ui.base.AppDrawerHost;
import uk.ac.cam.cares.jps.user.R;
import uk.ac.cam.cares.jps.user.databinding.BottomSheetTrendsConfigBinding;
import uk.ac.cam.cares.jps.user.databinding.FragmentWeeklyTrendsBinding;
import uk.ac.cam.cares.jps.user.databinding.ItemWeeklyDayRowBinding;
import uk.ac.cam.cares.jps.user.exposure.WeeklyTrendsViewModel.AggregationMode;
import uk.ac.cam.cares.jps.user.exposure.WeeklyTrendsViewModel.DayExposure;
import uk.ac.cam.cares.jps.user.exposure.WeeklyTrendsViewModel.DayMetricValue;
import uk.ac.cam.cares.jps.user.exposure.WeeklyTrendsViewModel.TimeWindow;
import uk.ac.cam.cares.jps.user.exposure.WeeklyTrendsViewModel.WeekPoint;

@AndroidEntryPoint
public class WeeklyTrendsFragment extends Fragment {

    private static final String PREFS_UI_STATE = "weekly_trends_ui_state";
    private static final String KEY_DATASET = "selected_dataset";
    private static final String KEY_CALC_TYPE = "selected_calc_type";
    private static final String KEY_BUFFER = "selected_buffer";
    private static final String KEY_WINDOW = "time_window";
    private static final String KEY_AGG = "aggregation";
    private static final String KEY_BAR_MODE = "bar_mode";
    private static final String KEY_WEEK_KEY = "selected_week_key";
    private static final String KEY_EXPANDED_DAY = "expanded_day_date";

    private FragmentWeeklyTrendsBinding binding;
    private WeeklyTrendsViewModel viewModel;
    private SharedPreferences uiPrefs;
    private List<WeekPoint> currentPoints = Collections.emptyList();
    private int selectedWeekIdx = -1;
    private boolean barMode = false;
    @Nullable
    private LocalDate expandedDayDate = null;
    @Nullable
    private String pendingDataset;
    @Nullable
    private String pendingCalcType;
    @Nullable
    private String pendingBuffer;
    @Nullable
    private String pendingWeekKey;
    private boolean pendingRestoreScheduled = false;
    @Nullable
    private BottomSheetTrendsConfigBinding activeSheetBinding;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentWeeklyTrendsBinding.inflate(inflater, container, false);
        viewModel = new ViewModelProvider(requireActivity()).get(WeeklyTrendsViewModel.class);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        uiPrefs = requireContext().getSharedPreferences(PREFS_UI_STATE, Context.MODE_PRIVATE);
        barMode = uiPrefs.getBoolean(KEY_BAR_MODE, false);
        pendingDataset = uiPrefs.getString(KEY_DATASET, null);
        pendingCalcType = uiPrefs.getString(KEY_CALC_TYPE, null);
        pendingBuffer = uiPrefs.getString(KEY_BUFFER, null);
        pendingWeekKey = uiPrefs.getString(KEY_WEEK_KEY, null);
        expandedDayDate = null;
        String savedExpandedDay = uiPrefs.getString(KEY_EXPANDED_DAY, null);
        if (savedExpandedDay != null) {
            try {
                expandedDayDate = LocalDate.parse(savedExpandedDay);
            } catch (Exception ignored) {
                uiPrefs.edit().remove(KEY_EXPANDED_DAY).apply();
            }
        }
        pendingRestoreScheduled = false;

        List<String> existingDatasets = viewModel.datasets.getValue();
        if ((existingDatasets == null || existingDatasets.isEmpty())
                && viewModel.selectedDataset.getValue() == null) {
            String savedWindow = uiPrefs.getString(KEY_WINDOW, null);
            if (savedWindow != null) {
                try {
                    viewModel.setTimeWindow(TimeWindow.valueOf(savedWindow));
                } catch (IllegalArgumentException ignored) {
                }
            }
            String savedAgg = uiPrefs.getString(KEY_AGG, null);
            if (savedAgg != null) {
                try {
                    viewModel.setAggregation(AggregationMode.valueOf(savedAgg));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }

        final int initL = binding.getRoot().getPaddingLeft();
        final int initT = binding.getRoot().getPaddingTop();
        final int initR = binding.getRoot().getPaddingRight();
        final int initB = binding.getRoot().getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(initL + bars.left, initT + bars.top, initR + bars.right, initB + bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(binding.getRoot());

        binding.trendsTopAppbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_profile && getActivity() instanceof AppDrawerHost) {
                ((AppDrawerHost) getActivity()).openProfileDialog(getParentFragmentManager());
                return true;
            }
            return false;
        });

        binding.trendsTopAppbar.setNavigationOnClickListener(v -> {
            if (getActivity() instanceof AppDrawerHost) {
                ((AppDrawerHost) getActivity()).openNavigationDrawer();
            }
        });

        binding.btnRefreshTrends.setOnClickListener(v -> viewModel.refresh());
        binding.cardMetricBufferTrigger.setOnClickListener(v -> showMetricBufferBottomSheet());

        TimeWindow currentWindow = viewModel.timeWindow.getValue();
        if (currentWindow == TimeWindow.THREE_MONTHS) binding.windowToggleGroup.check(R.id.btn_window_3m);
        else if (currentWindow == TimeWindow.SIX_MONTHS) binding.windowToggleGroup.check(R.id.btn_window_6m);
        else if (currentWindow == TimeWindow.ONE_YEAR) binding.windowToggleGroup.check(R.id.btn_window_1y);
        else binding.windowToggleGroup.check(R.id.btn_window_1m);

        AggregationMode currentAgg = viewModel.aggregation.getValue();
        if (currentAgg == AggregationMode.TOTAL) binding.aggToggleGroup.check(R.id.btn_agg_total);
        else if (currentAgg == AggregationMode.MIN) binding.aggToggleGroup.check(R.id.btn_agg_min);
        else if (currentAgg == AggregationMode.MAX) binding.aggToggleGroup.check(R.id.btn_agg_max);
        else binding.aggToggleGroup.check(R.id.btn_agg_mean);

        binding.chartStyleGroup.check(barMode ? R.id.btn_style_bar : R.id.btn_style_line);

        binding.windowToggleGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            TimeWindow chosen;
            if (checkedId == R.id.btn_window_3m) chosen = TimeWindow.THREE_MONTHS;
            else if (checkedId == R.id.btn_window_6m) chosen = TimeWindow.SIX_MONTHS;
            else if (checkedId == R.id.btn_window_1y) chosen = TimeWindow.ONE_YEAR;
            else chosen = TimeWindow.ONE_MONTH;
            uiPrefs.edit().putString(KEY_WINDOW, chosen.name()).apply();
            viewModel.setTimeWindow(chosen);
        });

        binding.aggToggleGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            AggregationMode chosen;
            if (checkedId == R.id.btn_agg_total) chosen = AggregationMode.TOTAL;
            else if (checkedId == R.id.btn_agg_min) chosen = AggregationMode.MIN;
            else if (checkedId == R.id.btn_agg_max) chosen = AggregationMode.MAX;
            else chosen = AggregationMode.MEAN;
            uiPrefs.edit().putString(KEY_AGG, chosen.name()).apply();
            viewModel.setAggregation(chosen);
        });

        binding.chartStyleGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            barMode = (checkedId == R.id.btn_style_bar);
            uiPrefs.edit().putBoolean(KEY_BAR_MODE, barMode).apply();
            pushChartState();
        });

        binding.btnPrevWeek.setOnClickListener(v -> {
            if (selectedWeekIdx > 0 && selectedWeekIdx < currentPoints.size()) {
                selectWeekAt(selectedWeekIdx - 1);
            }
        });
        binding.btnNextWeek.setOnClickListener(v -> {
            if (selectedWeekIdx >= 0 && selectedWeekIdx < currentPoints.size() - 1) {
                selectWeekAt(selectedWeekIdx + 1);
            }
        });

        binding.weeklyTrendChart.setOnWeekSelectedListener((index, point) -> {
            selectedWeekIdx = index;
            pendingWeekKey = null;
            expandedDayDate = null;
            uiPrefs.edit()
                    .putString(KEY_WEEK_KEY, point.weekKey)
                    .remove(KEY_EXPANDED_DAY)
                    .apply();
            renderSelectedWeekDetails(index, point);
        });

        viewModel.isLoading.observe(getViewLifecycleOwner(), loading -> {
            boolean isLoading = Boolean.TRUE.equals(loading);
            binding.progressTrends.setVisibility(isLoading ? View.VISIBLE : View.GONE);
            updateEmptyState(isLoading, currentPoints.isEmpty());
        });

        viewModel.error.observe(getViewLifecycleOwner(), err -> {
            if (err != null && !err.isEmpty()) {
                Toast.makeText(requireContext(), err, Toast.LENGTH_SHORT).show();
            }
        });

        viewModel.datasets.observe(getViewLifecycleOwner(), datasets -> {
            renderDatasetChips(datasets);
            schedulePendingMetricRestore();
        });
        viewModel.selectedDataset.observe(getViewLifecycleOwner(),
                ds -> renderDatasetChips(viewModel.datasets.getValue()));

        viewModel.calcTypes.observe(getViewLifecycleOwner(), cts -> {
            updateMetricBufferTriggerText();
            if (activeSheetBinding != null) renderSheetCalcTypes(activeSheetBinding, cts);
            schedulePendingMetricRestore();
        });
        viewModel.buffers.observe(getViewLifecycleOwner(), bufs -> {
            updateMetricBufferTriggerText();
            if (activeSheetBinding != null) renderSheetBuffers(activeSheetBinding, bufs);
            schedulePendingMetricRestore();
        });
        viewModel.selectedCalcType.observe(getViewLifecycleOwner(), ct -> updateMetricBufferTriggerText());
        viewModel.selectedBuffer.observe(getViewLifecycleOwner(), buf -> updateMetricBufferTriggerText());
        viewModel.weekPoints.observe(getViewLifecycleOwner(), this::renderChart);

        viewModel.initIfNeeded();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (viewModel != null) viewModel.refreshIfInvalidated();
    }

    private void schedulePendingMetricRestore() {
        if (binding == null) return;
        if (pendingDataset == null && pendingCalcType == null && pendingBuffer == null) return;
        if (pendingRestoreScheduled) return;
        pendingRestoreScheduled = true;
        binding.getRoot().post(() -> {
            pendingRestoreScheduled = false;
            if (binding == null) return;
            applyPendingMetricSelection();
        });
    }

    private void applyPendingMetricSelection() {
        List<String> datasets = viewModel.datasets.getValue();
        if (datasets == null || datasets.isEmpty()) return;

        if (pendingDataset != null) {
            String targetDs = pendingDataset;
            pendingDataset = null;
            if (datasets.contains(targetDs)) {
                if (!targetDs.equals(viewModel.selectedDataset.getValue())) {
                    viewModel.setSelectedDataset(targetDs);
                }
            } else {
                pendingCalcType = null;
                pendingBuffer = null;
                return;
            }
        }

        if (pendingCalcType != null) {
            List<String> cts = viewModel.calcTypes.getValue();
            if (cts != null && !cts.isEmpty()) {
                String targetCt = pendingCalcType;
                pendingCalcType = null;
                if (cts.contains(targetCt)) {
                    if (!targetCt.equals(viewModel.selectedCalcType.getValue())) {
                        viewModel.setSelectedCalcType(targetCt);
                    }
                } else {
                    pendingBuffer = null;
                    return;
                }
            }
        }

        if (pendingBuffer != null) {
            List<String> bufs = viewModel.buffers.getValue();
            if (bufs != null && !bufs.isEmpty()) {
                String targetBuf = pendingBuffer;
                pendingBuffer = null;
                if (bufs.contains(targetBuf) && !targetBuf.equals(viewModel.selectedBuffer.getValue())) {
                    viewModel.setSelectedBuffer(targetBuf);
                }
            }
        }
    }

    private void renderDatasetChips(@Nullable List<String> datasets) {
        binding.trendsDatasetChips.removeAllViews();
        if (datasets == null) return;
        String active = viewModel.selectedDataset.getValue();
        for (String ds : datasets) {
            Chip chip = buildCompactChip(ds, ds.equals(active));
            chip.setOnClickListener(v -> {
                pendingDataset = null;
                pendingCalcType = null;
                pendingBuffer = null;
                expandedDayDate = null;
                uiPrefs.edit()
                        .putString(KEY_DATASET, ds)
                        .remove(KEY_CALC_TYPE)
                        .remove(KEY_BUFFER)
                        .remove(KEY_EXPANDED_DAY)
                        .apply();
                viewModel.setSelectedDataset(ds);
            });
            binding.trendsDatasetChips.addView(chip);
        }
    }

    private Chip buildCompactChip(String label, boolean checked) {
        float dp = getResources().getDisplayMetrics().density;
        int primaryContainer = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorPrimaryContainer, 0xFFB0ECFF);
        int onPrimaryContainer = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF001F27);
        int surfaceVariant = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorSurfaceVariant, 0xFFDBE4E7);
        int onSurfaceVariant = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);
        int primary = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorPrimary, 0xFF00687C);
        int outlineVariant = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOutlineVariant, 0xFFBFC8CB);

        Chip chip = new Chip(requireContext());
        chip.setText(label);
        chip.setCheckable(true);
        chip.setChecked(checked);
        chip.setCheckedIconVisible(false);
        chip.setEnsureMinTouchTargetSize(false);
        chip.setChipMinHeight(34f * dp);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        chip.setChipCornerRadius(10f * dp);
        chip.setChipBackgroundColor(ColorStateList.valueOf(checked ? primaryContainer : surfaceVariant));
        chip.setTextColor(checked ? onPrimaryContainer : onSurfaceVariant);
        chip.setChipStrokeWidth(1f * dp);
        chip.setChipStrokeColor(ColorStateList.valueOf(checked ? primary : outlineVariant));
        return chip;
    }

    private void updateMetricBufferTriggerText() {
        String ct = viewModel.selectedCalcType.getValue();
        String buf = viewModel.selectedBuffer.getValue();
        if (ct == null && buf == null) {
            binding.tvActiveMetricBuffer.setText("No metric available");
            return;
        }
        String bufLabel = (buf == null || "-".equals(buf)) ? "Point" : buf;
        binding.tvActiveMetricBuffer.setText((ct != null ? ct : "Metric") + " · " + bufLabel);
    }

    private void showMetricBufferBottomSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        BottomSheetTrendsConfigBinding sheet =
                BottomSheetTrendsConfigBinding.inflate(getLayoutInflater());
        activeSheetBinding = sheet;

        String ds = viewModel.selectedDataset.getValue();
        sheet.tvSheetDatasetName.setText(ds != null ? "Dataset: " + ds : "Configure metric");

        List<String> calcTypes = viewModel.calcTypes.getValue();
        renderSheetCalcTypes(sheet, calcTypes != null ? calcTypes : Collections.emptyList());

        List<String> buffers = viewModel.buffers.getValue();
        renderSheetBuffers(sheet, buffers != null ? buffers : Collections.emptyList());

        sheet.btnSheetDone.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnDismissListener(d -> activeSheetBinding = null);
        dialog.setContentView(sheet.getRoot());
        dialog.show();
    }

    private void renderSheetCalcTypes(BottomSheetTrendsConfigBinding sheet, List<String> calcTypes) {
        sheet.sheetCalctypeChips.removeAllViews();
        String active = viewModel.selectedCalcType.getValue();
        for (String ct : calcTypes) {
            Chip chip = buildCompactChip(ct, ct.equals(active));
            chip.setOnClickListener(v -> {
                pendingCalcType = null;
                pendingBuffer = null;
                expandedDayDate = null;
                uiPrefs.edit()
                        .putString(KEY_CALC_TYPE, ct)
                        .remove(KEY_BUFFER)
                        .remove(KEY_EXPANDED_DAY)
                        .apply();
                viewModel.setSelectedCalcType(ct);
            });
            sheet.sheetCalctypeChips.addView(chip);
        }
    }

    private void renderSheetBuffers(BottomSheetTrendsConfigBinding sheet, List<String> buffers) {
        sheet.sheetBufferGroup.removeAllViews();
        String active = viewModel.selectedBuffer.getValue();
        for (String buf : buffers) {
            MaterialButton btn = new MaterialButton(requireContext(), null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            btn.setText("-".equals(buf) ? "Point" : buf);
            btn.setTextSize(12f);
            btn.setId(View.generateViewId());
            btn.setOnClickListener(v -> {
                pendingBuffer = null;
                uiPrefs.edit().putString(KEY_BUFFER, buf).apply();
                viewModel.setSelectedBuffer(buf);
            });
            sheet.sheetBufferGroup.addView(btn);
            if (buf.equals(active)) {
                sheet.sheetBufferGroup.check(btn.getId());
            }
        }
    }

    private void updateEmptyState(boolean loading, boolean empty) {
        binding.tvTrendsEmpty.setVisibility((!loading && empty) ? View.VISIBLE : View.GONE);
        binding.chartCard.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.periodSummaryStrip.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.weekBreakdownCard.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void renderChart(List<WeekPoint> points) {
        String previousWeekKey = (selectedWeekIdx >= 0 && selectedWeekIdx < currentPoints.size())
                ? currentPoints.get(selectedWeekIdx).weekKey
                : pendingWeekKey;
        currentPoints = points != null ? points : Collections.emptyList();
        boolean empty = currentPoints.isEmpty();
        updateEmptyState(Boolean.TRUE.equals(viewModel.isLoading.getValue()), empty);
        if (empty) {
            selectedWeekIdx = -1;
            return;
        }

        int preservedIdx = -1;
        if (previousWeekKey != null) {
            for (int i = 0; i < currentPoints.size(); i++) {
                if (previousWeekKey.equals(currentPoints.get(i).weekKey)) {
                    preservedIdx = i;
                    break;
                }
            }
        }
        int defaultIdx = currentPoints.size() - 1;
        for (int i = currentPoints.size() - 1; i >= 0; i--) {
            if (currentPoints.get(i).hasData) {
                defaultIdx = i;
                break;
            }
        }

        boolean hasPendingMetric = pendingDataset != null || pendingCalcType != null || pendingBuffer != null;
        if (preservedIdx >= 0) {
            selectedWeekIdx = preservedIdx;
            pendingWeekKey = null;
        } else {
            selectedWeekIdx = defaultIdx;
            if (!hasPendingMetric) {
                pendingWeekKey = null;
            }
        }

        WeekPoint selectedPoint = currentPoints.get(selectedWeekIdx);
        boolean dateInSelectedWeek = expandedDayDate != null
                && !expandedDayDate.isBefore(selectedPoint.weekStart)
                && !expandedDayDate.isAfter(selectedPoint.weekStart.plusDays(6));
        if (!dateInSelectedWeek) {
            expandedDayDate = null;
            if (!hasPendingMetric) {
                uiPrefs.edit().remove(KEY_EXPANDED_DAY).apply();
            }
        }
        if (!hasPendingMetric) {
            uiPrefs.edit().putString(KEY_WEEK_KEY, selectedPoint.weekKey).apply();
        }

        pushChartState();
        renderPeriodSummaryStrip(currentPoints);
        renderSelectedWeekDetails(selectedWeekIdx, selectedPoint);
    }

    private void selectWeekAt(int index) {
        selectedWeekIdx = index;
        pendingWeekKey = null;
        expandedDayDate = null;
        WeekPoint selectedPoint = currentPoints.get(index);
        uiPrefs.edit()
                .putString(KEY_WEEK_KEY, selectedPoint.weekKey)
                .remove(KEY_EXPANDED_DAY)
                .apply();
        pushChartState();
        renderSelectedWeekDetails(index, selectedPoint);
    }

    private void pushChartState() {
        if (currentPoints.isEmpty()) return;
        AggregationMode mode = viewModel.aggregation.getValue();
        boolean showBand = mode == null || mode == AggregationMode.MEAN;
        boolean useDailyRangeScale = mode != AggregationMode.TOTAL;
        binding.weeklyTrendChart.setData(
                currentPoints, selectedWeekIdx, showBand, barMode, useDailyRangeScale);

        String aggText;
        if (mode == AggregationMode.TOTAL) {
            aggText = "Sum";
        } else if (mode == AggregationMode.MIN) {
            aggText = "Min";
        } else if (mode == AggregationMode.MAX) {
            aggText = "Max";
        } else {
            aggText = "Mean";
        }
        binding.tvLegendAgg.setText(aggText);
        binding.legendBandGroup.setVisibility((showBand && !barMode) ? View.VISIBLE : View.GONE);
    }

    private void renderPeriodSummaryStrip(List<WeekPoint> points) {
        double sum = 0.0;
        int dataCount = 0;
        WeekPoint minPt = null;
        WeekPoint maxPt = null;
        for (WeekPoint p : points) {
            if (!p.hasData) continue;
            sum += p.displayValue;
            dataCount++;
            if (minPt == null || p.displayValue < minPt.displayValue) minPt = p;
            if (maxPt == null || p.displayValue > maxPt.displayValue) maxPt = p;
        }
        if (dataCount == 0 || minPt == null || maxPt == null) return;

        double avg = sum / dataCount;
        String unitSuffix = maxPt.unit.isEmpty() ? "" : " " + maxPt.unit;
        TimeWindow window = viewModel.timeWindow.getValue();
        String windowLabel = window != null ? window.label : "1M";

        binding.tvStatAvgLabel.setText(windowLabel + " Avg");
        binding.tvStatAvgVal.setText(formatNumber(avg) + unitSuffix);
        binding.tvStatLowLabel.setText("Low · " + minPt.weekLabel);
        binding.tvStatLowVal.setText(formatNumber(minPt.displayValue) + unitSuffix);
        binding.tvStatHighLabel.setText("High · " + maxPt.weekLabel);
        binding.tvStatHighVal.setText(formatNumber(maxPt.displayValue) + unitSuffix);
    }

    private void renderSelectedWeekDetails(int index, WeekPoint point) {
        DateTimeFormatter fullFmt = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault());
        LocalDate sunday = point.weekStart.plusDays(6);
        String fullRange = point.weekStart.format(fullFmt) + " – "
                + sunday.format(fullFmt) + ", " + sunday.getYear();
        binding.tvSelectedWeekHeader.setText(fullRange);

        if (!point.hasData) {
            binding.tvSelectedWeekMeta.setText(String.format(Locale.getDefault(),
                    "%s · No calculated exposures", point.weekKey));
            binding.tvSelectedWeekValue.setText("–");
            binding.tvSelectedWeekUnit.setVisibility(View.GONE);
            binding.tvSelectedWeekRange.setText("No exposure data this week");
        } else {
            binding.tvSelectedWeekMeta.setText(String.format(Locale.getDefault(),
                    "%s · %d/7 days calculated · %d trips",
                    point.weekKey, point.calculatedDays, point.totalTrips));
            binding.tvSelectedWeekValue.setText(formatNumber(point.displayValue));
            binding.tvSelectedWeekUnit.setText(point.unit);
            binding.tvSelectedWeekUnit.setVisibility(point.unit.isEmpty() ? View.GONE : View.VISIBLE);
            String unitSuffix = point.unit.isEmpty() ? "" : " " + point.unit;
            binding.tvSelectedWeekRange.setText(String.format(Locale.getDefault(),
                    "Weekly range: %s – %s%s", formatNumber(point.minValue), formatNumber(point.maxValue), unitSuffix));
        }

        renderDeltaText(index, point);

        boolean hasPrev = index > 0;
        boolean hasNext = index < currentPoints.size() - 1;
        binding.btnPrevWeek.setEnabled(hasPrev);
        binding.btnPrevWeek.setAlpha(hasPrev ? 1f : 0.3f);
        binding.btnNextWeek.setEnabled(hasNext);
        binding.btnNextWeek.setAlpha(hasNext ? 1f : 0.3f);

        renderDailyBreakdown(point);
    }

    private void renderDeltaText(int index, WeekPoint point) {
        int mutedColor = MaterialColors.getColor(
                requireView(), com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF525E63);
        int goodColor = MaterialColors.getColor(
                requireView(), com.google.android.material.R.attr.colorSecondary, 0xFF006D35);
        int warnColor = MaterialColors.getColor(
                requireView(), com.google.android.material.R.attr.colorError, 0xFFB45309);

        if (!point.hasData) {
            binding.tvSelectedWeekDelta.setText("No data this week");
            binding.tvSelectedWeekDelta.setTextColor(mutedColor);
            return;
        }
        int prevIdx = -1;
        for (int i = index - 1; i >= 0; i--) {
            if (currentPoints.get(i).hasData) {
                prevIdx = i;
                break;
            }
        }
        if (prevIdx < 0) {
            binding.tvSelectedWeekDelta.setText(
                    index == 0 ? "First week in window" : "No prior data in window");
            binding.tvSelectedWeekDelta.setTextColor(mutedColor);
            return;
        }
        WeekPoint prevPoint = currentPoints.get(prevIdx);
        int skippedWeeks = (index - prevIdx) - 1;
        String priorRef = skippedWeeks > 0
                ? String.format(Locale.getDefault(), "vs %s (%d %s skipped)",
                prevPoint.weekLabel, skippedWeeks, skippedWeeks == 1 ? "wk" : "wks")
                : "vs prior wk";

        double prevVal = prevPoint.displayValue;
        if (Math.abs(prevVal) < 1e-6) {
            binding.tvSelectedWeekDelta.setText("– " + priorRef);
            binding.tvSelectedWeekDelta.setTextColor(mutedColor);
            return;
        }
        double pct = ((point.displayValue - prevVal) / Math.abs(prevVal)) * 100.0;
        if (Math.abs(pct) <= 0.5) {
            binding.tvSelectedWeekDelta.setText("Unchanged " + priorRef);
            binding.tvSelectedWeekDelta.setTextColor(mutedColor);
            return;
        }
        String arrow = pct > 0 ? "↑ +" : "↓ ";
        binding.tvSelectedWeekDelta.setText(
                String.format(Locale.getDefault(), "%s%.1f%% %s", arrow, pct, priorRef));
        String ds = viewModel.selectedDataset.getValue();
        boolean lowerIsBetter = isLowerBetterDataset(ds);
        boolean favorable = lowerIsBetter ? pct < 0 : pct > 0;
        binding.tvSelectedWeekDelta.setTextColor(favorable ? goodColor : warnColor);
    }

    private void renderDailyBreakdown(WeekPoint point) {
        binding.tvBreakdownSubtitle.setText(String.format(Locale.getDefault(),
                "%d of 7 days calculated · %d trips", point.calculatedDays, point.totalTrips));
        binding.tvBreakdownWeekLabel.setText(point.weekLabel);
        binding.weekDaysContainer.removeAllViews();

        Map<LocalDate, DayExposure> byDate = new HashMap<>();
        for (DayExposure d : point.days) {
            byDate.put(d.date, d);
        }

        String ds = viewModel.selectedDataset.getValue();
        String ct = viewModel.selectedCalcType.getValue();
        String buf = viewModel.selectedBuffer.getValue();
        String unitSuffix = point.unit.isEmpty() ? "" : " " + point.unit;

        double weekMean = 0.0;
        double weekMin = Double.POSITIVE_INFINITY;
        double weekMax = Double.NEGATIVE_INFINITY;
        int count = 0;
        for (DayExposure d : point.days) {
            DayMetricValue m = (ds != null && ct != null && buf != null) ? d.find(ds, ct, buf) : null;
            if (m != null) {
                weekMean += m.value;
                if (m.value < weekMin) weekMin = m.value;
                if (m.value > weekMax) weekMax = m.value;
                count++;
            }
        }
        if (count > 0) weekMean /= count;
        final double scaleMin = (count > 0 && weekMin < 0) ? weekMin * 1.12 : 0.0;
        final double scaleMax = (count > 0 && weekMax < 0)
                ? Math.max(weekMax * 0.88, scaleMin + 1e-6)
                : Math.max(point.maxValue * 1.12, scaleMin + 1e-6);
        final double scaleSpan = Math.max(scaleMax - scaleMin, 1e-6);
        final double meanRatio = Math.min(1.0, Math.max(0.0, (weekMean - scaleMin) / scaleSpan));

        DateTimeFormatter dayFmt = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault());
        float dp = getResources().getDisplayMetrics().density;
        int primaryColor = MaterialColors.getColor(
                requireView(), com.google.android.material.R.attr.colorPrimary, 0xFF00687C);
        int surfaceVariant = MaterialColors.getColor(
                requireView(), com.google.android.material.R.attr.colorSurfaceVariant, 0xFFDBE4E7);
        int mutedColor = MaterialColors.getColor(
                requireView(), com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF525E63);
        int goodColor = MaterialColors.getColor(
                requireView(), com.google.android.material.R.attr.colorSecondary, 0xFF006D35);
        int warnColor = MaterialColors.getColor(
                requireView(), com.google.android.material.R.attr.colorError, 0xFFB45309);
        boolean lowerIsBetter = isLowerBetterDataset(ds);

        for (int offset = 0; offset < 7; offset++) {
            LocalDate date = point.weekStart.plusDays(offset);
            DayExposure day = byDate.get(date);
            DayMetricValue val = (day != null && ds != null && ct != null && buf != null)
                    ? day.find(ds, ct, buf) : null;

            ItemWeeklyDayRowBinding row = ItemWeeklyDayRowBinding.inflate(
                    getLayoutInflater(), binding.weekDaysContainer, false);
            row.tvDayDate.setText(date.format(dayFmt));
            row.dayRowDivider.setVisibility(offset == 6 ? View.GONE : View.VISIBLE);

            if (day == null || val == null) {
                row.tvDayTrips.setText("No calculated trips");
                row.tvDayValue.setText("–");
                row.tvDayValue.setTextColor(mutedColor);
                row.ivDayExpand.setVisibility(View.GONE);
                row.dayBarRow.setVisibility(View.GONE);
                row.dayRowHeader.setAlpha(0.55f);
                binding.weekDaysContainer.addView(row.getRoot());
                continue;
            }

            row.tvDayTrips.setText(String.format(Locale.getDefault(),
                    "%d %s", day.tripCount, day.tripCount == 1 ? "trip" : "trips"));
            row.tvDayValue.setText(formatNumber(val.value) + unitSuffix);

            GradientDrawable trackBg = new GradientDrawable();
            trackBg.setCornerRadius(4f * dp);
            trackBg.setColor(surfaceVariant);
            row.dayBarTrack.setBackground(trackBg);

            GradientDrawable fillBg = new GradientDrawable();
            fillBg.setCornerRadius(4f * dp);
            fillBg.setColor(primaryColor);
            row.dayBarFill.setBackground(fillBg);

            final double fillRatio = Math.min(1.0, Math.max(0.04, (val.value - scaleMin) / scaleSpan));
            row.dayBarTrack.post(() -> {
                int trackW = row.dayBarTrack.getWidth();
                if (trackW <= 0) return;
                ViewGroup.LayoutParams fillLp = row.dayBarFill.getLayoutParams();
                fillLp.width = Math.max(4, (int) Math.round(trackW * fillRatio));
                row.dayBarFill.setLayoutParams(fillLp);
                row.dayBarMeanTick.setTranslationX((float) (trackW * meanRatio));
            });

            if (Math.abs(weekMean) > 1e-6) {
                double diffPct = ((val.value - weekMean) / Math.abs(weekMean)) * 100.0;
                if (Math.abs(diffPct) < 2.0) {
                    row.tvDayDelta.setText("Near avg");
                    row.tvDayDelta.setTextColor(mutedColor);
                } else {
                    String sign = diffPct > 0 ? "+" : "";
                    row.tvDayDelta.setText(String.format(Locale.getDefault(), "%s%.0f%% vs avg", sign, diffPct));
                    boolean favorable = lowerIsBetter ? diffPct < 0 : diffPct > 0;
                    row.tvDayDelta.setTextColor(favorable ? goodColor : warnColor);
                }
            } else {
                row.tvDayDelta.setText("");
            }

            boolean isExpanded = date.equals(expandedDayDate);
            row.dayBuffersExpanded.setVisibility(isExpanded ? View.VISIBLE : View.GONE);
            row.ivDayExpand.setRotation(isExpanded ? 180f : 0f);
            if (isExpanded) {
                populateBufferSensitivity(row.dayBuffersExpanded, day, ds, ct, buf, dp);
            }

            row.dayRowHeader.setOnClickListener(v -> {
                expandedDayDate = date.equals(expandedDayDate) ? null : date;
                if (expandedDayDate != null) {
                    uiPrefs.edit().putString(KEY_EXPANDED_DAY, expandedDayDate.toString()).apply();
                } else {
                    uiPrefs.edit().remove(KEY_EXPANDED_DAY).apply();
                }
                renderDailyBreakdown(point);
            });

            binding.weekDaysContainer.addView(row.getRoot());
        }
    }

    private void populateBufferSensitivity(
            LinearLayout container,
            DayExposure day,
            String ds,
            String ct,
            String activeBuf,
            float dp) {
        container.removeAllViews();

        List<DayMetricValue> matches = new ArrayList<>();
        double maxAbs = 1e-6;
        for (DayMetricValue m : day.metrics) {
            if (m.dataset.equals(ds) && m.calcType.equals(ct)) {
                matches.add(m);
                maxAbs = Math.max(maxAbs, Math.abs(m.value));
            }
        }
        if (matches.isEmpty()) return;

        int surfaceVariant = MaterialColors.getColor(
                requireView(), com.google.android.material.R.attr.colorSurfaceVariant, 0xFFDBE4E7);
        int primary = MaterialColors.getColor(
                requireView(), com.google.android.material.R.attr.colorPrimary, 0xFF00687C);
        int onSurface = MaterialColors.getColor(
                requireView(), com.google.android.material.R.attr.colorOnSurface, 0xFF191C1D);
        int onSurfaceVariant = MaterialColors.getColor(
                requireView(), com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);

        GradientDrawable drawerBg = new GradientDrawable();
        drawerBg.setCornerRadius(10f * dp);
        drawerBg.setColor(Color.argb(95, Color.red(surfaceVariant),
                Color.green(surfaceVariant), Color.blue(surfaceVariant)));
        container.setBackground(drawerBg);
        int pad = Math.round(10f * dp);
        container.setPadding(pad, Math.round(8f * dp), pad, Math.round(8f * dp));

        for (DayMetricValue m : matches) {
            boolean isActive = m.buffer.equals(activeBuf);
            LinearLayout rowWrap = new LinearLayout(requireContext());
            rowWrap.setOrientation(LinearLayout.VERTICAL);
            rowWrap.setPadding(0, Math.round(4f * dp), 0, Math.round(4f * dp));

            LinearLayout line = new LinearLayout(requireContext());
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);

            TextView left = new TextView(requireContext());
            left.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            left.setText("-".equals(m.buffer) ? "Point buffer" : m.buffer + " buffer");
            left.setTextSize(12f);
            left.setTypeface(null, isActive ? Typeface.BOLD : Typeface.NORMAL);
            left.setTextColor(isActive ? primary : onSurfaceVariant);

            TextView right = new TextView(requireContext());
            String unit = m.unit.isEmpty() ? "" : " " + m.unit;
            right.setText(formatNumber(m.value) + unit);
            right.setTextSize(12f);
            right.setTypeface(null, isActive ? Typeface.BOLD : Typeface.NORMAL);
            right.setTextColor(isActive ? primary : onSurface);
            right.setFontFeatureSettings("tnum");

            line.addView(left);
            line.addView(right);
            rowWrap.addView(line);

            LinearLayout miniTrack = new LinearLayout(requireContext());
            LinearLayout.LayoutParams trkLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.round(4f * dp));
            trkLp.topMargin = Math.round(4f * dp);
            miniTrack.setLayoutParams(trkLp);
            GradientDrawable trkBg = new GradientDrawable();
            trkBg.setCornerRadius(2f * dp);
            trkBg.setColor(Color.argb(90, Color.red(onSurfaceVariant),
                    Color.green(onSurfaceVariant), Color.blue(onSurfaceVariant)));
            miniTrack.setBackground(trkBg);

            float ratio = (float) Math.max(0.06, Math.min(1.0, Math.abs(m.value) / maxAbs));
            View miniFill = new View(requireContext());
            miniFill.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, ratio));
            GradientDrawable fillBg = new GradientDrawable();
            fillBg.setCornerRadius(2f * dp);
            fillBg.setColor(isActive ? primary : onSurfaceVariant);
            miniFill.setBackground(fillBg);

            View miniSpacer = new View(requireContext());
            miniSpacer.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f - ratio));

            miniTrack.addView(miniFill);
            miniTrack.addView(miniSpacer);
            rowWrap.addView(miniTrack);

            container.addView(rowWrap);
        }
    }

    private static boolean isLowerBetterDataset(@Nullable String ds) {
        if (ds == null) return true;
        String lower = ds.toLowerCase(Locale.ROOT);
        return !(lower.contains("ndvi") || lower.contains("gvi")
                || lower.contains("green") || lower.contains("park"));
    }

    private static String formatNumber(double v) {
        return Math.abs(v) < 10.0
                ? new DecimalFormat("0.##").format(v)
                : new DecimalFormat("#,##0.##").format(v);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        activeSheetBinding = null;
        binding = null;
    }
}
