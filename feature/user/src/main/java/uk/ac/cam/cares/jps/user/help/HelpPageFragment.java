package uk.ac.cam.cares.jps.user.help;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.NavDirections;
import androidx.navigation.fragment.NavHostFragment;

import dagger.hilt.android.AndroidEntryPoint;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.TooltipTriggerViewModel;
import uk.ac.cam.cares.jps.user.R;
import uk.ac.cam.cares.jps.user.databinding.FragmentHelpBinding;
import uk.ac.cam.cares.jps.user.databinding.HelpItemBinding;

@AndroidEntryPoint
public class HelpPageFragment extends Fragment {

    private FragmentHelpBinding binding;

    public HelpPageFragment() {
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentHelpBinding.inflate(inflater, container, false);

        binding.topAppbar.setNavigationOnClickListener(v ->
                NavHostFragment.findNavController(this).navigateUp());

        // Start here (hero card)
        binding.helpGettingStartedRow.setOnClickListener(v -> navigate(
                HelpPageFragmentDirections.actionHelpPageFragmentToHelpGettingStartedFragment()));

        // Learn the basics
        bindRow(binding.helpAboutRow, R.string.help_topic_about, R.string.help_sub_about,
                R.drawable.ic_help_info, HelpPageFragmentDirections.actionHelpPageFragmentToHelpAboutFragment());
        bindRow(binding.helpMapInteractionRow, R.string.help_topic_map, R.string.help_sub_map,
                R.drawable.ic_map, HelpPageFragmentDirections.actionHelpPageFragmentToHelpMapFragment());
        bindRow(binding.helpRecordingRow, R.string.help_topic_recording, R.string.help_sub_recording,
                R.drawable.ic_help_record, HelpPageFragmentDirections.actionHelpPageFragmentToHelpRecordingFragment());

        // Exposure and your data
        bindRow(binding.helpExposureRow, R.string.help_topic_exposure, R.string.help_sub_exposure,
                R.drawable.ic_help_layers, HelpPageFragmentDirections.actionHelpPageFragmentToHelpExposureFragment());
        bindRow(binding.helpFeaturesRow, R.string.help_topic_helpful_features, R.string.help_sub_features,
                R.drawable.ic_autostart, HelpPageFragmentDirections.actionHelpPageFragmentToHelpFeaturesFragment());
        bindRow(binding.helpLocationHistoryRow, R.string.help_topic_location_history, R.string.help_sub_location_history,
                R.drawable.ic_timeline, HelpPageFragmentDirections.actionHelpPageFragmentToHelpLocationFragment());

        // Reference and support
        bindRow(binding.helpSensorDocumentationRow, R.string.help_topic_sensor_documentation, R.string.help_sub_sensor,
                R.drawable.ic_sensor, HelpPageFragmentDirections.actionHelpPageFragmentToHelpSensorFragment());
        bindRow(binding.helpFaqRow, R.string.help_topic_faq, R.string.help_sub_faq,
                R.drawable.ic_faq, HelpPageFragmentDirections.actionHelpPageFragmentToHelpFaqFragment());

        // Replay the app tour (same behaviour as the button on the About page)
        bindRow(binding.helpTourRow, R.string.help_topic_tour, R.string.help_sub_tour,
                R.drawable.ic_refresh_24, null);
        binding.helpTourRow.getRoot().setOnClickListener(v -> replayTour());

        return binding.getRoot();
    }

    private void bindRow(HelpItemBinding row, @StringRes int title, @StringRes int subtitle,
                         @DrawableRes int icon, @Nullable NavDirections directions) {
        row.helpTopicTitle.setText(title);
        row.helpTopicSubtitle.setText(subtitle);
        row.helpTopicIcon.setImageResource(icon);
        if (directions != null) {
            row.getRoot().setOnClickListener(v -> navigate(directions));
        }
    }

    private void navigate(NavDirections directions) {
        NavHostFragment.findNavController(this).navigate(directions);
    }

    private void replayTour() {
        SharedPreferences prefs = requireContext().getSharedPreferences("tooltip_prefs", Context.MODE_PRIVATE);
        prefs.edit().putBoolean("tooltip_skip", false).apply();

        TooltipTriggerViewModel tooltipTriggerViewModel =
                new ViewModelProvider(requireActivity()).get(TooltipTriggerViewModel.class);
        tooltipTriggerViewModel.requestTooltipTrigger();
        Toast.makeText(requireContext(), R.string.help_tour_toast, Toast.LENGTH_SHORT).show();

        NavHostFragment.findNavController(this)
                .navigate(Uri.parse(getString(uk.ac.cam.cares.jps.utils.R.string.timeline_fragment_link)));
    }
}
