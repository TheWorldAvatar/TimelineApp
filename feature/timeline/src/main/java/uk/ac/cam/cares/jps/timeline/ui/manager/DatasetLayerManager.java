package uk.ac.cam.cares.jps.timeline.ui.manager;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ViewModelProvider;

import com.mapbox.bindgen.Expected;
import com.mapbox.bindgen.None;
import com.mapbox.bindgen.Value;
import com.mapbox.maps.ExtensionUtils;
import com.mapbox.maps.LayerPosition;
import com.mapbox.maps.MapView;
import com.mapbox.maps.Style;
import com.mapbox.maps.StyleObjectInfo;

import org.apache.log4j.Logger;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.model.ExposureDataset;
import uk.ac.cam.cares.jps.model.ExposureDisplaySlots;
import uk.ac.cam.cares.jps.timeline.viewmodel.DatasetLayerViewModel;
import uk.ac.cam.cares.jps.timelinemap.R;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.AppPreferenceViewModel;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.DisplayOptionsViewModel;

/**
 * UI manager for the exposure dataset layers shown on the map.
 *
 * Up to ExposureDisplaySlots.MAX_SLOTS datasets can be shown at once. Which ones is chosen in the display
 * options screen (AppPreferenceViewModel.getDisplayDatasetSlots()); the master "Show Dataset" switch
 * (DisplayOptionsViewModel) hides or shows all of them. Each dataset is drawn in the colour of its slot
 * (rasters are images and keep the colours GeoServer renders them with).
 *
 * Every dataset gets its own Mapbox source and layers, named after the dataset id, so they can be added and
 * removed independently of each other.
 *
 * It also owns the dataset legend card (dataset_legend_card in fragment_timeline.xml): hidden until the
 * "Show dataset" switch is on, then listing each selected dataset with its map colour. The card is stacked
 * directly above the modes legend, which TrajectoryManager positions.
 */
public class DatasetLayerManager {

    private static final double MIN_LON = 103.60;
    private static final double MIN_LAT = 1.15;
    private static final double MAX_LON = 104.05;
    private static final double MAX_LAT = 1.48;
    private static final double[] RASTER_BBOX = {MIN_LON, MIN_LAT, MAX_LON, MAX_LAT};

    private final Logger LOGGER = Logger.getLogger(DatasetLayerManager.class);
    private final Fragment fragment;
    private final DatasetLayerViewModel viewModel;
    private final AppPreferenceViewModel appPreferenceViewModel;
    private final DisplayOptionsViewModel displayOptionsViewModel;
    private final MapView mapView;

    // dataset legend card
    private final View legendRoot;
    private boolean legendExpanded = true;
    private static final int[] LEGEND_ROWS = {R.id.dataset_legend_row_1, R.id.dataset_legend_row_2, R.id.dataset_legend_row_3};
    private static final int[] LEGEND_SWATCHES = {R.id.dataset_legend_swatch_1, R.id.dataset_legend_swatch_2, R.id.dataset_legend_swatch_3};
    private static final int[] LEGEND_TEXTS = {R.id.dataset_legend_text_1, R.id.dataset_legend_text_2, R.id.dataset_legend_text_3};

    /** Dataset id -> slot it is currently painted in. Only touched on the main thread (map style callbacks). */
    private final Map<String, Integer> painted = new HashMap<>();

    public DatasetLayerManager(Fragment fragment, MapView mapView) {
        this.fragment = fragment;
        this.mapView = mapView;
        viewModel = new ViewModelProvider(fragment).get(DatasetLayerViewModel.class);
        appPreferenceViewModel = new ViewModelProvider(fragment.requireActivity()).get(AppPreferenceViewModel.class);
        displayOptionsViewModel = new ViewModelProvider(fragment.requireActivity()).get(DisplayOptionsViewModel.class);

        appPreferenceViewModel.loadExposureParams();
        appPreferenceViewModel.loadAvailableDatasets();   // only used to show nice names in the legend

        legendRoot = fragment.requireView();
        setupLegend(fragment.getViewLifecycleOwner());
        // legend names can arrive after the selection does
        appPreferenceViewModel.getAvailableDatasets().observe(fragment.getViewLifecycleOwner(), available -> updateLegend());

        // Anything that can change what should be on the map re-runs the same sync()
        appPreferenceViewModel.getDisplayDatasetSlots().observe(fragment.getViewLifecycleOwner(), slots -> sync());
        displayOptionsViewModel.showDatasetLayer.observe(fragment.getViewLifecycleOwner(), show -> sync());
        viewModel.geoJsonById.observe(fragment.getViewLifecycleOwner(), geoJson -> sync());
        viewModel.rasterById.observe(fragment.getViewLifecycleOwner(), rasters -> sync());

        viewModel.error.observe(fragment.getViewLifecycleOwner(), error -> {
            if (error != null) {
                LOGGER.error("Failed to load exposure dataset layer", error);
            }
        });
    }

    public void toggleDatasetLayer() {
        displayOptionsViewModel.setShowDatasetLayer(!displayOptionsViewModel.isShowDatasetLayer());
    }

    /**
     * Brings the map in line with the current choice: starts loading datasets that are wanted but not loaded
     * yet, removes layers that are no longer wanted, and paints wanted datasets whose data has arrived.
     */
    private void sync() {
        updateLegend();

        // dataset id -> slot, for everything that should currently be on the map
        Map<String, Integer> desired = new LinkedHashMap<>();
        List<String> slots = appPreferenceViewModel.getDisplayDatasetSlots().getValue();
        if (displayOptionsViewModel.isShowDatasetLayer() && slots != null) {
            for (int i = 0; i < slots.size(); i++) {
                if (!slots.get(i).isEmpty()) desired.put(slots.get(i), i);
            }
        }

        Set<String> desiredRasters = new HashSet<>();
        for (String id : desired.keySet()) {
            if (DatasetLayerViewModel.isRasterDataset(id)) {
                desiredRasters.add(id);
                viewModel.loadRaster(id, RASTER_BBOX);
            } else {
                viewModel.loadDataset(id);
            }
        }
        viewModel.retainRasters(desiredRasters);

        Map<String, String> geoJsonById = viewModel.geoJsonById.getValue();
        Map<String, Bitmap> rasterById = viewModel.rasterById.getValue();

        mapView.getMapboxMap().getStyle(style -> {
            // 1. remove layers that are no longer wanted (or whose slot, so colour, changed)
            Iterator<Map.Entry<String, Integer>> it = painted.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, Integer> entry = it.next();
                Integer wantedSlot = desired.get(entry.getKey());
                if (wantedSlot == null || !wantedSlot.equals(entry.getValue())) {
                    removeDatasetLayersAndSource(style, entry.getKey());
                    it.remove();
                }
            }

            // 2. paint wanted datasets that are loaded but not on the map yet
            for (Map.Entry<String, Integer> entry : desired.entrySet()) {
                String id = entry.getKey();
                if (painted.containsKey(id)) continue;
                if (DatasetLayerViewModel.isRasterDataset(id)) {
                    Bitmap bitmap = rasterById == null ? null : rasterById.get(id);
                    if (bitmap != null) {
                        paintRaster(style, id, bitmap);
                        painted.put(id, entry.getValue());
                    }
                } else {
                    String geoJson = geoJsonById == null ? null : geoJsonById.get(id);
                    if (geoJson != null && !geoJson.isEmpty()) {
                        paintDataset(style, id, entry.getValue(), geoJson);
                        painted.put(id, entry.getValue());
                    }
                }
            }
        });
    }


    // ---- legend -----------------------------------------------------------------------------------------

    /** Collapse/expand on header tap, and keeps the card stacked above the modes legend as things move. */
    private void setupLegend(LifecycleOwner owner) {
        View card = legendRoot.findViewById(R.id.dataset_legend_card);
        View header = legendRoot.findViewById(R.id.dataset_legend_header);
        View content = legendRoot.findViewById(R.id.dataset_legend_content);
        View chevron = legendRoot.findViewById(R.id.dataset_legend_chevron);
        if (card == null || header == null || content == null) return;

        header.setOnClickListener(v -> {
            legendExpanded = !legendExpanded;
            content.setVisibility(legendExpanded ? View.VISIBLE : View.GONE);
            if (chevron != null) {
                chevron.animate().rotation(legendExpanded ? 180f : 0f).setDuration(150).start();
            }
            card.post(this::positionLegend);
        });

        // The modes legend moves whenever the bottom sheet moves, so re-stack on every frame (cheap: it only
        // sets a translation when the value actually changed)
        ViewTreeObserver.OnPreDrawListener preDraw = () -> {
            positionLegend();
            return true;
        };
        legendRoot.getViewTreeObserver().addOnPreDrawListener(preDraw);
        owner.getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override
            public void onDestroy(@NonNull LifecycleOwner lifecycleOwner) {
                ViewTreeObserver vto = legendRoot.getViewTreeObserver();
                if (vto.isAlive()) vto.removeOnPreDrawListener(preDraw);
            }
        });
    }

    /** Shows or hides the legend and fills one row per selected dataset (colour chip + name). */
    private void updateLegend() {
        View card = legendRoot.findViewById(R.id.dataset_legend_card);
        if (card == null) return;

        List<String> slots = appPreferenceViewModel.getDisplayDatasetSlots().getValue();
        boolean show = displayOptionsViewModel.isShowDatasetLayer()
                && slots != null && ExposureDisplaySlots.countSelected(slots) > 0;
        card.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;

        for (int i = 0; i < LEGEND_ROWS.length; i++) {
            View row = legendRoot.findViewById(LEGEND_ROWS[i]);
            String id = i < slots.size() ? slots.get(i) : "";
            if (row == null) continue;
            if (id.isEmpty()) {
                row.setVisibility(View.GONE);
                continue;
            }
            row.setVisibility(View.VISIBLE);

            View swatch = legendRoot.findViewById(LEGEND_SWATCHES[i]);
            if (DatasetLayerViewModel.isRasterDataset(id)) {
                // rasters keep GeoServer's own colours, so they get an outlined ring instead of a coloured dot
                swatch.setBackgroundResource(R.drawable.legend_swatch_raster);
                swatch.setBackgroundTintList(null);
            } else {
                swatch.setBackgroundResource(R.drawable.legend_swatch_shape);
                swatch.setBackgroundTintList(ColorStateList.valueOf(
                        Color.parseColor(ExposureDisplaySlots.COLOURS[i % ExposureDisplaySlots.COLOURS.length])));
            }
            ((TextView) legendRoot.findViewById(LEGEND_TEXTS[i])).setText(
                    labelFor(id) + (DatasetLayerViewModel.isRasterDataset(id) ? " (raster)" : ""));
        }
        card.post(this::positionLegend);
    }

    /** Display name for a dataset id: preset name, else the knowledge graph's label, else the id tidied up. */
    private String labelFor(String id) {
        for (ExposureCalculationPreset preset : ExposureCalculationPreset.getAllPresets()) {
            if (preset.getTableName().equals(id)) return preset.getDisplayName();
        }
        List<ExposureDataset> available = appPreferenceViewModel.getAvailableDatasets().getValue();
        if (available != null) {
            for (ExposureDataset dataset : available) {
                if (dataset.getDerivedTableName().equals(id)) return dataset.getLabel();
            }
        }
        StringBuilder pretty = new StringBuilder();
        for (String word : id.replace('_', ' ').trim().split("\\s+")) {
            if (word.isEmpty()) continue;
            if (pretty.length() > 0) pretty.append(' ');
            pretty.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return pretty.toString();
    }

    /** Sits the dataset legend directly above the modes legend (never above the top bar). */
    private void positionLegend() {
        View card = legendRoot.findViewById(R.id.dataset_legend_card);
        View modes = legendRoot.findViewById(R.id.legend_card);
        if (card == null || modes == null
                || card.getVisibility() != View.VISIBLE || card.getHeight() == 0 || modes.getHeight() == 0) {
            return;
        }
        float density = legendRoot.getResources().getDisplayMetrics().density;
        float desiredBottom = modes.getTop() + modes.getTranslationY() - 8f * density;

        View appBar = legendRoot.findViewById(R.id.app_bar_layout);
        float minTop = appBar != null ? appBar.getBottom() + 8f * density : 8f * density;
        desiredBottom = Math.max(desiredBottom, minTop + card.getHeight());

        float target = desiredBottom - card.getBottom();
        if (Math.abs(card.getTranslationY() - target) > 0.5f) {
            card.setTranslationY(target);
        }
    }

    // ---- per-dataset Mapbox ids -------------------------------------------------------------------------

    private static String base(String datasetId) {
        return "exposure_dataset_" + datasetId.replaceAll("[^A-Za-z0-9_]", "_");
    }

    private static String sourceId(String id)         { return base(id) + "_source"; }
    private static String pointLayerId(String id)     { return base(id) + "_point_layer"; }
    private static String fillLayerId(String id)      { return base(id) + "_polygon_fill_layer"; }
    private static String outlineLayerId(String id)   { return base(id) + "_polygon_outline_layer"; }
    private static String rasterSourceId(String id)   { return base(id) + "_raster_source"; }
    private static String rasterLayerId(String id)    { return base(id) + "_raster_layer"; }

    // ---- raster -----------------------------------------------------------------------------------------

    private void paintRaster(Style style, String datasetId, Bitmap bitmap) {
        try {
            if (!style.styleSourceExists(rasterSourceId(datasetId))) {
                JSONArray coordinates = new JSONArray()
                        .put(new JSONArray().put(MIN_LON).put(MAX_LAT))
                        .put(new JSONArray().put(MAX_LON).put(MAX_LAT))
                        .put(new JSONArray().put(MAX_LON).put(MIN_LAT))
                        .put(new JSONArray().put(MIN_LON).put(MIN_LAT));
                JSONObject sourceJson = new JSONObject();
                sourceJson.put("type", "image");
                sourceJson.put("coordinates", coordinates);

                Expected<String, None> sourceResult = style.addStyleSource(
                        rasterSourceId(datasetId),
                        Objects.requireNonNull(Value.fromJson(sourceJson.toString()).getValue())
                );
                LOGGER.debug("raster source '" + datasetId + "': " + (sourceResult.isError() ? sourceResult.getError() : "success"));

                Expected<String, None> imageResult = style.updateStyleImageSourceImage(
                        rasterSourceId(datasetId), ExtensionUtils.toMapboxImage(bitmap));
                LOGGER.debug("raster image '" + datasetId + "': " + (imageResult.isError() ? imageResult.getError() : "success"));
            }

            if (!style.styleLayerExists(rasterLayerId(datasetId))) {
                JSONObject paint = new JSONObject();
                paint.put("raster-opacity", 0.6);
                paint.put("raster-fade-duration", 0);
                JSONObject layerJson = new JSONObject();
                layerJson.put("id", rasterLayerId(datasetId));
                layerJson.put("type", "raster");
                layerJson.put("source", rasterSourceId(datasetId));
                layerJson.put("paint", paint);
                Expected<String, None> layerResult = style.addStyleLayer(
                        Objects.requireNonNull(Value.fromJson(layerJson.toString()).getValue()),
                        findPositionBelowLabels(style));
                LOGGER.debug("raster layer '" + datasetId + "': " + (layerResult.isError() ? layerResult.getError() : "success"));
            }
        } catch (JSONException e) {
            LOGGER.error("Error painting raster layer '" + datasetId + "'", e);
        }
    }

    private LayerPosition findPositionBelowLabels(Style style) {
        for (StyleObjectInfo layerInfo : style.getStyleLayers()) {
            if ("symbol".equals(layerInfo.getType())) {
                return new LayerPosition(null, layerInfo.getId(), null);
            }
        }
        return null;
    }

    // ---- vector -----------------------------------------------------------------------------------------

    private void paintDataset(Style style, String datasetId, int slot, String geoJson) {
        try {
            String colour = ExposureDisplaySlots.COLOURS[slot % ExposureDisplaySlots.COLOURS.length];

            JSONObject geoJsonObject = new JSONObject(geoJson);
            boolean hasPolygon = containsGeometryType(geoJsonObject, "Polygon", "MultiPolygon");
            boolean hasPoint = containsGeometryType(geoJsonObject, "Point", "MultiPoint");

            if (!style.styleSourceExists(sourceId(datasetId))) {
                JSONObject sourceJson = new JSONObject();
                sourceJson.put("type", "geojson");
                sourceJson.put("data", geoJsonObject);

                Expected<String, None> sourceResult = style.addStyleSource(
                        sourceId(datasetId),
                        Objects.requireNonNull(Value.fromJson(sourceJson.toString()).getValue())
                );
                LOGGER.debug("dataset source '" + datasetId + "': " + (sourceResult.isError() ? sourceResult.getError() : "success"));
            }

            if (hasPolygon) addPolygonLayers(style, datasetId, colour);
            if (hasPoint) addPointLayer(style, datasetId, colour);
            if (!hasPolygon && !hasPoint) {
                LOGGER.warn("Dataset '" + datasetId + "' has no Point/Polygon geometry to render.");
            }
        } catch (JSONException e) {
            LOGGER.error("Error painting dataset layer '" + datasetId + "'", e);
        }
    }

    private void addPointLayer(Style style, String datasetId, String colour) throws JSONException {
        if (style.styleLayerExists(pointLayerId(datasetId))) return;
        JSONObject paint = new JSONObject();
        paint.put("circle-radius", 6);
        paint.put("circle-color", colour);
        paint.put("circle-opacity", 0.6);
        paint.put("circle-stroke-width", 1.5);
        paint.put("circle-stroke-color", "#FFFFFF");
        JSONObject layerJson = new JSONObject();
        layerJson.put("id", pointLayerId(datasetId));
        layerJson.put("type", "circle");
        layerJson.put("source", sourceId(datasetId));
        layerJson.put("paint", paint);
        Expected<String, None> layerResult = style.addStyleLayer(
                Objects.requireNonNull(Value.fromJson(layerJson.toString()).getValue()), null);
        LOGGER.debug("point layer '" + datasetId + "': " + (layerResult.isError() ? layerResult.getError() : "success"));
    }

    private void addPolygonLayers(Style style, String datasetId, String colour) throws JSONException {
        if (!style.styleLayerExists(fillLayerId(datasetId))) {
            JSONObject fillPaint = new JSONObject();
            fillPaint.put("fill-color", colour);
            fillPaint.put("fill-opacity", 0.35);
            JSONObject fillLayerJson = new JSONObject();
            fillLayerJson.put("id", fillLayerId(datasetId));
            fillLayerJson.put("type", "fill");
            fillLayerJson.put("source", sourceId(datasetId));
            fillLayerJson.put("paint", fillPaint);
            Expected<String, None> fillResult = style.addStyleLayer(
                    Objects.requireNonNull(Value.fromJson(fillLayerJson.toString()).getValue()), null);
            LOGGER.debug("polygon fill layer '" + datasetId + "': " + (fillResult.isError() ? fillResult.getError() : "success"));
        }

        if (!style.styleLayerExists(outlineLayerId(datasetId))) {
            JSONObject outlinePaint = new JSONObject();
            outlinePaint.put("line-color", colour);
            outlinePaint.put("line-width", 1.5);
            outlinePaint.put("line-opacity", 0.8);
            JSONObject outlineLayerJson = new JSONObject();
            outlineLayerJson.put("id", outlineLayerId(datasetId));
            outlineLayerJson.put("type", "line");
            outlineLayerJson.put("source", sourceId(datasetId));
            outlineLayerJson.put("paint", outlinePaint);
            Expected<String, None> outlineResult = style.addStyleLayer(
                    Objects.requireNonNull(Value.fromJson(outlineLayerJson.toString()).getValue()), null);
            LOGGER.debug("polygon outline layer '" + datasetId + "': " + (outlineResult.isError() ? outlineResult.getError() : "success"));
        }
    }

    // ---- removal ----------------------------------------------------------------------------------------

    /** Removes one dataset's layers and sources (vector and raster ones; whichever exist). */
    private void removeDatasetLayersAndSource(Style style, String datasetId) {
        for (String layer : new String[]{pointLayerId(datasetId), fillLayerId(datasetId),
                outlineLayerId(datasetId), rasterLayerId(datasetId)}) {
            if (style.styleLayerExists(layer)) style.removeStyleLayer(layer);
        }
        for (String source : new String[]{sourceId(datasetId), rasterSourceId(datasetId)}) {
            if (style.styleSourceExists(source)) style.removeStyleSource(source);
        }
    }

    private boolean containsGeometryType(JSONObject geoJsonObject, String... types) throws JSONException {
        JSONArray features = geoJsonObject.optJSONArray("features");
        if (features == null) return false;
        for (int i = 0; i < features.length(); i++) {
            JSONObject geometry = features.getJSONObject(i).optJSONObject("geometry");
            if (geometry == null) continue;
            String type = geometry.optString("type", "");
            for (String target : types) {
                if (target.equals(type)) return true;
            }
        }
        return false;
    }
}
