package uk.ac.cam.cares.jps.user.exposure;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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
import androidx.navigation.NavOptions;
import androidx.navigation.fragment.NavHostFragment;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.color.MaterialColors;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import dagger.hilt.android.AndroidEntryPoint;
import uk.ac.cam.cares.jps.ui.base.AppDrawerHost;
import uk.ac.cam.cares.jps.user.R;
import uk.ac.cam.cares.jps.user.databinding.FragmentExposureOverviewBinding;
import uk.ac.cam.cares.jps.user.setting.ExposureSettingFragment;

@AndroidEntryPoint
public class ExposureOverviewFragment extends Fragment implements ExposureDayAdapter.Listener {

    private static final DateTimeFormatter MONTH_FORMAT =
            DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault());

    private FragmentExposureOverviewBinding binding;
    private ExposureOverviewViewModel viewModel;
    private ExposureDayAdapter adapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentExposureOverviewBinding.inflate(inflater, container, false);
        viewModel = new ViewModelProvider(this).get(ExposureOverviewViewModel.class);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        final View root = binding.getRoot();
        final int initLeft = root.getPaddingLeft();
        final int initTop = root.getPaddingTop();
        final int initRight = root.getPaddingRight();
        final int initBottom = root.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(
                    initLeft + bars.left,
                    initTop + bars.top,
                    initRight + bars.right,
                    initBottom + bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(root);

        binding.exposureOverviewToolbar.setNavigationOnClickListener(v -> {
            if (getActivity() instanceof AppDrawerHost) {
                ((AppDrawerHost) getActivity()).openNavigationDrawer();
            }
        });

        binding.exposureOverviewToolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_refresh_exposures) {
                viewModel.refreshCurrentMonth();
                return true;
            }
            if (item.getItemId() == R.id.action_profile && getActivity() instanceof AppDrawerHost) {
                ((AppDrawerHost) getActivity()).openProfileDialog(getParentFragmentManager());
                return true;
            }
            return false;
        });

        styleFilterTray();

        adapter = new ExposureDayAdapter(this);
        binding.rvExposureDays.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.rvExposureDays.setAdapter(adapter);

        binding.btnPrevMonth.setOnClickListener(v -> viewModel.previousMonth());
        binding.btnNextMonth.setOnClickListener(v -> viewModel.nextMonth());

        binding.tabFilterAll.setOnClickListener(v ->
                viewModel.setFilter(ExposureOverviewViewModel.Filter.ALL));
        binding.tabFilterCalculated.setOnClickListener(v ->
                viewModel.setFilter(ExposureOverviewViewModel.Filter.CALCULATED));
        binding.tabFilterMissing.setOnClickListener(v ->
                viewModel.setFilter(ExposureOverviewViewModel.Filter.MISSING));

        viewModel.filter.observe(getViewLifecycleOwner(), this::updateFilterSelection);

        getParentFragmentManager().setFragmentResultListener(
                ExposureSettingFragment.RESULT_KEY_AUTO_CALCULATE,
                getViewLifecycleOwner(),
                (requestKey, result) -> {
                    String dateStr = result.getString(ExposureSettingFragment.RESULT_CALC_DATE);
                    if (dateStr == null || dateStr.isEmpty()) return;
                    try {
                        LocalDate date = LocalDate.parse(dateStr);
                        Toast.makeText(requireContext(),
                                "Starting exposure calculation for " + date,
                                Toast.LENGTH_SHORT).show();
                        new Handler(Looper.getMainLooper()).postDelayed(() -> {
                            if (viewModel != null) {
                                viewModel.triggerCalculationForDay(date);
                            }
                        }, 150);
                    } catch (Exception ignored) {
                    }
                });

        viewModel.selectedMonth.observe(getViewLifecycleOwner(), month -> {
            if (month == null) return;
            binding.tvMonthTitle.setText(month.format(MONTH_FORMAT));
            boolean isCurrentOrLater = !month.isBefore(YearMonth.now());
            binding.btnNextMonth.setEnabled(!isCurrentOrLater);
            binding.btnNextMonth.setAlpha(isCurrentOrLater ? 0.35f : 1f);
        });

        viewModel.isLoading.observe(getViewLifecycleOwner(), loading ->
                binding.progressLoading.setVisibility(Boolean.TRUE.equals(loading) ? View.VISIBLE : View.GONE));

        viewModel.allDays.observe(getViewLifecycleOwner(), this::updateSummaryHeader);

        viewModel.visibleDays.observe(getViewLifecycleOwner(), days -> {
            adapter.submitList(days);
            boolean empty = (days == null || days.isEmpty())
                    && !Boolean.TRUE.equals(viewModel.isLoading.getValue());
            binding.emptyStateContainer.setVisibility(empty ? View.VISIBLE : View.GONE);
            binding.rvExposureDays.setVisibility(empty ? View.GONE : View.VISIBLE);
            if (empty) {
                ExposureOverviewViewModel.Filter activeFilter = viewModel.filter.getValue();
                if (activeFilter == ExposureOverviewViewModel.Filter.MISSING) {
                    binding.tvEmptyState.setText("All recorded days are calculated");
                    binding.tvEmptyStateSub.setText("Every trajectory day in this month already has exposure results.");
                } else if (activeFilter == ExposureOverviewViewModel.Filter.CALCULATED) {
                    binding.tvEmptyState.setText("No calculated days yet");
                    binding.tvEmptyStateSub.setText("Switch to Missing or All to run exposure calculations for recorded days.");
                } else {
                    binding.tvEmptyState.setText("No trajectory days recorded");
                    binding.tvEmptyStateSub.setText("Record a trip or switch to another month above.");
                }
            }
        });

        viewModel.error.observe(getViewLifecycleOwner(), err -> {
            if (err != null && !err.isEmpty()) {
                Toast.makeText(requireContext(), err, Toast.LENGTH_SHORT).show();
            }
        });

        viewModel.loadMonthIfNeeded();
    }

    private void styleFilterTray() {
        float dp = getResources().getDisplayMetrics().density;
        int surfaceVariant = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorSurfaceVariant, 0xFFDBE4E7);
        GradientDrawable trayBg = new GradientDrawable();
        trayBg.setCornerRadius(16f * dp);
        trayBg.setColor(surfaceVariant);
        binding.cardFilterGroup.setBackground(trayBg);
    }

    private void updateFilterSelection(@Nullable ExposureOverviewViewModel.Filter active) {
        if (binding == null) return;
        ExposureOverviewViewModel.Filter selected =
                active != null ? active : ExposureOverviewViewModel.Filter.ALL;
        int selectedBg = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorSurface, Color.WHITE);
        int selectedStroke = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOutlineVariant, 0xFFBFC8CB);
        int selectedFg = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorPrimary, 0xFF00687C);
        int unselectedCountColor = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOnSurface, 0xFF191C1D);
        int unselectedLabelColor = MaterialColors.getColor(
                binding.getRoot(), com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);

        float dp = getResources().getDisplayMetrics().density;

        applyTabStyle(
                binding.tabFilterAll,
                binding.tvFilterAllCount,
                binding.tvFilterAllLabel,
                selected == ExposureOverviewViewModel.Filter.ALL,
                selectedBg,
                selectedStroke,
                selectedFg,
                unselectedCountColor,
                unselectedLabelColor,
                dp);

        applyTabStyle(
                binding.tabFilterCalculated,
                binding.tvFilterCalculatedCount,
                binding.tvFilterCalculatedLabel,
                selected == ExposureOverviewViewModel.Filter.CALCULATED,
                selectedBg,
                selectedStroke,
                selectedFg,
                unselectedCountColor,
                unselectedLabelColor,
                dp);

        applyTabStyle(
                binding.tabFilterMissing,
                binding.tvFilterMissingCount,
                binding.tvFilterMissingLabel,
                selected == ExposureOverviewViewModel.Filter.MISSING,
                selectedBg,
                selectedStroke,
                selectedFg,
                unselectedCountColor,
                unselectedLabelColor,
                dp);
    }

    private static void applyTabStyle(
            LinearLayout tab,
            TextView countTv,
            TextView labelTv,
            boolean isSelected,
            int selectedBg,
            int selectedStroke,
            int selectedFg,
            int unselectedCountColor,
            int unselectedLabelColor,
            float dp) {
        if (isSelected) {
            GradientDrawable activePill = new GradientDrawable();
            activePill.setCornerRadius(12f * dp);
            activePill.setColor(selectedBg);
            activePill.setStroke(Math.max(1, Math.round(1f * dp)), selectedStroke);
            tab.setBackground(activePill);
        } else {
            tab.setBackgroundColor(Color.TRANSPARENT);
        }
        countTv.setTextColor(isSelected ? selectedFg : unselectedCountColor);
        labelTv.setTextColor(isSelected ? selectedFg : unselectedLabelColor);
    }

    private void updateSummaryHeader(List<ExposureOverviewViewModel.DaySummary> all) {
        if (all == null) return;
        int calculated = 0;
        int missing = 0;
        int loading = 0;
        for (ExposureOverviewViewModel.DaySummary d : all) {
            if (d.status == ExposureOverviewViewModel.DayStatus.CALCULATED) {
                calculated++;
            } else if (d.status == ExposureOverviewViewModel.DayStatus.LOADING) {
                loading++;
            } else {
                missing++;
            }
        }
        int total = all.size();
        int pct = total > 0 ? Math.round((calculated * 100f) / total) : 0;
        binding.tvMonthSummary.setText(calculated + " of " + total + " days calculated"
                + (loading > 0 ? " · checking " + loading + "…" : ""));
        binding.tvMonthCoveragePct.setText(total > 0 ? pct + "%" : "");
        binding.progressMonthCoverage.setProgressCompat(pct, true);

        binding.tvFilterAllCount.setText(String.valueOf(total));
        binding.tvFilterCalculatedCount.setText(String.valueOf(calculated));
        binding.tvFilterMissingCount.setText(String.valueOf(missing));
    }

    @Override
    public void onSelectCalculation(LocalDate date) {
        Bundle args = new Bundle();
        args.putString(ExposureSettingFragment.ARG_PENDING_CALC_DATE, date.toString());
        NavHostFragment.findNavController(this).navigate(R.id.action_global_exposure_setting, args);
    }

    @Override
    public void onCompareTrips(LocalDate date) {
        NavOptions options = new NavOptions.Builder()
                .setLaunchSingleTop(true)
                .build();
        NavHostFragment.findNavController(this)
                .navigate(R.id.action_global_compare_trips, null, options);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (viewModel != null) {
            viewModel.refreshIfInvalidated();
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
