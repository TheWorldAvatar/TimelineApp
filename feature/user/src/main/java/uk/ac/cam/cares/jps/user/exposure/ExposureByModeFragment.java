package uk.ac.cam.cares.jps.user.exposure;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.chip.Chip;
import com.google.android.material.color.MaterialColors;

import java.text.DecimalFormat;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import dagger.hilt.android.AndroidEntryPoint;
import uk.ac.cam.cares.jps.ui.base.AppDrawerHost;
import uk.ac.cam.cares.jps.user.R;
import uk.ac.cam.cares.jps.user.databinding.FragmentExposureByModeBinding;
import uk.ac.cam.cares.jps.user.databinding.ItemJoinedSegmentRowBinding;
import uk.ac.cam.cares.jps.user.databinding.ItemModeBreakdownCardBinding;
import uk.ac.cam.cares.jps.user.exposure.ExposureByModeViewModel.BreakdownSnapshot;
import uk.ac.cam.cares.jps.user.exposure.ExposureByModeViewModel.JoinedSegmentItem;
import uk.ac.cam.cares.jps.user.exposure.ExposureByModeViewModel.MetricOption;
import uk.ac.cam.cares.jps.user.exposure.ExposureByModeViewModel.ModeStat;
import uk.ac.cam.cares.jps.user.exposure.ExposureByModeViewModel.RangeScope;

@AndroidEntryPoint
public class ExposureByModeFragment extends Fragment {

    private FragmentExposureByModeBinding binding;
    private ExposureByModeViewModel viewModel;

    private static final DecimalFormat DEC_2 = new DecimalFormat("#,##0.##");
    private static final DecimalFormat DEC_1 = new DecimalFormat("#,##0.#");
    private static final DateTimeFormatter SHORT_DATE_FMT =
            DateTimeFormatter.ofPattern("d MMM", Locale.getDefault());

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentExposureByModeBinding.inflate(inflater, container, false);
        viewModel = new ViewModelProvider(requireActivity()).get(ExposureByModeViewModel.class);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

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

        binding.modeTopAppbar.setNavigationOnClickListener(v -> {
            if (getActivity() instanceof AppDrawerHost) {
                ((AppDrawerHost) getActivity()).openNavigationDrawer();
            }
        });
        binding.btnRefreshMode.setOnClickListener(v -> viewModel.refresh());
        binding.btnPrevDay.setOnClickListener(v -> viewModel.previousPeriod());
        binding.btnNextDay.setOnClickListener(v -> viewModel.nextPeriod());

        RangeScope currentScope = viewModel.rangeScope.getValue();
        if (currentScope == RangeScope.SEVEN_DAYS) binding.rangeToggleGroup.check(R.id.btn_range_7d);
        else if (currentScope == RangeScope.THIRTY_DAYS) binding.rangeToggleGroup.check(R.id.btn_range_30d);
        else binding.rangeToggleGroup.check(R.id.btn_range_day);

        binding.rangeToggleGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            if (checkedId == R.id.btn_range_7d) viewModel.setRangeScope(RangeScope.SEVEN_DAYS);
            else if (checkedId == R.id.btn_range_30d) viewModel.setRangeScope(RangeScope.THIRTY_DAYS);
            else viewModel.setRangeScope(RangeScope.DAY);
        });

        binding.modeShareBar.setOnModeSelectedListener(modeKey -> viewModel.toggleModeFilter(modeKey));

        viewModel.isLoading.observe(getViewLifecycleOwner(), loading ->
                binding.progressModeLoading.setVisibility(Boolean.TRUE.equals(loading) ? View.VISIBLE : View.GONE));

        viewModel.statusText.observe(getViewLifecycleOwner(), status -> {
            boolean show = status != null && !status.isEmpty();
            binding.tvModeStatus.setVisibility(show ? View.VISIBLE : View.GONE);
            binding.tvModeStatus.setText(show ? status : "");
        });

        viewModel.snapshot.observe(getViewLifecycleOwner(), this::renderSnapshot);
        viewModel.loadIfNeeded();
    }

    private void renderSnapshot(@Nullable BreakdownSnapshot snap) {
        if (binding == null || snap == null) return;

        binding.tvScopeDateTitle.setText(snap.scopeTitle);
        binding.tvScopeMeta.setText(snap.scopeMeta);
        binding.btnPrevDay.setEnabled(snap.canGoPrev);
        binding.btnPrevDay.setAlpha(snap.canGoPrev ? 1.0f : 0.35f);
        binding.btnNextDay.setEnabled(snap.canGoNext);
        binding.btnNextDay.setAlpha(snap.canGoNext ? 1.0f : 0.35f);

        renderDatasetChips(snap.datasets, snap.selectedDataset);
        renderMetricChips(snap.metricOptions, snap.selectedMetric);

        boolean hasData = !snap.modeStats.isEmpty() && snap.selectedMetric != null;
        binding.cardModeHero.setVisibility(hasData ? View.VISIBLE : View.GONE);
        binding.llModeCards.setVisibility(hasData ? View.VISIBLE : View.GONE);
        binding.cardJoinedSegments.setVisibility(hasData ? View.VISIBLE : View.GONE);
        binding.tvModeEmpty.setVisibility(hasData ? View.GONE : View.VISIBLE);

        if (!hasData) return;

        MetricOption metric = snap.selectedMetric;
        binding.tvHeroHeadline.setText(metric.dataset + " · " + metric.shortLabel());
        binding.tvHeroSubhead.setText(metric.isAverage
                ? "Time-weighted exposure load (%) vs time share"
                : "Total accumulated exposure (%) vs time share");
        binding.modeShareBar.setData(snap.modeStats, snap.activeModeFilter);

        boolean hasInsight = snap.insightText != null && !snap.insightText.isEmpty();
        binding.tvInsightCallout.setVisibility(hasInsight ? View.VISIBLE : View.GONE);
        binding.tvInsightCallout.setText(snap.insightText);

        renderModeCards(snap.modeStats, snap.activeModeFilter);
        renderSegmentModeFilterChips(snap.modeStats, snap.activeModeFilter);
        renderJoinedSegments(snap.segments);
    }

    private void renderDatasetChips(List<String> datasets, String selectedDataset) {
        binding.chipGroupDatasets.removeAllViews();
        for (String ds : datasets) {
            Chip chip = buildCompactFilterChip(ds, ds.equals(selectedDataset));
            chip.setOnClickListener(v -> viewModel.selectDataset(ds));
            binding.chipGroupDatasets.addView(chip);
        }
    }

    private void renderMetricChips(List<MetricOption> options, @Nullable MetricOption selected) {
        binding.chipGroupMetrics.removeAllViews();
        String activeKey = selected != null ? selected.key() : "";
        for (MetricOption opt : options) {
            Chip chip = buildCompactFilterChip(opt.shortLabel(), opt.key().equals(activeKey));
            chip.setOnClickListener(v -> viewModel.selectMetricKey(opt.key()));
            binding.chipGroupMetrics.addView(chip);
        }
    }

    private void renderSegmentModeFilterChips(List<ModeStat> stats, @Nullable String activeFilter) {
        binding.chipGroupSegmentModes.removeAllViews();
        Chip allChip = buildCompactFilterChip("All modes", activeFilter == null);
        allChip.setOnClickListener(v -> viewModel.toggleModeFilter(null));
        binding.chipGroupSegmentModes.addView(allChip);

        for (ModeStat st : stats) {
            Chip chip = buildCompactFilterChip(st.label, st.modeKey.equals(activeFilter));
            chip.setOnClickListener(v -> viewModel.toggleModeFilter(st.modeKey));
            binding.chipGroupSegmentModes.addView(chip);
        }
    }

    private Chip buildCompactFilterChip(String label, boolean selected) {
        Chip chip = new Chip(requireContext());
        chip.setText(label);
        chip.setCheckable(true);
        chip.setChecked(selected);
        chip.setEnsureMinTouchTargetSize(false);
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
        int outline = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOutlineVariant, 0xFFBFC8CB);

        chip.setChipBackgroundColor(ColorStateList.valueOf(selected ? primaryContainer : surfaceVariant));
        chip.setTextColor(selected ? onPrimaryContainer : onSurfaceVariant);
        chip.setChipStrokeColor(ColorStateList.valueOf(selected ? primary : outline));
        chip.setChipStrokeWidth(dp(1));
        chip.setChipCornerRadius(dp(10));
        return chip;
    }

    private void renderModeCards(List<ModeStat> stats, @Nullable String activeFilter) {
        binding.llModeCards.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        int outline = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOutlineVariant, 0xFFBFC8CB);

        for (ModeStat stat : stats) {
            ItemModeBreakdownCardBinding cardBinding =
                    ItemModeBreakdownCardBinding.inflate(inflater, binding.llModeCards, false);

            boolean selected = stat.modeKey.equals(activeFilter);
            cardBinding.getRoot().setStrokeColor(selected ? stat.color : outline);
            cardBinding.getRoot().setStrokeWidth(dp(selected ? 2 : 1));
            cardBinding.getRoot().setAlpha((activeFilter == null || selected) ? 1.0f : 0.62f);
            cardBinding.getRoot().setOnClickListener(v -> viewModel.toggleModeFilter(stat.modeKey));

            cardBinding.ivModeIcon.setImageResource(iconResForMode(stat.modeKey));
            cardBinding.ivModeIcon.setColorFilter(stat.color);
            GradientDrawable iconBg = new GradientDrawable();
            iconBg.setCornerRadius(dp(11));
            iconBg.setColor(Color.argb(32, Color.red(stat.color),
                    Color.green(stat.color), Color.blue(stat.color)));
            cardBinding.ivModeIcon.setBackground(iconBg);

            cardBinding.tvModeName.setText(stat.label);
            cardBinding.tvModeSegCount.setText(String.format(Locale.getDefault(),
                    "%d segment%s", stat.segmentCount, stat.segmentCount == 1 ? "" : "s"));

            cardBinding.tvModeSharePct.setText(String.format(Locale.getDefault(),
                    "%.0f%%", stat.exposureSharePct));
            cardBinding.tvModeSharePct.setTextColor(stat.color);

            String unitSuffix = stat.unit.isEmpty() ? "" : " " + stat.unit;
            String valLabel = stat.isAverage
                    ? DEC_2.format(stat.attributedValue) + unitSuffix + " avg"
                    : DEC_1.format(stat.attributedValue) + unitSuffix;
            cardBinding.tvModeValue.setText(valLabel);

            cardBinding.viewShareTrack.post(() -> {
                int trackWidth = cardBinding.viewShareTrack.getWidth();
                if (trackWidth <= 0) return;
                ViewGroup.LayoutParams lp = cardBinding.viewShareFill.getLayoutParams();
                lp.width = Math.max(dp(6), Math.round(trackWidth * (float) (stat.exposureSharePct / 100.0)));
                cardBinding.viewShareFill.setLayoutParams(lp);
            });
            GradientDrawable fillBg = new GradientDrawable();
            fillBg.setCornerRadius(dp(3));
            fillBg.setColor(stat.color);
            cardBinding.viewShareFill.setBackground(fillBg);

            cardBinding.tvModeTime.setText(String.format(Locale.getDefault(),
                    "%s (%.0f%%)", formatDuration(stat.totalDurationMs), stat.timeSharePct));

            if (stat.isAverage) {
                cardBinding.tvModeRateMin.setText("Peak " + DEC_2.format(stat.peakValue) + unitSuffix);
            } else {
                cardBinding.tvModeRateMin.setText(DEC_2.format(stat.ratePerMin) + " /min");
            }

            if ("still".equals(stat.modeKey) || stat.totalDistanceMeters <= 0) {
                cardBinding.tvModeRateKm.setText("Stationary stay");
            } else if (stat.isAverage) {
                cardBinding.tvModeRateKm.setText(formatDistance(stat.totalDistanceMeters));
            } else {
                cardBinding.tvModeRateKm.setText(String.format(Locale.getDefault(),
                        "%s /km · %s", DEC_2.format(stat.ratePerKm),
                        formatDistance(stat.totalDistanceMeters)));
            }

            if (stat.intensityMultiplier >= 1.2) {
                cardBinding.tvModeIntensityBadge.setVisibility(View.VISIBLE);
                cardBinding.tvModeIntensityBadge.setText(String.format(Locale.getDefault(),
                        "%.1f× avg rate", stat.intensityMultiplier));
            } else {
                cardBinding.tvModeIntensityBadge.setVisibility(View.GONE);
            }

            binding.llModeCards.addView(cardBinding.getRoot());
        }
    }

    private void renderJoinedSegments(List<JoinedSegmentItem> segments) {
        binding.llJoinedSegments.removeAllViews();
        binding.tvSegmentsHeader.setText(String.format(Locale.getDefault(),
                "Contributing Segments (%d)", segments.size()));

        LayoutInflater inflater = LayoutInflater.from(requireContext());
        for (int i = 0; i < segments.size(); i++) {
            JoinedSegmentItem item = segments.get(i);
            ItemJoinedSegmentRowBinding row =
                    ItemJoinedSegmentRowBinding.inflate(inflater, binding.llJoinedSegments, false);

            row.ivSegModeIcon.setImageResource(iconResForMode(item.modeKey));
            row.ivSegModeIcon.setColorFilter(item.modeColor);
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setCornerRadius(dp(9));
            badgeBg.setColor(Color.argb(30, Color.red(item.modeColor),
                    Color.green(item.modeColor), Color.blue(item.modeColor)));
            row.ivSegModeIcon.setBackground(badgeBg);

            row.tvSegTitle.setText(item.title);
            String distPart = ("still".equals(item.modeKey) || item.distanceMeters <= 0)
                    ? "Stay"
                    : formatDistance(item.distanceMeters);
            row.tvSegTimeMeta.setText(String.format(Locale.getDefault(),
                    "%s · %s · %s · %s",
                    item.date.format(SHORT_DATE_FMT), item.timeRange,
                    formatDuration(item.durationMs), distPart));

            String unitSuffix = item.unit.isEmpty() ? "" : " " + item.unit;
            row.tvSegValue.setText(DEC_2.format(item.value) + unitSuffix);
            if (item.isAverage) {
                row.tvSegIntensity.setText(item.modeLabel);
            } else if (item.ratePerKm > 0) {
                row.tvSegIntensity.setText(DEC_2.format(item.ratePerMin) + "/min · "
                        + DEC_1.format(item.ratePerKm) + "/km");
            } else {
                row.tvSegIntensity.setText(DEC_2.format(item.ratePerMin) + " /min");
            }

            if (i < segments.size() - 1) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) row.getRoot().getLayoutParams();
                lp.bottomMargin = dp(6);
                row.getRoot().setLayoutParams(lp);
            }
            binding.llJoinedSegments.addView(row.getRoot());
        }
    }

    private int iconResForMode(String modeKey) {
        switch (modeKey) {
            case "walking": return R.drawable.ic_mode_walking;
            case "vehicle": return R.drawable.ic_mode_vehicle;
            case "bike": return R.drawable.ic_mode_cycling;
            default: return R.drawable.ic_mode_dwell;
        }
    }

    private String formatDuration(long ms) {
        long min = Math.max(1L, Math.round(ms / 60_000.0));
        if (min >= 60) return (min / 60) + "h " + (min % 60) + "m";
        return min + " min";
    }

    private String formatDistance(int meters) {
        if (meters >= 1000) {
            return String.format(Locale.getDefault(), "%.1f km", meters / 1000.0);
        }
        return meters + " m";
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
