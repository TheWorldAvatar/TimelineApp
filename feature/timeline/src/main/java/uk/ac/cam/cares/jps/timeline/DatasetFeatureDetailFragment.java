package uk.ac.cam.cares.jps.timeline;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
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
import androidx.navigation.fragment.NavHostFragment;

import com.google.android.material.color.MaterialColors;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.Map;

import dagger.hilt.android.AndroidEntryPoint;
import uk.ac.cam.cares.jps.timeline.ui.manager.GeoBufferUtils;
import uk.ac.cam.cares.jps.timeline.viewmodel.ExposureBufferViewModel;
import uk.ac.cam.cares.jps.timelinemap.R;
import uk.ac.cam.cares.jps.timelinemap.databinding.FragmentDatasetFeatureDetailBinding;

@AndroidEntryPoint
public class DatasetFeatureDetailFragment extends Fragment {

    private FragmentDatasetFeatureDetailBinding binding;
    private ExposureBufferViewModel exposureBufferViewModel;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentDatasetFeatureDetailBinding.inflate(inflater, container, false);
        exposureBufferViewModel = new ViewModelProvider(requireActivity()).get(ExposureBufferViewModel.class);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        applyWindowInsets();

        binding.featureDetailToolbar.setNavigationOnClickListener(v ->
                NavHostFragment.findNavController(this).navigateUp());
        binding.featureDetailBackBt.setOnClickListener(v ->
                NavHostFragment.findNavController(this).navigateUp());

        exposureBufferViewModel.tappedFeature.observe(getViewLifecycleOwner(), this::renderFeature);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    private void applyWindowInsets() {
        final View root = binding.getRoot();
        final View appBar = binding.featureDetailAppBar;
        final View scroll = binding.featureDetailScroll;

        final int appBarInitLeft = appBar.getPaddingLeft();
        final int appBarInitTop = appBar.getPaddingTop();
        final int appBarInitRight = appBar.getPaddingRight();
        final int appBarInitBottom = appBar.getPaddingBottom();

        final int scrollInitLeft = scroll.getPaddingLeft();
        final int scrollInitTop = scroll.getPaddingTop();
        final int scrollInitRight = scroll.getPaddingRight();
        final int scrollInitBottom = scroll.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            appBar.setPadding(
                    appBarInitLeft + bars.left,
                    appBarInitTop + bars.top,
                    appBarInitRight + bars.right,
                    appBarInitBottom);
            scroll.setPadding(
                    scrollInitLeft + bars.left,
                    scrollInitTop,
                    scrollInitRight + bars.right,
                    scrollInitBottom + bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(root);
    }

    private void renderFeature(@Nullable ExposureBufferViewModel.TappedDatasetFeature feature) {
        if (binding == null) return;
        if (feature == null) {
            binding.featureDetailContent.setVisibility(View.GONE);
            binding.featureDetailEmptyState.setVisibility(View.VISIBLE);
            return;
        }

        binding.featureDetailContent.setVisibility(View.VISIBLE);
        binding.featureDetailEmptyState.setVisibility(View.GONE);

        try {
            binding.featureDetailSwatch.setBackgroundTintList(
                    ColorStateList.valueOf(Color.parseColor(feature.accentColorHex)));
        } catch (IllegalArgumentException ignored) {
            // Keep default swatch tint if accent hex is unavailable
        }
        binding.featureDetailDatasetTv.setText(feature.datasetLabel);
        binding.featureDetailTitleTv.setText(feature.title);

        String geomType = extractGeometryType(feature.featureJson);
        if (geomType != null && !geomType.isEmpty()) {
            binding.featureDetailGeomBadgeTv.setVisibility(View.VISIBLE);
            binding.featureDetailGeomBadgeTv.setText(geomType);
            GradientDrawable geomBg = new GradientDrawable();
            geomBg.setCornerRadius(dp(8));
            geomBg.setColor(MaterialColors.getColor(
                    binding.featureDetailGeomBadgeTv,
                    com.google.android.material.R.attr.colorSurfaceVariant,
                    0xFFE2E8F0));
            binding.featureDetailGeomBadgeTv.setBackground(geomBg);
        } else {
            binding.featureDetailGeomBadgeTv.setVisibility(View.GONE);
        }

        String coordsLabel = extractRepresentativeCoords(feature.featureJson);
        if (coordsLabel != null) {
            binding.featureDetailCoordsRow.setVisibility(View.VISIBLE);
            binding.featureDetailCoordsTv.setText(coordsLabel);
            binding.featureDetailCopyCoordsBt.setOnClickListener(v -> copyCoordinates(coordsLabel));
        } else {
            binding.featureDetailCoordsRow.setVisibility(View.GONE);
        }

        renderBufferBanner(feature);
        renderAttributes(feature);
    }

    private void renderBufferBanner(@NonNull ExposureBufferViewModel.TappedDatasetFeature feature) {
        if (Double.isNaN(feature.distanceMeters)) {
            binding.featureDetailBufferBanner.setVisibility(View.GONE);
            return;
        }

        binding.featureDetailBufferBanner.setVisibility(View.VISIBLE);
        String distStr = GeoBufferUtils.formatDistanceLabel(feature.distanceMeters);
        GradientDrawable bannerBg = new GradientDrawable();
        bannerBg.setCornerRadius(dp(14));

        if (feature.bufferMeters != null) {
            String bufStr = formatMeters(feature.bufferMeters);
            if (feature.insideBuffer) {
                bannerBg.setColor(Color.parseColor("#1E16A34A"));
                bannerBg.setStroke(dp(1), Color.parseColor("#6616A34A"));
                binding.featureDetailBufferBadgeTv.setTextColor(Color.parseColor("#15803D"));
                binding.featureDetailBufferBadgeTv.setText("Inside " + bufStr + " buffer · " + distStr + " from route");
                binding.featureDetailBufferSubTv.setText("Within the active buffer corridor for this segment.");
            } else {
                int surfaceVar = MaterialColors.getColor(
                        binding.featureDetailBufferBanner,
                        com.google.android.material.R.attr.colorSurfaceVariant,
                        0xFFE2E8F0);
                int onSurfaceVar = MaterialColors.getColor(
                        binding.featureDetailBufferBanner,
                        com.google.android.material.R.attr.colorOnSurfaceVariant,
                        0xFF475569);
                bannerBg.setColor(surfaceVar);
                bannerBg.setStroke(dp(1), Color.parseColor("#4064748B"));
                binding.featureDetailBufferBadgeTv.setTextColor(onSurfaceVar);
                binding.featureDetailBufferBadgeTv.setText("Outside " + bufStr + " buffer · " + distStr + " from route");
                binding.featureDetailBufferSubTv.setText("Beyond the " + bufStr + " corridor around this segment.");
            }
            binding.featureDetailBufferSubTv.setVisibility(View.VISIBLE);
        } else {
            int surfaceVar = MaterialColors.getColor(
                    binding.featureDetailBufferBanner,
                    com.google.android.material.R.attr.colorSurfaceVariant,
                    0xFFE2E8F0);
            int onSurface = MaterialColors.getColor(
                    binding.featureDetailBufferBanner,
                    com.google.android.material.R.attr.colorOnSurface,
                    0xFF1E293B);
            bannerBg.setColor(surfaceVar);
            binding.featureDetailBufferBadgeTv.setTextColor(onSurface);
            binding.featureDetailBufferBadgeTv.setText("Distance from route: " + distStr);
            binding.featureDetailBufferSubTv.setVisibility(View.GONE);
        }
        binding.featureDetailBufferBanner.setBackground(bannerBg);
    }

    private void renderAttributes(@NonNull ExposureBufferViewModel.TappedDatasetFeature feature) {
        LinearLayout container = binding.featureDetailAttributesContainer;
        container.removeAllViews();

        int attrCount = feature.attributes.size();
        binding.featureDetailAttrCountTv.setText(attrCount == 1 ? "1 field" : attrCount + " fields");

        int onSurface = MaterialColors.getColor(
                container, com.google.android.material.R.attr.colorOnSurface, 0xFF191C1D);
        int onSurfaceVariant = MaterialColors.getColor(
                container, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);
        int outlineVariant = MaterialColors.getColor(
                container, com.google.android.material.R.attr.colorOutlineVariant, 0xFFCBD5E1);

        if (feature.attributes.isEmpty()) {
            TextView emptyTv = new TextView(requireContext());
            emptyTv.setText(R.string.feature_details_no_attributes);
            emptyTv.setTextSize(13f);
            emptyTv.setTextColor(onSurfaceVariant);
            emptyTv.setPadding(0, dp(4), 0, dp(4));
            container.addView(emptyTv);
            return;
        }

        int index = 0;
        for (Map.Entry<String, String> entry : feature.attributes.entrySet()) {
            if (index > 0) {
                View divider = new View(requireContext());
                LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
                divider.setLayoutParams(divLp);
                divider.setBackgroundColor(outlineVariant);
                divider.setAlpha(0.55f);
                container.addView(divider);
            }

            LinearLayout row = new LinearLayout(requireContext());
            row.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(10), 0, dp(10));

            TextView keyTv = new TextView(requireContext());
            keyTv.setText(entry.getKey());
            keyTv.setTextColor(onSurfaceVariant);
            keyTv.setTextSize(11.5f);

            TextView valTv = new TextView(requireContext());
            valTv.setText(entry.getValue());
            valTv.setTextColor(onSurface);
            valTv.setTextSize(14f);
            valTv.setTextIsSelectable(true);
            valTv.setPadding(0, dp(2), 0, 0);

            row.addView(keyTv);
            row.addView(valTv);
            container.addView(row);
            index++;
        }
    }

    private void copyCoordinates(@NonNull String coordsLabel) {
        ClipboardManager clipboard = (ClipboardManager)
                requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Feature coordinates", coordsLabel));
            Toast.makeText(requireContext(), R.string.feature_details_copied, Toast.LENGTH_SHORT).show();
        }
    }

    @Nullable
    private static String extractGeometryType(@Nullable JSONObject featureJson) {
        if (featureJson == null) return null;
        JSONObject geom = featureJson.optJSONObject("geometry");
        if (geom == null) return null;
        String type = geom.optString("type", "").trim();
        return type.isEmpty() ? null : type;
    }

    @Nullable
    private static String extractRepresentativeCoords(@Nullable JSONObject featureJson) {
        if (featureJson == null) return null;
        JSONObject geom = featureJson.optJSONObject("geometry");
        if (geom == null) return null;
        String type = geom.optString("type", "");
        JSONArray coords = geom.optJSONArray("coordinates");
        if (coords == null) return null;

        double[] lngLat = null;
        if ("Point".equals(type)) {
            lngLat = readLngLatPair(coords);
        } else if ("MultiPoint".equals(type) || "LineString".equals(type)) {
            lngLat = readLngLatPair(coords.optJSONArray(0));
        } else if ("Polygon".equals(type) || "MultiLineString".equals(type)) {
            JSONArray ring = coords.optJSONArray(0);
            if (ring != null) {
                lngLat = averageLngLatRing(ring);
            }
        } else if ("MultiPolygon".equals(type)) {
            JSONArray poly = coords.optJSONArray(0);
            if (poly != null) {
                JSONArray ring = poly.optJSONArray(0);
                if (ring != null) {
                    lngLat = averageLngLatRing(ring);
                }
            }
        }
        if (lngLat == null) return null;
        return String.format(Locale.US, "%.5f, %.5f", lngLat[1], lngLat[0]);
    }

    @Nullable
    private static double[] readLngLatPair(@Nullable JSONArray arr) {
        if (arr == null || arr.length() < 2) return null;
        double lng = arr.optDouble(0, Double.NaN);
        double lat = arr.optDouble(1, Double.NaN);
        if (Double.isNaN(lng) || Double.isNaN(lat)) return null;
        return new double[]{lng, lat};
    }

    @Nullable
    private static double[] averageLngLatRing(@NonNull JSONArray ring) {
        int count = ring.length();
        if (count == 0) return null;
        int limit = count > 1 ? count : 1;
        double[] first = readLngLatPair(ring.optJSONArray(0));
        double[] last = readLngLatPair(ring.optJSONArray(count - 1));
        if (count > 3 && first != null && last != null
                && Math.abs(first[0] - last[0]) < 1e-9
                && Math.abs(first[1] - last[1]) < 1e-9) {
            limit = count - 1;
        }
        double sumLng = 0.0;
        double sumLat = 0.0;
        int valid = 0;
        for (int i = 0; i < limit; i++) {
            double[] pair = readLngLatPair(ring.optJSONArray(i));
            if (pair != null) {
                sumLng += pair[0];
                sumLat += pair[1];
                valid++;
            }
        }
        if (valid == 0) return null;
        return new double[]{sumLng / valid, sumLat / valid};
    }

    private static String formatMeters(double meters) {
        if (meters >= 1000.0) {
            double km = meters / 1000.0;
            return (km == Math.floor(km))
                    ? String.format(Locale.getDefault(), "%.0f km", km)
                    : String.format(Locale.getDefault(), "%.1f km", km);
        }
        return Math.round(meters) + " m";
    }

    private int dp(int dp) {
        return Math.round(dp * requireContext().getResources().getDisplayMetrics().density);
    }
}