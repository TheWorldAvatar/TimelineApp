package uk.ac.cam.cares.jps.user.exposure;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.color.MaterialColors;

import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import dagger.hilt.android.AndroidEntryPoint;
import uk.ac.cam.cares.jps.ui.base.AppDrawerHost;
import uk.ac.cam.cares.jps.user.R;
import uk.ac.cam.cares.jps.user.databinding.BottomSheetTripPickerBinding;
import uk.ac.cam.cares.jps.user.databinding.FragmentCompareTripsBinding;
import uk.ac.cam.cares.jps.user.exposure.CompareTripsViewModel.ComparableTrip;
import uk.ac.cam.cares.jps.user.exposure.CompareTripsViewModel.MetricEntry;

@AndroidEntryPoint
public class CompareTripsFragment extends Fragment {

    private FragmentCompareTripsBinding binding;
    private CompareTripsViewModel viewModel;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentCompareTripsBinding.inflate(inflater, container, false);
        viewModel = new ViewModelProvider(requireActivity()).get(CompareTripsViewModel.class);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        final int initLeft = binding.getRoot().getPaddingLeft();
        final int initTop = binding.getRoot().getPaddingTop();
        final int initRight = binding.getRoot().getPaddingRight();
        final int initBottom = binding.getRoot().getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(
                    initLeft + bars.left,
                    initTop + bars.top,
                    initRight + bars.right,
                    initBottom + bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(binding.getRoot());

        binding.compareTopAppbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_profile && getActivity() instanceof AppDrawerHost) {
                ((AppDrawerHost) getActivity()).openProfileDialog(getParentFragmentManager());
                return true;
            }
            return false;
        });

        binding.compareTopAppbar.setNavigationOnClickListener(v -> {
            if (getActivity() instanceof AppDrawerHost) {
                ((AppDrawerHost) getActivity()).openNavigationDrawer();
            }
        });

        View.OnClickListener openPicker = v -> showTripPickerBottomSheet();
        binding.btnOpenTripPicker.setOnClickListener(openPicker);
        binding.btnAddTripInline.setOnClickListener(openPicker);
        binding.btnEmptySelectTrips.setOnClickListener(openPicker);
        binding.btnRefreshCompare.setOnClickListener(v -> viewModel.refreshSelectedTrips());

        viewModel.selectedTrips.observe(getViewLifecycleOwner(), trips -> renderAll());
        viewModel.datasets.observe(getViewLifecycleOwner(), datasets -> renderDatasetChips());
        viewModel.selectedDataset.observe(getViewLifecycleOwner(), ds -> renderAll());
        viewModel.buffers.observe(getViewLifecycleOwner(), buffers -> renderBufferToggle());
        viewModel.selectedBuffer.observe(getViewLifecycleOwner(), buf -> renderComparisonCards());

        viewModel.initIfNeeded();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (viewModel != null) {
            viewModel.refreshIfInvalidated();
        }
    }

    /** Time the day's exposure was calculated over, e.g. "3 h 20 min"; null if not known. */
    @Nullable
    private String durationText(ComparableTrip trip) {
        long minutes = Math.round(viewModel.getCalculatedMs(trip.date) / 60000.0);
        if (minutes <= 0) return null;
        if (minutes < 60) return minutes + " min";
        return (minutes / 60) + " h" + (minutes % 60 == 0 ? "" : " " + (minutes % 60) + " min");
    }

    /** Date with the calculated time in bold on a second line, so it sits next to the value. */
    private CharSequence dateWithDuration(ComparableTrip trip, int durationColor) {
        String duration = durationText(trip);
        SpannableStringBuilder text = new SpannableStringBuilder(trip.dateLabel);
        text.append('\n');
        int start = text.length();
        text.append(duration != null ? "over " + duration : "time unknown");
        text.setSpan(new StyleSpan(Typeface.BOLD), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new ForegroundColorSpan(durationColor), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    /** True if the longest calculated time is at least 25% longer than the shortest. */
    private boolean durationsDiffer(List<ComparableTrip> trips) {
        long min = Long.MAX_VALUE;
        long max = 0L;
        for (ComparableTrip trip : trips) {
            long ms = viewModel.getCalculatedMs(trip.date);
            if (ms <= 0) continue;
            min = Math.min(min, ms);
            max = Math.max(max, ms);
        }
        return max > 0 && max >= min * 1.25;
    }

    private List<ComparableTrip> readyTrips(List<ComparableTrip> selected) {
        List<ComparableTrip> ready = new ArrayList<>();
        if (selected == null) return ready;
        for (ComparableTrip t : selected) {
            if (t.hasMetrics()) {  // stale metrics stay visible while refreshing
                ready.add(t);
            }
        }
        return ready;
    }

    private void renderAll() {
        if (binding == null) return;
        List<ComparableTrip> selected = viewModel.selectedTrips.getValue();
        if (selected == null) selected = new ArrayList<>();

        binding.btnOpenTripPicker.setText(
                String.format(Locale.getDefault(), "Days (%d/%d)",
                        selected.size(), CompareTripsViewModel.MAX_SELECTED_TRIPS));
        binding.btnAddTripInline.setVisibility(
                selected.size() < CompareTripsViewModel.MAX_SELECTED_TRIPS ? View.VISIBLE : View.GONE);

        renderSelectedTripStrip(selected);

        List<ComparableTrip> ready = readyTrips(selected);
        boolean canCompare = ready.size() >= 2;
        binding.emptyCompareCard.setVisibility(canCompare ? View.GONE : View.VISIBLE);
        binding.comparisonContentGroup.setVisibility(canCompare ? View.VISIBLE : View.GONE);

        if (canCompare) {
            renderDatasetChips();
            renderBufferToggle();
            renderComparisonCards();
            renderMetricsMatrix(ready);
        }
    }

    private void renderSelectedTripStrip(List<ComparableTrip> selected) {
        binding.selectedTripsContainer.removeAllViews();
        if (selected.isEmpty()) return;

        int surface = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorSurface, Color.WHITE);
        int outlineVariant = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOutlineVariant, 0xFFBFC8CB);
        int onSurface = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOnSurface, 0xFF191C1D);
        int onSurfaceVariant = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);
        int primary = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorPrimary, 0xFF00687C);
        int errorColor = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorError, 0xFFBA1A1A);

        // Render selected dates stacked vertically (full-width cards for readable summaries)
        for (int idx = 0; idx < selected.size(); idx++) {
            ComparableTrip trip = selected.get(idx);
            int seriesColor = TripPickerAdapter.SERIES_COLORS[idx % TripPickerAdapter.SERIES_COLORS.length];

            MaterialCardView card = new MaterialCardView(requireContext());
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (idx < selected.size() - 1) {
                cardLp.bottomMargin = dp(8);
            }
            card.setLayoutParams(cardLp);
            card.setCardBackgroundColor(surface);
            card.setRadius(dp(14));
            card.setCardElevation(0f);
            card.setStrokeWidth(dp(idx == 0 ? 2 : 1));
            card.setStrokeColor(idx == 0 ? seriesColor : outlineVariant);

            LinearLayout row = new LinearLayout(requireContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(6), dp(10));

            TextView badge = new TextView(requireContext());
            badge.setLayoutParams(new LinearLayout.LayoutParams(dp(28), dp(28)));
            badge.setGravity(Gravity.CENTER);
            badge.setText(TripPickerAdapter.SLOT_LETTERS[idx]);
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            badge.setTypeface(null, Typeface.BOLD);
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setCornerRadius(dp(8));
            badgeBg.setColor(seriesColor);
            badge.setBackground(badgeBg);
            row.addView(badge);

            LinearLayout infoCol = new LinearLayout(requireContext());
            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            colLp.setMarginStart(dp(10));
            infoCol.setLayoutParams(colLp);
            infoCol.setOrientation(LinearLayout.VERTICAL);

            // Top line: Date + Baseline / Set as Baseline A / Retry
            LinearLayout topLine = new LinearLayout(requireContext());
            topLine.setOrientation(LinearLayout.HORIZONTAL);
            topLine.setGravity(Gravity.CENTER_VERTICAL);

            TextView dateTv = new TextView(requireContext());
            LinearLayout.LayoutParams dtLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            dateTv.setLayoutParams(dtLp);
            dateTv.setText(trip.dateLabel);
            dateTv.setTextColor(onSurface);
            dateTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            dateTv.setTypeface(null, Typeface.BOLD);
            dateTv.setMaxLines(1);
            dateTv.setEllipsize(TextUtils.TruncateAt.END);
            topLine.addView(dateTv);

            if (trip.metricsError != null && !trip.isLoadingMetrics) {
                TextView retryTv = new TextView(requireContext());
                retryTv.setText("Tap to retry");
                retryTv.setTextColor(primary);
                retryTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                retryTv.setTypeface(null, Typeface.BOLD);
                retryTv.setPadding(dp(8), dp(2), dp(4), dp(2));
                retryTv.setOnClickListener(v -> viewModel.retryTrip(trip.id));
                topLine.addView(retryTv);
            } else if (idx == 0) {
                TextView baseTv = new TextView(requireContext());
                baseTv.setText("Baseline");
                baseTv.setTextColor(seriesColor);
                baseTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                baseTv.setTypeface(null, Typeface.BOLD);
                baseTv.setPadding(dp(8), dp(2), dp(8), dp(2));
                GradientDrawable baseBg = new GradientDrawable();
                baseBg.setCornerRadius(dp(6));
                baseBg.setColor(Color.argb(28, Color.red(seriesColor),
                        Color.green(seriesColor), Color.blue(seriesColor)));
                baseTv.setBackground(baseBg);
                topLine.addView(baseTv);
            } else {
                TextView makeBaseTv = new TextView(requireContext());
                makeBaseTv.setText("Set as Baseline A");
                makeBaseTv.setTextColor(primary);
                makeBaseTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                makeBaseTv.setTypeface(null, Typeface.BOLD);
                makeBaseTv.setPadding(dp(8), dp(2), dp(4), dp(2));
                makeBaseTv.setOnClickListener(v -> viewModel.makeBaseline(trip.id));
                topLine.addView(makeBaseTv);
            }

            infoCol.addView(topLine);

            // Second line: Full trip summary / loading / error
            TextView subTv = new TextView(requireContext());
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(2);
            subTv.setLayoutParams(subLp);
            if (trip.isLoadingMetrics && trip.hasMetrics()) {
                subTv.setText("Updating…");
                subTv.setTextColor(primary);
            } else if (trip.isLoadingMetrics) {
                int current = Math.min(trip.sessionsLoaded + 1, Math.max(1, trip.sessionsTotal));
                int total = Math.max(1, trip.sessionsTotal);
                subTv.setText(String.format(Locale.getDefault(),
                        "Calculating (%d/%d)…", current, total));
                subTv.setTextColor(primary);
            } else if (trip.metricsError != null) {
                subTv.setText(trip.metricsError);
                subTv.setTextColor(errorColor);
            } else {
                subTv.setText(trip.formattedSummaryLine());
                subTv.setTextColor(onSurfaceVariant);
            }
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            subTv.setFontFeatureSettings("tnum");
            subTv.setMaxLines(1);
            subTv.setEllipsize(TextUtils.TruncateAt.END);
            infoCol.addView(subTv);

            if (trip.hasMetrics()) {
                String duration = durationText(trip);
                TextView coverageTv = new TextView(requireContext());
                LinearLayout.LayoutParams covLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                covLp.topMargin = dp(6);
                coverageTv.setLayoutParams(covLp);
                coverageTv.setText(duration != null
                        ? "Calculated over " + duration : "Calculated time unavailable");
                coverageTv.setTextColor(onSurface);
                coverageTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                coverageTv.setTypeface(null, Typeface.BOLD);
                coverageTv.setPadding(dp(8), dp(4), dp(8), dp(4));
                GradientDrawable covBg = new GradientDrawable();
                covBg.setCornerRadius(dp(8));
                covBg.setColor(Color.argb(36, Color.red(seriesColor),
                        Color.green(seriesColor), Color.blue(seriesColor)));
                coverageTv.setBackground(covBg);
                infoCol.addView(coverageTv);
            }

            row.addView(infoCol);

            ImageButton removeBtn = new ImageButton(requireContext());
            LinearLayout.LayoutParams rmLp = new LinearLayout.LayoutParams(dp(34), dp(34));
            rmLp.setMarginStart(dp(4));
            removeBtn.setLayoutParams(rmLp);
            removeBtn.setImageResource(uk.ac.cam.cares.jps.ui.base.R.drawable.ic_close_24);
            removeBtn.setBackgroundColor(Color.TRANSPARENT);
            removeBtn.setContentDescription("Remove date");
            removeBtn.setColorFilter(onSurfaceVariant);
            removeBtn.setOnClickListener(v -> viewModel.removeSelectedTrip(trip.id));
            row.addView(removeBtn);

            card.addView(row);
            binding.selectedTripsContainer.addView(card);
        }
    }

    private void renderDatasetChips() {
        List<String> datasets = viewModel.datasets.getValue();
        String activeDataset = viewModel.selectedDataset.getValue();
        binding.datasetChipGroup.setOnCheckedStateChangeListener(null);
        binding.datasetChipGroup.removeAllViews();
        if (datasets == null || datasets.isEmpty()) return;

        for (String ds : datasets) {
            Chip chip = buildCompactFilterChip(ds, ds, ds.equals(activeDataset));
            binding.datasetChipGroup.addView(chip);
        }

        binding.datasetChipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            View checked = group.findViewById(checkedIds.get(0));
            if (checked != null && checked.getTag() instanceof String) {
                viewModel.setDataset((String) checked.getTag());
            }
        });
    }

    private void renderBufferToggle() {
        List<String> buffers = viewModel.buffers.getValue();
        String activeBuffer = viewModel.selectedBuffer.getValue();
        binding.bufferToggleGroup.setOnCheckedStateChangeListener(null);
        binding.bufferToggleGroup.removeAllViews();
        if (buffers == null || buffers.isEmpty()) return;

        for (String buf : buffers) {
            String label = "-".equals(buf) ? "Point" : buf;
            Chip chip = buildCompactFilterChip(label, buf, buf.equals(activeBuffer));
            binding.bufferToggleGroup.addView(chip);
        }

        binding.bufferToggleGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            View checked = group.findViewById(checkedIds.get(0));
            if (checked != null && checked.getTag() instanceof String) {
                viewModel.setBuffer((String) checked.getTag());
            }
        });
    }

    private Chip buildCompactFilterChip(String label, String tag, boolean checked) {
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
        chip.setId(View.generateViewId());
        chip.setText(label);
        chip.setTag(tag);
        chip.setCheckable(true);
        chip.setChecked(checked);
        chip.setCheckedIconVisible(false);
        chip.setChipMinHeight(dp(34));
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        chip.setChipCornerRadius(dp(10));
        chip.setChipBackgroundColor(ColorStateList.valueOf(checked ? primaryContainer : surfaceVariant));
        chip.setTextColor(checked ? onPrimaryContainer : onSurfaceVariant);
        chip.setChipStrokeWidth(dp(1));
        chip.setChipStrokeColor(ColorStateList.valueOf(checked ? primary : outlineVariant));
        return chip;
    }

    private void renderComparisonCards() {
        if (binding == null) return;
        binding.comparisonCardsContainer.removeAllViews();

        List<ComparableTrip> selected = readyTrips(viewModel.selectedTrips.getValue());
        String activeDataset = viewModel.selectedDataset.getValue();
        String activeBuffer = viewModel.selectedBuffer.getValue();
        if (selected.size() < 2 || activeDataset == null || activeBuffer == null) {
            return;
        }

        List<String> calcTypes = new ArrayList<>();
        for (ComparableTrip trip : selected) {
            for (MetricEntry m : trip.metrics) {
                if (m.dataset.equals(activeDataset) && m.buffer.equals(activeBuffer)
                        && !calcTypes.contains(m.calcType)) {
                    calcTypes.add(m.calcType);
                }
            }
        }

        int surface = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorSurface, Color.WHITE);
        int outlineVariant = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOutlineVariant, 0xFFBFC8CB);
        int onSurface = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOnSurface, 0xFF191C1D);
        int onSurfaceVariant = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);
        int surfaceVariant = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorSurfaceVariant, 0xFFDBE4E7);
        int goodColor = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorSecondary, 0xFF006D35);
        int warnColor = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorError, 0xFFBA1A1A);
        boolean lowerIsBetter = isLowerBetterDataset(activeDataset);

        for (String calcType : calcTypes) {
            double maxVal = Double.NEGATIVE_INFINITY;
            double minVal = Double.POSITIVE_INFINITY;
            Double baselineVal = null;
            String minLabel = null;
            String maxLabel = null;
            boolean isAvgMetric = false;

            for (int i = 0; i < selected.size(); i++) {
                MetricEntry m = selected.get(i).findMetric(activeDataset, calcType, activeBuffer);
                if (m != null) {
                    isAvgMetric = m.isAverage;
                    if (m.numericValue != null) {
                        if (m.numericValue > maxVal) {
                            maxVal = m.numericValue;
                            maxLabel = TripPickerAdapter.SLOT_LETTERS[i] + " (" + selected.get(i).dateLabel + ")";
                        }
                        if (m.numericValue < minVal) {
                            minVal = m.numericValue;
                            minLabel = TripPickerAdapter.SLOT_LETTERS[i] + " (" + selected.get(i).dateLabel + ")";
                        }
                        if (i == 0) baselineVal = m.numericValue;
                    }
                }
            }

            MaterialCardView card = new MaterialCardView(requireContext());
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardLp.bottomMargin = dp(12);
            card.setLayoutParams(cardLp);
            card.setCardBackgroundColor(surface);
            card.setRadius(dp(16));
            card.setCardElevation(0f);
            card.setStrokeWidth(dp(1));
            card.setStrokeColor(outlineVariant);

            LinearLayout body = new LinearLayout(requireContext());
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(16), dp(14), dp(16), dp(14));

            LinearLayout header = new LinearLayout(requireContext());
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);

            TextView titleTv = new TextView(requireContext());
            titleTv.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            titleTv.setText(calcType);
            titleTv.setTextColor(onSurface);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            titleTv.setTypeface(null, Typeface.BOLD);
            header.addView(titleTv);

            TextView bufTv = new TextView(requireContext());
            String aggPrefix = isAvgMetric ? "Daily avg · " : "Daily total · ";
            bufTv.setText("-".equals(activeBuffer) ? aggPrefix + "Point" : aggPrefix + activeBuffer);
            bufTv.setTextColor(onSurfaceVariant);
            bufTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            header.addView(bufTv);
            body.addView(header);

            if (!isAvgMetric && durationsDiffer(selected)) {
                TextView noteTv = new TextView(requireContext());
                noteTv.setText("Totals cover different lengths of time");
                noteTv.setTextColor(warnColor);
                noteTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                noteTv.setTypeface(null, Typeface.BOLD);
                noteTv.setPadding(0, dp(6), 0, 0);
                body.addView(noteTv);
            }

            if (minLabel != null && maxLabel != null && maxVal > minVal) {
                TextView insightTv = new TextView(requireContext());
                LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                inLp.topMargin = dp(2);
                insightTv.setLayoutParams(inLp);
                insightTv.setText("Low: " + minLabel + "  ·  High: " + maxLabel);
                insightTv.setTextColor(onSurfaceVariant);
                insightTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                insightTv.setMaxLines(1);
                insightTv.setEllipsize(TextUtils.TruncateAt.END);
                body.addView(insightTv);
            }

            final float baselineRatio = baselineVal != null
                    ? computeBarRatio(baselineVal, minVal, maxVal)
                    : -1f;

            for (int i = 0; i < selected.size(); i++) {
                ComparableTrip trip = selected.get(i);
                int seriesColor = TripPickerAdapter.SERIES_COLORS[i % TripPickerAdapter.SERIES_COLORS.length];
                MetricEntry m = trip.findMetric(activeDataset, calcType, activeBuffer);

                LinearLayout rowWrap = new LinearLayout(requireContext());
                LinearLayout.LayoutParams rwLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rwLp.topMargin = dp(12);
                rowWrap.setLayoutParams(rwLp);
                rowWrap.setOrientation(LinearLayout.VERTICAL);

                LinearLayout topRow = new LinearLayout(requireContext());
                topRow.setOrientation(LinearLayout.HORIZONTAL);
                topRow.setGravity(Gravity.CENTER_VERTICAL);

                TextView slotPill = new TextView(requireContext());
                slotPill.setLayoutParams(new LinearLayout.LayoutParams(dp(20), dp(20)));
                slotPill.setGravity(Gravity.CENTER);
                slotPill.setText(TripPickerAdapter.SLOT_LETTERS[i]);
                slotPill.setTextColor(Color.WHITE);
                slotPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                slotPill.setTypeface(null, Typeface.BOLD);
                GradientDrawable slotBg = new GradientDrawable();
                slotBg.setCornerRadius(dp(6));
                slotBg.setColor(seriesColor);
                slotPill.setBackground(slotBg);
                topRow.addView(slotPill);

                TextView labelTv = new TextView(requireContext());
                LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lblLp.setMarginStart(dp(8));
                labelTv.setLayoutParams(lblLp);
                labelTv.setText(dateWithDuration(trip, onSurface));
                labelTv.setTextColor(onSurfaceVariant);
                labelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                labelTv.setMaxLines(2);
                labelTv.setEllipsize(TextUtils.TruncateAt.END);
                topRow.addView(labelTv);

                if (m != null) {
                    TextView valueTv = new TextView(requireContext());
                    valueTv.setFontFeatureSettings("tnum");
                    valueTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                    valueTv.setTypeface(null, Typeface.BOLD);
                    valueTv.setTextColor(onSurface);
                    valueTv.setText(m.displayValue + (m.unit.isEmpty() ? "" : " " + m.unit));
                    topRow.addView(valueTv);

                    TextView deltaTag = new TextView(requireContext());
                    LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    dLp.setMarginStart(dp(6));
                    deltaTag.setLayoutParams(dLp);
                    deltaTag.setFontFeatureSettings("tnum");
                    deltaTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                    deltaTag.setTypeface(null, Typeface.BOLD);
                    deltaTag.setPadding(dp(6), dp(2), dp(6), dp(2));

                    if (i == 0) {
                        deltaTag.setText("Base");
                        deltaTag.setTextColor(onSurfaceVariant);
                        GradientDrawable tagBg = new GradientDrawable();
                        tagBg.setCornerRadius(dp(6));
                        tagBg.setColor(surfaceVariant);
                        deltaTag.setBackground(tagBg);
                        topRow.addView(deltaTag);
                    } else if (baselineVal != null && Math.abs(baselineVal) > 1e-9 && m.numericValue != null) {
                        long pct = Math.round(((m.numericValue - baselineVal) / Math.abs(baselineVal)) * 100.0);
                        String txt = pct > 0 ? "+" + pct + "%" : pct + "%";
                        int deltaFg = onSurfaceVariant;
                        if (pct != 0) {
                            boolean favorable = lowerIsBetter ? pct < 0 : pct > 0;
                            deltaFg = favorable ? goodColor : warnColor;
                        }
                        deltaTag.setText(txt);
                        deltaTag.setTextColor(deltaFg);
                        GradientDrawable tagBg = new GradientDrawable();
                        tagBg.setCornerRadius(dp(6));
                        tagBg.setColor(Color.argb(26, Color.red(deltaFg), Color.green(deltaFg), Color.blue(deltaFg)));
                        deltaTag.setBackground(tagBg);
                        topRow.addView(deltaTag);
                    }
                } else {
                    TextView missingTv = new TextView(requireContext());
                    missingTv.setText("Not calculated");
                    missingTv.setTextColor(onSurfaceVariant);
                    missingTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                    topRow.addView(missingTv);
                }

                rowWrap.addView(topRow);

                if (m != null && m.numericValue != null) {
                    FrameLayout trackFrame = new FrameLayout(requireContext());
                    LinearLayout.LayoutParams trkLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
                    trkLp.topMargin = dp(6);
                    trackFrame.setLayoutParams(trkLp);
                    GradientDrawable trackBg = new GradientDrawable();
                    trackBg.setCornerRadius(dp(5));
                    trackBg.setColor(surfaceVariant);
                    trackFrame.setBackground(trackBg);

                    float ratio = computeBarRatio(m.numericValue, minVal, maxVal);
                    View fill = new View(requireContext());
                    fill.setLayoutParams(new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
                    GradientDrawable fillBg = new GradientDrawable();
                    fillBg.setCornerRadius(dp(5));
                    fillBg.setColor(seriesColor);
                    fill.setBackground(fillBg);
                    trackFrame.addView(fill);

                    View baselineTick = new View(requireContext());
                    baselineTick.setLayoutParams(new FrameLayout.LayoutParams(
                            dp(2), ViewGroup.LayoutParams.MATCH_PARENT));
                    baselineTick.setBackgroundColor(onSurface);
                    baselineTick.setAlpha(0.55f);
                    baselineTick.setVisibility(baselineRatio >= 0f ? View.VISIBLE : View.GONE);
                    trackFrame.addView(baselineTick);

                    trackFrame.post(() -> {
                        int w = trackFrame.getWidth();
                        if (w <= 0) return;
                        ViewGroup.LayoutParams lp = fill.getLayoutParams();
                        lp.width = Math.max(dp(6), Math.round(w * ratio));
                        fill.setLayoutParams(lp);
                        if (baselineRatio >= 0f) {
                            float tickX = Math.max(0f, Math.min(w - dp(2), w * baselineRatio - dp(1)));
                            baselineTick.setTranslationX(tickX);
                        }
                    });

                    rowWrap.addView(trackFrame);
                } else if (m == null) {
                    TextView missingTrack = new TextView(requireContext());
                    LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    mLp.topMargin = dp(4);
                    missingTrack.setLayoutParams(mLp);
                    missingTrack.setPadding(dp(10), dp(5), dp(10), dp(5));
                    missingTrack.setText("Run exposure calculation for this dataset and buffer");
                    missingTrack.setTextColor(onSurfaceVariant);
                    missingTrack.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                    GradientDrawable missingBg = new GradientDrawable();
                    missingBg.setCornerRadius(dp(8));
                    missingBg.setStroke(dp(1), outlineVariant, dp(4), dp(3));
                    missingTrack.setBackground(missingBg);
                    rowWrap.addView(missingTrack);
                }

                body.addView(rowWrap);
            }

            card.addView(body);
            binding.comparisonCardsContainer.addView(card);
        }
    }

    private static float computeBarRatio(double value, double minVal, double maxVal) {
        if (minVal < 0) {
            double span = maxVal - minVal;
            return span > 1e-9
                    ? (float) Math.max(0.06, Math.min(1.0, (value - minVal) / span))
                    : 0.5f;
        }
        return maxVal > 0
                ? (float) Math.max(0.06, Math.min(1.0, value / maxVal))
                : 0.06f;
    }

    private static boolean isLowerBetterDataset(@Nullable String ds) {
        if (ds == null) return true;
        String lower = ds.toLowerCase(Locale.ROOT);
        return !(lower.contains("ndvi") || lower.contains("gvi")
                || lower.contains("green") || lower.contains("park"));
    }

    private void renderMetricsMatrix(List<ComparableTrip> selected) {
        if (binding == null) return;
        binding.matrixTableContainer.removeAllViews();

        int onSurface = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOnSurface, 0xFF191C1D);
        int onSurfaceVariant = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);
        int outlineVariant = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOutlineVariant, 0xFFBFC8CB);
        int surfaceVariant = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorSurfaceVariant, 0xFFDBE4E7);

        Map<String, String[]> combos = new LinkedHashMap<>();
        for (ComparableTrip trip : selected) {
            for (MetricEntry m : trip.metrics) {
                String k = m.dataset + "|" + m.calcType + "|" + m.buffer;
                combos.putIfAbsent(k, new String[]{m.dataset, m.calcType, m.buffer, m.unit});
            }
        }

        TextView measurer = new TextView(requireContext());
        measurer.setFontFeatureSettings("tnum");
        measurer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);

        int labelColWidth = dp(156);
        int minColWidth = dp(76);
        int colGap = dp(12);
        int[] colWidths = new int[selected.size()];
        int totalWidth = labelColWidth;
        for (int i = 0; i < selected.size(); i++) {
            ComparableTrip trip = selected.get(i);
            float maxTextPx = Math.max(
                    measurer.getPaint().measureText(TripPickerAdapter.SLOT_LETTERS[i]),
                    measurer.getPaint().measureText(trip.dateLabel));
            String headDuration = durationText(trip);
            if (headDuration != null) {
                maxTextPx = Math.max(maxTextPx, measurer.getPaint().measureText(headDuration));
            }
            for (String[] combo : combos.values()) {
                MetricEntry m = trip.findMetric(combo[0], combo[1], combo[2]);
                String text = m != null ? m.displayValue : "–";
                maxTextPx = Math.max(maxTextPx, measurer.getPaint().measureText(text));
            }
            colWidths[i] = Math.max(minColWidth, (int) Math.ceil(maxTextPx) + colGap);
            totalWidth += colWidths[i];
        }

        LinearLayout headerRow = new LinearLayout(requireContext());
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.BOTTOM);
        headerRow.setPadding(dp(6), 0, dp(6), dp(8));

        TextView metricCol = new TextView(requireContext());
        metricCol.setLayoutParams(new LinearLayout.LayoutParams(labelColWidth, ViewGroup.LayoutParams.WRAP_CONTENT));
        metricCol.setText("Dataset · Metric");
        metricCol.setTextColor(onSurfaceVariant);
        metricCol.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        metricCol.setTypeface(null, Typeface.BOLD);
        headerRow.addView(metricCol);

        for (int i = 0; i < selected.size(); i++) {
            LinearLayout colHead = new LinearLayout(requireContext());
            colHead.setLayoutParams(new LinearLayout.LayoutParams(colWidths[i], ViewGroup.LayoutParams.WRAP_CONTENT));
            colHead.setPadding(colGap, 0, 0, 0);
            colHead.setGravity(Gravity.END);
            colHead.setOrientation(LinearLayout.VERTICAL);

            TextView slotTv = new TextView(requireContext());
            slotTv.setGravity(Gravity.END);
            slotTv.setMaxLines(1);
            slotTv.setText(TripPickerAdapter.SLOT_LETTERS[i]);
            slotTv.setTextColor(TripPickerAdapter.SERIES_COLORS[i % TripPickerAdapter.SERIES_COLORS.length]);
            slotTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            slotTv.setTypeface(null, Typeface.BOLD);
            colHead.addView(slotTv);

            TextView dateSubTv = new TextView(requireContext());
            dateSubTv.setGravity(Gravity.END);
            dateSubTv.setMaxLines(1);
            dateSubTv.setEllipsize(TextUtils.TruncateAt.END);
            dateSubTv.setText(selected.get(i).dateLabel);
            dateSubTv.setTextColor(onSurfaceVariant);
            dateSubTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            colHead.addView(dateSubTv);

            String columnDuration = durationText(selected.get(i));
            if (columnDuration != null) {
                TextView durationTv = new TextView(requireContext());
                durationTv.setGravity(Gravity.END);
                durationTv.setMaxLines(1);
                durationTv.setText(columnDuration);
                durationTv.setTextColor(onSurface);
                durationTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                durationTv.setTypeface(null, Typeface.BOLD);
                colHead.addView(durationTv);
            }

            headerRow.addView(colHead);
        }
        binding.matrixTableContainer.addView(headerRow);

        View divider = new View(requireContext());
        divider.setLayoutParams(new LinearLayout.LayoutParams(totalWidth + dp(12), dp(1)));
        divider.setBackgroundColor(outlineVariant);
        binding.matrixTableContainer.addView(divider);

        int zebraBg = Color.argb(65, Color.red(surfaceVariant),
                Color.green(surfaceVariant), Color.blue(surfaceVariant));
        int rowIdx = 0;
        for (String[] combo : combos.values()) {
            LinearLayout row = new LinearLayout(requireContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(6), dp(9), dp(6), dp(9));
            if (rowIdx % 2 == 1) {
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(8));
                bg.setColor(zebraBg);
                row.setBackground(bg);
            }
            rowIdx++;

            LinearLayout labelCol = new LinearLayout(requireContext());
            labelCol.setLayoutParams(new LinearLayout.LayoutParams(labelColWidth, ViewGroup.LayoutParams.WRAP_CONTENT));
            labelCol.setOrientation(LinearLayout.VERTICAL);
            labelCol.setPadding(0, 0, dp(8), 0);

            TextView dsTv = new TextView(requireContext());
            dsTv.setText(combo[0]);
            dsTv.setTextColor(onSurface);
            dsTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            dsTv.setTypeface(null, Typeface.BOLD);
            dsTv.setMaxLines(1);
            dsTv.setEllipsize(TextUtils.TruncateAt.END);
            labelCol.addView(dsTv);

            String sub = combo[1]
                    + ("-".equals(combo[2]) ? "" : " · " + combo[2])
                    + (combo[3] == null || combo[3].isEmpty() ? "" : " (" + combo[3] + ")");
            TextView subTv = new TextView(requireContext());
            subTv.setText(sub);
            subTv.setTextColor(onSurfaceVariant);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            subTv.setMaxLines(1);
            subTv.setEllipsize(TextUtils.TruncateAt.END);
            labelCol.addView(subTv);

            row.addView(labelCol);

            for (int i = 0; i < selected.size(); i++) {
                ComparableTrip trip = selected.get(i);
                MetricEntry m = trip.findMetric(combo[0], combo[1], combo[2]);
                TextView cell = new TextView(requireContext());
                cell.setLayoutParams(new LinearLayout.LayoutParams(colWidths[i], ViewGroup.LayoutParams.WRAP_CONTENT));
                cell.setPadding(colGap, 0, 0, 0);
                cell.setGravity(Gravity.END);
                cell.setMaxLines(1);
                cell.setFontFeatureSettings("tnum");
                cell.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                cell.setTypeface(null, m != null ? Typeface.BOLD : Typeface.NORMAL);
                cell.setText(m != null ? m.displayValue : "–");
                cell.setTextColor(m != null ? onSurface : onSurfaceVariant);
                row.addView(cell);
            }

            binding.matrixTableContainer.addView(row);
        }
    }

    private void showTripPickerBottomSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        BottomSheetTripPickerBinding sheetBinding = BottomSheetTripPickerBinding.inflate(getLayoutInflater());
        dialog.setContentView(sheetBinding.getRoot());
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);

        TripPickerAdapter adapter = new TripPickerAdapter(trip -> viewModel.toggleTripSelection(trip));
        sheetBinding.rvPickerTrips.setLayoutManager(new LinearLayoutManager(requireContext()));
        sheetBinding.rvPickerTrips.setAdapter(adapter);

        sheetBinding.btnPickerDone.setOnClickListener(v -> dialog.dismiss());
        sheetBinding.btnPickerPrevMonth.setOnClickListener(v -> viewModel.previousPickerMonth());
        sheetBinding.btnPickerNextMonth.setOnClickListener(v -> viewModel.nextPickerMonth());
        sheetBinding.btnPickerRefresh.setOnClickListener(v -> viewModel.refreshPickerMonth());

        DateTimeFormatter monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault());

        viewModel.pickerMonth.observe(getViewLifecycleOwner(), month -> {
            if (month != null) {
                sheetBinding.tvPickerMonth.setText(month.format(monthFmt));
                boolean canNext = month.isBefore(YearMonth.now());
                sheetBinding.btnPickerNextMonth.setEnabled(canNext);
                sheetBinding.btnPickerNextMonth.setAlpha(canNext ? 1f : 0.35f);
            }
        });

        viewModel.isPickerLoading.observe(getViewLifecycleOwner(), loading ->
                sheetBinding.pickerProgress.setVisibility(Boolean.TRUE.equals(loading) ? View.VISIBLE : View.GONE));

        viewModel.pickerTrips.observe(getViewLifecycleOwner(), trips -> {
            List<ComparableTrip> selected = viewModel.selectedTrips.getValue();
            adapter.submitData(trips, selected);
            boolean empty = (trips == null || trips.isEmpty())
                    && !Boolean.TRUE.equals(viewModel.isPickerLoading.getValue());
            sheetBinding.tvPickerEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        });

        viewModel.selectedTrips.observe(getViewLifecycleOwner(), selected -> {
            adapter.submitData(viewModel.pickerTrips.getValue(), selected);
            int count = selected == null ? 0 : selected.size();
            sheetBinding.tvPickerSubtitle.setText(String.format(
                    Locale.getDefault(), "%d of %d selected · Pick 2 to 4 dates",
                    count, CompareTripsViewModel.MAX_SELECTED_TRIPS));
            renderPickerSelectedSlots(sheetBinding.pickerSelectedSlots, selected);
        });

        viewModel.pickerError.observe(getViewLifecycleOwner(), err -> {
            if (err != null) {
                sheetBinding.tvPickerEmpty.setText(err);
                sheetBinding.tvPickerEmpty.setVisibility(View.VISIBLE);
            }
        });

        renderPickerSelectedSlots(sheetBinding.pickerSelectedSlots, viewModel.selectedTrips.getValue());
        dialog.show();
    }

    private void renderPickerSelectedSlots(LinearLayout container, @Nullable List<ComparableTrip> selected) {
        container.removeAllViews();
        if (selected == null || selected.isEmpty()) {
            container.setVisibility(View.GONE);
            return;
        }
        container.setVisibility(View.VISIBLE);
        int surfaceVariant = MaterialColors.getColor(
                container, com.google.android.material.R.attr.colorSurfaceVariant, 0xFFDBE4E7);
        int onSurface = MaterialColors.getColor(
                container, com.google.android.material.R.attr.colorOnSurface, 0xFF191C1D);

        for (int i = 0; i < selected.size(); i++) {
            ComparableTrip trip = selected.get(i);
            int seriesColor = TripPickerAdapter.SERIES_COLORS[i % TripPickerAdapter.SERIES_COLORS.length];

            LinearLayout chip = new LinearLayout(requireContext());
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) cLp.setMarginStart(dp(6));
            chip.setLayoutParams(cLp);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setPadding(dp(8), dp(4), dp(10), dp(4));
            GradientDrawable chipBg = new GradientDrawable();
            chipBg.setCornerRadius(dp(8));
            chipBg.setColor(surfaceVariant);
            chipBg.setStroke(dp(1), seriesColor);
            chip.setBackground(chipBg);

            TextView badge = new TextView(requireContext());
            badge.setText(TripPickerAdapter.SLOT_LETTERS[i]);
            badge.setTextColor(seriesColor);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            badge.setTypeface(null, Typeface.BOLD);
            chip.addView(badge);

            TextView date = new TextView(requireContext());
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dLp.setMarginStart(dp(5));
            date.setLayoutParams(dLp);
            date.setText(trip.dateLabel);
            date.setTextColor(onSurface);
            date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            chip.addView(date);

            chip.setOnClickListener(v -> viewModel.removeSelectedTrip(trip.id));
            container.addView(chip);
        }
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