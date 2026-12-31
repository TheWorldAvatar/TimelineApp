package uk.ac.cam.cares.jps.user.setting;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;




import javax.inject.Inject;

import dagger.hilt.android.AndroidEntryPoint;
import uk.ac.cam.cares.jps.data.TrajectoryRepository;
import uk.ac.cam.cares.jps.sensor.ui.RecordingViewModel;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.AppPreferenceViewModel;
import uk.ac.cam.cares.jps.user.databinding.FragmentTimelineSettingBinding;

@AndroidEntryPoint
public class TimelineSettingFragment extends Fragment {
    private FragmentTimelineSettingBinding binding;
    private AppPreferenceViewModel appPreferenceViewModel;
    private RecordingViewModel recordingViewModel;
    @Inject
    TrajectoryRepository trajectoryRepository;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentTimelineSettingBinding.inflate(inflater, container, false);
        binding.setLifecycleOwner(getViewLifecycleOwner());
        appPreferenceViewModel = new ViewModelProvider(requireActivity()).get(AppPreferenceViewModel.class);
        recordingViewModel = new ViewModelProvider(requireActivity()).get(RecordingViewModel.class);

        initListeners();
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

        binding.btnDeleteAll.setOnClickListener(v -> confirmDeleteHistory());

        binding.timelineTopAppbar.setNavigationOnClickListener(view ->
                requireActivity().getOnBackPressedDispatcher().onBackPressed());
    }

    private void confirmDeleteHistory() {
        DeleteHistoryDialog.show(requireContext(),
                Boolean.TRUE.equals(recordingViewModel.getIsRecording().getValue()),
                trajectoryRepository);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}