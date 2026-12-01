package uk.ac.cam.cares.jps.user.setting;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.fragment.NavHostFragment;

import com.google.android.material.checkbox.MaterialCheckBox;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import dagger.hilt.android.AndroidEntryPoint;
import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.AppPreferenceViewModel;
import uk.ac.cam.cares.jps.user.databinding.FragmentExposureSettingBinding;

@AndroidEntryPoint
public class ExposureSettingFragment extends Fragment {

    public static final String ARG_PENDING_CALC_DATE = "pending_calc_date";
    public static final String RESULT_KEY_AUTO_CALCULATE = "exposure_settings_auto_calculate";
    public static final String RESULT_CALC_DATE = "calc_date";

    private FragmentExposureSettingBinding binding;
    private AppPreferenceViewModel appPreferenceViewModel;
    private String pendingCalcDate;
    private final Map<String, MaterialCheckBox> checkBoxesById = new LinkedHashMap<>();
    private boolean hasUserEditedSelection = false;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentExposureSettingBinding.inflate(inflater, container, false);
        appPreferenceViewModel = new ViewModelProvider(requireActivity()).get(AppPreferenceViewModel.class);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        pendingCalcDate = getArguments() != null ? getArguments().getString(ARG_PENDING_CALC_DATE) : null;
        if (pendingCalcDate != null && !pendingCalcDate.isEmpty()) {
            try {
                LocalDate date = LocalDate.parse(pendingCalcDate);
                String formatted = date.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()));
                binding.btnSave.setText("Save & Calculate (" + formatted + ")");
                binding.tvPendingCalcBanner.setText("Calculating for " + formatted);
                binding.tvPendingCalcBanner.setVisibility(View.VISIBLE);
            } catch (Exception ignored) {
                binding.btnSave.setText("Save & Calculate");
            }
        }

        buildChecklistRows();

        appPreferenceViewModel.getSelectedExposurePresetIds().observe(getViewLifecycleOwner(), savedIds -> {
            if (binding == null || hasUserEditedSelection) return;
            List<ExposureCalculationPreset> activePresets = ExposureCalculationPreset.fromIds(savedIds);
            for (MaterialCheckBox cb : checkBoxesById.values()) {
                cb.setChecked(false);
            }
            for (ExposureCalculationPreset preset : activePresets) {
                MaterialCheckBox cb = checkBoxesById.get(preset.getId());
                if (cb != null) {
                    cb.setChecked(true);
                }
            }
        });

        appPreferenceViewModel.loadExposureParams();

        binding.exposureTopAppbar.setNavigationOnClickListener(v ->
                requireActivity().getOnBackPressedDispatcher().onBackPressed());

        binding.btnSave.setOnClickListener(v -> {
            List<String> selectedIds = collectCheckedIds();
            if (selectedIds.isEmpty()) {
                binding.tvSelectionError.setVisibility(View.VISIBLE);
                Toast.makeText(requireContext(), "Please select at least one calculation", Toast.LENGTH_SHORT).show();
                return;
            }
            binding.tvSelectionError.setVisibility(View.GONE);

            appPreferenceViewModel.setSelectedExposurePresetIds(selectedIds);

            if (pendingCalcDate != null && !pendingCalcDate.isEmpty()) {
                Bundle result = new Bundle();
                result.putString(RESULT_CALC_DATE, pendingCalcDate);
                getParentFragmentManager().setFragmentResult(RESULT_KEY_AUTO_CALCULATE, result);
                Toast.makeText(requireContext(), "Saved — starting calculation…", Toast.LENGTH_SHORT).show();
                NavHostFragment.findNavController(this).navigateUp();
            } else {
                Toast.makeText(requireContext(), "Saved", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void buildChecklistRows() {
        checkBoxesById.clear();
        binding.checklistContainer.removeAllViews();

        int verticalPadding = Math.round(6 * getResources().getDisplayMetrics().density);
        for (ExposureCalculationPreset preset : ExposureCalculationPreset.getAllPresets()) {
            MaterialCheckBox checkBox = new MaterialCheckBox(requireContext());
            checkBox.setText(preset.getDisplayName());
            checkBox.setTextSize(15f);
            checkBox.setPadding(checkBox.getPaddingLeft(), verticalPadding, checkBox.getPaddingRight(), verticalPadding);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            checkBox.setLayoutParams(lp);
            checkBox.setOnClickListener(v -> {
                hasUserEditedSelection = true;
                binding.tvSelectionError.setVisibility(View.GONE);
            });

            binding.checklistContainer.addView(checkBox);
            checkBoxesById.put(preset.getId(), checkBox);
        }
    }

    private List<String> collectCheckedIds() {
        List<String> ids = new ArrayList<>();
        for (Map.Entry<String, MaterialCheckBox> entry : checkBoxesById.entrySet()) {
            if (entry.getValue().isChecked()) {
                ids.add(entry.getKey());
            }
        }
        return ids;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        checkBoxesById.clear();
        binding = null;
    }
}