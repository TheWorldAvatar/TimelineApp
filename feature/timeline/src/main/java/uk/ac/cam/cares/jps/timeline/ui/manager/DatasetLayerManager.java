package uk.ac.cam.cares.jps.timeline.ui.manager;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.color.MaterialColors;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.model.ExposureDataset;
import uk.ac.cam.cares.jps.model.ExposureDisplaySlots;
import uk.ac.cam.cares.jps.timeline.model.trajectory.TrajectorySegment;
import uk.ac.cam.cares.jps.timeline.viewmodel.DatasetLayerViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.ExposureBufferViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.TrajectoryViewModel;
import uk.ac.cam.cares.jps.timelinemap.R;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.AppPreferenceViewModel;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.DisplayOptionsViewModel;

public class DatasetLayerManager {

    private static final double MIN_LON = 103.60;
    private static final double MIN_LAT = 1.15;
    private static final double MAX_LON = 104.05;
    private static final double MAX_LAT = 1.48;
    private static final double[] RASTER_BBOX = {MIN_LON, MIN_LAT, MAX_LON, MAX_LAT};

    private static final int INSPECTION_SLOT = -1;
    private static final String BUFFER_COLOR = "#0284C7";
    private static final String SELECTED_FEATURE_COLOR = "#F59E0B";

    private static final String BUFFER_SOURCE_ID = "exposure_buffer_source";
    private static final String BUFFER_FILL_LAYER_ID = "exposure_buffer_fill";
    private static final String BUFFER_OUTLINE_LAYER_ID = "exposure_buffer_outline";

    private static final String MATCHED_SOURCE_ID = "exposure_buffer_matched_source";
    private static final String MATCHED_FILL_LAYER_ID = "exposure_buffer_matched_fill";
    private static final String MATCHED_OUTLINE_LAYER_ID = "exposure_buffer_matched_outline";
    private static final String MATCHED_POINT_LAYER_ID = "exposure_buffer_matched_point";

    private static final String SELECTED_SOURCE_ID = "exposure_selected_feature_source";
    private static final String SELECTED_FILL_LAYER_ID = "exposure_selected_feature_fill";
    private static final String SELECTED_OUTLINE_LAYER_ID = "exposure_selected_feature_outline";
    private static final String SELECTED_POINT_LAYER_ID = "exposure_selected_feature_point";

    private final Logger LOGGER = Logger.getLogger(DatasetLayerManager.class);
    private final Fragment fragment;
    private final DatasetLayerViewModel viewModel;
    private final AppPreferenceViewModel appPreferenceViewModel;
    private final DisplayOptionsViewModel displayOptionsViewModel;
    private final TrajectoryViewModel trajectoryViewModel;
    private final ExposureBufferViewModel exposureBufferViewModel;
    private final MapView mapView;

    private final View legendRoot;
    private boolean legendExpanded = true;
    private static final int[] LEGEND_ROWS = {R.id.dataset_legend_row_1, R.id.dataset_legend_row_2, R.id.dataset_legend_row_3};
    private static final int[] LEGEND_SWATCHES = {R.id.dataset_legend_swatch_1, R.id.dataset_legend_swatch_2, R.id.dataset_legend_swatch_3};
    private static final int[] LEGEND_TEXTS = {R.id.dataset_legend_text_1, R.id.dataset_legend_text_2, R.id.dataset_legend_text_3};

    private final View featureCard;
    private final View featureCardSwatch;
    private final TextView featureCardDatasetTv;
    private final TextView featureCardTitleTv;
    private final View featureCardBufferBanner;
    private final TextView featureCardBufferBadgeTv;
    private final TextView featureCardBufferSubTv;
    private final View featureCardScroll;
    private final LinearLayout featureCardAttributesContainer;

    private final Map<String, Integer> painted = new HashMap<>();
    private final Map<String, ParsedDataset> parsedDatasets = new HashMap<>();
    private final Set<String> parsingDatasetIds = new HashSet<>();

    private String lastBufferCacheKey;
    private String lastBufferGeoJson;

    private final ExecutorService workerExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger overlayGeneration = new AtomicInteger(0);
    private volatile boolean viewDestroyed = false;

    private static final class ParsedFeature {
        final int index;
        final String title;
        final LinkedHashMap<String, String> attributes;
        final JSONObject featureJson;
        @Nullable final JSONObject geometry;

        ParsedFeature(int index, String title, LinkedHashMap<String, String> attributes,
                      JSONObject featureJson, @Nullable JSONObject geometry) {
            this.index = index;
            this.title = title;
            this.attributes = attributes;
            this.featureJson = featureJson;
            this.geometry = geometry;
        }
    }

    private static final class ParsedDataset {
        final String taggedGeoJson;
        final List<ParsedFeature> features;

        ParsedDataset(String taggedGeoJson, List<ParsedFeature> features) {
            this.taggedGeoJson = taggedGeoJson;
            this.features = features;
        }
    }

    public DatasetLayerManager(Fragment fragment, MapView mapView) {
        this.fragment = fragment;
        this.mapView = mapView;
        viewModel = new ViewModelProvider(fragment).get(DatasetLayerViewModel.class);
        appPreferenceViewModel = new ViewModelProvider(fragment.requireActivity()).get(AppPreferenceViewModel.class);
        displayOptionsViewModel = new ViewModelProvider(fragment.requireActivity()).get(DisplayOptionsViewModel.class);
        trajectoryViewModel = new ViewModelProvider(fragment).get(TrajectoryViewModel.class);
        exposureBufferViewModel = new ViewModelProvider(fragment).get(ExposureBufferViewModel.class);

        appPreferenceViewModel.loadExposureParams();
        appPreferenceViewModel.loadAvailableDatasets();

        legendRoot = fragment.requireView();
        LifecycleOwner owner = fragment.getViewLifecycleOwner();
        setupLegend(owner);

        featureCard = legendRoot.findViewById(R.id.dataset_feature_card);
        featureCardSwatch = legendRoot.findViewById(R.id.feature_card_swatch);
        featureCardDatasetTv = legendRoot.findViewById(R.id.feature_card_dataset_tv);
        featureCardTitleTv = legendRoot.findViewById(R.id.feature_card_title_tv);
        featureCardBufferBanner = legendRoot.findViewById(R.id.feature_card_buffer_banner);
        featureCardBufferBadgeTv = legendRoot.findViewById(R.id.feature_card_buffer_badge_tv);
        featureCardBufferSubTv = legendRoot.findViewById(R.id.feature_card_buffer_sub_tv);
        featureCardScroll = legendRoot.findViewById(R.id.feature_card_scroll);
        featureCardAttributesContainer = legendRoot.findViewById(R.id.feature_card_attributes_container);
        setupFeatureCard();

        owner.getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override
            public void onDestroy(@NonNull LifecycleOwner lifecycleOwner) {
                viewDestroyed = true;
                mainHandler.removeCallbacksAndMessages(null);
                workerExecutor.shutdownNow();
            }
        });

        appPreferenceViewModel.getAvailableDatasets().observe(owner, available -> updateLegend());
        appPreferenceViewModel.getDisplayDatasetSlots().observe(owner, slots -> sync());
        displayOptionsViewModel.showDatasetLayer.observe(owner, show -> sync());
        viewModel.geoJsonById.observe(owner, geoJson -> sync());
        viewModel.rasterById.observe(owner, rasters -> sync());

        trajectoryViewModel.clickedSegment.observe(owner, segment -> {
            sync();
            refreshTappedFeatureDistance();
        });
        exposureBufferViewModel.inspectionState.observe(owner, state -> {
            sync();
            refreshTappedFeatureDistance();
        });
        exposureBufferViewModel.featureTapRequest.observe(owner, this::handleFeatureTapRequest);
        exposureBufferViewModel.tappedFeature.observe(owner, this::renderTappedFeature);

        viewModel.error.observe(owner, error -> {
            if (error != null) LOGGER.error("Failed to load exposure dataset layer", error);
        });
    }

    public void toggleDatasetLayer() {
        displayOptionsViewModel.setShowDatasetLayer(!displayOptionsViewModel.isShowDatasetLayer());
    }

    private void sync() {
        if (viewDestroyed) return;
        updateLegend();

        Map<String, Integer> desired = new LinkedHashMap<>();
        List<String> slots = appPreferenceViewModel.getDisplayDatasetSlots().getValue();
        if (displayOptionsViewModel.isShowDatasetLayer() && slots != null) {
            for (int i = 0; i < slots.size(); i++) {
                if (!slots.get(i).isEmpty()) desired.put(slots.get(i), i);
            }
        }

        TrajectorySegment clickedSegment = trajectoryViewModel.clickedSegment.getValue();
        ExposureBufferViewModel.InspectionState inspection = exposureBufferViewModel.getInspectionStateValue();
        if (clickedSegment != null && inspection != null
                && inspection.datasetId != null && !inspection.datasetId.isEmpty()
                && !DatasetLayerViewModel.isRasterDataset(inspection.datasetId)
                && !desired.containsKey(inspection.datasetId)) {
            desired.put(inspection.datasetId, INSPECTION_SLOT);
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

        if (geoJsonById != null) {
            for (String id : desired.keySet()) {
                if (DatasetLayerViewModel.isRasterDataset(id)) continue;
                String raw = geoJsonById.get(id);
                if (raw != null && !raw.isEmpty() && !parsedDatasets.containsKey(id) && parsingDatasetIds.add(id)) {
                    String displayLabel = labelFor(id);
                    workerExecutor.execute(() -> {
                        ParsedDataset parsed = parseAndTagGeoJson(id, displayLabel, raw);
                        mainHandler.post(() -> {
                            parsingDatasetIds.remove(id);
                            if (viewDestroyed) return;
                            if (parsed != null) parsedDatasets.put(id, parsed);
                            sync();
                        });
                    });
                }
            }
        }

        mapView.getMapboxMap().getStyle(style -> {
            if (viewDestroyed) return;

            Iterator<Map.Entry<String, Integer>> it = painted.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, Integer> entry = it.next();
                String id = entry.getKey();
                boolean sourcePresent = DatasetLayerViewModel.isRasterDataset(id)
                        ? style.styleSourceExists(rasterSourceId(id))
                        : style.styleSourceExists(sourceId(id));
                Integer wantedSlot = desired.get(id);
                if (!sourcePresent || wantedSlot == null || !wantedSlot.equals(entry.getValue())) {
                    removeDatasetLayersAndSource(style, id);
                    it.remove();
                }
            }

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
                    ParsedDataset parsed = parsedDatasets.get(id);
                    if (parsed != null) {
                        paintDataset(style, id, entry.getValue(), parsed.taggedGeoJson);
                        painted.put(id, entry.getValue());
                    }
                }
            }

            updateBufferAndMatchedOverlays(style, clickedSegment, inspection);
            publishTappableLayers(style);
        });
    }

    private void updateBufferAndMatchedOverlays(Style style,
                                                @Nullable TrajectorySegment clickedSegment,
                                                @Nullable ExposureBufferViewModel.InspectionState inspection) {
        final int generation = overlayGeneration.incrementAndGet();

        if (clickedSegment == null || inspection == null
                || inspection.bufferMeters == null || inspection.bufferMeters <= 0) {
            removeBufferLayers(style);
            removeMatchedLayers(style);
            resetAllPaintedBaseOpacities(style);
            exposureBufferViewModel.setMatchedFeatureCount(null);
            return;
        }

        final String inspectId = inspection.datasetId;
        final double radiusMeters = inspection.bufferMeters;
        final boolean inspectIsVector = inspectId != null && !inspectId.isEmpty()
                && !DatasetLayerViewModel.isRasterDataset(inspectId);
        final ParsedDataset parsedInspect = inspectIsVector ? parsedDatasets.get(inspectId) : null;
        final Integer inspectSlot = inspectId != null ? painted.get(inspectId) : null;
        final String inspectColor = inspectSlot != null ? colorForSlot(inspectSlot) : ExposureDisplaySlots.COLOURS[0];

        final String bufferCacheKey = clickedSegment.getId() + "|" + clickedSegment.getSessionId()
                + "|" + clickedSegment.getStartTime() + "|" + Math.round(radiusMeters * 10.0);

        workerExecutor.execute(() -> {
            final String bufferGeoJson;
            if (bufferCacheKey.equals(lastBufferCacheKey) && lastBufferGeoJson != null) {
                bufferGeoJson = lastBufferGeoJson;
            } else {
                JSONObject generated = GeoBufferUtils.buildBufferGeoJson(clickedSegment.getGeom(), radiusMeters);
                bufferGeoJson = generated != null ? generated.toString() : null;
            }

            String matchedGeoJson = null;
            Integer matchedCount = null;
            if (parsedInspect != null) {
                GeoBufferUtils.SegmentMetricShape metricShape =
                        GeoBufferUtils.prepareSegmentMetricShape(clickedSegment.getGeom());
                if (metricShape != null) {
                    JSONArray matchedArray = new JSONArray();
                    for (ParsedFeature pf : parsedInspect.features) {
                        if (pf.geometry != null && metricShape.isWithinMeters(pf.geometry, radiusMeters)) {
                            matchedArray.put(pf.featureJson);
                        }
                    }
                    matchedCount = matchedArray.length();
                    if (matchedArray.length() > 0) {
                        try {
                            matchedGeoJson = new JSONObject()
                                    .put("type", "FeatureCollection")
                                    .put("features", matchedArray)
                                    .toString();
                        } catch (JSONException ignored) {
                        }
                    }
                }
            }

            final String finalMatchedGeoJson = matchedGeoJson;
            final Integer finalMatchedCount = matchedCount;

            mainHandler.post(() -> {
                if (viewDestroyed || generation != overlayGeneration.get()) return;
                lastBufferCacheKey = bufferCacheKey;
                lastBufferGeoJson = bufferGeoJson;
                exposureBufferViewModel.setMatchedFeatureCount(finalMatchedCount);

                mapView.getMapboxMap().getStyle(freshStyle -> {
                    if (viewDestroyed || generation != overlayGeneration.get()) return;
                    applyBufferPolygon(freshStyle, bufferGeoJson);
                    applyMatchedFeatures(freshStyle, inspectId, inspectColor, finalMatchedGeoJson, parsedInspect != null);
                    publishTappableLayers(freshStyle);
                });
            });
        });
    }

    private void applyBufferPolygon(Style style, @Nullable String bufferGeoJson) {
        removeBufferLayers(style);
        if (bufferGeoJson == null || bufferGeoJson.isEmpty()) return;

        try {
            JSONObject sourceJson = new JSONObject();
            sourceJson.put("type", "geojson");
            sourceJson.put("data", new JSONObject(bufferGeoJson));

            Expected<String, None> srcRes = style.addStyleSource(
                    BUFFER_SOURCE_ID,
                    Objects.requireNonNull(Value.fromJson(sourceJson.toString()).getValue())
            );
            if (srcRes.isError()) return;

            LayerPosition belowOverlays = findPositionBelowOverlays(style);

            JSONObject fillPaint = new JSONObject().put("fill-color", BUFFER_COLOR).put("fill-opacity", 0.14);
            JSONObject fillLayer = new JSONObject()
                    .put("id", BUFFER_FILL_LAYER_ID).put("type", "fill")
                    .put("source", BUFFER_SOURCE_ID).put("paint", fillPaint);
            style.addStyleLayer(Objects.requireNonNull(Value.fromJson(fillLayer.toString()).getValue()), belowOverlays);

            JSONObject outlinePaint = new JSONObject()
                    .put("line-color", BUFFER_COLOR).put("line-width", 2.0)
                    .put("line-opacity", 0.85).put("line-dasharray", new JSONArray().put(3.0).put(2.0));
            JSONObject outlineLayer = new JSONObject()
                    .put("id", BUFFER_OUTLINE_LAYER_ID).put("type", "line")
                    .put("source", BUFFER_SOURCE_ID).put("paint", outlinePaint);
            style.addStyleLayer(Objects.requireNonNull(Value.fromJson(outlineLayer.toString()).getValue()), belowOverlays);
        } catch (JSONException e) {
            LOGGER.error("Error painting buffer polygon", e);
        }
    }

    private void applyMatchedFeatures(Style style, @Nullable String inspectId, String color,
                                      @Nullable String matchedGeoJson, boolean hasVectorDatasetLoaded) {
        removeMatchedLayers(style);

        for (String paintedId : painted.keySet()) {
            if (DatasetLayerViewModel.isRasterDataset(paintedId)) continue;
            boolean dim = hasVectorDatasetLoaded && paintedId.equals(inspectId);
            setDatasetLayerOpacities(style, paintedId, dim ? 0.22 : 0.6, dim ? 0.12 : 0.35, dim ? 0.25 : 0.8);
        }

        if (matchedGeoJson == null || matchedGeoJson.isEmpty()) return;

        try {
            JSONObject geoJsonObj = new JSONObject(matchedGeoJson);
            boolean hasPolygon = containsGeometryType(geoJsonObj, "Polygon", "MultiPolygon");
            boolean hasPoint = containsGeometryType(geoJsonObj, "Point", "MultiPoint");

            JSONObject sourceJson = new JSONObject().put("type", "geojson").put("data", geoJsonObj);
            style.addStyleSource(MATCHED_SOURCE_ID, Objects.requireNonNull(Value.fromJson(sourceJson.toString()).getValue()));

            LayerPosition belowTrajectory = findPositionBelowTrajectory(style);

            if (hasPolygon) {
                JSONObject fillPaint = new JSONObject().put("fill-color", color).put("fill-opacity", 0.42);
                JSONObject fillLayer = new JSONObject()
                        .put("id", MATCHED_FILL_LAYER_ID).put("type", "fill")
                        .put("source", MATCHED_SOURCE_ID).put("paint", fillPaint);
                style.addStyleLayer(Objects.requireNonNull(Value.fromJson(fillLayer.toString()).getValue()), belowTrajectory);

                JSONObject outlinePaint = new JSONObject()
                        .put("line-color", color).put("line-width", 2.5).put("line-opacity", 0.95);
                JSONObject outlineLayer = new JSONObject()
                        .put("id", MATCHED_OUTLINE_LAYER_ID).put("type", "line")
                        .put("source", MATCHED_SOURCE_ID).put("paint", outlinePaint);
                style.addStyleLayer(Objects.requireNonNull(Value.fromJson(outlineLayer.toString()).getValue()), belowTrajectory);
            }

            if (hasPoint) {
                JSONObject pointPaint = new JSONObject()
                        .put("circle-radius", 7.5).put("circle-color", color)
                        .put("circle-opacity", 0.95).put("circle-stroke-width", 2.2)
                        .put("circle-stroke-color", "#FFFFFF");
                JSONObject pointLayer = new JSONObject()
                        .put("id", MATCHED_POINT_LAYER_ID).put("type", "circle")
                        .put("source", MATCHED_SOURCE_ID).put("paint", pointPaint);
                style.addStyleLayer(Objects.requireNonNull(Value.fromJson(pointLayer.toString()).getValue()), belowTrajectory);
            }
        } catch (JSONException e) {
            LOGGER.error("Error painting matched dataset features", e);
        }
    }

    private void resetAllPaintedBaseOpacities(Style style) {
        for (String id : painted.keySet()) {
            if (!DatasetLayerViewModel.isRasterDataset(id)) {
                setDatasetLayerOpacities(style, id, 0.6, 0.35, 0.8);
            }
        }
    }

    private void setDatasetLayerOpacities(Style style, String datasetId,
                                          double pointOpacity, double fillOpacity, double lineOpacity) {
        if (style.styleLayerExists(pointLayerId(datasetId))) {
            style.setStyleLayerProperty(pointLayerId(datasetId), "circle-opacity",
                    Objects.requireNonNull(Value.fromJson(String.valueOf(pointOpacity)).getValue()));
        }
        if (style.styleLayerExists(fillLayerId(datasetId))) {
            style.setStyleLayerProperty(fillLayerId(datasetId), "fill-opacity",
                    Objects.requireNonNull(Value.fromJson(String.valueOf(fillOpacity)).getValue()));
        }
        if (style.styleLayerExists(outlineLayerId(datasetId))) {
            style.setStyleLayerProperty(outlineLayerId(datasetId), "line-opacity",
                    Objects.requireNonNull(Value.fromJson(String.valueOf(lineOpacity)).getValue()));
        }
    }

    private void publishTappableLayers(Style style) {
        List<String> tappable = new ArrayList<>();
        if (style.styleLayerExists(MATCHED_POINT_LAYER_ID)) tappable.add(MATCHED_POINT_LAYER_ID);
        for (String id : painted.keySet()) {
            if (!DatasetLayerViewModel.isRasterDataset(id) && style.styleLayerExists(pointLayerId(id))) {
                tappable.add(pointLayerId(id));
            }
        }
        if (style.styleLayerExists(MATCHED_FILL_LAYER_ID)) tappable.add(MATCHED_FILL_LAYER_ID);
        for (String id : painted.keySet()) {
            if (!DatasetLayerViewModel.isRasterDataset(id) && style.styleLayerExists(fillLayerId(id))) {
                tappable.add(fillLayerId(id));
            }
        }
        exposureBufferViewModel.setTappableDatasetLayers(tappable);
    }

    private void handleFeatureTapRequest(@Nullable ExposureBufferViewModel.FeatureTapRequest req) {
        if (req == null) return;
        ParsedDataset dataset = parsedDatasets.get(req.datasetId);
        if (dataset == null || req.featureIndex < 0 || req.featureIndex >= dataset.features.size()) return;
        exposureBufferViewModel.setTappedFeature(buildTappedFeature(req.datasetId, dataset.features.get(req.featureIndex)));
    }

    private void refreshTappedFeatureDistance() {
        ExposureBufferViewModel.TappedDatasetFeature current = exposureBufferViewModel.getTappedFeatureValue();
        if (current == null) return;
        ParsedDataset dataset = parsedDatasets.get(current.datasetId);
        if (dataset == null) return;
        JSONObject props = current.featureJson.optJSONObject("properties");
        int idx = props != null ? props.optInt("_feature_idx", -1) : -1;
        if (idx < 0 || idx >= dataset.features.size()) return;
        exposureBufferViewModel.setTappedFeature(buildTappedFeature(current.datasetId, dataset.features.get(idx)));
    }

    private ExposureBufferViewModel.TappedDatasetFeature buildTappedFeature(String datasetId, ParsedFeature feature) {
        TrajectorySegment segment = trajectoryViewModel.clickedSegment.getValue();
        ExposureBufferViewModel.InspectionState inspection = exposureBufferViewModel.getInspectionStateValue();

        Double bufferMeters = (inspection != null && inspection.bufferMeters != null && inspection.bufferMeters > 0)
                ? inspection.bufferMeters : null;

        double distMeters = Double.NaN;
        if (segment != null && feature.geometry != null) {
            distMeters = GeoBufferUtils.distanceToSegmentMeters(segment.getGeom(), feature.geometry);
        }
        boolean insideBuffer = bufferMeters != null && !Double.isNaN(distMeters) && distMeters <= bufferMeters;

        Integer slot = painted.get(datasetId);
        String accentHex = colorForSlot(slot != null ? slot : INSPECTION_SLOT);

        return new ExposureBufferViewModel.TappedDatasetFeature(
                datasetId, labelFor(datasetId), accentHex, feature.title,
                feature.attributes, distMeters, bufferMeters, insideBuffer, feature.featureJson
        );
    }

    private void setupFeatureCard() {
        if (featureCard == null) return;
        View closeBt = legendRoot.findViewById(R.id.feature_card_close_bt);
        if (closeBt != null) closeBt.setOnClickListener(v -> exposureBufferViewModel.clearTappedFeature());
        if (featureCardScroll != null) {
            featureCardScroll.setOnTouchListener((v, event) -> {
                v.getParent().requestDisallowInterceptTouchEvent(true);
                return false;
            });
        }
    }

    private void renderTappedFeature(@Nullable ExposureBufferViewModel.TappedDatasetFeature feature) {
        mapView.getMapboxMap().getStyle(style -> {
            if (!viewDestroyed) paintSelectedFeatureHighlight(style, feature);
        });

        if (featureCard == null) return;
        if (feature == null) {
            featureCard.setVisibility(View.GONE);
            restoreFloatingControlsAfterInspector();
            return;
        }

        hideFloatingControlsForInspector();
        featureCard.setVisibility(View.VISIBLE);

        if (featureCardSwatch != null) {
            featureCardSwatch.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor(feature.accentColorHex)));
        }
        if (featureCardDatasetTv != null) featureCardDatasetTv.setText(feature.datasetLabel);
        if (featureCardTitleTv != null) featureCardTitleTv.setText(feature.title);

        if (featureCardBufferBanner != null && featureCardBufferBadgeTv != null && featureCardBufferSubTv != null) {
            if (!Double.isNaN(feature.distanceMeters)) {
                featureCardBufferBanner.setVisibility(View.VISIBLE);
                String distStr = GeoBufferUtils.formatDistanceLabel(feature.distanceMeters);

                if (feature.bufferMeters != null) {
                    String bufStr = formatMeters(feature.bufferMeters);
                    GradientDrawable bannerBg = new GradientDrawable();
                    bannerBg.setCornerRadius(dp(10));
                    if (feature.insideBuffer) {
                        bannerBg.setColor(Color.parseColor("#1E16A34A"));
                        bannerBg.setStroke(dp(1), Color.parseColor("#6616A34A"));
                        featureCardBufferBadgeTv.setTextColor(Color.parseColor("#15803D"));
                        featureCardBufferBadgeTv.setText("Inside " + bufStr + " buffer · " + distStr + " from route");
                        featureCardBufferSubTv.setText("Within the active buffer corridor for this segment.");
                    } else {
                        int surfaceVar = MaterialColors.getColor(
                                featureCard, com.google.android.material.R.attr.colorSurfaceVariant, 0xFFE2E8F0);
                        int onSurfaceVar = MaterialColors.getColor(
                                featureCard, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF475569);
                        bannerBg.setColor(surfaceVar);
                        bannerBg.setStroke(dp(1), Color.parseColor("#4064748B"));
                        featureCardBufferBadgeTv.setTextColor(onSurfaceVar);
                        featureCardBufferBadgeTv.setText("Outside " + bufStr + " buffer · " + distStr + " from route");
                        featureCardBufferSubTv.setText("Beyond the " + bufStr + " corridor around this segment.");
                    }
                    featureCardBufferBanner.setBackground(bannerBg);
                    featureCardBufferSubTv.setVisibility(View.VISIBLE);
                } else {
                    int surfaceVar = MaterialColors.getColor(
                            featureCard, com.google.android.material.R.attr.colorSurfaceVariant, 0xFFE2E8F0);
                    int onSurface = MaterialColors.getColor(
                            featureCard, com.google.android.material.R.attr.colorOnSurface, 0xFF1E293B);
                    GradientDrawable bannerBg = new GradientDrawable();
                    bannerBg.setCornerRadius(dp(10));
                    bannerBg.setColor(surfaceVar);
                    featureCardBufferBanner.setBackground(bannerBg);
                    featureCardBufferBadgeTv.setTextColor(onSurface);
                    featureCardBufferBadgeTv.setText("Distance from route: " + distStr);
                    featureCardBufferSubTv.setVisibility(View.GONE);
                }
            } else {
                featureCardBufferBanner.setVisibility(View.GONE);
            }
        }

        if (featureCardAttributesContainer != null) {
            featureCardAttributesContainer.removeAllViews();
            int onSurface = MaterialColors.getColor(
                    featureCard, com.google.android.material.R.attr.colorOnSurface, 0xFF191C1D);
            int onSurfaceVariant = MaterialColors.getColor(
                    featureCard, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);

            if (feature.attributes.isEmpty()) {
                TextView emptyTv = new TextView(fragment.requireContext());
                emptyTv.setText("No additional metadata attributes on this feature.");
                emptyTv.setTextSize(12f);
                emptyTv.setTextColor(onSurfaceVariant);
                featureCardAttributesContainer.addView(emptyTv);
            } else {
                int count = 0;
                for (Map.Entry<String, String> entry : feature.attributes.entrySet()) {
                    if (count++ >= 12) break;
                    LinearLayout row = new LinearLayout(fragment.requireContext());
                    row.setLayoutParams(new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setPadding(0, dp(3), 0, dp(3));

                    TextView keyTv = new TextView(fragment.requireContext());
                    LinearLayout.LayoutParams keyLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.42f);
                    keyLp.setMarginEnd(dp(8));
                    keyTv.setLayoutParams(keyLp);
                    keyTv.setText(entry.getKey());
                    keyTv.setTextColor(onSurfaceVariant);
                    keyTv.setTextSize(11.5f);

                    TextView valTv = new TextView(fragment.requireContext());
                    valTv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.58f));
                    valTv.setText(entry.getValue());
                    valTv.setTextColor(onSurface);
                    valTv.setTextSize(12f);
                    valTv.setGravity(Gravity.END);

                    row.addView(keyTv);
                    row.addView(valTv);
                    featureCardAttributesContainer.addView(row);
                }
            }

            if (featureCardScroll != null) {
                featureCardScroll.post(() -> {
                    if (viewDestroyed || featureCardScroll == null) return;
                    int maxPx = dp(115);
                    ViewGroup.LayoutParams lp = featureCardScroll.getLayoutParams();
                    int contentHeight = featureCardAttributesContainer.getHeight();
                    int target = contentHeight > maxPx ? maxPx : ViewGroup.LayoutParams.WRAP_CONTENT;
                    if (lp.height != target) {
                        lp.height = target;
                        featureCardScroll.setLayoutParams(lp);
                    }
                });
            }
        }
    }

    private void paintSelectedFeatureHighlight(Style style,
                                               @Nullable ExposureBufferViewModel.TappedDatasetFeature tapped) {
        removeSelectedFeatureLayers(style);
        if (tapped == null || tapped.featureJson == null) return;

        try {
            JSONObject collection = new JSONObject()
                    .put("type", "FeatureCollection")
                    .put("features", new JSONArray().put(tapped.featureJson));

            boolean hasPolygon = containsGeometryType(collection, "Polygon", "MultiPolygon");
            boolean hasPoint = containsGeometryType(collection, "Point", "MultiPoint");

            JSONObject sourceJson = new JSONObject().put("type", "geojson").put("data", collection);
            style.addStyleSource(SELECTED_SOURCE_ID, Objects.requireNonNull(Value.fromJson(sourceJson.toString()).getValue()));

            LayerPosition belowTrajectory = findPositionBelowTrajectory(style);

            if (hasPolygon) {
                JSONObject fillPaint = new JSONObject().put("fill-color", SELECTED_FEATURE_COLOR).put("fill-opacity", 0.28);
                JSONObject fillLayer = new JSONObject()
                        .put("id", SELECTED_FILL_LAYER_ID).put("type", "fill")
                        .put("source", SELECTED_SOURCE_ID).put("paint", fillPaint);
                style.addStyleLayer(Objects.requireNonNull(Value.fromJson(fillLayer.toString()).getValue()), belowTrajectory);

                JSONObject outlinePaint = new JSONObject()
                        .put("line-color", SELECTED_FEATURE_COLOR).put("line-width", 3.5).put("line-opacity", 1.0);
                JSONObject outlineLayer = new JSONObject()
                        .put("id", SELECTED_OUTLINE_LAYER_ID).put("type", "line")
                        .put("source", SELECTED_SOURCE_ID).put("paint", outlinePaint);
                style.addStyleLayer(Objects.requireNonNull(Value.fromJson(outlineLayer.toString()).getValue()), belowTrajectory);
            }

            if (hasPoint) {
                JSONObject pointPaint = new JSONObject()
                        .put("circle-radius", 11.5)
                        .put("circle-color", "rgba(245, 158, 11, 0.25)")
                        .put("circle-stroke-width", 3.0)
                        .put("circle-stroke-color", SELECTED_FEATURE_COLOR);
                JSONObject pointLayer = new JSONObject()
                        .put("id", SELECTED_POINT_LAYER_ID).put("type", "circle")
                        .put("source", SELECTED_SOURCE_ID).put("paint", pointPaint);
                style.addStyleLayer(Objects.requireNonNull(Value.fromJson(pointLayer.toString()).getValue()), belowTrajectory);
            }
        } catch (JSONException e) {
            LOGGER.error("Error highlighting tapped dataset feature", e);
        }
    }

    private void hideFloatingControlsForInspector() {
        View modesLegend = legendRoot.findViewById(R.id.legend_card);
        View datasetLegend = legendRoot.findViewById(R.id.dataset_legend_card);
        View fab = legendRoot.findViewById(R.id.recording_fab);
        if (modesLegend != null) modesLegend.setVisibility(View.INVISIBLE);
        if (datasetLegend != null) datasetLegend.setVisibility(View.GONE);
        if (fab != null) fab.setVisibility(View.INVISIBLE);
    }

    private void restoreFloatingControlsAfterInspector() {
        View modesLegend = legendRoot.findViewById(R.id.legend_card);
        View fab = legendRoot.findViewById(R.id.recording_fab);
        if (modesLegend != null) {
            modesLegend.setAlpha(1f);
            modesLegend.setVisibility(View.VISIBLE);
        }
        if (fab != null) {
            fab.setAlpha(1f);
            fab.setVisibility(View.VISIBLE);
        }
        updateLegend();
    }

    @Nullable
    private ParsedDataset parseAndTagGeoJson(String datasetId, String datasetLabel, String rawGeoJson) {
        try {
            JSONObject root = new JSONObject(rawGeoJson);
            JSONArray features = root.optJSONArray("features");
            if (features == null) return null;

            List<ParsedFeature> parsedList = new ArrayList<>(features.length());
            for (int i = 0; i < features.length(); i++) {
                JSONObject feat = features.optJSONObject(i);
                if (feat == null) continue;

                JSONObject props = feat.optJSONObject("properties");
                if (props == null) {
                    props = new JSONObject();
                    feat.put("properties", props);
                }

                JSONObject geom = feat.optJSONObject("geometry");
                String geomType = geom != null ? geom.optString("type", "") : "";
                String geomKind = ("Point".equals(geomType) || "MultiPoint".equals(geomType)) ? "point" : "polygon";

                String title = GeoBufferUtils.extractFeatureTitle(props, datasetLabel, i + 1);
                LinkedHashMap<String, String> attrs = GeoBufferUtils.extractDisplayAttributes(props, title);

                props.put("_dataset_id", datasetId);
                props.put("_feature_idx", i);
                props.put("_geom_kind", geomKind);

                parsedList.add(new ParsedFeature(i, title, attrs, feat, geom));
            }
            return new ParsedDataset(root.toString(), parsedList);
        } catch (JSONException e) {
            LOGGER.error("Failed to parse GeoJSON for dataset '" + datasetId + "'", e);
            return null;
        }
    }

    private void paintRaster(Style style, String datasetId, Bitmap bitmap) {
        try {
            if (!style.styleSourceExists(rasterSourceId(datasetId))) {
                JSONArray coordinates = new JSONArray()
                        .put(new JSONArray().put(MIN_LON).put(MAX_LAT))
                        .put(new JSONArray().put(MAX_LON).put(MAX_LAT))
                        .put(new JSONArray().put(MAX_LON).put(MIN_LAT))
                        .put(new JSONArray().put(MIN_LON).put(MIN_LAT));
                JSONObject sourceJson = new JSONObject().put("type", "image").put("coordinates", coordinates);
                style.addStyleSource(rasterSourceId(datasetId),
                        Objects.requireNonNull(Value.fromJson(sourceJson.toString()).getValue()));
                style.updateStyleImageSourceImage(rasterSourceId(datasetId), ExtensionUtils.toMapboxImage(bitmap));
            }
            if (!style.styleLayerExists(rasterLayerId(datasetId))) {
                JSONObject paint = new JSONObject().put("raster-opacity", 0.6).put("raster-fade-duration", 0);
                JSONObject layerJson = new JSONObject()
                        .put("id", rasterLayerId(datasetId)).put("type", "raster")
                        .put("source", rasterSourceId(datasetId)).put("paint", paint);
                style.addStyleLayer(Objects.requireNonNull(Value.fromJson(layerJson.toString()).getValue()),
                        findPositionBelowLabels(style));
            }
        } catch (JSONException e) {
            LOGGER.error("Error painting raster layer '" + datasetId + "'", e);
        }
    }

    private LayerPosition findPositionBelowLabels(Style style) {
        for (StyleObjectInfo layerInfo : style.getStyleLayers()) {
            if ("symbol".equals(layerInfo.getType())) return new LayerPosition(null, layerInfo.getId(), null);
        }
        return null;
    }

    @Nullable
    private LayerPosition findPositionBelowTrajectory(Style style) {
        for (StyleObjectInfo layerInfo : style.getStyleLayers()) {
            String id = layerInfo.getId();
            if (id.startsWith("trajectory_layer_") || "highlight_layer".equals(id)) {
                return new LayerPosition(null, id, null);
            }
        }
        return null;
    }

    @Nullable
    private LayerPosition findPositionBelowOverlays(Style style) {
        for (StyleObjectInfo layerInfo : style.getStyleLayers()) {
            String id = layerInfo.getId();
            if ((id.startsWith("exposure_dataset_") && !id.endsWith("_raster"))
                    || id.startsWith("exposure_buffer_matched_")
                    || id.startsWith("exposure_selected_feature_")
                    || id.startsWith("trajectory_layer_")
                    || "highlight_layer".equals(id)) {
                return new LayerPosition(null, id, null);
            }
        }
        return null;
    }

    private void paintDataset(Style style, String datasetId, int slot, String geoJson) {
        try {
            String colour = colorForSlot(slot);
            JSONObject geoJsonObject = new JSONObject(geoJson);
            boolean hasPolygon = containsGeometryType(geoJsonObject, "Polygon", "MultiPolygon");
            boolean hasPoint = containsGeometryType(geoJsonObject, "Point", "MultiPoint");

            if (!style.styleSourceExists(sourceId(datasetId))) {
                JSONObject sourceJson = new JSONObject().put("type", "geojson").put("data", geoJsonObject);
                style.addStyleSource(sourceId(datasetId),
                        Objects.requireNonNull(Value.fromJson(sourceJson.toString()).getValue()));
            }
            LayerPosition belowTrajectory = findPositionBelowTrajectory(style);
            if (hasPolygon) addPolygonLayers(style, datasetId, colour, belowTrajectory);
            if (hasPoint) addPointLayer(style, datasetId, colour, belowTrajectory);
        } catch (JSONException e) {
            LOGGER.error("Error painting dataset layer '" + datasetId + "'", e);
        }
    }

    private void addPointLayer(Style style, String datasetId, String colour,
                               @Nullable LayerPosition belowTrajectory) throws JSONException {
        if (style.styleLayerExists(pointLayerId(datasetId))) return;
        JSONObject paint = new JSONObject()
                .put("circle-radius", 6).put("circle-color", colour)
                .put("circle-opacity", 0.6).put("circle-stroke-width", 1.5)
                .put("circle-stroke-color", "#FFFFFF");
        JSONObject layerJson = new JSONObject()
                .put("id", pointLayerId(datasetId)).put("type", "circle")
                .put("source", sourceId(datasetId)).put("paint", paint);
        style.addStyleLayer(Objects.requireNonNull(Value.fromJson(layerJson.toString()).getValue()), belowTrajectory);
    }

    private void addPolygonLayers(Style style, String datasetId, String colour,
                                  @Nullable LayerPosition belowTrajectory) throws JSONException {
        if (!style.styleLayerExists(fillLayerId(datasetId))) {
            JSONObject fillPaint = new JSONObject().put("fill-color", colour).put("fill-opacity", 0.35);
            JSONObject fillLayerJson = new JSONObject()
                    .put("id", fillLayerId(datasetId)).put("type", "fill")
                    .put("source", sourceId(datasetId)).put("paint", fillPaint);
            style.addStyleLayer(Objects.requireNonNull(Value.fromJson(fillLayerJson.toString()).getValue()), belowTrajectory);
        }
        if (!style.styleLayerExists(outlineLayerId(datasetId))) {
            JSONObject outlinePaint = new JSONObject()
                    .put("line-color", colour).put("line-width", 1.5).put("line-opacity", 0.8);
            JSONObject outlineLayerJson = new JSONObject()
                    .put("id", outlineLayerId(datasetId)).put("type", "line")
                    .put("source", sourceId(datasetId)).put("paint", outlinePaint);
            style.addStyleLayer(Objects.requireNonNull(Value.fromJson(outlineLayerJson.toString()).getValue()), belowTrajectory);
        }
    }

    private void removeDatasetLayersAndSource(Style style, String datasetId) {
        for (String layer : new String[]{pointLayerId(datasetId), fillLayerId(datasetId),
                outlineLayerId(datasetId), rasterLayerId(datasetId)}) {
            if (style.styleLayerExists(layer)) style.removeStyleLayer(layer);
        }
        for (String source : new String[]{sourceId(datasetId), rasterSourceId(datasetId)}) {
            if (style.styleSourceExists(source)) style.removeStyleSource(source);
        }
    }

    private void removeBufferLayers(Style style) {
        if (style.styleLayerExists(BUFFER_OUTLINE_LAYER_ID)) style.removeStyleLayer(BUFFER_OUTLINE_LAYER_ID);
        if (style.styleLayerExists(BUFFER_FILL_LAYER_ID)) style.removeStyleLayer(BUFFER_FILL_LAYER_ID);
        if (style.styleSourceExists(BUFFER_SOURCE_ID)) style.removeStyleSource(BUFFER_SOURCE_ID);
    }

    private void removeMatchedLayers(Style style) {
        for (String layer : new String[]{MATCHED_POINT_LAYER_ID, MATCHED_OUTLINE_LAYER_ID, MATCHED_FILL_LAYER_ID}) {
            if (style.styleLayerExists(layer)) style.removeStyleLayer(layer);
        }
        if (style.styleSourceExists(MATCHED_SOURCE_ID)) style.removeStyleSource(MATCHED_SOURCE_ID);
    }

    private void removeSelectedFeatureLayers(Style style) {
        for (String layer : new String[]{SELECTED_POINT_LAYER_ID, SELECTED_OUTLINE_LAYER_ID, SELECTED_FILL_LAYER_ID}) {
            if (style.styleLayerExists(layer)) style.removeStyleLayer(layer);
        }
        if (style.styleSourceExists(SELECTED_SOURCE_ID)) style.removeStyleSource(SELECTED_SOURCE_ID);
    }

    private void setupLegend(LifecycleOwner owner) {
        View card = legendRoot.findViewById(R.id.dataset_legend_card);
        View header = legendRoot.findViewById(R.id.dataset_legend_header);
        View content = legendRoot.findViewById(R.id.dataset_legend_content);
        View chevron = legendRoot.findViewById(R.id.dataset_legend_chevron);
        if (card == null || header == null || content == null) return;

        header.setOnClickListener(v -> {
            legendExpanded = !legendExpanded;
            content.setVisibility(legendExpanded ? View.VISIBLE : View.GONE);
            if (chevron != null) chevron.animate().rotation(legendExpanded ? 180f : 0f).setDuration(150).start();
            card.post(this::positionLegend);
        });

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

    private void updateLegend() {
        View card = legendRoot.findViewById(R.id.dataset_legend_card);
        if (card == null) return;

        if (exposureBufferViewModel.getTappedFeatureValue() != null) {
            card.setVisibility(View.GONE);
            return;
        }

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

    private String labelFor(String id) {
        for (ExposureCalculationPreset preset : ExposureCalculationPreset.getAllPresets()) {
            if (preset.getId().equals(id) || preset.getTableName().equals(id)) return preset.getDisplayName();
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
        if (Math.abs(card.getTranslationY() - target) > 0.5f) card.setTranslationY(target);
    }

    private static String colorForSlot(int slot) {
        if (slot < 0) return ExposureDisplaySlots.COLOURS[0];
        return ExposureDisplaySlots.COLOURS[slot % ExposureDisplaySlots.COLOURS.length];
    }

    private static String formatMeters(double meters) {
        if (meters >= 1000.0 && Math.abs(meters % 1000.0) < 1.0) {
            return Math.round(meters / 1000.0) + " km";
        }
        return Math.round(meters) + " m";
    }

    private int dp(int value) {
        return Math.round(value * fragment.requireContext().getResources().getDisplayMetrics().density);
    }

    private static String base(String datasetId) {
        return "exposure_dataset_" + datasetId.replaceAll("[^A-Za-z0-9_]", "_");
    }

    private static String sourceId(String datasetId) { return base(datasetId) + "_source"; }
    private static String pointLayerId(String datasetId) { return base(datasetId) + "_point"; }
    private static String fillLayerId(String datasetId) { return base(datasetId) + "_fill"; }
    private static String outlineLayerId(String datasetId) { return base(datasetId) + "_outline"; }
    private static String rasterSourceId(String datasetId) { return base(datasetId) + "_raster_source"; }
    private static String rasterLayerId(String datasetId) { return base(datasetId) + "_raster"; }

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