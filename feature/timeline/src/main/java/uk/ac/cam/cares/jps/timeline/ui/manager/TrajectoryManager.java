package uk.ac.cam.cares.jps.timeline.ui.manager;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.util.Log;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.mapbox.bindgen.Expected;
import com.mapbox.bindgen.None;
import com.mapbox.bindgen.Value;
import com.mapbox.geojson.Feature;
import com.mapbox.geojson.Geometry;
import com.mapbox.geojson.GeometryCollection;
import com.mapbox.geojson.LineString;
import com.mapbox.geojson.MultiLineString;
import com.mapbox.geojson.MultiPoint;
import com.mapbox.geojson.MultiPolygon;
import com.mapbox.geojson.Point;
import com.mapbox.geojson.Polygon;
import com.mapbox.maps.CameraOptions;
import com.mapbox.maps.CoordinateBounds;
import com.mapbox.maps.EdgeInsets;
import com.mapbox.maps.LayerPosition;
import com.mapbox.maps.MapView;
import com.mapbox.maps.MapboxMap;
import com.mapbox.maps.QueriedFeature;
import com.mapbox.maps.QueriedRenderedFeature;
import com.mapbox.maps.RenderedQueryGeometry;
import com.mapbox.maps.RenderedQueryOptions;
import com.mapbox.maps.ScreenBox;
import com.mapbox.maps.ScreenCoordinate;
import com.mapbox.maps.Style;
import com.mapbox.maps.plugin.animation.MapAnimationOptions;
import com.mapbox.maps.plugin.gestures.GesturesPlugin;
import com.mapbox.maps.plugin.gestures.GesturesUtils;

import org.apache.log4j.Logger;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import uk.ac.cam.cares.jps.sensor.ui.RecordingViewModel;
import uk.ac.cam.cares.jps.timeline.model.trajectory.ActivityTrajectory;
import uk.ac.cam.cares.jps.timeline.model.trajectory.TrajectoryByDate;
import uk.ac.cam.cares.jps.timeline.model.trajectory.TrajectorySegment;
import uk.ac.cam.cares.jps.timeline.viewmodel.ExposureBufferViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.ExposureFeatureInfoViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.NormalBottomSheetViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.TrajectoryViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.TripAgentViewModel;
import uk.ac.cam.cares.jps.timelinemap.R;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.DisplayOptionsViewModel;

/**
 * An UI manager that manages the drawing and removing of trajectories received from server
 */
public class TrajectoryManager {
    private final TrajectoryViewModel trajectoryViewModel;

    private final NormalBottomSheetViewModel normalBottomSheetViewModel;
    private final ExposureBufferViewModel exposureBufferViewModel;
    private final ExposureFeatureInfoViewModel exposureFeatureInfoViewModel;
    private final Logger LOGGER = Logger.getLogger(TrajectoryManager.class);
    private final List<String> layerNames = new ArrayList<>();
    private final Map<String, String> activityColors = new HashMap<>();
    private String layerId;
    private JSONArray baseColorExpression;
    private static final String GREYED_OUT_COLOR = "#BDBDBD";
    private static final double SAME_SESSION_OPACITY = 0.35;
    private static final double OTHER_SESSION_OPACITY = 0.3;

    private enum ColorMode { TRIP, ACTIVITY }
    private ColorMode colorMode = ColorMode.TRIP;
    private TrajectoryByDate currentTrajectory;
    private ActivityTrajectory activityTrajectory;   // activity-split data for the current date
    private LocalDate activityFetchDate;             // date a fetch was already requested for
    private View legendRoot;
    private boolean legendExpanded = true;
    private final DisplayOptionsViewModel displayOptionsViewModel;
    private final MapView mapView;                   // needed by setTrajectoryVisible() outside the constructor
    private boolean trajectoryVisible = true;
    private boolean clickListenerRegistered = false;
    private final TripAgentViewModel tripAgentViewModel;
    private long lastHandledTripsCompletionMs = 0L;
    private long lastHandledCompletionMs = 0L;
    private LocalDate pendingAutoRefreshDate = null;
    private TrajectorySegment pendingReselectSegment = null;
    private boolean hadEmptyTrajectoryBeforeRefresh = false;
    private boolean suppressNextSelectionCameraReset = false;
    private boolean suppressNextDeselectionCameraReset = false;
    private TrajectorySegment lastObservedClickedSegment = null;
    private boolean autoFitForCurrentSelection = false;
    private int lastFittedSummaryBottom = -1;
    private Runnable pendingSummaryCameraFit = null;
    private static final String HIGHLIGHT_SOURCE = "highlight_source";
    private static final String BUFFER_FILL_LAYER_ID = "exposure_buffer_fill";
    private static final String BUFFER_OUTLINE_LAYER_ID = "exposure_buffer_outline";
    private static final double ACTIVITY_FADE_OPACITY = 0.3;     // other activity segments while one is selected
    private static final double MATCH_TOLERANCE = 0.0001;         // ~11 m; activity points sit on the trips geometry
    private String activityGeojsonPainted;                        // normalised GeoJSON currently in the activity layer
    private boolean paintedActivity = false;   // true while the map shows the activity layer (not the trips layer)
    private String selectedColor;

    private final Map<String, String> tripColors = new HashMap<>();

    /**
     * Constructor of the class
     *
     * @param fragment Host fragment
     * @param mapView  Mapbox map view
     */
    public TrajectoryManager(Fragment fragment, MapView mapView) {
        trajectoryViewModel = new ViewModelProvider(fragment).get(TrajectoryViewModel.class);
        normalBottomSheetViewModel = new ViewModelProvider(fragment).get(NormalBottomSheetViewModel.class);
        exposureBufferViewModel = new ViewModelProvider(fragment.requireActivity()).get(ExposureBufferViewModel.class);
        exposureFeatureInfoViewModel = new ViewModelProvider(fragment).get(ExposureFeatureInfoViewModel.class);
        tripAgentViewModel = new ViewModelProvider(fragment).get(TripAgentViewModel.class);
        RecordingViewModel recordingViewModel = new ViewModelProvider(fragment).get(RecordingViewModel.class);
        displayOptionsViewModel = new ViewModelProvider(fragment.requireActivity()).get(DisplayOptionsViewModel.class);
        this.mapView = mapView;

        activityColors.put("walking", "#22A06B");
        activityColors.put("still", "#E53935");
        activityColors.put("vehicle", "#3977D5");
        activityColors.put("bike", "#E99A27");
        activityColors.put("lost_signal", "#8B929C");
        activityColors.put("default", "#B0BEC5");

        // trip == 0 (stationary/stay segment) gets one color
        tripColors.put("0", "#FF0000");
        // any other trip number gets the other color
        tripColors.put("default", "#008000");

        String selectedColor = getColorHex(fragment.requireContext(), R.attr.colorSelected);
        this.selectedColor = selectedColor;

        // Run the trip agent and exposure calculation periodically when visible and NOT recording
        new AutoTripRunner(
                fragment.getViewLifecycleOwner(),
                tripAgentViewModel,
                normalBottomSheetViewModel,
                recordingViewModel
        );

        // "Run Calculation" button on the Developer Options screen (DisplayOptionsFragment, feature:user).
        // That button only sets a flag in the activity-scoped DisplayOptionsViewModel; nothing used to
        // listen to it, so no request ever reached the trip agent / exposure calculation agent.
        displayOptionsViewModel.runCalculationRequested.observe(fragment.getViewLifecycleOwner(), requested -> {
            if (!Boolean.TRUE.equals(requested)) {
                return;
            }
            // consume the request straight away: the flag stays true after the settings screen closes, and
            // this view is recreated when we navigate back, so without this it would re-fire every time
            displayOptionsViewModel.clearRunCalculationRequest();
            // same chain as AutoTripRunner: trip agent (process_trajectory_for_timeline), poll until the job
            // finishes, then exposure-calculation-agent (calculate_exposure_for_timeline). runTripAgent
            // ignores the call if a run is already in progress, so this cannot overlap the automatic timer.
            tripAgentViewModel.runTripAgent(normalBottomSheetViewModel.selectedDate.getValue());
        });

        // drives the button's "Calculating…" / disabled state on the settings screen
        tripAgentViewModel.isRunning.observe(fragment.getViewLifecycleOwner(),
                running -> displayOptionsViewModel.setCalculationRunning(Boolean.TRUE.equals(running)));

        // Fetch trajectory & dates as soon as the trip agent finishes creating trips
        tripAgentViewModel.tripsCompleted.observe(fragment.getViewLifecycleOwner(), completion -> {
            if (completion == null || completion.completedAtMs <= lastHandledTripsCompletionMs) {
                return;
            }
            lastHandledTripsCompletionMs = completion.completedAtMs;
            handleTripsCompleted(completion);
        });

        // Automatically refresh trajectory & dates after the calculation agent finishes running
        tripAgentViewModel.calculationCompleted.observe(fragment.getViewLifecycleOwner(), completion -> {
            if (completion == null || completion.completedAtMs <= lastHandledCompletionMs) {
                return;
            }
            lastHandledCompletionMs = completion.completedAtMs;
            handleCalculationCompleted(completion);
        });

        // failures were never surfaced anywhere; show them so a failing agent call is visible
        tripAgentViewModel.error.observe(fragment.getViewLifecycleOwner(), error -> {
            if (error != null) {
                Toast.makeText(mapView.getContext(), "Calculation failed: " + error.getMessage(), Toast.LENGTH_LONG).show();
            }
        });

        // colouring by trips/visits or by activity, chosen on the Display Options screen
        legendRoot = fragment.requireView();
        setupLegendToggle();
        setupLegendPositionListener(fragment.getViewLifecycleOwner());
        setupSummaryCameraFitListener(fragment.getViewLifecycleOwner());

        // start from whatever was already chosen (the ViewModel outlives this manager)
        colorMode = toColorMode(displayOptionsViewModel.getTrajectoryView());
        updateModeUi();

        // Register click listener and selection observer once for the view lifecycle
        addTrajectoryClickListener(mapView, selectedColor, fragment.getViewLifecycleOwner());

        // activity-split data arrives separately, only when Activity mode needs it
        trajectoryViewModel.activityTrajectory.observe(fragment.getViewLifecycleOwner(), data -> {
            if (data == null || currentTrajectory == null || !data.getDate().equals(currentTrajectory.getDate())) {
                return;
            }
            activityTrajectory = data;
            if (colorMode == ColorMode.ACTIVITY) {
                mapView.getMapboxMap().getStyle(style -> {
                    paintCurrentTrajectory(style);
                    applySelection(style, trajectoryViewModel.clickedSegment.getValue());
                });
            }
        });
        trajectoryViewModel.activityTrajectoryError.observe(fragment.getViewLifecycleOwner(), error -> {
            if (error == null) {
                return;
            }
            activityFetchDate = null;
            if (colorMode == ColorMode.ACTIVITY) {
                Toast.makeText(mapView.getContext(), "Could not load activity data", Toast.LENGTH_SHORT).show();
                displayOptionsViewModel.setTrajectoryView(DisplayOptionsViewModel.TrajectoryView.TRIPS_AND_VISITS);
            }
        });

        displayOptionsViewModel.trajectoryView.observe(fragment.getViewLifecycleOwner(), view -> {
            ColorMode newMode = toColorMode(view);
            if (newMode == colorMode) {
                return;   // first emission, or nothing actually changed
            }
            colorMode = newMode;
            updateModeUi();
            trajectoryViewModel.removeAllClicked();   // clears highlight and fading, which belong to the old paint
            if (currentTrajectory != null) {
                mapView.getMapboxMap().getStyle(this::paintCurrentTrajectory);
            }
        });

        trajectoryViewModel.trajectory.observe(fragment.getViewLifecycleOwner(), trajectoryByDate -> {
            LocalDate selectedDate = normalBottomSheetViewModel.selectedDate.getValue();
            if (!trajectoryByDate.getDate().equals(selectedDate)) {
                if (lastObservedClickedSegment != null) {
                    suppressNextDeselectionCameraReset = true;
                }
                trajectoryViewModel.removeAllClicked();
                trajectoryViewModel.setFetching(true);
                return;
            }

            boolean isAutoRefresh = pendingAutoRefreshDate != null
                    && pendingAutoRefreshDate.equals(trajectoryByDate.getDate());
            TrajectorySegment reselectCandidate = isAutoRefresh ? pendingReselectSegment : null;
            boolean wasEmptyBeforeRefresh = hadEmptyTrajectoryBeforeRefresh;
            pendingAutoRefreshDate = null;
            pendingReselectSegment = null;
            hadEmptyTrajectoryBeforeRefresh = false;

            boolean willReselect = false;
            if (reselectCandidate != null) {
                for (TrajectorySegment seg : trajectoryByDate.getTrajectorySegments()) {
                    if (seg.getId() == reselectCandidate.getId()
                            && Objects.equals(seg.getSessionId(), reselectCandidate.getSessionId())) {
                        willReselect = true;
                        break;
                    }
                }
            }

            if (!willReselect) {
                if (lastObservedClickedSegment != null) {
                    suppressNextDeselectionCameraReset = true;
                }
                trajectoryViewModel.removeAllClicked();
            }

            currentTrajectory = trajectoryByDate;
            activityTrajectory = null;
            activityFetchDate = null;

            final boolean keepSelection = willReselect;
            mapView.getMapboxMap().getStyle(style -> {
                paintCurrentTrajectory(style);
                if (keepSelection) {
                    applySelection(style, trajectoryViewModel.clickedSegment.getValue());
                }
            });

            if (willReselect) {
                suppressNextSelectionCameraReset = true;
                trajectoryViewModel.setClickedSegment(reselectCandidate.getId(), reselectCandidate.getSessionId());
            } else if (!isAutoRefresh || wasEmptyBeforeRefresh) {
                resetCameraCentre(mapView, trajectoryByDate);
            }
        });
    }

    private void handleTripsCompleted(TripAgentViewModel.TripCompletion completion) {
        LocalDate selectedDate = normalBottomSheetViewModel.selectedDate.getValue();
        LocalDate targetDate = completion.date != null ? completion.date : selectedDate;
        if (targetDate == null) {
            return;
        }

        normalBottomSheetViewModel.getDatesWithTrajectory(ZoneId.systemDefault().getId());

        if (targetDate.equals(selectedDate)) {
            pendingAutoRefreshDate = targetDate;
            pendingReselectSegment = trajectoryViewModel.clickedSegment.getValue();
            hadEmptyTrajectoryBeforeRefresh = currentTrajectory == null
                    || currentTrajectory.getTrajectoryStr() == null
                    || currentTrajectory.getTrajectoryStr().isEmpty();
            activityTrajectory = null;
            activityFetchDate = null;
            trajectoryViewModel.refreshTrajectory(targetDate);
        }
    }

    private void handleCalculationCompleted(TripAgentViewModel.CalculationCompletion completion) {
        LocalDate selectedDate = normalBottomSheetViewModel.selectedDate.getValue();
        LocalDate targetDate = completion.date != null ? completion.date : selectedDate;
        if (targetDate == null) {
            return;
        }

        // Invalidate cached per-segment exposure metrics so fresh scores load when tapped or viewed
        if (completion.exposureUpdated && currentTrajectory != null
                && targetDate.equals(currentTrajectory.getDate())) {
            for (TrajectorySegment seg : currentTrajectory.getTrajectorySegments()) {
                exposureFeatureInfoViewModel.invalidateTimelineResults(seg.getStartTime(), seg.getEndTime());
            }
        }
        TrajectorySegment currentlyClicked = trajectoryViewModel.clickedSegment.getValue();
        if (completion.exposureUpdated && currentlyClicked != null) {
            exposureFeatureInfoViewModel.invalidateTimelineResults(
                    currentlyClicked.getStartTime(), currentlyClicked.getEndTime());
        }

        normalBottomSheetViewModel.getDatesWithTrajectory(ZoneId.systemDefault().getId());

        if (targetDate.equals(selectedDate)) {
            pendingAutoRefreshDate = targetDate;
            pendingReselectSegment = currentlyClicked;
            hadEmptyTrajectoryBeforeRefresh = currentTrajectory == null
                    || currentTrajectory.getTrajectoryStr() == null
                    || currentTrajectory.getTrajectoryStr().isEmpty();
            activityTrajectory = null;
            activityFetchDate = null;
            trajectoryViewModel.refreshTrajectory(targetDate);
        }
    }

    private void setupLegendToggle() {
        if (legendRoot == null) {
            return;
        }
        View legendHeader = legendRoot.findViewById(R.id.legend_header);
        View legendContent = legendRoot.findViewById(R.id.legend_content);
        View legendChevron = legendRoot.findViewById(R.id.legend_chevron);
        View legendCard = legendRoot.findViewById(R.id.legend_card);
        if (legendHeader == null || legendContent == null) {
            return;
        }

        legendExpanded = legendContent.getVisibility() == View.VISIBLE;
        if (legendChevron != null) {
            legendChevron.setRotation(legendExpanded ? 180f : 0f);
        }

        legendHeader.setOnClickListener(v -> {
            legendExpanded = !legendExpanded;
            legendContent.setVisibility(legendExpanded ? View.VISIBLE : View.GONE);
            if (legendChevron != null) {
                legendChevron.animate()
                        .rotation(legendExpanded ? 180f : 0f)
                        .setDuration(150)
                        .start();
            }
            if (legendCard != null) {
                legendCard.post(() -> positionLegendCard(legendCard));
            }
        });
    }

    private void setupSummaryCameraFitListener(LifecycleOwner owner) {
        if (legendRoot == null) {
            return;
        }
        View tripDetailBubble = legendRoot.findViewById(R.id.trip_detail_bubble);
        if (tripDetailBubble == null) {
            return;
        }
        float density = legendRoot.getResources().getDisplayMetrics().density;
        View.OnLayoutChangeListener layoutListener = (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (!autoFitForCurrentSelection
                    || v.getVisibility() != View.VISIBLE
                    || v.getHeight() <= 0
                    || bottom <= 0) {
                return;
            }
            if (trajectoryViewModel.clickedSegment.getValue() == null) {
                return;
            }
            if (lastFittedSummaryBottom < 0 || Math.abs(bottom - lastFittedSummaryBottom) > 8f * density) {
                scheduleSelectedTrajectoryCameraFit();
            }
        };
        tripDetailBubble.addOnLayoutChangeListener(layoutListener);
        owner.getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override
            public void onDestroy(@NonNull LifecycleOwner lifecycleOwner) {
                tripDetailBubble.removeOnLayoutChangeListener(layoutListener);
                cancelPendingSummaryCameraFit();
            }
        });
    }

    private void cancelPendingSummaryCameraFit() {
        if (pendingSummaryCameraFit != null) {
            mapView.removeCallbacks(pendingSummaryCameraFit);
            pendingSummaryCameraFit = null;
        }
    }

    private void scheduleSelectedTrajectoryCameraFit() {
        cancelPendingSummaryCameraFit();
        pendingSummaryCameraFit = () -> {
            pendingSummaryCameraFit = null;
            if (!autoFitForCurrentSelection) {
                return;
            }
            TrajectorySegment selected = trajectoryViewModel.clickedSegment.getValue();
            if (selected == null) {
                return;
            }
            View tripDetailBubble = legendRoot != null ? legendRoot.findViewById(R.id.trip_detail_bubble) : null;
            if (tripDetailBubble != null
                    && tripDetailBubble.getVisibility() == View.VISIBLE
                    && tripDetailBubble.getHeight() <= 0) {
                // Wait for the summary bubble's layout pass; OnLayoutChangeListener will refit once measured.
                return;
            }
            lastFittedSummaryBottom = (tripDetailBubble != null && tripDetailBubble.getVisibility() == View.VISIBLE)
                    ? tripDetailBubble.getBottom()
                    : 0;
            if (selected.getBbox() != null && selected.getBbox().length() >= 4) {
                resetCameraCentre(mapView, selected.getBbox());
            } else if (currentTrajectory != null
                    && currentTrajectory.getTrajectoryStr() != null
                    && !currentTrajectory.getTrajectoryStr().isEmpty()) {
                resetCameraCentre(mapView, currentTrajectory);
            }
        };
        mapView.post(pendingSummaryCameraFit);
    }

    private void setupLegendPositionListener(LifecycleOwner owner) {
        if (legendRoot == null) {
            return;
        }
        View legendCard = legendRoot.findViewById(R.id.legend_card);
        View bottomSheet = legendRoot.findViewById(R.id.bottom_sheet_container);
        View recordingFab = legendRoot.findViewById(R.id.recording_fab);
        if (legendCard == null || bottomSheet == null) {
            return;
        }

        View.OnLayoutChangeListener layoutListener = (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                positionLegendCard(legendCard);
        legendCard.addOnLayoutChangeListener(layoutListener);
        bottomSheet.addOnLayoutChangeListener(layoutListener);
        if (recordingFab != null) {
            recordingFab.addOnLayoutChangeListener(layoutListener);
        }

        try {
            BottomSheetBehavior<?> behavior = BottomSheetBehavior.from(bottomSheet);
            BottomSheetBehavior.BottomSheetCallback sheetCallback = new BottomSheetBehavior.BottomSheetCallback() {
                @Override
                public void onStateChanged(@NonNull View sheet, int newState) {
                    positionLegendCard(legendCard);
                }

                @Override
                public void onSlide(@NonNull View sheet, float slideOffset) {
                    positionLegendCard(legendCard);
                }
            };
            behavior.addBottomSheetCallback(sheetCallback);
            owner.getLifecycle().addObserver(new DefaultLifecycleObserver() {
                @Override
                public void onDestroy(@NonNull LifecycleOwner lifecycleOwner) {
                    behavior.removeBottomSheetCallback(sheetCallback);
                }
            });
        } catch (IllegalArgumentException e) {
            LOGGER.debug("BottomSheetBehavior not attached to bottom_sheet_container", e);
        }

        ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
            positionLegendCard(legendCard);
            return true;
        };
        legendRoot.getViewTreeObserver().addOnPreDrawListener(preDrawListener);
        owner.getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override
            public void onDestroy(@NonNull LifecycleOwner lifecycleOwner) {
                ViewTreeObserver vto = legendRoot.getViewTreeObserver();
                if (vto.isAlive()) {
                    vto.removeOnPreDrawListener(preDrawListener);
                }
            }
        });

        legendCard.post(() -> positionLegendCard(legendCard));
    }

    private void positionLegendCard(View legendCard) {
        if (legendRoot == null || legendCard == null || legendCard.getHeight() == 0) {
            return;
        }
        View bottomSheet = legendRoot.findViewById(R.id.bottom_sheet_container);
        if (bottomSheet == null || bottomSheet.getHeight() == 0) {
            return;
        }

        float density = legendRoot.getResources().getDisplayMetrics().density;
        float marginPx = 16f * density;
        float sheetTop = bottomSheet.getY();
        float desiredBottom = sheetTop - marginPx;

        View recordingFab = legendRoot.findViewById(R.id.recording_fab);
        if (recordingFab != null
                && recordingFab.getVisibility() == View.VISIBLE
                && recordingFab.getWidth() > 0
                && recordingFab.getHeight() > 0) {
            float horizGap = 8f * density;
            float legendLeft = legendCard.getX();
            float legendRight = legendLeft + legendCard.getWidth();
            float fabLeft = recordingFab.getX();
            float fabRight = fabLeft + recordingFab.getWidth();
            boolean overlapsHorizontally = legendRight + horizGap > fabLeft
                    && fabRight + horizGap > legendLeft;
            float fabTop = recordingFab.getY();
            if (overlapsHorizontally && fabTop < sheetTop && (sheetTop - fabTop) < 140f * density) {
                desiredBottom = Math.min(desiredBottom, fabTop - marginPx);
            }
        }

        View appBar = legendRoot.findViewById(R.id.app_bar_layout);
        float minTop = appBar != null ? appBar.getBottom() + (8f * density) : (8f * density);
        float minBottom = minTop + legendCard.getHeight();
        if (desiredBottom < minBottom) {
            desiredBottom = minBottom;
        }

        float targetTranslationY = desiredBottom - legendCard.getBottom();
        if (Math.abs(legendCard.getTranslationY() - targetTranslationY) > 0.5f) {
            legendCard.setTranslationY(targetTranslationY);
        }
    }

    public void setTrajectoryVisible(boolean visible) {
        trajectoryVisible = visible;
        mapView.getMapboxMap().getStyle(this::applyTrajectoryVisibility);
    }

    private void applyTrajectoryVisibility(Style style) {
        if (style == null) {
            return;
        }
        String visibility = trajectoryVisible ? "visible" : "none";
        if (layerId != null && style.styleLayerExists(layerId)) {
            style.setStyleLayerProperty(layerId, "visibility", Value.valueOf(visibility));
        }
        // The yellow highlight of a clicked segment is a separate layer, hide it too.
        if (style.styleLayerExists("highlight_layer")) {
            style.setStyleLayerProperty("highlight_layer", "visibility", Value.valueOf(visibility));
        }
        if (style.styleLayerExists(BUFFER_FILL_LAYER_ID)) {
            style.setStyleLayerProperty(BUFFER_FILL_LAYER_ID, "visibility", Value.valueOf(visibility));
        }
        if (style.styleLayerExists(BUFFER_OUTLINE_LAYER_ID)) {
            style.setStyleLayerProperty(BUFFER_OUTLINE_LAYER_ID, "visibility", Value.valueOf(visibility));
        }
    }

    private String getColorHex(Context context, int colorAttr) {
        TypedArray typedArray = context.getTheme().obtainStyledAttributes(new int[]{colorAttr});
        int color = typedArray.getColor(0, Color.BLACK);
        typedArray.recycle();
        return String.format("#%06X", (0xFFFFFF & color));
    }

    /**
     * Adds a click listener to detect dataset markers/polygons and trajectory segments.
     */
    private void addTrajectoryClickListener(MapView mapView, String selectedColor, LifecycleOwner lifecycleOwner) {
        if (clickListenerRegistered) {
            return;
        }
        clickListenerRegistered = true;

        GesturesPlugin gesturesPlugin = GesturesUtils.getGestures(mapView);

        gesturesPlugin.addOnMapClickListener(point -> {
            Log.d("TrajectoryClick", "Map clicked at: " + point.longitude() + ", " + point.latitude());

            Set<String> queryLayers = new LinkedHashSet<>();
            List<String> datasetLayers = exposureBufferViewModel.getTappableDatasetLayersValue();
            if (datasetLayers != null) {
                queryLayers.addAll(datasetLayers);
            }
            if (this.layerId != null && !this.layerId.isEmpty()
                    && currentTrajectory != null
                    && !currentTrajectory.getTrajectoryStr().isEmpty()) {
                queryLayers.add(this.layerId);
            }

            if (queryLayers.isEmpty()) {
                if (exposureBufferViewModel.getTappedFeatureValue() != null) {
                    exposureBufferViewModel.clearTappedFeature();
                } else {
                    trajectoryViewModel.setClickedSegment(null, null);
                }
                return true;
            }

            float density = mapView.getResources().getDisplayMetrics().density;
            double maxTrajectoryDistPx = Math.max(20.0, 18.0 * density);
            double maxPointDistPx = Math.max(16.0, 14.0 * density);
            double maxPolygonDistPx = 4.0 * density;
            double pointMarkerVisualRadiusPx = 6.5 * density;
            double overlapTieEpsPx = 2.5 * density;

            MapboxMap mapboxMap = mapView.getMapboxMap();
            ScreenCoordinate screenPoint = mapboxMap.pixelForCoordinate(point);
            ScreenBox screenBox = new ScreenBox(
                    new ScreenCoordinate(screenPoint.getX() - maxTrajectoryDistPx, screenPoint.getY() - maxTrajectoryDistPx),
                    new ScreenCoordinate(screenPoint.getX() + maxTrajectoryDistPx, screenPoint.getY() + maxTrajectoryDistPx)
            );

            mapboxMap.queryRenderedFeatures(
                    new RenderedQueryGeometry(screenBox),
                    new RenderedQueryOptions(new ArrayList<>(queryLayers), null),
                    result -> {
                        List<QueriedRenderedFeature> hits = result.getValue();
                        if (hits == null || hits.isEmpty()) {
                            if (exposureBufferViewModel.getTappedFeatureValue() != null) {
                                exposureBufferViewModel.clearTappedFeature();
                            } else {
                                trajectoryViewModel.setClickedSegment(null, null);
                            }
                            return;
                        }

                        Feature bestPointHit = null;
                        double bestPointDistPx = Double.MAX_VALUE;
                        Feature bestPolygonHit = null;
                        double bestPolygonDistPx = Double.MAX_VALUE;
                        List<TrajectoryHitCandidate> trajectoryCandidates = new ArrayList<>();

                        for (QueriedRenderedFeature queriedRenderedFeature : hits) {
                            QueriedFeature queriedFeature = queriedRenderedFeature.getQueriedFeature();
                            Feature candidate = queriedFeature != null ? queriedFeature.getFeature() : null;
                            if (candidate == null) {
                                continue;
                            }

                            if (candidate.hasProperty("_dataset_id") && candidate.hasProperty("_feature_idx")) {
                                String geomKind = readStringProperty(candidate, "_geom_kind");
                                double distPx = distanceToFeaturePx(mapboxMap, screenPoint, candidate);
                                if ("point".equalsIgnoreCase(geomKind)) {
                                    if (distPx <= maxPointDistPx && distPx < bestPointDistPx) {
                                        bestPointDistPx = distPx;
                                        bestPointHit = candidate;
                                    }
                                } else {
                                    if (distPx <= maxPolygonDistPx && distPx < bestPolygonDistPx) {
                                        bestPolygonDistPx = distPx;
                                        bestPolygonHit = candidate;
                                    }
                                }
                            } else {
                                double distPx = distanceToTrajectoryFeaturePx(mapboxMap, screenPoint, candidate);
                                if (distPx <= maxTrajectoryDistPx) {
                                    trajectoryCandidates.add(new TrajectoryHitCandidate(candidate, distPx));
                                }
                            }
                        }

                        TrajectorySegment currentlySelected = trajectoryViewModel.clickedSegment.getValue();
                        TrajectorySegment chosenTripSegment = null;
                        Feature chosenTripFeature = null;
                        double chosenTrajDistPx = Double.MAX_VALUE;

                        if (!trajectoryCandidates.isEmpty()
                                && currentTrajectory != null
                                && !currentTrajectory.getTrajectoryStr().isEmpty()) {
                            trajectoryCandidates.sort((a, b) -> Double.compare(a.distPx, b.distPx));
                            double closestDistPx = trajectoryCandidates.get(0).distPx;

                            if (paintedActivity) {
                                List<TrajectoryHitCandidate> bestOverlapHits = new ArrayList<>();
                                for (TrajectoryHitCandidate item : trajectoryCandidates) {
                                    if (item.distPx <= closestDistPx + overlapTieEpsPx) {
                                        bestOverlapHits.add(item);
                                    } else {
                                        break;
                                    }
                                }

                                TrajectorySegment bestNonSelectedSeg = null;
                                double bestNonSelectedDist = Double.MAX_VALUE;
                                TrajectorySegment bestSelectedSeg = null;
                                double bestSelectedDist = Double.MAX_VALUE;

                                for (TrajectoryHitCandidate item : bestOverlapHits) {
                                    TrajectorySegment resolved = resolveTripSegment(item.feature, point);
                                    if (resolved == null) {
                                        continue;
                                    }
                                    boolean isAlreadySelected = isSameSegment(resolved, currentlySelected);
                                    if (!isAlreadySelected && item.distPx < bestNonSelectedDist) {
                                        bestNonSelectedDist = item.distPx;
                                        bestNonSelectedSeg = resolved;
                                    } else if (isAlreadySelected && item.distPx < bestSelectedDist) {
                                        bestSelectedDist = item.distPx;
                                        bestSelectedSeg = resolved;
                                    }
                                }

                                if (bestNonSelectedSeg != null) {
                                    chosenTripSegment = bestNonSelectedSeg;
                                    chosenTrajDistPx = bestNonSelectedDist;
                                } else if (bestSelectedSeg != null) {
                                    chosenTripSegment = bestSelectedSeg;
                                    chosenTrajDistPx = bestSelectedDist;
                                }
                            } else {
                                Feature bestNonSelectedFeature = null;
                                double bestNonSelectedDist = Double.MAX_VALUE;
                                Feature bestSelectedFeature = null;
                                double bestSelectedDist = Double.MAX_VALUE;

                                for (TrajectoryHitCandidate item : trajectoryCandidates) {
                                    if (item.distPx > closestDistPx + overlapTieEpsPx) {
                                        break;
                                    }
                                    Integer segId = readIntProperty(item.feature, "id");
                                    String sessId = readStringProperty(item.feature, "session_id");
                                    if (segId == null || sessId == null) {
                                        continue;
                                    }
                                    boolean isAlreadySelected = currentlySelected != null
                                            && currentlySelected.getId() == segId
                                            && Objects.equals(currentlySelected.getSessionId(), sessId);
                                    if (!isAlreadySelected && item.distPx < bestNonSelectedDist) {
                                        bestNonSelectedDist = item.distPx;
                                        bestNonSelectedFeature = item.feature;
                                    } else if (isAlreadySelected && item.distPx < bestSelectedDist) {
                                        bestSelectedDist = item.distPx;
                                        bestSelectedFeature = item.feature;
                                    }
                                }

                                if (bestNonSelectedFeature != null) {
                                    chosenTripFeature = bestNonSelectedFeature;
                                    chosenTrajDistPx = bestNonSelectedDist;
                                } else if (bestSelectedFeature != null) {
                                    chosenTripFeature = bestSelectedFeature;
                                    chosenTrajDistPx = bestSelectedDist;
                                }
                            }
                        }

                        boolean hasTrajectoryChoice = chosenTripSegment != null || chosenTripFeature != null;
                        boolean pointBeatsTrajectory = bestPointHit != null && (
                                !hasTrajectoryChoice
                                        || bestPointDistPx < chosenTrajDistPx
                                        || (bestPointDistPx <= pointMarkerVisualRadiusPx
                                        && bestPointDistPx <= chosenTrajDistPx + 3.0 * density)
                        );

                        // Priority 1: dataset point markers when closer (or tapped directly on the dot)
                        if (pointBeatsTrajectory && dispatchDatasetHit(bestPointHit)) {
                            return;
                        }

                        // Priority 2: closest trajectory segment
                        if (hasTrajectoryChoice) {
                            exposureBufferViewModel.clearTappedFeature();
                            if (paintedActivity) {
                                trajectoryViewModel.setClickedSegment(
                                        chosenTripSegment.getId(), chosenTripSegment.getSessionId());
                                return;
                            }

                            Integer segmentId = readIntProperty(chosenTripFeature, "id");
                            String sessionId = readStringProperty(chosenTripFeature, "session_id");
                            if (segmentId != null && sessionId != null) {
                                trajectoryViewModel.setClickedSegment(segmentId, sessionId);
                            } else {
                                trajectoryViewModel.setClickedSegment(null, null);
                            }
                            return;
                        }

                        // Priority 3: dataset polygon layers (e.g. dengue clusters)
                        if (bestPolygonHit != null && dispatchDatasetHit(bestPolygonHit)) {
                            return;
                        }

                        // Fallback: treat as empty map tap
                        if (exposureBufferViewModel.getTappedFeatureValue() != null) {
                            exposureBufferViewModel.clearTappedFeature();
                        } else {
                            trajectoryViewModel.setClickedSegment(null, null);
                        }
                    }
            );

            return true;
        });

        trajectoryViewModel.clickedSegment.observe(lifecycleOwner, clickedSegment -> {
            TrajectorySegment previouslySelected = lastObservedClickedSegment;
            lastObservedClickedSegment = clickedSegment;
            applySelection(mapView.getMapboxMap().getStyle(), clickedSegment);
            if (clickedSegment != null) {
                suppressNextDeselectionCameraReset = false;
                if (suppressNextSelectionCameraReset) {
                    suppressNextSelectionCameraReset = false;
                    autoFitForCurrentSelection = false;
                } else {
                    autoFitForCurrentSelection = true;
                    lastFittedSummaryBottom = -1;
                    scheduleSelectedTrajectoryCameraFit();
                }
            } else {
                autoFitForCurrentSelection = false;
                lastFittedSummaryBottom = -1;
                cancelPendingSummaryCameraFit();
                suppressNextSelectionCameraReset = false;
                if (suppressNextDeselectionCameraReset) {
                    suppressNextDeselectionCameraReset = false;
                } else if (previouslySelected != null
                        && currentTrajectory != null
                        && currentTrajectory.getTrajectoryStr() != null
                        && !currentTrajectory.getTrajectoryStr().isEmpty()
                        && Objects.equals(currentTrajectory.getDate(), normalBottomSheetViewModel.selectedDate.getValue())) {
                    mapView.post(() -> resetCameraCentre(mapView, currentTrajectory));
                }
            }
        });
    }

    private static final class TrajectoryHitCandidate {
        final Feature feature;
        final double distPx;

        TrajectoryHitCandidate(Feature feature, double distPx) {
            this.feature = feature;
            this.distPx = distPx;
        }
    }

    private boolean isSameSegment(@Nullable TrajectorySegment a, @Nullable TrajectorySegment b) {
        if (a == null || b == null) {
            return false;
        }
        return a.getId() == b.getId() && Objects.equals(a.getSessionId(), b.getSessionId());
    }

    private double distanceToFeaturePx(MapboxMap mapboxMap, ScreenCoordinate tap, Feature feature) {
        Geometry geometry = feature != null ? feature.geometry() : null;
        return distanceToGeometryPx(mapboxMap, tap, geometry);
    }

    private double distanceToTrajectoryFeaturePx(MapboxMap mapboxMap, ScreenCoordinate tap, Feature feature) {
        double distPx = distanceToFeaturePx(mapboxMap, tap, feature);
        if (distPx < Double.MAX_VALUE || currentTrajectory == null || paintedActivity) {
            return distPx;
        }
        Integer segmentId = readIntProperty(feature, "id");
        String sessionId = readStringProperty(feature, "session_id");
        if (segmentId == null || sessionId == null) {
            return Double.MAX_VALUE;
        }
        for (TrajectorySegment segment : currentTrajectory.getTrajectorySegments()) {
            if (segment.getId() == segmentId && Objects.equals(segment.getSessionId(), sessionId)) {
                return distanceToJsonGeometryPx(mapboxMap, tap, segment.getGeom());
            }
        }
        return Double.MAX_VALUE;
    }

    private double distanceToGeometryPx(MapboxMap mapboxMap, ScreenCoordinate tap, @Nullable Geometry geometry) {
        if (geometry == null) {
            return Double.MAX_VALUE;
        }
        if (geometry instanceof Point) {
            ScreenCoordinate pt = mapboxMap.pixelForCoordinate((Point) geometry);
            return Math.hypot(tap.getX() - pt.getX(), tap.getY() - pt.getY());
        }
        if (geometry instanceof MultiPoint) {
            double best = Double.MAX_VALUE;
            for (Point p : ((MultiPoint) geometry).coordinates()) {
                ScreenCoordinate pt = mapboxMap.pixelForCoordinate(p);
                best = Math.min(best, Math.hypot(tap.getX() - pt.getX(), tap.getY() - pt.getY()));
            }
            return best;
        }
        if (geometry instanceof LineString) {
            return distanceToLinePointsPx(mapboxMap, tap, ((LineString) geometry).coordinates());
        }
        if (geometry instanceof MultiLineString) {
            double best = Double.MAX_VALUE;
            for (List<Point> line : ((MultiLineString) geometry).coordinates()) {
                best = Math.min(best, distanceToLinePointsPx(mapboxMap, tap, line));
            }
            return best;
        }
        if (geometry instanceof Polygon) {
            return distanceToPolygonPx(mapboxMap, tap, (Polygon) geometry);
        }
        if (geometry instanceof MultiPolygon) {
            double best = Double.MAX_VALUE;
            for (Polygon poly : ((MultiPolygon) geometry).polygons()) {
                best = Math.min(best, distanceToPolygonPx(mapboxMap, tap, poly));
            }
            return best;
        }
        if (geometry instanceof GeometryCollection) {
            double best = Double.MAX_VALUE;
            for (Geometry child : ((GeometryCollection) geometry).geometries()) {
                best = Math.min(best, distanceToGeometryPx(mapboxMap, tap, child));
            }
            return best;
        }
        return Double.MAX_VALUE;
    }

    private double distanceToLinePointsPx(MapboxMap mapboxMap, ScreenCoordinate tap, List<Point> points) {
        if (points == null || points.isEmpty()) {
            return Double.MAX_VALUE;
        }
        if (points.size() == 1) {
            ScreenCoordinate pt = mapboxMap.pixelForCoordinate(points.get(0));
            return Math.hypot(tap.getX() - pt.getX(), tap.getY() - pt.getY());
        }
        double best = Double.MAX_VALUE;
        ScreenCoordinate prev = mapboxMap.pixelForCoordinate(points.get(0));
        for (int i = 1; i < points.size(); i++) {
            ScreenCoordinate curr = mapboxMap.pixelForCoordinate(points.get(i));
            best = Math.min(best, distanceToSegment(
                    tap.getX(), tap.getY(),
                    prev.getX(), prev.getY(),
                    curr.getX(), curr.getY()));
            prev = curr;
        }
        return best;
    }

    private double distanceToPolygonPx(MapboxMap mapboxMap, ScreenCoordinate tap, Polygon polygon) {
        List<List<Point>> rings = polygon.coordinates();
        if (rings == null || rings.isEmpty()) {
            return Double.MAX_VALUE;
        }
        List<List<ScreenCoordinate>> screenRings = new ArrayList<>(rings.size());
        for (List<Point> ring : rings) {
            List<ScreenCoordinate> projected = new ArrayList<>(ring.size());
            for (Point p : ring) {
                projected.add(mapboxMap.pixelForCoordinate(p));
            }
            screenRings.add(projected);
        }
        if (pointInScreenPolygon(tap, screenRings)) {
            return 0.0;
        }
        double best = Double.MAX_VALUE;
        for (List<ScreenCoordinate> ring : screenRings) {
            best = Math.min(best, distanceToScreenRing(tap, ring));
        }
        return best;
    }

    private boolean pointInScreenPolygon(ScreenCoordinate tap, List<List<ScreenCoordinate>> rings) {
        if (rings.isEmpty() || !pointInScreenRing(tap, rings.get(0))) {
            return false;
        }
        for (int i = 1; i < rings.size(); i++) {
            if (pointInScreenRing(tap, rings.get(i))) {
                return false;
            }
        }
        return true;
    }

    private boolean pointInScreenRing(ScreenCoordinate tap, List<ScreenCoordinate> ring) {
        if (ring.size() < 3) {
            return false;
        }
        boolean inside = false;
        double x = tap.getX();
        double y = tap.getY();
        for (int i = 0, j = ring.size() - 1; i < ring.size(); j = i++) {
            double xi = ring.get(i).getX();
            double yi = ring.get(i).getY();
            double xj = ring.get(j).getX();
            double yj = ring.get(j).getY();
            boolean intersect = ((yi > y) != (yj > y))
                    && (x < (xj - xi) * (y - yi) / ((yj - yi) == 0.0 ? 1e-12 : (yj - yi)) + xi);
            if (intersect) {
                inside = !inside;
            }
        }
        return inside;
    }

    private double distanceToScreenRing(ScreenCoordinate tap, List<ScreenCoordinate> ring) {
        if (ring.isEmpty()) {
            return Double.MAX_VALUE;
        }
        if (ring.size() == 1) {
            ScreenCoordinate pt = ring.get(0);
            return Math.hypot(tap.getX() - pt.getX(), tap.getY() - pt.getY());
        }
        double best = Double.MAX_VALUE;
        for (int i = 0; i < ring.size(); i++) {
            ScreenCoordinate a = ring.get(i);
            ScreenCoordinate b = ring.get((i + 1) % ring.size());
            best = Math.min(best, distanceToSegment(
                    tap.getX(), tap.getY(),
                    a.getX(), a.getY(),
                    b.getX(), b.getY()));
        }
        return best;
    }

    private double distanceToJsonGeometryPx(MapboxMap mapboxMap, ScreenCoordinate tap, @Nullable JSONObject geom) {
        if (geom == null) {
            return Double.MAX_VALUE;
        }
        try {
            String type = geom.optString("type");
            JSONArray coordinates = geom.getJSONArray("coordinates");
            if ("LineString".equals(type)) {
                return distanceToJsonLinePx(mapboxMap, tap, coordinates);
            }
            if ("MultiLineString".equals(type)) {
                double best = Double.MAX_VALUE;
                for (int i = 0; i < coordinates.length(); i++) {
                    best = Math.min(best, distanceToJsonLinePx(mapboxMap, tap, coordinates.getJSONArray(i)));
                }
                return best;
            }
            if ("Point".equals(type)) {
                ScreenCoordinate pt = mapboxMap.pixelForCoordinate(
                        Point.fromLngLat(coordinates.getDouble(0), coordinates.getDouble(1)));
                return Math.hypot(tap.getX() - pt.getX(), tap.getY() - pt.getY());
            }
        } catch (JSONException e) {
            LOGGER.debug("Could not read segment geometry for screen-space hit scoring");
        }
        return Double.MAX_VALUE;
    }

    private double distanceToJsonLinePx(MapboxMap mapboxMap, ScreenCoordinate tap, JSONArray line) throws JSONException {
        if (line.length() == 0) {
            return Double.MAX_VALUE;
        }
        JSONArray first = line.getJSONArray(0);
        ScreenCoordinate prev = mapboxMap.pixelForCoordinate(
                Point.fromLngLat(first.getDouble(0), first.getDouble(1)));
        if (line.length() == 1) {
            return Math.hypot(tap.getX() - prev.getX(), tap.getY() - prev.getY());
        }
        double best = Double.MAX_VALUE;
        for (int i = 1; i < line.length(); i++) {
            JSONArray coord = line.getJSONArray(i);
            ScreenCoordinate curr = mapboxMap.pixelForCoordinate(
                    Point.fromLngLat(coord.getDouble(0), coord.getDouble(1)));
            best = Math.min(best, distanceToSegment(
                    tap.getX(), tap.getY(),
                    prev.getX(), prev.getY(),
                    curr.getX(), curr.getY()));
            prev = curr;
        }
        return best;
    }

    private boolean dispatchDatasetHit(Feature feature) {
        String datasetId = readStringProperty(feature, "_dataset_id");
        Integer featureIdx = readIntProperty(feature, "_feature_idx");
        if (datasetId != null && featureIdx != null) {
            exposureBufferViewModel.requestFeatureInspection(datasetId, featureIdx);
            return true;
        }
        return false;
    }

    private Integer readIntProperty(Feature feature, String key) {
        try {
            if (feature.hasProperty(key)) {
                Number num = feature.getNumberProperty(key);
                if (num != null) {
                    return num.intValue();
                }
            }
        } catch (RuntimeException e) {
            LOGGER.debug("Property " + key + " is not an int on the tapped feature");
        }
        return null;
    }

    private String readStringProperty(Feature feature, String key) {
        try {
            if (feature.hasProperty(key)) {
                return feature.getStringProperty(key);
            }
        } catch (RuntimeException e) {
            LOGGER.debug("Property " + key + " is not a string on the tapped feature");
        }
        return null;
    }

    /** Shows the selection on the map, in whichever layer (trips or activity) is currently painted. */
    private void applySelection(Style style, TrajectorySegment segment) {
        if (style == null) {
            return;
        }
        removeHighlightLayer(style);
        if (paintedActivity) {
            showSelectedActivityPieces(style, segment);
        } else {
            updateSessionGreyOut(style, segment);
            if (segment != null) {
                highlightTrajectorySegment(style, segment, selectedColor);
            }
        }
    }

    /**
     * Activity features have no ids that match the trips data, so a tap on the activity layer is
     * resolved to a trips segment. If the tapped feature carries start_time/end_time, only trips
     * segments that overlap that time range are considered; the one whose geometry passes closest
     * to the tap wins. Without times it is purely the closest geometry.
     */
    private TrajectorySegment resolveTripSegment(Feature feature, Point tap) {
        if (currentTrajectory == null) {
            return null;
        }
        List<TrajectorySegment> candidates = new ArrayList<>(currentTrajectory.getTrajectorySegments());
        Long start = readLongProperty(feature, "start_time");
        Long end = readLongProperty(feature, "end_time");
        if (start != null && end != null && end > start) {
            List<TrajectorySegment> overlapping = new ArrayList<>();
            for (TrajectorySegment segment : candidates) {
                if (Math.min(end, segment.getEndTime()) > Math.max(start, segment.getStartTime())) {
                    overlapping.add(segment);
                }
            }
            if (!overlapping.isEmpty()) {
                candidates = overlapping;
            }
        }

        double cosLat = Math.cos(Math.toRadians(tap.latitude()));
        TrajectorySegment best = null;
        double bestDistance = Double.MAX_VALUE;
        for (TrajectorySegment segment : candidates) {
            double distance = distanceToGeometry(segment.getGeom(), tap.longitude(), tap.latitude(), cosLat);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = segment;
            }
        }
        return best;
    }

    private Long readLongProperty(Feature feature, String key) {
        try {
            if (feature.hasProperty(key)) {
                return feature.getNumberProperty(key).longValue();
            }
        } catch (RuntimeException e) {
            LOGGER.debug("Property " + key + " is not numeric on the tapped feature");
        }
        return null;
    }

    /** Distance from a point to a GeoJSON LineString/MultiLineString/Point, in degrees (longitude scaled by cosLat). */
    private double distanceToGeometry(JSONObject geom, double lng, double lat, double cosLat) {
        if (geom == null) {
            return Double.MAX_VALUE;
        }
        try {
            String type = geom.optString("type");
            JSONArray coordinates = geom.getJSONArray("coordinates");
            if ("LineString".equals(type)) {
                return distanceToLine(coordinates, lng, lat, cosLat);
            }
            if ("MultiLineString".equals(type)) {
                double best = Double.MAX_VALUE;
                for (int i = 0; i < coordinates.length(); i++) {
                    best = Math.min(best, distanceToLine(coordinates.getJSONArray(i), lng, lat, cosLat));
                }
                return best;
            }
            if ("Point".equals(type)) {
                return Math.hypot(coordinates.getDouble(0) * cosLat - lng * cosLat, coordinates.getDouble(1) - lat);
            }
        } catch (JSONException e) {
            LOGGER.debug("Could not read segment geometry for tap matching");
        }
        return Double.MAX_VALUE;
    }

    private double distanceToLine(JSONArray line, double lng, double lat, double cosLat) throws JSONException {
        double px = lng * cosLat;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < line.length(); i++) {
            JSONArray a = line.getJSONArray(i);
            double ax = a.getDouble(0) * cosLat;
            double ay = a.getDouble(1);
            if (i + 1 < line.length()) {
                JSONArray b = line.getJSONArray(i + 1);
                best = Math.min(best, distanceToSegment(px, lat, ax, ay, b.getDouble(0) * cosLat, b.getDouble(1)));
            } else if (line.length() == 1) {
                best = Math.hypot(px - ax, lat - ay);
            }
        }
        return best;
    }

    private double distanceToSegment(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double lengthSquared = dx * dx + dy * dy;
        double t = lengthSquared == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / lengthSquared));
        return Math.hypot(px - (ax + t * dx), py - (ay + t * dy));
    }

    /**
     * Activity mode selection: fade the whole activity layer and draw only the activity pieces that belong
     * to the selected trips segment on top at full opacity, with the normal activity colours (no highlight
     * colour). If no piece can be matched, nothing is faded so the map never ends up all faded.
     */
    private void showSelectedActivityPieces(Style style, TrajectorySegment segment) {
        if (layerId == null || !style.styleLayerExists(layerId)) {
            return;
        }
        if (segment == null) {
            setLayerProperty(style, "line-opacity", 1.0);
            return;
        }
        JSONArray pieces = selectActivityPieces(segment);
        if (pieces.length() == 0) {
            setLayerProperty(style, "line-opacity", 1.0);
            return;
        }
        try {
            JSONObject collection = new JSONObject().put("type", "FeatureCollection").put("features", pieces);
            JSONObject sourceJson = new JSONObject().put("type", "geojson").put("data", collection.toString());
            style.addStyleSource(HIGHLIGHT_SOURCE, Objects.requireNonNull(Value.fromJson(sourceJson.toString()).getValue()));
            JSONObject layerJson = new JSONObject()
                    .put("id", "highlight_layer")
                    .put("type", "line")
                    .put("source", HIGHLIGHT_SOURCE)
                    .put("paint", new JSONObject().put("line-color", baseColorExpression).put("line-width", 6));
            style.addStyleLayer(Objects.requireNonNull(Value.fromJson(layerJson.toString()).getValue()),
                    new LayerPosition(null, null, null));
            setLayerProperty(style, "line-opacity", ACTIVITY_FADE_OPACITY);
        } catch (JSONException e) {
            LOGGER.error("Error showing selected activity pieces", e);
        }
    }

    /**
     * Picks the painted activity features that belong to a trips segment: by time overlap when the features
     * carry start_time/end_time, otherwise (or if that matches nothing) by lying on the segment's geometry.
     */
    private JSONArray selectActivityPieces(TrajectorySegment segment) {
        JSONArray byTime = new JSONArray();
        JSONArray byGeometry = new JSONArray();
        if (activityGeojsonPainted == null) {
            return byTime;
        }
        try {
            JSONArray features = new JSONObject(activityGeojsonPainted).optJSONArray("features");
            if (features == null) {
                return byTime;
            }
            double cosLat = 1.0;
            double[] first = firstVertex(segment.getGeom());
            if (first != null) {
                cosLat = Math.cos(Math.toRadians(first[1]));
            }
            for (int i = 0; i < features.length(); i++) {
                JSONObject feature = features.getJSONObject(i);
                JSONObject props = feature.optJSONObject("properties");
                if (props != null) {
                    long start = props.optLong("start_time", 0);
                    long end = props.optLong("end_time", 0);
                    if (start > 0 && end > start
                            && Math.min(end, segment.getEndTime()) > Math.max(start, segment.getStartTime())) {
                        byTime.put(feature);
                    }
                }
                if (liesOnGeometry(feature.optJSONObject("geometry"), segment.getGeom(), cosLat)) {
                    byGeometry.put(feature);
                }
            }
        } catch (JSONException e) {
            LOGGER.error("Could not match activity pieces to the selected segment", e);
        }
        return byTime.length() > 0 ? byTime : byGeometry;
    }

    /** True if at least two of a feature's first/middle/last vertices lie within MATCH_TOLERANCE of the geometry. */
    private boolean liesOnGeometry(JSONObject featureGeom, JSONObject segmentGeom, double cosLat) throws JSONException {
        List<double[]> vertices = flattenVertices(featureGeom);
        if (vertices.isEmpty() || segmentGeom == null) {
            return false;
        }
        int[] samples = {0, vertices.size() / 2, vertices.size() - 1};
        int near = 0;
        int counted = 0;
        int last = -1;
        for (int index : samples) {
            if (index == last) {
                continue;   // short features: do not count the same vertex twice
            }
            last = index;
            counted++;
            double[] v = vertices.get(index);
            if (distanceToGeometry(segmentGeom, v[0], v[1], cosLat) <= MATCH_TOLERANCE) {
                near++;
            }
        }
        return near >= Math.min(2, counted);
    }

    private List<double[]> flattenVertices(JSONObject geom) throws JSONException {
        List<double[]> out = new ArrayList<>();
        if (geom == null) {
            return out;
        }
        String type = geom.optString("type");
        JSONArray coordinates = geom.optJSONArray("coordinates");
        if (coordinates == null) {
            return out;
        }
        if ("LineString".equals(type)) {
            for (int i = 0; i < coordinates.length(); i++) {
                JSONArray c = coordinates.getJSONArray(i);
                out.add(new double[]{c.getDouble(0), c.getDouble(1)});
            }
        } else if ("MultiLineString".equals(type)) {
            for (int p = 0; p < coordinates.length(); p++) {
                JSONArray part = coordinates.getJSONArray(p);
                for (int i = 0; i < part.length(); i++) {
                    JSONArray c = part.getJSONArray(i);
                    out.add(new double[]{c.getDouble(0), c.getDouble(1)});
                }
            }
        } else if ("Point".equals(type)) {
            out.add(new double[]{coordinates.getDouble(0), coordinates.getDouble(1)});
        }
        return out;
    }

    private double[] firstVertex(JSONObject geom) {
        try {
            List<double[]> vertices = flattenVertices(geom);
            return vertices.isEmpty() ? null : vertices.get(0);
        } catch (JSONException e) {
            return null;
        }
    }

    /**
     * Adds the dominant activity from activity_proportions when the layer has no flat
     * activity_type property, then logs the values used for map colouring.
     */
    private String normalizeActivityTypes(String trajectory) {
        try {
            JSONObject geojson = new JSONObject(trajectory);
            JSONArray features = geojson.getJSONArray("features");
            Map<String, Integer> counts = new HashMap<>();
            Map<String, Integer> propertyKeyCounts = new HashMap<>();
            Map<String, Integer> proportionKeyCounts = new HashMap<>();
            Map<String, Integer> directActivityTypes = new HashMap<>();
            Map<String, Integer> proportionValueTypes = new HashMap<>();
            for (int i = 0; i < features.length(); i++) {
                JSONObject properties = features.getJSONObject(i).optJSONObject("properties");
                if (properties == null) {
                    counts.merge("<no properties>", 1, Integer::sum);
                    continue;
                }
                Iterator<String> propertyKeys = properties.keys();
                while (propertyKeys.hasNext()) {
                    propertyKeyCounts.merge(propertyKeys.next(), 1, Integer::sum);
                }
                Object rawActivityType = getValueIgnoreCase(properties, "activity_type");
                String type = rawActivityType == null || rawActivityType == JSONObject.NULL
                        ? ""
                        : canonicalActivityType(rawActivityType.toString());
                if (!type.isEmpty()) {
                    directActivityTypes.merge(type, 1, Integer::sum);
                }
                if (type.isEmpty() || type.equals("unknown") || type.equals("null")) {
                    Object rawProportions = getValueIgnoreCase(properties, "activity_proportions");
                    if (rawProportions != null && rawProportions != JSONObject.NULL) {
                        proportionValueTypes.merge(rawProportions.getClass().getSimpleName(), 1, Integer::sum);
                    }
                    JSONObject proportions = parseActivityProportions(rawProportions);
                    if (proportions != null) {
                        Iterator<String> proportionKeys = proportions.keys();
                        while (proportionKeys.hasNext()) {
                            proportionKeyCounts.merge(proportionKeys.next(), 1, Integer::sum);
                        }
                    }
                    type = getDominantActivityType(proportions);
                    if (type != null) {
                        properties.put("activity_type", type);
                    } else {
                        type = "<missing>";
                    }
                } else {
                    properties.put("activity_type", type);
                }
                counts.merge(type, 1, Integer::sum);
            }
            LOGGER.info("Activity colouring: activity_type values in data = " + counts);
            LOGGER.info("Activity GeoJSON schema: propertyKeys=" + propertyKeyCounts
                    + ", directActivityTypes=" + directActivityTypes
                    + ", proportionKeys=" + proportionKeyCounts
                    + ", proportionValueTypes=" + proportionValueTypes);
            return geojson.toString();
        } catch (JSONException e) {
            LOGGER.error("Could not normalize activity types in trajectory data", e);
            return trajectory;
        }
    }

    private Object getValueIgnoreCase(JSONObject object, String key) {
        Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String actualKey = keys.next();
            if (actualKey.equalsIgnoreCase(key)) {
                return object.opt(actualKey);
            }
        }
        return null;
    }

    private JSONObject parseActivityProportions(Object rawProportions) {
        if (rawProportions instanceof JSONObject) {
            return (JSONObject) rawProportions;
        }
        if (rawProportions instanceof String) {
            try {
                return new JSONObject((String) rawProportions);
            } catch (JSONException e) {
                LOGGER.warn("Could not parse activity_proportions JSON string", e);
            }
        }
        return null;
    }

    /**
     * Maps names the backend may send (Google-style IN_VEHICLE, ON_BICYCLE, ON_FOOT, ...) onto the labels
     * used for colouring: walking, still, vehicle, bike. Anything else is returned lower-cased and unchanged.
     */
    private String canonicalActivityType(String raw) {
        String t = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        switch (t) {
            case "in_vehicle":
            case "invehicle":
            case "driving":
            case "car":
                return "vehicle";
            case "on_bicycle":
            case "bicycle":
            case "cycling":
                return "bike";
            case "no_signal":
            case "signal_lost":
                return "lost_signal";
            case "on_foot":
            case "walk":
            case "running":
                return "walking";
            default:
                return t;
        }
    }

    private String getDominantActivityType(JSONObject proportions) {
        if (proportions == null) {
            return null;
        }
        // sum per canonical type, so e.g. WALKING + ON_FOOT count together
        Map<String, Double> totals = new HashMap<>();
        Iterator<String> activityTypes = proportions.keys();
        while (activityTypes.hasNext()) {
            String rawActivityType = activityTypes.next();
            String activityType = canonicalActivityType(rawActivityType);
            Object value = proportions.opt(rawActivityType);
            double proportion;
            if (value instanceof Number) {
                proportion = ((Number) value).doubleValue();
            } else if (value instanceof String) {
                try {
                    proportion = Double.parseDouble((String) value);
                } catch (NumberFormatException e) {
                    LOGGER.warn("Invalid proportion for activity type " + activityType + ": " + value, e);
                    continue;
                }
            } else {
                continue;
            }
            if (!Double.isNaN(proportion) && !Double.isInfinite(proportion)) {
                totals.merge(activityType, proportion, Double::sum);
            }
        }

        String dominantType = null;
        double largestProportion = 0;
        for (Map.Entry<String, Double> entry : totals.entrySet()) {
            if (activityColors.containsKey(entry.getKey()) && entry.getValue() > largestProportion) {
                largestProportion = entry.getValue();
                dominantType = entry.getKey();
            }
        }
        return dominantType;
    }

    /** Repaints the current day's trajectory in the selected colour mode. */
    private void paintCurrentTrajectory(Style style) {
        removeAllLayers(style);
        paintedActivity = false;
        if (currentTrajectory == null || currentTrajectory.getTrajectoryStr().isEmpty()) {
            return;
        }
        if (colorMode == ColorMode.ACTIVITY) {
            // The trips layer has no activity_type, so activity colouring uses its own data.
            LocalDate date = currentTrajectory.getDate();
            if (activityTrajectory != null && date.equals(activityTrajectory.getDate())
                    && !activityTrajectory.getGeojson().isEmpty()) {
                paintTrajectoryByActivity(style, activityTrajectory.getGeojson(), activityColors, "default");
                paintedActivity = true;
            } else {
                // not loaded yet (or no activity data): keep showing the trips colouring
                paintTrajectoryByUserId(style, currentTrajectory, tripColors, "default");
                if (activityTrajectory == null && !date.equals(activityFetchDate)) {
                    activityFetchDate = date;
                    trajectoryViewModel.getActivityTrajectory(date);
                }
            }
        } else {
            paintTrajectoryByUserId(style, currentTrajectory, tripColors, "default");
        }
        applyTrajectoryVisibility(style);
    }

    /** Maps the shared ViewModel's choice onto this class's colour mode. */
    private static ColorMode toColorMode(DisplayOptionsViewModel.TrajectoryView view) {
        return view == DisplayOptionsViewModel.TrajectoryView.ACTIVITY ? ColorMode.ACTIVITY : ColorMode.TRIP;
    }

    /** Updates the legend to match the colour mode. */
    private void updateModeUi() {
        boolean activity = colorMode == ColorMode.ACTIVITY;

        String[] labels = activity
                ? new String[]{"Walking", "Dwell", "Vehicle", "Bicycle", "Lost signal"}
                : new String[]{"Dwell", "Trip", "", "", ""};
        String[] colors = activity
                ? new String[]{activityColors.get("walking"), activityColors.get("still"),
                activityColors.get("vehicle"), activityColors.get("bike"), activityColors.get("lost_signal")}
                : new String[]{tripColors.get("0"), tripColors.get("default"), null, null, null};

        int[] rows = {R.id.legend_row_1, R.id.legend_row_2, R.id.legend_row_3, R.id.legend_row_4, R.id.legend_row_5};
        int[] swatches = {R.id.legend_swatch_1, R.id.legend_swatch_2, R.id.legend_swatch_3, R.id.legend_swatch_4, R.id.legend_swatch_5};
        int[] texts = {R.id.legend_text_1, R.id.legend_text_2, R.id.legend_text_3, R.id.legend_text_4, R.id.legend_text_5};
        for (int i = 0; i < rows.length; i++) {
            View row = legendRoot.findViewById(rows[i]);
            if (row == null) {
                continue;
            }
            if (colors[i] == null) {
                row.setVisibility(View.GONE);
                continue;
            }
            row.setVisibility(View.VISIBLE);
            legendRoot.findViewById(swatches[i]).setBackgroundTintList(
                    ColorStateList.valueOf(Color.parseColor(colors[i])));
            ((TextView) legendRoot.findViewById(texts[i])).setText(labels[i]);
        }

        View legendCard = legendRoot.findViewById(R.id.legend_card);
        if (legendCard != null) {
            legendCard.post(() -> positionLegendCard(legendCard));
        }
    }

    /**
     * Fades every segment except the selected one: other segments of the same session keep
     * their colour but fade; segments of other sessions turn grey and fade.
     * The selected segment is drawn on top. Passing null restores the normal look.
     */
    private void updateSessionGreyOut(Style style, TrajectorySegment clickedSegment) {
        if (style == null || layerId == null || baseColorExpression == null
                || !style.styleLayerExists(layerId)) {
            return;
        }
        try {
            Object colorValue = baseColorExpression;
            Object opacityValue = 1.0;
            Object sortKeyValue = 0;

            if (clickedSegment != null && clickedSegment.getSessionId() != null) {
                JSONArray sameSession = new JSONArray().put("==")
                        .put(new JSONArray().put("get").put("session_id"))
                        .put(clickedSegment.getSessionId());
                JSONArray selected = new JSONArray().put("all")
                        .put(sameSession)
                        .put(new JSONArray().put("==")
                                .put(new JSONArray().put("get").put("id"))
                                .put(clickedSegment.getId()));

                colorValue = new JSONArray().put("case").put(sameSession)
                        .put(baseColorExpression).put(GREYED_OUT_COLOR);
                opacityValue = new JSONArray().put("case")
                        .put(selected).put(1.0)
                        .put(sameSession).put(SAME_SESSION_OPACITY)
                        .put(OTHER_SESSION_OPACITY);
                sortKeyValue = new JSONArray().put("case")
                        .put(selected).put(2)
                        .put(sameSession).put(1)
                        .put(0);
            }

            setLayerProperty(style, "line-color", colorValue);
            setLayerProperty(style, "line-opacity", opacityValue);
            setLayerProperty(style, "line-sort-key", sortKeyValue);
        } catch (Exception e) {
            LOGGER.error("Error fading segments", e);
        }
    }

    private void setLayerProperty(Style style, String property, Object value) {
        Expected<String, None> result = style.setStyleLayerProperty(
                layerId, property,
                Objects.requireNonNull(Value.fromJson(String.valueOf(value)).getValue()));
        if (result.isError()) {
            LOGGER.error("Failed to set " + property + ": " + result.getError());
        }
    }

    private void removeHighlightLayer(Style style) {
        if (style == null) {
            return;
        }
        if (style.styleLayerExists("highlight_layer")) {
            style.removeStyleLayer("highlight_layer");
        }
        if (style.styleSourceExists(HIGHLIGHT_SOURCE)) {
            style.removeStyleSource(HIGHLIGHT_SOURCE);
        }
    }

    private void highlightTrajectorySegment(Style style, TrajectorySegment clickedSegment, String selectedColor) {
        removeHighlightLayer(style); // Ensure no duplicate highlights

        try {
            JSONObject paint = new JSONObject();
            paint.put("line-color", selectedColor);
            paint.put("line-width", 8);

            JSONArray filter = new JSONArray();
            filter.put("all");

            JSONArray idFilter = new JSONArray();
            idFilter.put("==");
            idFilter.put("id");
            idFilter.put(clickedSegment.getId());

            JSONArray sessionFilter = new JSONArray();
            sessionFilter.put("==");
            sessionFilter.put("trip");
            sessionFilter.put(clickedSegment.getSessionId());

            filter.put(idFilter);
            filter.put(sessionFilter);

            JSONObject layerJson = new JSONObject();
            layerJson.put("id", "highlight_layer");
            layerJson.put("type", "line");
            layerJson.put("source", "trajectory_default");
            layerJson.put("filter", filter);
            layerJson.put("paint", paint);

            style.addStyleLayer(
                    Objects.requireNonNull(Value.fromJson(layerJson.toString()).getValue()),
                    new LayerPosition(null, null, null)
            );
        } catch (JSONException e) {
            LOGGER.error("Error highlighting trajectory segment", e);
        }
    }

    /**
     * Paints the trajectory on the map, ensuring each segment gets a unique ID.
     */
    private void paintTrajectoryByActivity(Style style, String trajectory, Map<String, String> activityColors, String mode) {
        trajectory = normalizeActivityTypes(trajectory);
        activityGeojsonPainted = trajectory;
        JSONObject sourceJson = new JSONObject();
        try {
            sourceJson.put("type", "geojson");
            sourceJson.put("data", trajectory);
        } catch (JSONException e) {
            throw new RuntimeException(e);
        }

        Expected<String, None> success = style.addStyleSource(
                "trajectory_" + mode,
                Objects.requireNonNull(Value.fromJson(sourceJson.toString()).getValue())
        );
        LOGGER.debug("trajectory: source created " + (success.isError() ? success.getError() : "success"));

        JSONObject layerJson = new JSONObject();
        try {
            layerJson.put("id", "trajectory_layer_" + mode);
            layerJson.put("type", "line");
            layerJson.put("source", "trajectory_" + mode);
            layerJson.put("line-join", "bevel");

            this.layerId = "trajectory_layer_" + mode;

            JSONArray colorExpression = new JSONArray();
            colorExpression.put("match");
            colorExpression.put(new JSONArray().put("get").put("activity_type"));

            for (Map.Entry<String, String> entry : activityColors.entrySet()) {
                if (!entry.getKey().equals("default")) {
                    colorExpression.put(entry.getKey());
                    colorExpression.put(entry.getValue());
                }
            }

            colorExpression.put(activityColors.get("default"));
            baseColorExpression = colorExpression;

            JSONObject paint = new JSONObject();
            paint.put("line-color", colorExpression);
            paint.put("line-width", 6);
            layerJson.put("paint", paint);
        } catch (JSONException e) {
            throw new RuntimeException(e);
        }

        Expected<String, None> layerSuccess = style.addStyleLayer(
                Objects.requireNonNull(Value.fromJson(layerJson.toString()).getValue()),
                new LayerPosition(null, null, null)
        );
        LOGGER.debug("trajectory: layer created " + (layerSuccess.isError() ? layerSuccess.getError() : "success"));

        layerNames.add(mode);
    }

    /**
     * Paints the trajectory on the map, coloring segments by trip number:
     * trip == 0 gets one color, any other trip number gets the other.
     */
    private void paintTrajectoryByUserId(Style style, TrajectoryByDate trajectoryArr, Map<String, String> tripColors, String mode) {
        String trajectory = trajectoryArr.getTrajectoryStr();
        JSONObject sourceJson = new JSONObject();
        try {
            sourceJson.put("type", "geojson");
            sourceJson.put("data", trajectory);
        } catch (JSONException e) {
            throw new RuntimeException(e);
        }

        Expected<String, None> success = style.addStyleSource(
                "trajectory_" + mode,
                Objects.requireNonNull(Value.fromJson(sourceJson.toString()).getValue())
        );
        LOGGER.debug("trajectory: source created " + (success.isError() ? success.getError() : "success"));

        JSONObject layerJson = new JSONObject();
        try {
            layerJson.put("id", "trajectory_layer_" + mode);
            layerJson.put("type", "line");
            layerJson.put("source", "trajectory_" + mode);
            layerJson.put("line-join", "bevel");

            this.layerId = "trajectory_layer_" + mode;

            JSONArray colorExpression = new JSONArray();
            colorExpression.put("match");
            colorExpression.put(new JSONArray().put("get").put("trip"));

            for (Map.Entry<String, String> entry : tripColors.entrySet()) {
                if (!entry.getKey().equals("default")) {
                    // "trip" is numeric in the GeoJSON, so the match case must be a numeric literal, not a string
                    colorExpression.put(Integer.parseInt(entry.getKey()));
                    colorExpression.put(entry.getValue());
                }
            }

            colorExpression.put(tripColors.get("default"));
            baseColorExpression = colorExpression;

            JSONObject paint = new JSONObject();
            paint.put("line-color", colorExpression);
            paint.put("line-width", 6);
            layerJson.put("paint", paint);
        } catch (JSONException e) {
            throw new RuntimeException(e);
        }

        Expected<String, None> layerSuccess = style.addStyleLayer(
                Objects.requireNonNull(Value.fromJson(layerJson.toString()).getValue()),
                new LayerPosition(null, null, null)
        );
        LOGGER.debug("trajectory: layer created " + (layerSuccess.isError() ? layerSuccess.getError() : "success"));

        layerNames.add(mode);
    }

    private EdgeInsets buildVisibleMapPadding(MapView mapView) {
        float dp = mapView.getResources().getDisplayMetrics().density;
        int mapWidth = mapView.getWidth();
        int mapHeight = mapView.getHeight();

        double topPaddingPx = 110.0 * dp;
        double bottomPaddingPx = 240.0 * dp;
        double sidePaddingPx = 48.0 * dp;

        if (legendRoot != null) {
            View appBar = legendRoot.findViewById(R.id.app_bar_layout);
            if (appBar != null && appBar.getBottom() > 0) {
                topPaddingPx = Math.max(topPaddingPx, appBar.getBottom() + 12.0 * dp);
            }

            View tripDetailBubble = legendRoot.findViewById(R.id.trip_detail_bubble);
            if (tripDetailBubble != null
                    && tripDetailBubble.getVisibility() == View.VISIBLE
                    && tripDetailBubble.getHeight() > 0
                    && tripDetailBubble.getBottom() > 0) {
                topPaddingPx = Math.max(topPaddingPx, tripDetailBubble.getBottom() + 16.0 * dp);
            }

            View bottomSheet = legendRoot.findViewById(R.id.bottom_sheet_container);
            if (bottomSheet != null && mapHeight > 0 && bottomSheet.getTop() >= 0 && bottomSheet.getTop() < mapHeight) {
                double sheetOccupied = Math.min(mapHeight - bottomSheet.getTop(), mapHeight * 0.40);
                bottomPaddingPx = Math.max(120.0 * dp, sheetOccupied + 24.0 * dp);
            }

            View legendCard = legendRoot.findViewById(R.id.legend_card);
            if (legendCard != null
                    && legendCard.getVisibility() == View.VISIBLE
                    && legendCard.getAlpha() > 0.05f
                    && legendCard.getHeight() > 0
                    && mapHeight > 0
                    && legendCard.getTop() > 0) {
                double legendOccupied = mapHeight - legendCard.getTop();
                bottomPaddingPx = Math.max(bottomPaddingPx, Math.min(240.0 * dp, legendOccupied + 12.0 * dp));
            }

            View featureCard = legendRoot.findViewById(R.id.dataset_feature_card);
            if (featureCard != null
                    && featureCard.getVisibility() == View.VISIBLE
                    && featureCard.getHeight() > 0
                    && mapHeight > 0
                    && featureCard.getTop() > 0) {
                double cardOccupied = mapHeight - featureCard.getTop();
                bottomPaddingPx = Math.max(bottomPaddingPx, cardOccupied + 16.0 * dp);
            }
        }

        if (mapHeight > 0) {
            double minVisibleStripPx = 120.0 * dp;
            double maxCombinedVertical = Math.max(0.0, mapHeight - minVisibleStripPx);
            if (topPaddingPx + bottomPaddingPx > maxCombinedVertical && maxCombinedVertical > 0.0) {
                double overflow = (topPaddingPx + bottomPaddingPx) - maxCombinedVertical;
                double reducibleBottom = Math.max(0.0, bottomPaddingPx - 100.0 * dp);
                double cutBottom = Math.min(overflow, reducibleBottom);
                bottomPaddingPx -= cutBottom;
                overflow -= cutBottom;
                if (overflow > 0.0) {
                    topPaddingPx = Math.max(72.0 * dp, topPaddingPx - overflow);
                }
            }
        }

        if (mapWidth > 0 && sidePaddingPx * 2.0 >= mapWidth - 80.0 * dp) {
            sidePaddingPx = Math.max(16.0 * dp, (mapWidth - 80.0 * dp) / 2.0);
        }

        return new EdgeInsets(topPaddingPx, sidePaddingPx, bottomPaddingPx, sidePaddingPx);
    }

    private void resetCameraCentre(MapView mapView, JSONArray bbox) {
        if (bbox == null || bbox.length() < 4) {
            return;
        }
        try {
            double lng1 = bbox.getDouble(0);
            double lat1 = bbox.getDouble(1);
            double lng2 = bbox.getDouble(2);
            double lat2 = bbox.getDouble(3);

            double minLng = Math.min(lng1, lng2);
            double maxLng = Math.max(lng1, lng2);
            double minLat = Math.min(lat1, lat2);
            double maxLat = Math.max(lat1, lat2);

            Runnable applyCamera = () -> {
                EdgeInsets padding = buildVisibleMapPadding(mapView);
                if (Math.abs(maxLng - minLng) < 1e-5 && Math.abs(maxLat - minLat) < 1e-5) {
                    mapView.getMapboxMap().cameraAnimationsPlugin(plugin -> {
                        plugin.flyTo(new CameraOptions.Builder()
                                        .center(Point.fromLngLat(minLng, minLat))
                                        .padding(padding)
                                        .zoom(14.8)
                                        .build(),
                                new MapAnimationOptions.Builder().duration(1500).build(),
                                null);
                        return null;
                    });
                    return;
                }

                CoordinateBounds bounds = new CoordinateBounds(
                        Point.fromLngLat(minLng, minLat),
                        Point.fromLngLat(maxLng, maxLat),
                        false
                );

                CameraOptions fittedCamera = mapView.getMapboxMap().cameraForCoordinateBounds(
                        bounds,
                        padding,
                        0.0,   // bearing
                        0.0,   // pitch
                        15.2,  // maxZoom cap so short segments + 400m buffer stay readable on mobile
                        null
                );

                mapView.getMapboxMap().cameraAnimationsPlugin(plugin -> {
                    plugin.flyTo(
                            fittedCamera,
                            new MapAnimationOptions.Builder().duration(1500).build(),
                            null
                    );
                    return null;
                });
            };

            if (mapView.getWidth() > 0 && mapView.getHeight() > 0) {
                applyCamera.run();
            } else {
                mapView.post(applyCamera);
            }
        } catch (JSONException e) {
            LOGGER.info("Invalid trajectory bbox, skipping camera fit");
        }
    }

    private void resetCameraCentre(MapView mapView, TrajectoryByDate trajectoryByDate) {
        try {
            JSONObject jsonObject = new JSONObject(trajectoryByDate.getTrajectoryStr());
            JSONArray bbox = jsonObject.optJSONArray("bbox");
            if (bbox != null && bbox.length() >= 4) {
                resetCameraCentre(mapView, bbox);
                return;
            }
        } catch (JSONException ignored) {
        }

        // Fallback: compute union bbox from segment bboxes if root "bbox" is missing
        double minLng = Double.POSITIVE_INFINITY;
        double minLat = Double.POSITIVE_INFINITY;
        double maxLng = Double.NEGATIVE_INFINITY;
        double maxLat = Double.NEGATIVE_INFINITY;
        boolean found = false;

        for (TrajectorySegment seg : trajectoryByDate.getTrajectorySegments()) {
            JSONArray segBox = seg.getBbox();
            if (segBox == null || segBox.length() < 4) continue;
            try {
                double lng1 = segBox.getDouble(0);
                double lat1 = segBox.getDouble(1);
                double lng2 = segBox.getDouble(2);
                double lat2 = segBox.getDouble(3);
                minLng = Math.min(minLng, Math.min(lng1, lng2));
                maxLng = Math.max(maxLng, Math.max(lng1, lng2));
                minLat = Math.min(minLat, Math.min(lat1, lat2));
                maxLat = Math.max(maxLat, Math.max(lat1, lat2));
                found = true;
            } catch (JSONException ignored) {
            }
        }

        if (found) {
            JSONArray unionBox = new JSONArray();
            try {
                unionBox.put(minLng).put(minLat).put(maxLng).put(maxLat);
                resetCameraCentre(mapView, unionBox);
            } catch (JSONException ignored) {
            }
        } else {
            LOGGER.info("No trajectory retrieved, no need to reset camera");
        }
    }

    private Point getBBoxCenter(JSONArray bbox) {
        try {
            double lngAvg = (bbox.getDouble(0) + bbox.getDouble(2)) / 2;
            double latAvg = (bbox.getDouble(1) + bbox.getDouble(3)) / 2;
            return Point.fromLngLat(lngAvg, latAvg);
        } catch (JSONException e) {
            return null;
        }
    }

    private void removeAllLayers(Style style) {
        try {
            List<String> failureLayers = new ArrayList<>();
            List<String> failureSources = new ArrayList<>();

            removeHighlightLayer(style);

            for (String name : layerNames) {
                String layerName = "trajectory_layer_" + name;
                String sourceName = "trajectory_" + name;

                Expected<String, None> layerResult = style.removeStyleLayer(layerName);
                Expected<String, None> sourceResult = style.removeStyleSource(sourceName);

                if (layerResult.isError()) failureLayers.add(layerName);
                if (sourceResult.isError()) failureSources.add(sourceName);
                else LOGGER.debug("Removed layer and source: " + layerName + ", " + sourceName);
            }

            if (!failureLayers.isEmpty() || !failureSources.isEmpty()) {
                LOGGER.error("Failed to remove layers: " + String.join(", ", failureLayers));
                LOGGER.error("Failed to remove sources: " + String.join(", ", failureSources));
            }

            layerNames.clear();

        } catch (Exception e) {
            LOGGER.error("Exception while removing layers and sources", e);
        }
    }
}