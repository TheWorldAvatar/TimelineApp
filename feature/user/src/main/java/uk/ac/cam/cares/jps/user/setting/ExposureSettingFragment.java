package uk.ac.cam.cares.jps.user.setting;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.inject.Inject;

import dagger.hilt.android.AndroidEntryPoint;
import uk.ac.cam.cares.jps.data.ExposureCalculationAgentRepository;
import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.model.ExposureDataset;
import uk.ac.cam.cares.jps.model.ExposureDisplaySlots;
import uk.ac.cam.cares.jps.model.ExposureScheduleRequest;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.AppPreferenceViewModel;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.DisplayOptionsViewModel;
import uk.ac.cam.cares.jps.user.R;
import uk.ac.cam.cares.jps.user.databinding.FragmentExposureSettingBinding;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

@AndroidEntryPoint
public class ExposureSettingFragment extends Fragment {

    private FragmentExposureSettingBinding binding;
    private AppPreferenceViewModel appPreferenceViewModel;
    private DisplayOptionsViewModel displayOptionsViewModel;
    private ExposureSubmitViewModel submitViewModel;
    private String schedulesJson;
    /** Sections the user has opened. All start minimised. */
    private final Set<Integer> expandedSections = new HashSet<>();
    @Inject
    ExposureCalculationAgentRepository calculationRepository;
    private static final String DEFAULT_RADIUS_METERS = "50";
    private static final String ARG_OPEN_CALCULATIONS = "open_calculations";

    /** Arguments that open the page with the two calculation sections expanded. */
    public static Bundle openCalculationsArgs() {
        Bundle args = new Bundle();
        args.putBoolean(ARG_OPEN_CALCULATIONS, true);
        return args;
    }
    /** The datasets that can be calculated, keyed by dataset IRI. */
    private final Map<String, CalculationRow> calculationRows = new LinkedHashMap<>();

    private static final class CalculationRow {
        final ExposureDataset dataset;
        /** One toggle button per calculation type, keyed by type IRI. */
        final Map<String, MaterialButton> buttons = new LinkedHashMap<>();
        /** Lists what is already running for this dataset. Not clickable. */
        final TextView running;
        final View radiusRow;
        final EditText radius;

        CalculationRow(ExposureDataset dataset, TextView running, View radiusRow, EditText radius) {
            this.running = running;
            this.dataset = dataset;
            this.radiusRow = radiusRow;
            this.radius = radius;
        }

        boolean anyChecked() {
            for (MaterialButton button : buttons.values()) {
                if (button.isChecked()) return true;
            }
            return false;
        }
    }

    // "Show datasets on map" card: which datasets are drawn, up to ExposureDisplaySlots.MAX_SLOTS
    private boolean suppressDatasetSwitchEvent = false;
    /** Current choice: MAX_SLOTS entries of dataset table names, "" = free slot. */
    private List<String> displaySlots = ExposureDisplaySlots.empty();
    /** The datasets that can be ticked: table name -> label. */
    private final Map<String, String> datasetOptions = new LinkedHashMap<>();
    private final Map<String, MaterialCheckBox> datasetBoxes = new LinkedHashMap<>();
    private final Map<String, View> datasetSwatches = new LinkedHashMap<>();

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getArguments() != null && getArguments().getBoolean(ARG_OPEN_CALCULATIONS)) {
            expandedSections.add(R.id.header_running);
            expandedSections.add(R.id.header_add);
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentExposureSettingBinding.inflate(inflater, container, false);
        appPreferenceViewModel = new ViewModelProvider(requireActivity()).get(AppPreferenceViewModel.class);
        displayOptionsViewModel = new ViewModelProvider(requireActivity()).get(DisplayOptionsViewModel.class);
        submitViewModel = new ViewModelProvider(requireActivity()).get(ExposureSubmitViewModel.class);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        setupSection(binding.headerRunning, binding.bodyRunning, binding.chevronRunning);
        setupSection(binding.headerAdd, binding.bodyAdd, binding.chevronAdd);
        setupSection(binding.headerMap, binding.bodyMap, binding.chevronMap);
        setupCalculationChecklist();
        appPreferenceViewModel.loadExposureParams();
        appPreferenceViewModel.loadAvailableDatasets();
        setupDatasetDisplay();

        binding.exposureTopAppbar.setNavigationOnClickListener(v ->
                requireActivity().getOnBackPressedDispatcher().onBackPressed());

    }

    // ---- Minimisable sections -----------------------------------------------------------------------------

    private void setupSection(View header, View body, View chevron) {
        showSection(header, body, chevron, expandedSections.contains(header.getId()));
        header.setOnClickListener(v -> {
            boolean expand = body.getVisibility() != View.VISIBLE;
            if (expand) expandedSections.add(header.getId());
            else expandedSections.remove(header.getId());
            showSection(header, body, chevron, expand);
        });
    }

    private void showSection(View header, View body, View chevron, boolean expanded) {
        body.setVisibility(expanded ? View.VISIBLE : View.GONE);
        chevron.setRotation(expanded ? 270f : 90f);
        ViewCompat.setStateDescription(header, expanded ? "Expanded" : "Collapsed");
    }

    // ---- Calculation checklist ----------------------------------------------------------------------------

    private void setupCalculationChecklist() {
        calculationRows.clear();
        binding.calculationContainer.removeAllViews();
        appPreferenceViewModel.getAvailableDatasets().observe(getViewLifecycleOwner(), datasets -> {
            rebuildCalculationRows(datasets);
            if (schedulesJson != null) showSchedules(schedulesJson);   // names and "already running" notes
        });
        appPreferenceViewModel.getDatasetsFailed().observe(getViewLifecycleOwner(), failed -> {
            if (Boolean.TRUE.equals(failed)) {
                binding.tvDatasetState.setText("Could not load datasets. Tap here to retry.");
                binding.tvDatasetState.setVisibility(View.VISIBLE);
            }
        });
        binding.tvDatasetState.setOnClickListener(v -> {
            binding.tvDatasetState.setText("Loading datasets…");
            appPreferenceViewModel.loadAvailableDatasets();
        });

        binding.btnSubmit.setOnClickListener(v -> {
            List<ExposureScheduleRequest> requests = tickedRequests();
            if (requests != null) submitViewModel.submit(requests);
        });

        submitViewModel.isRunning().observe(getViewLifecycleOwner(), running -> {
            boolean busy = Boolean.TRUE.equals(running);
            updateSubmitButton();
            binding.btnSubmit.setText(busy ? "Saving…" : "Start calculating");
            // runs when the page opens and again after each save, so the list is always current
            if (!busy) loadSchedules();
        });
        submitViewModel.getStatus().observe(getViewLifecycleOwner(), binding.tvCalculationStatus::setText);
        submitViewModel.getSaved().observe(getViewLifecycleOwner(), saved -> {
            if (!Boolean.TRUE.equals(saved)) return;
            submitViewModel.consumeSaved();
            for (CalculationRow row : calculationRows.values()) {
                for (MaterialButton button : row.buttons.values()) button.setChecked(false);
                row.radius.setText("");
            }
            expandedSections.add(binding.headerRunning.getId());
            showSection(binding.headerRunning, binding.bodyRunning, binding.chevronRunning, true);
            binding.headerRunning.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, 1, 1), false);
            Toast.makeText(requireContext(), "Calculation started. Results appear once the server has run it.",
                    Toast.LENGTH_LONG).show();
        });
    }

    /**
     * One block per dataset: its name, a button for each calculation type, and a radius field that appears once
     * a button is selected. Selections and typed radii survive a reload.
     */
    private void rebuildCalculationRows(List<ExposureDataset> datasets) {
        if (binding == null || datasets == null) return;

        Map<String, CalculationRow> previous = new LinkedHashMap<>(calculationRows);
        calculationRows.clear();
        binding.calculationContainer.removeAllViews();
        List<String> unsupported = new ArrayList<>();

        for (ExposureDataset dataset : datasets) {
            List<String> types = dataset.getTimelineCalculationTypes();
            if (types.isEmpty()) {
                unsupported.add(dataset.getLabel());
                continue;
            }

            LinearLayout block = new LinearLayout(requireContext());
            block.setOrientation(LinearLayout.VERTICAL);
            block.setPadding(0, dp(16), 0, 0);

            View divider = new View(requireContext());
            divider.setBackgroundColor(themeColour(com.google.android.material.R.attr.colorOutlineVariant));
            LinearLayout.LayoutParams dividerParams =
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
            dividerParams.bottomMargin = dp(12);
            block.addView(divider, dividerParams);

            TextView name = new TextView(requireContext());
            name.setText(dataset.getLabel());
            name.setTextSize(18f);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            name.setTextColor(themeColour(com.google.android.material.R.attr.colorOnSurface));
            ViewCompat.setAccessibilityHeading(name, true);
            block.addView(name);

            TextView running = new TextView(requireContext());
            running.setTextSize(13f);
            running.setTextColor(themeColour(com.google.android.material.R.attr.colorOnSurfaceVariant));
            running.setPadding(0, dp(2), 0, dp(4));
            running.setVisibility(View.GONE);
            block.addView(running);

            LinearLayout radiusRow = new LinearLayout(requireContext());
            radiusRow.setOrientation(LinearLayout.HORIZONTAL);
            radiusRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView radiusLabel = new TextView(requireContext());
            radiusLabel.setText("Radius");
            radiusRow.addView(radiusLabel);

            EditText radius = new EditText(requireContext());
            radius.setHint(DEFAULT_RADIUS_METERS);   // greyed out until the user types over it
            radius.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            radius.setGravity(Gravity.END);
            radius.setContentDescription("Radius in metres for " + dataset.getLabel());
            LinearLayout.LayoutParams radiusParams =
                    new LinearLayout.LayoutParams(dp(72), ViewGroup.LayoutParams.WRAP_CONTENT);
            radiusParams.setMarginStart(dp(8));
            radiusRow.addView(radius, radiusParams);

            TextView unit = new TextView(requireContext());
            unit.setText(" m");
            radiusRow.addView(unit);
            block.addView(radiusRow);

            CalculationRow row = new CalculationRow(dataset, running, radiusRow, radius);
            CalculationRow old = previous.get(dataset.getIri());
            int buttonPosition = block.indexOfChild(radiusRow);
            for (String type : types) {
                MaterialButton button = new MaterialButton(requireContext(), null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle);
                button.setCheckable(true);
                button.setAllCaps(false);
                button.setMinHeight(dp(48));
                button.setStrokeWidth(dp(1));
                button.setStrokeColor(ColorStateList.valueOf(
                        themeColour(com.google.android.material.R.attr.colorPrimary)));
                button.setContentDescription(typeLabel(type) + " for " + dataset.getLabel());
                MaterialButton oldButton = old == null ? null : old.buttons.get(type);
                button.setChecked(oldButton != null && oldButton.isChecked());
                styleToggle(button, typeLabel(type));
                button.addOnCheckedChangeListener((view, checked) -> {
                    styleToggle(view, typeLabel(type));
                    radiusRow.setVisibility(row.anyChecked() ? View.VISIBLE : View.GONE);
                    updateSubmitButton();
                });
                row.buttons.put(type, button);
                block.addView(button, buttonPosition++, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            if (old != null) radius.setText(old.radius.getText());
            radiusRow.setVisibility(row.anyChecked() ? View.VISIBLE : View.GONE);

            binding.calculationContainer.addView(block);
            calculationRows.put(dataset.getIri(), row);
        }
        updateSubmitButton();

        String note = "";
        if (calculationRows.isEmpty()) note = "No datasets can be calculated yet.";
        if (!unsupported.isEmpty()) {
            note += (note.isEmpty() ? "" : "\n") + "No supported calculation type: " + String.join(", ", unsupported);
        }
        binding.tvDatasetState.setText(note);
        binding.tvDatasetState.setVisibility(note.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** "Start calculating" is only available once something is selected and no save is in progress. */
    private void updateSubmitButton() {
        boolean ticked = false;
        for (CalculationRow row : calculationRows.values()) ticked |= row.anyChecked();
        binding.btnSubmit.setEnabled(ticked && !Boolean.TRUE.equals(submitViewModel.isRunning().getValue()));
    }

    /** Lists under each dataset name what is already running for it, separate from the buttons. */
    private void markRunningDatasets() {
        Map<String, Set<String>> running = new LinkedHashMap<>();
        if (schedulesJson != null) {
            try {
                JSONArray schedules = new JSONArray(schedulesJson);
                for (int i = 0; i < schedules.length(); i++) {
                    JSONObject settings = schedules.getJSONObject(i).getJSONObject("settings");
                    String key = settings.optString("dataset_iri") + " "
                            + ExposureDataset.shortName(settings.optString("rdf_type"));
                    running.computeIfAbsent(key, k -> new LinkedHashSet<>())
                            .add(Math.round(settings.optDouble("distance", 0)) + " m");
                }
            } catch (JSONException e) {
                return;   // showSchedules reports unreadable data
            }
        }
        for (Map.Entry<String, CalculationRow> row : calculationRows.entrySet()) {
            List<String> lines = new ArrayList<>();
            for (String type : row.getValue().buttons.keySet()) {
                Set<String> radii = running.get(row.getKey() + " " + ExposureDataset.shortName(type));
                if (radii != null) lines.add(typeLabel(type) + " (" + String.join(", ", radii) + ")");
            }
            TextView view = row.getValue().running;
            view.setText("Currently running: " + String.join(", ", lines));
            view.setVisibility(lines.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    /** "+ Name" outlined when it can be added, "✓ Name" filled once selected. */
    private void styleToggle(MaterialButton button, String label) {
        boolean checked = button.isChecked();
        int primary = themeColour(com.google.android.material.R.attr.colorPrimary);
        button.setText((checked ? "✓  " : "+  ") + label);
        button.setTextColor(checked ? themeColour(com.google.android.material.R.attr.colorOnPrimary) : primary);
        button.setBackgroundTintList(ColorStateList.valueOf(checked ? primary : Color.TRANSPARENT));
    }

    private int themeColour(int attribute) {
        return MaterialColors.getColor(binding.getRoot(), attribute);
    }

    /** "TrajectoryCount" -> "Trajectory count" */
    private static String typeLabel(String typeIri) {
        String words = ExposureDataset.shortName(typeIri).replaceAll("(?<=[a-z])(?=[A-Z])", " ");
        return words.isEmpty() ? words : words.charAt(0) + words.substring(1).toLowerCase(Locale.ROOT);
    }

    /** @return the calculations to register, or null (after telling the user) if the input is not usable. */
    @Nullable
    private List<ExposureScheduleRequest> tickedRequests() {
        List<ExposureScheduleRequest> requests = new ArrayList<>();
        for (CalculationRow row : calculationRows.values()) {
            if (!row.anyChecked()) continue;
            String text = row.radius.getText().toString().trim();
            double distance;
            try {
                distance = Double.parseDouble(text.isEmpty() ? DEFAULT_RADIUS_METERS : text);
            } catch (NumberFormatException e) {
                distance = 0;
            }
            if (!(distance > 0) || Double.isInfinite(distance)) {
                row.radius.setError("Enter a radius above 0");
                return null;
            }
            for (Map.Entry<String, MaterialButton> button : row.buttons.entrySet()) {
                if (!button.getValue().isChecked()) continue;
                String type = button.getKey();
                requests.add(new ExposureScheduleRequest(
                        row.dataset.getLabel(), row.dataset.getIri(), type, distance));
            }
        }
        if (requests.isEmpty()) {
            Toast.makeText(requireContext(), "Select at least one calculation", Toast.LENGTH_SHORT).show();
            return null;
        }
        return requests;
    }

    // ---- Running calculations -----------------------------------------------------------------------------

    private void loadSchedules() {
        binding.schedulesStatus.setText("Loading…");
        calculationRepository.getSchedules(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String json) {
                if (binding != null) showSchedules(json);
            }

            @Override
            public void onFailure(Throwable error) {
                if (binding == null) return;
                binding.schedulesStatus.setText("Could not load. Tap here to retry.");
                binding.schedulesStatus.setOnClickListener(v -> loadSchedules());
            }
        });
    }

    private void showSchedules(String json) {
        schedulesJson = json;
        markRunningDatasets();
        binding.schedulesStatus.setOnClickListener(null);
        binding.schedulesStatus.setClickable(false);
        binding.schedulesList.removeAllViews();
        try {
            JSONArray schedules = new JSONArray(json);
            // the count is visible even while the section is minimised
            binding.titleRunning.setText("Currently running (" + schedules.length() + ")");
            binding.schedulesStatus.setText("Nothing yet. Add one below.");
            binding.schedulesStatus.setVisibility(schedules.length() == 0 ? View.VISIBLE : View.GONE);
            for (int i = 0; i < schedules.length(); i++) {
                JSONObject schedule = schedules.getJSONObject(i);
                String label = describe(schedule.getJSONObject("settings"));
                String id = schedule.getString("id");

                LinearLayout row = new LinearLayout(requireContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(8), 0, 0);

                TextView text = new TextView(requireContext());
                text.setText(label + "\nStatus: " + schedule.optString("status", "unknown"));
                row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                MaterialButton stop = new MaterialButton(requireContext(), null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle);
                stop.setText("Stop");
                stop.setContentDescription("Stop " + label);
                stop.setOnClickListener(v -> confirmRemoveSchedule(id, label));
                row.addView(stop);

                binding.schedulesList.addView(row);
            }
        } catch (JSONException e) {
            binding.schedulesStatus.setText("Could not read your calculations.");
            binding.schedulesStatus.setVisibility(View.VISIBLE);
        }
    }

    /** e.g. "Hawker Centre · TrajectoryCount · 400 m" */
    private String describe(JSONObject settings) {
        String iri = settings.optString("dataset_iri");
        String name = iri;
        List<ExposureDataset> datasets = appPreferenceViewModel.getAvailableDatasets().getValue();
        if (datasets != null) {
            for (ExposureDataset dataset : datasets) {
                if (dataset.getIri().equals(iri)) {
                    name = dataset.getLabel();
                    break;
                }
            }
        }
        String type = settings.optString("rdf_type");
        type = type.substring(type.lastIndexOf('/') + 1);
        return name + " · " + type + " · " + Math.round(settings.optDouble("distance", 0)) + " m";
    }

    private void confirmRemoveSchedule(String id, String label) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Stop this calculation?")
                .setMessage(label + "\n\nIts exposure results are deleted too.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Stop and delete", (dialog, which) ->
                        calculationRepository.deleteSchedule(id, new RepositoryCallback<>() {
                            @Override
                            public void onSuccess(String result) {
                                if (binding != null) loadSchedules();
                            }

                            @Override
                            public void onFailure(Throwable error) {
                                if (binding != null) {
                                    Toast.makeText(requireContext(), "Could not stop it. Please try again.",
                                            Toast.LENGTH_SHORT).show();
                                }
                            }
                        }))
                .show();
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
        calculationRows.clear();
        binding = null;
    }
}