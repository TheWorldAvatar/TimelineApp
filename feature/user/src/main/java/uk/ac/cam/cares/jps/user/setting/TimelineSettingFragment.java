package uk.ac.cam.cares.jps.user.setting;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import javax.inject.Inject;

import dagger.hilt.android.AndroidEntryPoint;
import uk.ac.cam.cares.jps.data.ExposureCalculationAgentRepository;
import uk.ac.cam.cares.jps.data.TrajectoryRepository;
import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.sensor.ui.RecordingViewModel;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.AppPreferenceViewModel;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;
import uk.ac.cam.cares.jps.user.databinding.FragmentTimelineSettingBinding;

@AndroidEntryPoint
public class TimelineSettingFragment extends Fragment {
    private FragmentTimelineSettingBinding binding;
    private AppPreferenceViewModel appPreferenceViewModel;
    private RecordingViewModel recordingViewModel;
    @Inject
    TrajectoryRepository trajectoryRepository;
    @Inject
    ExposureCalculationAgentRepository calculationRepository;
    private final String[] durations = {
            "15 minutes", "30 minutes", "1 hour", "2 hours", "1 day", "No limit"
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentTimelineSettingBinding.inflate(inflater, container, false);
        binding.setLifecycleOwner(getViewLifecycleOwner());
        appPreferenceViewModel = new ViewModelProvider(requireActivity()).get(AppPreferenceViewModel.class);
        recordingViewModel = new ViewModelProvider(requireActivity()).get(RecordingViewModel.class);

        setupSpinner();
        initListeners();
        loadSchedules();
        return binding.getRoot();
    }

    private void initListeners() {
        appPreferenceViewModel.getAutoStart().observe(getViewLifecycleOwner(), isAutostartEnabled -> {
            if (isAutostartEnabled == null) {
                return;
            }
            binding.switchAutostart.setChecked(isAutostartEnabled);
            binding.labelAutostart.setText("Auto-Start Recording (" + (isAutostartEnabled ? "on" : "off") + ")");
        });

        binding.switchAutostart.setOnCheckedChangeListener((btn, isChecked) -> {
            appPreferenceViewModel.setAutoStart(isChecked);
            Toast.makeText(requireContext(),
                    "Auto-start " + (isChecked ? "enabled" : "disabled"),
                    Toast.LENGTH_SHORT).show();
        });

        binding.btnAutoDelete.setOnClickListener(v ->
                Toast.makeText(requireContext(),
                        "Auto-delete options coming soon",
                        Toast.LENGTH_SHORT).show());

        binding.btnDeleteAll.setOnClickListener(v -> confirmDeleteHistory());

        binding.timelineTopAppbar.setNavigationOnClickListener(view ->
                requireActivity().getOnBackPressedDispatcher().onBackPressed());
    }

    private void confirmDeleteHistory() {
        if (Boolean.TRUE.equals(recordingViewModel.getIsRecording().getValue())) {
            toast("Stop recording before deleting your history");
            return;
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Delete trajectory history?")
                .setMessage("This clears the history from all your registered phones and cannot be undone. "
                        + "Automatic calculations are kept. Data still waiting to upload may appear again. "
                        + "The app will restart.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (dialog, which) -> deleteHistory())
                .show();
    }

    private void deleteHistory() {
        Context appContext = requireContext().getApplicationContext();
        binding.btnDeleteAll.setEnabled(false);
        trajectoryRepository.deleteHistory(new RepositoryCallback<>() {
            @Override
            public void onSuccess(Void unused) {
                // restarting drops everything that screens still hold in memory
                Intent launch = appContext.getPackageManager()
                        .getLaunchIntentForPackage(appContext.getPackageName());
                appContext.startActivity(Intent.makeRestartActivityTask(launch.getComponent()));
                Runtime.getRuntime().exit(0);
            }

            @Override
            public void onFailure(Throwable error) {
                if (binding == null) return;
                binding.btnDeleteAll.setEnabled(true);
                toast("Could not delete history. Please try again.");
            }
        });
    }

    private void loadSchedules() {
        binding.schedulesStatus.setText("Loading…");
        calculationRepository.getSchedules(new RepositoryCallback<>() {
            @Override
            public void onSuccess(String json) {
                if (binding != null) showSchedules(json);
            }

            @Override
            public void onFailure(Throwable error) {
                if (binding != null) binding.schedulesStatus.setText("Could not load automatic calculations.");
            }
        });
    }

    private void showSchedules(String json) {
        binding.schedulesList.removeAllViews();
        try {
            JSONArray schedules = new JSONArray(json);
            binding.schedulesStatus.setText(schedules.length() == 0
                    ? "None yet. Datasets you submit on the exposure calculation page appear here."
                    : "Tap an entry to remove it.");
            for (int i = 0; i < schedules.length(); i++) {
                JSONObject schedule = schedules.getJSONObject(i);
                JSONObject settings = schedule.getJSONObject("settings");
                String label = describe(settings);

                TextView row = new TextView(requireContext());
                row.setText(label + "\nStatus: " + schedule.optString("status", "unknown"));
                row.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
                int padding = Math.round(12 * getResources().getDisplayMetrics().density);
                row.setPadding(0, padding, 0, padding);
                String id = schedule.getString("id");
                row.setOnClickListener(v -> confirmRemoveSchedule(id, label));
                binding.schedulesList.addView(row);
            }
        } catch (JSONException e) {
            binding.schedulesStatus.setText("Could not read automatic calculations.");
        }
    }

    /** e.g. "Hawker Centre · TrajectoryCount · 400 m" */
    private String describe(JSONObject settings) {
        String iri = settings.optString("dataset_iri");
        String name = iri;
        for (ExposureCalculationPreset preset : ExposureCalculationPreset.getAllPresets()) {
            if (preset.getDatasetIri().equals(iri)) {
                name = preset.getDisplayName();
                break;
            }
        }
        String type = settings.optString("rdf_type");
        type = type.substring(type.lastIndexOf('/') + 1);
        return name + " · " + type + " · " + Math.round(settings.optDouble("distance", 0)) + " m";
    }

    private void confirmRemoveSchedule(String id, String label) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Remove automatic calculation?")
                .setMessage(label + "\n\nIts exposure results are deleted too, including ones you "
                        + "calculated manually.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (dialog, which) ->
                        calculationRepository.deleteSchedule(id, new RepositoryCallback<>() {
                            @Override
                            public void onSuccess(String result) {
                                if (binding != null) loadSchedules();
                            }

                            @Override
                            public void onFailure(Throwable error) {
                                if (binding != null) toast("Could not remove it. Please try again.");
                            }
                        }))
                .show();
    }

    private void toast(String message) {
        Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show();
    }

    private void setupSpinner() {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                requireContext(),
                android.R.layout.simple_list_item_1,
                durations
        );
        binding.spinnerDuration.setAdapter(adapter);

        appPreferenceViewModel.getUploadDuration().observe(getViewLifecycleOwner(), duration -> {
            String value = (duration != null && !duration.isEmpty()) ? duration : durations[0];
            binding.spinnerDuration.setText(value, false);
        });

        binding.spinnerDuration.setOnItemClickListener((parent, view, position, id) -> {
            String selected = durations[position];
            appPreferenceViewModel.setUploadDuration(selected);
            Toast.makeText(requireContext(),
                    "Duration set to " + selected,
                    Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}