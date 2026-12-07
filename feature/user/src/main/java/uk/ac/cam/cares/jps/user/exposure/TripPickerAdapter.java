package uk.ac.cam.cares.jps.user.exposure;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import uk.ac.cam.cares.jps.user.databinding.ItemPickerTripBinding;
import uk.ac.cam.cares.jps.user.exposure.CompareTripsViewModel.ComparableTrip;
import uk.ac.cam.cares.jps.user.exposure.CompareTripsViewModel.FirstSegmentConfig;

public class TripPickerAdapter extends RecyclerView.Adapter<TripPickerAdapter.Holder> {

    public interface OnTripClickListener {
        void onTripClicked(ComparableTrip trip);
    }

    public static final String[] SLOT_LETTERS = {"A", "B", "C", "D"};
    public static final int[] SERIES_COLORS = {
            0xFF00687C, // teal (matches colorPrimary)
            0xFF006D35, // green (matches colorSecondary)
            0xFF585C7E, // slate-indigo (matches colorTertiary)
            0xFF3F5799  // navy
    };

    private final List<ComparableTrip> trips = new ArrayList<>();
    private final List<String> selectedIds = new ArrayList<>();
    private final Set<String> expandedIds = new HashSet<>();
    private final OnTripClickListener listener;

    public TripPickerAdapter(OnTripClickListener listener) {
        this.listener = listener;
    }

    public void submitData(List<ComparableTrip> newTrips, List<ComparableTrip> selected) {
        trips.clear();
        if (newTrips != null) {
            trips.addAll(newTrips);
        }
        selectedIds.clear();
        if (selected != null) {
            for (ComparableTrip t : selected) {
                selectedIds.add(t.id);
            }
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemPickerTripBinding binding = ItemPickerTripBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new Holder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ComparableTrip trip = trips.get(position);
        int selectedIdx = selectedIds.indexOf(trip.id);
        boolean isSelected = selectedIdx >= 0;
        boolean hasCalculations = trip.hasCalculations();
        boolean canSelectMore = selectedIds.size() < CompareTripsViewModel.MAX_SELECTED_TRIPS;

        holder.binding.tvTripTitle.setText(trip.title);
        holder.binding.tvTripDatasets.setText(trip.firstSegmentCalcSummary());
        String summaryLine = trip.formattedSummaryLine();
        holder.binding.tvTripMeta.setText(summaryLine);
        holder.binding.tvTripMeta.setVisibility(summaryLine.isEmpty() ? View.GONE : View.VISIBLE);

        float dp = holder.itemView.getResources().getDisplayMetrics().density;
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(10f * dp);
        GradientDrawable stateBg = new GradientDrawable();
        stateBg.setCornerRadius(8f * dp);

        int primaryColor = MaterialColors.getColor(
                holder.itemView, com.google.android.material.R.attr.colorPrimary, 0xFF00687C);
        int outlineVariant = MaterialColors.getColor(
                holder.itemView, com.google.android.material.R.attr.colorOutlineVariant, 0xFFBFC8CB);
        int surfaceVariant = MaterialColors.getColor(
                holder.itemView, com.google.android.material.R.attr.colorSurfaceVariant, 0xFFE5EBEE);
        int onSurface = MaterialColors.getColor(
                holder.itemView, com.google.android.material.R.attr.colorOnSurface, 0xFF0F172A);
        int onSurfaceVariant = MaterialColors.getColor(
                holder.itemView, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF475569);

        if (isSelected) {
            int seriesColor = SERIES_COLORS[selectedIdx % SERIES_COLORS.length];
            badgeBg.setColor(seriesColor);
            holder.binding.tvSlotBadge.setBackground(badgeBg);
            holder.binding.tvSlotBadge.setText(SLOT_LETTERS[selectedIdx]);
            holder.binding.tvSlotBadge.setTextColor(Color.WHITE);

            holder.binding.cardPickerTrip.setStrokeColor(seriesColor);
            holder.binding.cardPickerTrip.setStrokeWidth(Math.round(2f * dp));
            stateBg.setColor(Color.argb(28, Color.red(seriesColor), Color.green(seriesColor), Color.blue(seriesColor)));
            holder.binding.tvSelectionState.setBackground(stateBg);
            holder.binding.tvSelectionState.setText("Selected");
            holder.binding.tvSelectionState.setTextColor(seriesColor);
            holder.itemView.setAlpha(1f);
        } else if (!hasCalculations) {
            badgeBg.setColor(surfaceVariant);
            holder.binding.tvSlotBadge.setBackground(badgeBg);
            holder.binding.tvSlotBadge.setText("–");
            holder.binding.tvSlotBadge.setTextColor(onSurfaceVariant);

            holder.binding.cardPickerTrip.setStrokeColor(outlineVariant);
            holder.binding.cardPickerTrip.setStrokeWidth(Math.round(1f * dp));
            stateBg.setColor(surfaceVariant);
            holder.binding.tvSelectionState.setBackground(stateBg);
            holder.binding.tvSelectionState.setText("None");
            holder.binding.tvSelectionState.setTextColor(onSurfaceVariant);
            holder.itemView.setAlpha(0.6f);
        } else {
            badgeBg.setColor(surfaceVariant);
            holder.binding.tvSlotBadge.setBackground(badgeBg);
            holder.binding.tvSlotBadge.setText("+");
            holder.binding.tvSlotBadge.setTextColor(onSurfaceVariant);

            holder.binding.cardPickerTrip.setStrokeColor(outlineVariant);
            holder.binding.cardPickerTrip.setStrokeWidth(Math.round(1f * dp));
            if (canSelectMore) {
                stateBg.setColor(Color.argb(26, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor)));
                holder.binding.tvSelectionState.setTextColor(primaryColor);
                holder.binding.tvSelectionState.setText("Add");
            } else {
                stateBg.setColor(surfaceVariant);
                holder.binding.tvSelectionState.setTextColor(onSurfaceVariant);
                holder.binding.tvSelectionState.setText("Max 4");
            }
            holder.binding.tvSelectionState.setBackground(stateBg);
            holder.itemView.setAlpha(canSelectMore ? 1f : 0.5f);
        }

        boolean isExpanded = expandedIds.contains(trip.id);
        holder.binding.expandedCalcsContainer.setVisibility(isExpanded ? View.VISIBLE : View.GONE);
        holder.binding.btnExpandDay.setRotation(isExpanded ? 180f : 0f);
        holder.binding.btnExpandDay.setOnClickListener(v -> {
            if (expandedIds.contains(trip.id)) {
                expandedIds.remove(trip.id);
            } else {
                expandedIds.add(trip.id);
            }
            int pos = holder.getAdapterPosition();
            if (pos != RecyclerView.NO_POSITION) {
                notifyItemChanged(pos);
            }
        });
        if (isExpanded) {
            populateExpandedCalculations(holder.itemView.getContext(), holder.binding, trip,
                    onSurface, onSurfaceVariant, primaryColor, dp);
        }
    }

    private void populateExpandedCalculations(
            Context ctx,
            ItemPickerTripBinding binding,
            ComparableTrip trip,
            int onSurface,
            int onSurfaceVariant,
            int primaryColor,
            float dp) {
        binding.expandedCalcsRows.removeAllViews();
        if (trip.firstSegmentConfigs.isEmpty()) {
            TextView emptyTv = new TextView(ctx);
            emptyTv.setText("No calculations found on the first segment for this day.");
            emptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            emptyTv.setTextColor(onSurfaceVariant);
            binding.expandedCalcsRows.addView(emptyTv);
            return;
        }
        for (FirstSegmentConfig cfg : trip.firstSegmentConfigs) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, Math.round(4f * dp), 0, Math.round(4f * dp));

            TextView dsTv = new TextView(ctx);
            dsTv.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            dsTv.setText(cfg.dataset);
            dsTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            dsTv.setTextColor(onSurface);

            TextView detailTv = new TextView(ctx);
            detailTv.setText(cfg.buffers.isEmpty()
                    ? cfg.calcType
                    : cfg.calcType + " · " + cfg.buffers);
            detailTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            detailTv.setTextColor(primaryColor);

            row.addView(dsTv);
            row.addView(detailTv);
            binding.expandedCalcsRows.addView(row);
        }
    }

    @Override
    public int getItemCount() {
        return trips.size();
    }

    class Holder extends RecyclerView.ViewHolder {
        final ItemPickerTripBinding binding;

        Holder(ItemPickerTripBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            binding.cardPickerTrip.setOnClickListener(v -> {
                int pos = getAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                ComparableTrip clicked = trips.get(pos);
                if (!clicked.hasCalculations() && !selectedIds.contains(clicked.id)) {
                    return;
                }
                listener.onTripClicked(clicked);
            });
        }
    }
}
