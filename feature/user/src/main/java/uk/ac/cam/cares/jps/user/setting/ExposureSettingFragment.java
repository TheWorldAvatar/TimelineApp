package uk.ac.cam.cares.jps.user.setting;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import dagger.hilt.android.AndroidEntryPoint;
import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.model.ExposureDataset;
import uk.ac.cam.cares.jps.model.ExposureDisplaySlots;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.AppPreferenceViewModel;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.DisplayOptionsViewModel;
import uk.ac.cam.cares.jps.user.databinding.FragmentExposureSettingBinding;

@AndroidEntryPoint
public class ExposureSettingFragment extends Fragment {

    public static final String ARG_PENDING_CALC_DATE = "pending_calc_date";
    public static final String RESULT_KEY_AUTO_CALCULATE = "exposure_settings_auto_calculate";
    public static final String RESULT_CALC_DATE = "calc_date";

    private FragmentExposureSettingBinding binding;
    private AppPreferenceViewModel appPreferenceViewModel;
    private DisplayOptionsViewModel displayOptionsViewModel;
    private String pendingCalcDate;
    private final Map<String, MaterialCheckBox> checkBoxesById = new LinkedHashMap<>();
    private boolean hasUserEditedSelection = false;

    // "Show datasets on map" card: which datasets are drawn, up to ExposureDisplaySlots.MAX_SLOTS
    private boolean suppressDatasetSwitchEvent = false;
    /** Current choice: MAX_SLOTS entries of dataset table names, "" = free slot. */
    private List<String> displaySlots = ExposureDisplaySlots.empty();
    /** The datasets that can be ticked: table name -> label. */
    private final Map<String, String> datasetOptions = new LinkedHashMap<>();
    private final Map<String, MaterialCheckBox> datasetBoxes = new LinkedHashMap<>();
    private final Map<String, View> datasetSwatches = new LinkedHashMap<>();

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentExposureSettingBinding.inflate(inflater, container, false);
        appPreferenceViewModel = new ViewModelProvider(requireActivity()).get(AppPreferenceViewModel.class);
        displayOptionsViewModel = new ViewModelProvider(requireActivity()).get(DisplayOptionsViewModel.class);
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
        appPreferenceViewModel.loadAvailableDatasets();
        setupDatasetDisplay();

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

    // ---- "Show datasets on map" ---------------------------------------------------------------------------

    private void setupDatasetDisplay() {
        appPreferenceViewModel.getDisplayDatasetSlots().observe(getViewLifecycleOwner(), saved -> {
            displaySlots = saved != null ? new ArrayList<>(saved) : ExposureDisplaySlots.empty();
            rebuildDatasetRows();
            updateDatasetSubtitle();
        });

        // The list of datasets known to the knowledge graph. It may fail or be slow, so the presets are always
        // offered, and the list is rebuilt when the knowledge graph's datasets arrive.
        appPreferenceViewModel.getAvailableDatasets().observe(getViewLifecycleOwner(), available -> rebuildDatasetRows());

        displayOptionsViewModel.showDatasetLayer.observe(getViewLifecycleOwner(), show -> {
            boolean checked = Boolean.TRUE.equals(show);
            if (binding.showDatasetSwitch.isChecked() != checked) {
                suppressDatasetSwitchEvent = true;
                binding.showDatasetSwitch.setChecked(checked);
                suppressDatasetSwitchEvent = false;
            }
            updateDatasetSubtitle();
        });

        binding.showDatasetSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (suppressDatasetSwitchEvent) return;
            if (isChecked && ExposureDisplaySlots.countSelected(displaySlots) == 0) {
                suppressDatasetSwitchEvent = true;
                binding.showDatasetSwitch.setChecked(false);
                suppressDatasetSwitchEvent = false;
                Toast.makeText(requireContext(), "Tick at least one dataset below first", Toast.LENGTH_SHORT).show();
                return;
            }
            displayOptionsViewModel.setShowDatasetLayer(isChecked);
        });
    }

    /**
     * Rebuilds the list of datasets. Offered: the hardcoded presets, then any other datasets the knowledge graph
     * reports, then (so a saved choice never disappears) any selected dataset that is in neither list.
     */
    private void rebuildDatasetRows() {
        if (binding == null) return;

        datasetOptions.clear();
        Set<String> presetIris = new HashSet<>();
        for (ExposureCalculationPreset preset : ExposureCalculationPreset.getAllPresets()) {
            datasetOptions.put(preset.getTableName(), preset.getDisplayName());
            if (preset.getDatasetIri() != null) {
                presetIris.add(preset.getDatasetIri().trim());
            }
        }
        List<ExposureDataset> available = appPreferenceViewModel.getAvailableDatasets().getValue();
        if (available != null) {
            for (ExposureDataset dataset : available) {
                String iri = dataset.getIri() == null ? "" : dataset.getIri().trim();
                if (!presetIris.contains(iri) && !datasetOptions.containsKey(dataset.getDerivedTableName())) {
                    datasetOptions.put(dataset.getDerivedTableName(), dataset.getLabel());
                }
            }
        }
        for (String id : displaySlots) {
            if (!id.isEmpty() && !datasetOptions.containsKey(id)) datasetOptions.put(id, id);
        }

        binding.datasetSelectorContainer.removeAllViews();
        datasetBoxes.clear();
        datasetSwatches.clear();

        for (Map.Entry<String, String> option : datasetOptions.entrySet()) {
            String id = option.getKey();

            LinearLayout row = new LinearLayout(requireContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            // Colour chip: shows the colour this dataset has on the map while it is ticked
            View swatch = new View(requireContext());
            int size = dp(14);
            LinearLayout.LayoutParams swatchLp = new LinearLayout.LayoutParams(size, size);
            swatchLp.setMarginStart(dp(4));
            swatch.setLayoutParams(swatchLp);
            row.addView(swatch);

            MaterialCheckBox checkBox = new MaterialCheckBox(requireContext());
            checkBox.setText(option.getValue() + (ExposureDisplaySlots.isRaster(id) ? " (raster)" : ""));
            checkBox.setTextSize(15f);
            checkBox.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            checkBox.setOnClickListener(v -> onDatasetClicked(id, checkBox));
            row.addView(checkBox);

            binding.datasetSelectorContainer.addView(row);
            datasetBoxes.put(id, checkBox);
            datasetSwatches.put(id, swatch);
        }
        refreshDatasetRows();
    }

    /** Updates ticks, colour chips and enabled state from displaySlots, without rebuilding the rows. */
    private void refreshDatasetRows() {
        boolean full = ExposureDisplaySlots.firstFreeSlot(displaySlots) < 0;
        for (Map.Entry<String, MaterialCheckBox> entry : datasetBoxes.entrySet()) {
            String id = entry.getKey();
            MaterialCheckBox checkBox = entry.getValue();
            int slot = ExposureDisplaySlots.slotOf(displaySlots, id);
            boolean selected = slot >= 0;

            checkBox.setChecked(selected);
            // when all slots are taken, the unticked ones cannot be ticked until another is unticked
            checkBox.setEnabled(selected || !full);

            GradientDrawable chip = new GradientDrawable();
            chip.setShape(GradientDrawable.OVAL);
            if (selected && !ExposureDisplaySlots.isRaster(id)) {
                chip.setColor(Color.parseColor(ExposureDisplaySlots.COLOURS[slot]));
            } else {
                chip.setColor(Color.TRANSPARENT);
                chip.setStroke(dp(1), selected ? Color.GRAY : 0x66808080);   // rasters keep their own colours
            }
            datasetSwatches.get(id).setBackground(chip);
        }
    }

    private void onDatasetClicked(String id, MaterialCheckBox checkBox) {
        List<String> next = new ArrayList<>(displaySlots);
        if (checkBox.isChecked()) {
            int free = ExposureDisplaySlots.firstFreeSlot(next);
            if (free < 0) {
                checkBox.setChecked(false);
                Toast.makeText(requireContext(),
                        "Up to " + ExposureDisplaySlots.MAX_SLOTS + " datasets at once. Untick one first.",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            next.set(free, id);               // takes the first free slot, so it gets that slot's colour
            if (!displayOptionsViewModel.isShowDatasetLayer()) {
                displayOptionsViewModel.setShowDatasetLayer(true);   // ticking something implies "show it"
            }
        } else {
            int slot = ExposureDisplaySlots.slotOf(next, id);
            if (slot >= 0) next.set(slot, "");   // frees only this slot: the others keep their colours
        }
        displaySlots = next;
        refreshDatasetRows();
        updateDatasetSubtitle();
        appPreferenceViewModel.setDisplayDatasetSlots(next);
    }

    private void updateDatasetSubtitle() {
        if (binding == null) return;
        int n = ExposureDisplaySlots.countSelected(displaySlots);
        binding.showDatasetSubtitle.setText(n == 0
                ? "No dataset selected. Tick up to " + ExposureDisplaySlots.MAX_SLOTS + " below"
                : n + " of " + ExposureDisplaySlots.MAX_SLOTS + " datasets selected");
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        datasetBoxes.clear();
        datasetSwatches.clear();
        datasetOptions.clear();
        checkBoxesById.clear();
        binding = null;
    }
}