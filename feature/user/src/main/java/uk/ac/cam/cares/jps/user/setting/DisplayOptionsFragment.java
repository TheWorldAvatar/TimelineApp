package uk.ac.cam.cares.jps.user.setting;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.util.Base64;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;


import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

import dagger.hilt.android.AndroidEntryPoint;
import uk.ac.cam.cares.jps.sensor.ui.RecordingViewModel;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.AppPreferenceViewModel;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.DisplayOptionsViewModel;
import uk.ac.cam.cares.jps.user.R;
import uk.ac.cam.cares.jps.user.databinding.FragmentDisplayOptionsBinding;
import uk.ac.cam.cares.jps.user.viewmodel.LoginViewModel;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

/**
 * Advanced Options screen, reached from the profile dialog.
 * Lets the user configure trajectory colouring and trigger calculation. (Choosing which datasets are drawn on
 * the map lives in Exposure Calculation Settings, see ExposureSettingFragment.)
 */
@AndroidEntryPoint
public class DisplayOptionsFragment extends Fragment {

    private FragmentDisplayOptionsBinding binding;
    private DisplayOptionsViewModel displayOptionsViewModel;
    private AppPreferenceViewModel appPreferenceViewModel;
    private RecordingViewModel recordingViewModel;
    private LoginViewModel loginViewModel;
    private boolean suppressMockLocationSwitchEvent = false;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentDisplayOptionsBinding.inflate(inflater, container, false);
        displayOptionsViewModel = new ViewModelProvider(requireActivity()).get(DisplayOptionsViewModel.class);
        appPreferenceViewModel = new ViewModelProvider(requireActivity()).get(AppPreferenceViewModel.class);
        recordingViewModel = new ViewModelProvider(requireActivity()).get(RecordingViewModel.class);
        loginViewModel = new ViewModelProvider(requireActivity()).get(LoginViewModel.class);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.displayTopAppbar.setNavigationOnClickListener(v ->
                requireActivity().getOnBackPressedDispatcher().onBackPressed());

        // 1. Trajectory colour mode
        binding.displayOptionsToggle.check(
                displayOptionsViewModel.getTrajectoryView() == DisplayOptionsViewModel.TrajectoryView.ACTIVITY
                        ? binding.displayActivityButton.getId()
                        : binding.displayTripsVisitsButton.getId());

        binding.displayOptionsToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            displayOptionsViewModel.setTrajectoryView(checkedId == binding.displayActivityButton.getId()
                    ? DisplayOptionsViewModel.TrajectoryView.ACTIVITY
                    : DisplayOptionsViewModel.TrajectoryView.TRIPS_AND_VISITS);
        });

        // 2. Run Calculation button
        displayOptionsViewModel.isCalculationRunning.observe(getViewLifecycleOwner(), isRunning -> {
            boolean running = Boolean.TRUE.equals(isRunning);
            binding.runCalculationButton.setEnabled(!running);
            binding.runCalculationButton.setText(running ? "Calculating…" : "Run Calculation");
        });

        binding.runCalculationButton.setOnClickListener(v -> {
            displayOptionsViewModel.requestRunCalculation();
            Toast.makeText(requireContext(), "Starting calculation…", Toast.LENGTH_SHORT).show();
            requireActivity().getOnBackPressedDispatcher().onBackPressed();
        });

        // 3. Mock location toggle
        setupMockLocationToggle();

        // 4. Debug: copy the bearer token
        setupCopyTokenButton();
    }

    private void setupMockLocationToggle() {
        appPreferenceViewModel.getUseMockLocation().observe(getViewLifecycleOwner(), useMock -> {
            if (binding == null) return;
            boolean enabled = Boolean.TRUE.equals(useMock);
            suppressMockLocationSwitchEvent = true;
            binding.mockLocationSwitch.setChecked(enabled);
            suppressMockLocationSwitchEvent = false;
            recordingViewModel.setUseMockLocation(enabled);
        });

        appPreferenceViewModel.loadUseMockLocation();

        binding.mockLocationSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (suppressMockLocationSwitchEvent) {
                return;
            }
            appPreferenceViewModel.setUseMockLocation(isChecked);
            recordingViewModel.setUseMockLocation(isChecked);
            Toast.makeText(
                    requireContext(),
                    isChecked ? R.string.mock_location_enabled_toast : R.string.mock_location_disabled_toast,
                    Toast.LENGTH_SHORT
            ).show();
        });
    }

    /**
     * "Copy access token" button. Only shown in debug builds: the token is a live credential for the user's
     * account, so a release build never offers a way to read it out of the app. To get it in a release build
     * too, remove the debuggable check below (not recommended).
     */
    private void setupCopyTokenButton() {
        boolean debuggable = (requireContext().getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        binding.copyTokenSection.setVisibility(debuggable ? View.VISIBLE : View.GONE);
        if (!debuggable) return;

        binding.copyTokenButton.setOnClickListener(v -> {
            binding.copyTokenButton.setEnabled(false);
            // getAccessToken refreshes the token first if it has expired, so this is always a usable one
            loginViewModel.getAccessToken(new RepositoryCallback<>() {
                @Override
                public void onSuccess(String token) {
                    runOnUi(() -> {
                        copyToClipboard(token);
                        Toast.makeText(requireContext(), "Access token copied " + describeExpiry(token),
                                Toast.LENGTH_LONG).show();
                    });
                }

                @Override
                public void onFailure(Throwable error) {
                    runOnUi(() -> Toast.makeText(requireContext(),
                            "Could not get token: " + error.getMessage(), Toast.LENGTH_LONG).show());
                }
            });
        });
    }

    /** The token callback may arrive off the main thread, and the screen may be gone by then. */
    private void runOnUi(Runnable action) {
        Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            if (binding == null || !isAdded()) return;
            binding.copyTokenButton.setEnabled(true);
            action.run();
        });
    }

    private void copyToClipboard(String token) {
        ClipboardManager clipboard = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = ClipData.newPlainText("access token", token);
        if (Build.VERSION.SDK_INT >= 33) {
            // marks the clip as sensitive so Android does not show its content in the clipboard preview
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
            clip.getDescription().setExtras(extras);
        }
        clipboard.setPrimaryClip(clip);
    }

    /** Reads the "exp" claim from the token (a JWT) so you can see how long it stays valid. "" if unreadable. */
    private static String describeExpiry(String token) {
        try {
            String[] parts = token.split("\\.");
            byte[] payload = Base64.decode(parts[1], Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
            long exp = new JSONObject(new String(payload, StandardCharsets.UTF_8)).getLong("exp");
            long secondsLeft = exp - System.currentTimeMillis() / 1000;
            return secondsLeft > 0 ? "(expires in " + Math.max(1, secondsLeft / 60) + " min)" : "(already expired)";
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
