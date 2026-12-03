package uk.ac.cam.cares.jps.user.exposure;

import android.content.Context;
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
            DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.getDefault());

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
            b.tvDate.setText(day.date.format(DATE_FORMAT));

            if (day.status == ExposureOverviewViewModel.DayStatus.CALCULATED) {
                int count = day.configs.size();
                b.tvStatus.setText(count + (count == 1 ? " calculation" : " calculations"));
                b.tvStatus.setTextColor(MaterialColors.getColor(
                        b.tvStatus, com.google.android.material.R.attr.colorPrimary));
            } else if (day.status == ExposureOverviewViewModel.DayStatus.RUNNING) {
                b.tvStatus.setText("Running…");
                b.tvStatus.setTextColor(MaterialColors.getColor(
                        b.tvStatus, com.google.android.material.R.attr.colorTertiary));
            } else if (day.status == ExposureOverviewViewModel.DayStatus.LOADING) {
                b.tvStatus.setText("Checking…");
                b.tvStatus.setTextColor(MaterialColors.getColor(
                        b.tvStatus, com.google.android.material.R.attr.colorOnSurfaceVariant));
            } else if (day.status == ExposureOverviewViewModel.DayStatus.UNAVAILABLE) {
                b.tvStatus.setText("Couldn't load");
                b.tvStatus.setTextColor(MaterialColors.getColor(
                        b.tvStatus, com.google.android.material.R.attr.colorError));
            } else {
                b.tvStatus.setText("0 calculations");
                b.tvStatus.setTextColor(MaterialColors.getColor(
                        b.tvStatus, com.google.android.material.R.attr.colorOnSurfaceVariant));
            }

            boolean expanded = expandedDates.contains(day.date);
            b.expandedContainer.setVisibility(expanded ? View.VISIBLE : View.GONE);
            b.ivExpand.setRotation(expanded ? 180f : 0f);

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
                populateCalculationTypes(ctx, day);

                boolean busy = day.status == ExposureOverviewViewModel.DayStatus.RUNNING
                        || day.status == ExposureOverviewViewModel.DayStatus.LOADING;
                b.btnSelectCalculation.setEnabled(!busy);
                if (day.status == ExposureOverviewViewModel.DayStatus.RUNNING) {
                    b.btnSelectCalculation.setText("Running…");
                } else if (day.configs.isEmpty()) {
                    b.btnSelectCalculation.setText("Choose & Calculate");
                } else {
                    b.btnSelectCalculation.setText("Select Calculation");
                }

                b.btnSelectCalculation.setOnClickListener(v -> listener.onSelectCalculation(day.date));
                b.btnCompareTrips.setOnClickListener(v -> listener.onCompareTrips(day.date));
            }
        }

        private void populateCalculationTypes(Context ctx, ExposureOverviewViewModel.DaySummary day) {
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
                    b.tvMissingHint.setText("Trajectory recorded · No calculations done on this day yet.");
                }
                return;
            }

            b.tvMissingHint.setVisibility(View.GONE);
            b.calculationTypesContainer.setVisibility(View.VISIBLE);

            int primaryText = MaterialColors.getColor(
                    b.calculationTypesContainer, com.google.android.material.R.attr.colorOnSurface);
            int accentText = MaterialColors.getColor(
                    b.calculationTypesContainer, com.google.android.material.R.attr.colorPrimary);
            float density = ctx.getResources().getDisplayMetrics().density;
            int padV = Math.round(4 * density);

            for (ExposureOverviewViewModel.ConfigSummary cfg : day.configs) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, padV, 0, padV);

                TextView datasetTv = new TextView(ctx);
                datasetTv.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                datasetTv.setText(cfg.dataset);
                datasetTv.setTextSize(13f);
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
            }
        }
    }
}