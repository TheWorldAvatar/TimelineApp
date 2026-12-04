package uk.ac.cam.cares.jps.user.exposure;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import uk.ac.cam.cares.jps.user.databinding.ItemExposureDayBinding;

public class ExposureDayAdapter extends RecyclerView.Adapter<ExposureDayAdapter.DayViewHolder> {

    public interface Listener {
        void onSelectCalculation(LocalDate date);
        void onCompareTrips(LocalDate date);
    }

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("EEEE, d MMM yyyy", Locale.getDefault());
    private static final DateTimeFormatter MONTH_SHORT =
            DateTimeFormatter.ofPattern("MMM", Locale.getDefault());
    private static final DateTimeFormatter DAY_NUM =
            DateTimeFormatter.ofPattern("d", Locale.getDefault());

    private final Listener listener;
    private final List<ExposureOverviewViewModel.DaySummary> items = new ArrayList<>();
    private final Set<LocalDate> expandedDates = new HashSet<>();

    public ExposureDayAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submitList(List<ExposureOverviewViewModel.DaySummary> newItems) {
        items.clear();
        if (newItems != null) {
            items.addAll(newItems);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public DayViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemExposureDayBinding binding = ItemExposureDayBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new DayViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull DayViewHolder holder, int position) {
        holder.bind(items.get(position));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    final class DayViewHolder extends RecyclerView.ViewHolder {
        private final ItemExposureDayBinding b;

        DayViewHolder(ItemExposureDayBinding binding) {
            super(binding.getRoot());
            this.b = binding;
        }

        void bind(ExposureOverviewViewModel.DaySummary day) {
            Context ctx = b.getRoot().getContext();
            float dp = ctx.getResources().getDisplayMetrics().density;

            b.tvDateMonth.setText(day.date.format(MONTH_SHORT).toUpperCase(Locale.getDefault()));
            b.tvDateDay.setText(day.date.format(DAY_NUM));
            b.tvDate.setText(day.date.format(DATE_FORMAT));

            int primary = MaterialColors.getColor(
                    b.getRoot(), com.google.android.material.R.attr.colorPrimary, 0xFF00687C);
            int primaryContainer = MaterialColors.getColor(
                    b.getRoot(), com.google.android.material.R.attr.colorPrimaryContainer, 0xFFB0ECFF);
            int onPrimaryContainer = MaterialColors.getColor(
                    b.getRoot(), com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF001F27);
            int tertiary = MaterialColors.getColor(
                    b.getRoot(), com.google.android.material.R.attr.colorTertiary, 0xFF585C7E);
            int tertiaryContainer = MaterialColors.getColor(
                    b.getRoot(), com.google.android.material.R.attr.colorTertiaryContainer, 0xFFDEE0FF);
            int onTertiaryContainer = MaterialColors.getColor(
                    b.getRoot(), com.google.android.material.R.attr.colorOnTertiaryContainer, 0xFF141937);
            int errorColor = MaterialColors.getColor(
                    b.getRoot(), com.google.android.material.R.attr.colorError, 0xFFBA1A1A);
            int errorContainer = MaterialColors.getColor(
                    b.getRoot(), com.google.android.material.R.attr.colorErrorContainer, 0xFFFFDAD6);
            int onErrorContainer = MaterialColors.getColor(
                    b.getRoot(), com.google.android.material.R.attr.colorOnErrorContainer, 0xFF410002);
            int surfaceVariant = MaterialColors.getColor(
                    b.getRoot(), com.google.android.material.R.attr.colorSurfaceVariant, 0xFFDBE4E7);
            int onSurfaceVariant = MaterialColors.getColor(
                    b.getRoot(), com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);
            int outlineVariant = MaterialColors.getColor(
                    b.getRoot(), com.google.android.material.R.attr.colorOutlineVariant, 0xFFBFC8CB);

            int badgeBgColor;
            int badgeFgColor;
            int statusBgColor;
            int statusFgColor;

            if (day.status == ExposureOverviewViewModel.DayStatus.CALCULATED) {
                int count = day.configs.size();
                b.tvStatus.setText(count + (count == 1 ? " calc" : " calcs"));
                b.tvDaySubtitle.setText(buildDatasetPreview(day));
                badgeBgColor = primaryContainer;
                badgeFgColor = onPrimaryContainer;
                statusBgColor = Color.argb(30, Color.red(primary), Color.green(primary), Color.blue(primary));
                statusFgColor = primary;
                b.progressDayRunning.setVisibility(View.GONE);
            } else if (day.status == ExposureOverviewViewModel.DayStatus.RUNNING) {
                b.tvStatus.setText("Running");
                b.tvDaySubtitle.setText("Calculating selected exposure metrics…");
                badgeBgColor = tertiaryContainer;
                badgeFgColor = onTertiaryContainer;
                statusBgColor = tertiaryContainer;
                statusFgColor = onTertiaryContainer;
                b.progressDayRunning.setVisibility(View.VISIBLE);
            } else if (day.status == ExposureOverviewViewModel.DayStatus.LOADING) {
                b.tvStatus.setText("Checking");
                b.tvDaySubtitle.setText("Checking first recorded trajectory segment…");
                badgeBgColor = surfaceVariant;
                badgeFgColor = onSurfaceVariant;
                statusBgColor = surfaceVariant;
                statusFgColor = onSurfaceVariant;
                b.progressDayRunning.setVisibility(View.GONE);
            } else if (day.status == ExposureOverviewViewModel.DayStatus.UNAVAILABLE) {
                b.tvStatus.setText("Retry");
                b.tvDaySubtitle.setText("Could not load · tap refresh above");
                badgeBgColor = errorContainer;
                badgeFgColor = onErrorContainer;
                statusBgColor = errorContainer;
                statusFgColor = errorColor;
                b.progressDayRunning.setVisibility(View.GONE);
            } else {
                b.tvStatus.setText("Missing");
                b.tvDaySubtitle.setText("Trajectory recorded · ready to calculate");
                badgeBgColor = surfaceVariant;
                badgeFgColor = onSurfaceVariant;
                statusBgColor = surfaceVariant;
                statusFgColor = onSurfaceVariant;
                b.progressDayRunning.setVisibility(View.GONE);
            }

            GradientDrawable dateBg = new GradientDrawable();
            dateBg.setCornerRadius(12f * dp);
            dateBg.setColor(badgeBgColor);
            b.dateBadgeContainer.setBackground(dateBg);
            b.tvDateMonth.setTextColor(badgeFgColor);
            b.tvDateDay.setTextColor(badgeFgColor);

            GradientDrawable statusBg = new GradientDrawable();
            statusBg.setCornerRadius(8f * dp);
            statusBg.setColor(statusBgColor);
            b.tvStatus.setBackground(statusBg);
            b.tvStatus.setTextColor(statusFgColor);

            boolean expanded = expandedDates.contains(day.date);
            b.expandedContainer.setVisibility(expanded ? View.VISIBLE : View.GONE);
            b.ivExpand.setRotation(expanded ? 180f : 0f);
            b.cardExposureDay.setStrokeColor(expanded ? primary : outlineVariant);

            b.rowHeader.setOnClickListener(v -> {
                if (expandedDates.contains(day.date)) {
                    expandedDates.remove(day.date);
                } else {
                    expandedDates.add(day.date);
                }
                int pos = getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) {
                    notifyItemChanged(pos);
                }
            });

            if (expanded) {
                populateCalculationTypes(ctx, day, dp);
                boolean busy = day.status == ExposureOverviewViewModel.DayStatus.RUNNING
                        || day.status == ExposureOverviewViewModel.DayStatus.LOADING;
                boolean hasResults = day.status == ExposureOverviewViewModel.DayStatus.CALCULATED
                        && !day.configs.isEmpty();

                b.btnSelectCalculation.setEnabled(!busy);
                b.btnCompareTrips.setVisibility(hasResults ? View.VISIBLE : View.GONE);

                if (day.status == ExposureOverviewViewModel.DayStatus.RUNNING) {
                    b.btnSelectCalculation.setText("Calculating…");
                } else if (day.configs.isEmpty()) {
                    b.btnSelectCalculation.setText("Calculate Exposures");
                } else {
                    b.btnSelectCalculation.setText("Add / Recalculate");
                }

                b.btnSelectCalculation.setOnClickListener(v -> listener.onSelectCalculation(day.date));
                b.btnCompareTrips.setOnClickListener(v -> listener.onCompareTrips(day.date));
            }
        }

        private String buildDatasetPreview(ExposureOverviewViewModel.DaySummary day) {
            if (day.configs.isEmpty()) return "Calculated";
            Set<String> datasets = new LinkedHashSet<>();
            for (ExposureOverviewViewModel.ConfigSummary cfg : day.configs) {
                datasets.add(cfg.dataset);
            }
            return String.join(" · ", datasets);
        }

        private void populateCalculationTypes(
                Context ctx,
                ExposureOverviewViewModel.DaySummary day,
                float dp) {
            b.calculationTypesContainer.removeAllViews();
            if (day.configs.isEmpty()) {
                b.calculationTypesContainer.setVisibility(View.GONE);
                b.tvMissingHint.setVisibility(View.VISIBLE);
                if (day.status == ExposureOverviewViewModel.DayStatus.LOADING) {
                    b.tvMissingHint.setText("Checking calculations on first recorded segment…");
                } else if (day.status == ExposureOverviewViewModel.DayStatus.UNAVAILABLE) {
                    b.tvMissingHint.setText("Could not reach the server for this day · tap refresh to retry.");
                } else if (day.status == ExposureOverviewViewModel.DayStatus.RUNNING) {
                    b.tvMissingHint.setText("Running selected exposure calculations…");
                } else {
                    b.tvMissingHint.setText("Trajectory recorded · Tap below to choose datasets and calculate exposures.");
                }
                return;
            }

            b.tvMissingHint.setVisibility(View.GONE);
            b.calculationTypesContainer.setVisibility(View.VISIBLE);

            int primaryText = MaterialColors.getColor(
                    b.calculationTypesContainer, com.google.android.material.R.attr.colorOnSurface);
            int secondaryText = MaterialColors.getColor(
                    b.calculationTypesContainer, com.google.android.material.R.attr.colorOnSurfaceVariant);
            int accentText = MaterialColors.getColor(
                    b.calculationTypesContainer, com.google.android.material.R.attr.colorPrimary);
            int surfaceVariant = MaterialColors.getColor(
                    b.calculationTypesContainer, com.google.android.material.R.attr.colorSurfaceVariant);

            GradientDrawable panelBg = new GradientDrawable();
            panelBg.setCornerRadius(12f * dp);
            panelBg.setColor(Color.argb(95, Color.red(surfaceVariant),
                    Color.green(surfaceVariant), Color.blue(surfaceVariant)));
            b.calculationTypesContainer.setBackground(panelBg);
            int panelPad = Math.round(10f * dp);
            b.calculationTypesContainer.setPadding(panelPad, Math.round(6f * dp), panelPad, Math.round(6f * dp));

            int padV = Math.round(6f * dp);
            for (int i = 0; i < day.configs.size(); i++) {
                ExposureOverviewViewModel.ConfigSummary cfg = day.configs.get(i);
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, padV, 0, padV);

                TextView datasetTv = new TextView(ctx);
                datasetTv.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                datasetTv.setText(cfg.dataset);
                datasetTv.setTextSize(13f);
                datasetTv.setTypeface(null, Typeface.BOLD);
                datasetTv.setTextColor(primaryText);

                TextView typeTv = new TextView(ctx);
                typeTv.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                String bufText = cfg.buffers.isEmpty() ? "" : " · " + String.join(", ", cfg.buffers);
                typeTv.setText(cfg.calcType + bufText);
                typeTv.setTextSize(12f);
                typeTv.setTextColor(accentText);

                row.addView(datasetTv);
                row.addView(typeTv);
                b.calculationTypesContainer.addView(row);

                if (i < day.configs.size() - 1) {
                    View divider = new View(ctx);
                    divider.setLayoutParams(new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(1f * dp))));
                    divider.setBackgroundColor(Color.argb(40, Color.red(secondaryText),
                            Color.green(secondaryText), Color.blue(secondaryText)));
                    b.calculationTypesContainer.addView(divider);
                }
            }
        }
    }
}
