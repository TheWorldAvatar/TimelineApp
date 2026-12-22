package uk.ac.cam.cares.jps.timeline.ui.manager;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.LinearLayoutCompat;
import androidx.core.widget.NestedScrollView;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.apache.log4j.Logger;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import uk.ac.cam.cares.jps.login.AccountException;
import uk.ac.cam.cares.jps.model.ExposureCalculationPreset;
import uk.ac.cam.cares.jps.model.ExposureDataset;
import uk.ac.cam.cares.jps.model.ExposureDisplaySlots;
import uk.ac.cam.cares.jps.sensor.source.state.SensorCollectionStateException;
import uk.ac.cam.cares.jps.timeline.model.bottomsheet.ActivitySummary;
import uk.ac.cam.cares.jps.timeline.model.bottomsheet.Session;
import uk.ac.cam.cares.jps.timeline.model.trajectory.TrajectorySegment;
import uk.ac.cam.cares.jps.timeline.ui.bottomsheet.BottomSheet;
import uk.ac.cam.cares.jps.timeline.ui.bottomsheet.ErrorBottomSheet;
import uk.ac.cam.cares.jps.timeline.ui.bottomsheet.NormalBottomSheet;
import uk.ac.cam.cares.jps.timeline.ui.datepicker.GreyOutDecorator;
import uk.ac.cam.cares.jps.timeline.viewmodel.ConnectionViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.ExposureBufferViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.ExposureFeatureInfoViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.NormalBottomSheetViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.TrajectoryViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.TripAgentViewModel;
import uk.ac.cam.cares.jps.timeline.viewmodel.UserPhoneViewModel;
import uk.ac.cam.cares.jps.timelinemap.R;
import uk.ac.cam.cares.jps.ui.impl.viewmodel.AppPreferenceViewModel;

/**
 * A UI manager that manages bottom sheets on screen and switches between them based on state.
 */
public class BottomSheetManager {
    private final TrajectoryViewModel trajectoryViewModel;
    private final ConnectionViewModel connectionViewModel;
    private final UserPhoneViewModel userPhoneViewModel;
    private final NormalBottomSheetViewModel normalBottomSheetViewModel;
    private final ExposureFeatureInfoViewModel exposureFeatureInfoViewModel;
    private final ExposureBufferViewModel exposureBufferViewModel;
    private final TripAgentViewModel tripAgentViewModel;
    private final AppPreferenceViewModel appPreferenceViewModel;

    private final Logger LOGGER = Logger.getLogger(BottomSheetManager.class);
    private final FragmentManager fragmentManager;
    private final BottomSheetBehavior<LinearLayoutCompat> bottomSheetBehavior;
    private final LinearLayoutCompat bottomSheetContainer;
    private final LifecycleOwner lifecycleOwner;
    private final Context context;

    private NormalBottomSheet normalBottomSheet;
    private ErrorBottomSheet errorBottomSheet;
    private final MaterialAlertDialogBuilder sessionExpiredDialog;
    private final GreyOutDecorator greyOutDecorator;

    // Floating map controls that fade as the sheet expands
    private final View legendCard;
    private final View recordingFab;

    // Trip detail bubble
    private final View tripDetailBubble;
    private final ImageView tripDetailModeIcon;
    private final TextView tripDetailEyebrowTv;
    private final TextView tripDetailIdTv;
    private final TextView tripDetailSegmentMetaTv;
    private final ImageButton tripDetailCollapseBt;
    private final View tripDetailBodyContainer;
    private final View tripDetailProgress;
    private final HorizontalScrollView tripDetailDatasetScroll;
    private final LinearLayout tripDetailDatasetChips;
    private final TextView tripDetailBufferStatusTv;
    private final TextView tripDetailDistanceTv;
    private final View tripDetailTableHeaderGroup;
    private final LinearLayout tripDetailBufferHeader;
    private final HorizontalScrollView tripDetailCalcHeaderScroll;
    private final LinearLayout tripDetailTableHeader;
    private final View tripDetailTableBody;
    private final LinearLayout tripDetailBufferColumn;
    private final View tripDetailBodyDivider;
    private final HorizontalScrollView tripDetailCalcRowsScroll;
    private final LinearLayout tripDetailTableRows;
    private final NestedScrollView tripDetailScroll;
    private final TextView tripDetailCalcScrollHint;
    private final View tripDetailFooter;
    private final ImageButton tripDetailPrevBt;
    private final ImageButton tripDetailNextBt;
    private final TextView tripDetailPageIndicatorTv;

    private final List<ResultPage> resultPages = new ArrayList<>();
    private int currentPageIndex = 0;
    private TrajectorySegment pendingSegment;
    /** True while a (re)fetch for pendingSegment is running; cached results may be on screen meanwhile. */
    private boolean refreshing;
    private boolean syncingHorizontalScroll = false;
    private boolean tripDetailCollapsed = false;
    private Double activeBufferMeters = null;
    private long lastHandledCompletionMs = 0L;

    private static final Pattern DISTANCE_KEY_PATTERN =
            Pattern.compile("^\\s*(\\d+(?:\\.\\d+)?)\\s*(km|m)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern STRICT_DISTANCE_KEY =
            Pattern.compile("^\\s*\\d+(?:\\.\\d+)?\\s*(?:km|m)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern UNIT_BRACKET_PATTERN =
            Pattern.compile("\\s*\\[(.*?)]\\s*$");
    private static final String EMPTY_CELL = "–";
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private static final class ResultPage {
        final String dataset;
        final List<String> calcNames;
        final List<String> calcUnits;
        final List<String> distances;
        final List<String[]> rows;
        final double[][] numericRows;

        ResultPage(String dataset, List<String> calcNames, List<String> calcUnits,
                   List<String> distances, List<String[]> rows, double[][] numericRows) {
            this.dataset = dataset;
            this.calcNames = calcNames;
            this.calcUnits = calcUnits;
            this.distances = distances;
            this.rows = rows;
            this.numericRows = numericRows;
        }
    }

    public BottomSheetManager(Fragment fragment, LinearLayoutCompat bottomSheetContainer) {
        trajectoryViewModel = new ViewModelProvider(fragment).get(TrajectoryViewModel.class);
        connectionViewModel = new ViewModelProvider(fragment).get(ConnectionViewModel.class);
        userPhoneViewModel = new ViewModelProvider(fragment).get(UserPhoneViewModel.class);
        normalBottomSheetViewModel = new ViewModelProvider(fragment).get(NormalBottomSheetViewModel.class);
        exposureFeatureInfoViewModel = new ViewModelProvider(fragment).get(ExposureFeatureInfoViewModel.class);
        exposureBufferViewModel = new ViewModelProvider(fragment.requireActivity()).get(ExposureBufferViewModel.class);
        tripAgentViewModel = new ViewModelProvider(fragment).get(TripAgentViewModel.class);
        appPreferenceViewModel = new ViewModelProvider(fragment.requireActivity()).get(AppPreferenceViewModel.class);

        if (appPreferenceViewModel.getAvailableDatasets().getValue() == null) {
            appPreferenceViewModel.loadAvailableDatasets();
        }

        lifecycleOwner = fragment.getViewLifecycleOwner();
        context = fragment.requireContext();

        fragmentManager = fragment.getParentFragmentManager();
        sessionExpiredDialog = userPhoneViewModel.getSessionExpiredDialog(fragment);
        this.bottomSheetContainer = bottomSheetContainer;
        this.bottomSheetBehavior = BottomSheetBehavior.from(bottomSheetContainer);
        greyOutDecorator = new GreyOutDecorator();

        View rootView = fragment.requireView();
        legendCard = rootView.findViewById(R.id.legend_card);
        recordingFab = rootView.findViewById(R.id.recording_fab);

        tripDetailBubble = rootView.findViewById(R.id.trip_detail_bubble);
        tripDetailModeIcon = rootView.findViewById(R.id.trip_detail_mode_icon);
        tripDetailEyebrowTv = rootView.findViewById(R.id.trip_detail_eyebrow_tv);
        tripDetailIdTv = rootView.findViewById(R.id.trip_detail_id_tv);
        tripDetailSegmentMetaTv = rootView.findViewById(R.id.trip_detail_segment_meta_tv);
        tripDetailCollapseBt = tripDetailBubble.findViewById(R.id.trip_detail_collapse_bt);
        tripDetailBodyContainer = tripDetailBubble.findViewById(R.id.trip_detail_body_container);
        tripDetailProgress = rootView.findViewById(R.id.trip_detail_progress);
        tripDetailDatasetScroll = rootView.findViewById(R.id.trip_detail_dataset_scroll);
        tripDetailDatasetChips = rootView.findViewById(R.id.trip_detail_dataset_chips);
        tripDetailBufferStatusTv = rootView.findViewById(R.id.trip_detail_buffer_status_tv);
        tripDetailDistanceTv = rootView.findViewById(R.id.trip_detail_distance_tv);
        tripDetailBubble.findViewById(R.id.trip_detail_close_bt)
                .setOnClickListener(v -> trajectoryViewModel.removeAllClicked());
        if (tripDetailCollapseBt != null) {
            tripDetailCollapseBt.setOnClickListener(v -> setTripDetailCollapsed(!tripDetailCollapsed, true));
        }
        tripDetailScroll = tripDetailBubble.findViewById(R.id.trip_detail_scroll);

        tripDetailTableHeaderGroup = tripDetailBubble.findViewById(R.id.trip_detail_table_header_group);
        tripDetailBufferHeader = tripDetailBubble.findViewById(R.id.trip_detail_buffer_header);
        tripDetailCalcHeaderScroll = tripDetailBubble.findViewById(R.id.trip_detail_calc_header_scroll);
        tripDetailTableHeader = tripDetailBubble.findViewById(R.id.trip_detail_table_header);
        tripDetailTableBody = tripDetailBubble.findViewById(R.id.trip_detail_table_body);
        tripDetailBufferColumn = tripDetailBubble.findViewById(R.id.trip_detail_buffer_column);
        tripDetailBodyDivider = tripDetailBubble.findViewById(R.id.trip_detail_body_divider);
        tripDetailCalcRowsScroll = tripDetailBubble.findViewById(R.id.trip_detail_calc_rows_scroll);
        tripDetailTableRows = tripDetailBubble.findViewById(R.id.trip_detail_table_rows);
        tripDetailCalcScrollHint = tripDetailBubble.findViewById(R.id.trip_detail_calc_scroll_hint);
        tripDetailFooter = tripDetailBubble.findViewById(R.id.trip_detail_footer);
        tripDetailPrevBt = tripDetailBubble.findViewById(R.id.trip_detail_prev_bt);
        tripDetailNextBt = tripDetailBubble.findViewById(R.id.trip_detail_next_bt);
        tripDetailPageIndicatorTv = tripDetailBubble.findViewById(R.id.trip_detail_page_indicator_tv);

        tripDetailPrevBt.setOnClickListener(v -> showPreviousPage());
        tripDetailNextBt.setOnClickListener(v -> showNextPage());

        setupSyncedHorizontalScroll();
        setupBottomSheetBehavior();
        initBottomSheet();
    }

    private void setTripDetailCollapsed(boolean collapsed, boolean animate) {
        tripDetailCollapsed = collapsed;
        if (tripDetailBodyContainer != null) {
            tripDetailBodyContainer.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        }
        if (tripDetailCollapseBt != null) {
            float targetRotation = collapsed ? 0f : 180f;
            if (animate) {
                tripDetailCollapseBt.animate()
                        .rotation(targetRotation)
                        .setDuration(150)
                        .start();
            } else {
                tripDetailCollapseBt.setRotation(targetRotation);
            }
        }
    }

    private void setupSyncedHorizontalScroll() {
        tripDetailCalcHeaderScroll.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            if (syncingHorizontalScroll) return;
            syncingHorizontalScroll = true;
            tripDetailCalcRowsScroll.scrollTo(scrollX, 0);
            syncingHorizontalScroll = false;
        });
        tripDetailCalcRowsScroll.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            if (syncingHorizontalScroll) return;
            syncingHorizontalScroll = true;
            tripDetailCalcHeaderScroll.scrollTo(scrollX, 0);
            syncingHorizontalScroll = false;
        });
    }

    private void setupBottomSheetBehavior() {
        bottomSheetBehavior.addBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
            @Override
            public void onStateChanged(@NonNull View bottomSheet, int newState) {
                if (newState == BottomSheetBehavior.STATE_EXPANDED) {
                    setFloatingControlsAlpha(0f);
                } else if (newState == BottomSheetBehavior.STATE_COLLAPSED
                        || newState == BottomSheetBehavior.STATE_HALF_EXPANDED) {
                    setFloatingControlsAlpha(1f);
                }
                updateSessionsBottomPadding();
            }

            @Override
            public void onSlide(@NonNull View bottomSheet, float slideOffset) {
                float halfRatio = bottomSheetBehavior.getHalfExpandedRatio();
                float fade = 1f - Math.max(0f, Math.min(1f, (slideOffset - halfRatio) / 0.25f));
                setFloatingControlsAlpha(fade);
                updateSessionsBottomPadding();
            }
        });
    }

    private void setFloatingControlsAlpha(float alpha) {
        if (exposureBufferViewModel.getTappedFeatureValue() != null) {
            return;
        }
        int visibility = alpha <= 0.02f ? View.INVISIBLE : View.VISIBLE;
        if (legendCard != null) {
            legendCard.setAlpha(alpha);
            legendCard.setVisibility(visibility);
        }
        if (recordingFab != null) {
            recordingFab.setAlpha(alpha);
            recordingFab.setVisibility(visibility);
        }
    }

    private void updateSessionsBottomPadding() {
        if (normalBottomSheet == null || normalBottomSheet.getBottomSheet() == null) return;
        RecyclerView sessionsRv = normalBottomSheet.getBottomSheet().findViewById(R.id.sessions_recycler_view);
        if (sessionsRv == null) return;
        int desiredBottom = Math.max(0, bottomSheetContainer.getTop()) + dp(24);
        if (sessionsRv.getPaddingBottom() != desiredBottom) {
            sessionsRv.setPadding(
                    sessionsRv.getPaddingLeft(),
                    sessionsRv.getPaddingTop(),
                    sessionsRv.getPaddingRight(),
                    desiredBottom
            );
        }
    }

    private void configureDragHandle(BottomSheet sheet) {
        View handle = sheet.getBottomSheet().findViewById(R.id.drag_handle);
        if (handle == null) return;
        handle.setOnClickListener(v -> {
            int state = bottomSheetBehavior.getState();
            if (state == BottomSheetBehavior.STATE_COLLAPSED) {
                bottomSheetBehavior.setState(BottomSheetBehavior.STATE_HALF_EXPANDED);
            } else if (state == BottomSheetBehavior.STATE_HALF_EXPANDED) {
                bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            } else {
                bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
            }
        });
    }

    private void initBottomSheet() {
        initNormalBottomSheet();
        initErrorBottomSheet();
        connectionViewModel.getHasConnection().observe(lifecycleOwner, hasConnection -> {
            if (hasConnection) {
                setBottomSheet(normalBottomSheet);
                trajectoryViewModel.getTrajectory(normalBottomSheetViewModel.selectedDate.getValue());
            } else {
                errorBottomSheet.setErrorType(ErrorBottomSheet.ErrorType.CONNECTION_ERROR);
                setAndExtendBottomSheet(errorBottomSheet);
            }
        });
        connectionViewModel.checkNetworkConnection();
    }

    private void initNormalBottomSheet() {
        normalBottomSheet = new NormalBottomSheet(context, trajectoryViewModel);
        configureDragHandle(normalBottomSheet);
        configureDateSelection();
        configureTrajectoryRetrieval();
        configureSummary();
        configureExposureFeatureInfo();
    }

    private void configureTrajectoryRetrieval() {
        trajectoryViewModel.isFetchingTrajectory.observe(lifecycleOwner, isFetching -> {
            normalBottomSheet.showFetchingAnimation(isFetching);
            bottomSheetContainer.post(this::updateSessionsBottomPadding);
        });
    }

    private void configureSummary() {
        trajectoryViewModel.trajectory.observe(lifecycleOwner, trajectoryByDate -> {
            List<ActivitySummary> activityItemSummaryList = trajectoryByDate.getActivitySummary();
            List<Session> uniqueSessions = trajectoryByDate.getSessions();
            if (trajectoryByDate.getDate().equals(normalBottomSheetViewModel.selectedDate.getValue())) {
                normalBottomSheet.updateSummaryView(activityItemSummaryList);
                normalBottomSheet.updateSessionsList(uniqueSessions, trajectoryViewModel.clickedSegment.getValue());
                bottomSheetContainer.post(this::updateSessionsBottomPadding);
            }
        });

        trajectoryViewModel.clickedSegment.observe(lifecycleOwner, clickedSegment -> {
            normalBottomSheet.highlightClickedSegment(clickedSegment);
            if (clickedSegment != null && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED) {
                bottomSheetBehavior.setState(BottomSheetBehavior.STATE_HALF_EXPANDED);
            }
            updateTripDetailBubble(clickedSegment);
        });
    }

    private void configureExposureFeatureInfo() {
        exposureFeatureInfoViewModel.timelineResults.observe(lifecycleOwner, result -> {
            if (result == null || pendingSegment == null) return;
            // A late reply for a segment the user has since left: ignore it (it is already in the cache for next time)
            if (result.lowerbound != pendingSegment.getStartTime() || result.upperbound != pendingSegment.getEndTime()) return;

            // Remember which dataset page is open so the refresh does not flip the user back to page 1
            String openDataset = resultPages.isEmpty() ? null : resultPages.get(currentPageIndex).dataset;

            refreshing = false;
            renderResult(result.json, pendingSegment);

            currentPageIndex = 0;
            if (openDataset != null) {
                for (int i = 0; i < resultPages.size(); i++) {
                    if (resultPages.get(i).dataset.equals(openDataset)) { currentPageIndex = i; break; }
                }
            }
            showCurrentPage();
        });

        exposureFeatureInfoViewModel.error.observe(lifecycleOwner, error -> {
            if (error != null) {
                refreshing = false;
                // Deliberately NOT clearing resultPages: if cached results are showing, keep them rather than
                // replacing good (if slightly old) numbers with "No exposure data" because a refresh failed.
                showCurrentPage();
            }
        });

        tripAgentViewModel.calculationCompleted.observe(lifecycleOwner, completion -> {
            if (completion == null || completion.completedAtMs <= lastHandledCompletionMs) {
                return;
            }
            lastHandledCompletionMs = completion.completedAtMs;
            if (!completion.exposureUpdated || pendingSegment == null) {
                return;
            }
            LocalDate selectedDate = normalBottomSheetViewModel.selectedDate.getValue();
            if (completion.date == null || completion.date.equals(selectedDate)) {
                refreshing = true;
                if (tripDetailProgress != null) {
                    tripDetailProgress.setVisibility(View.VISIBLE);
                }
                exposureFeatureInfoViewModel.invalidateTimelineResults(
                        pendingSegment.getStartTime(), pendingSegment.getEndTime());
                exposureFeatureInfoViewModel.getTimelineResults(
                        pendingSegment.getStartTime(), pendingSegment.getEndTime());
            }
        });

        exposureBufferViewModel.inspectionState.observe(lifecycleOwner, state -> updateBufferStatusBanner());
        exposureBufferViewModel.matchedFeatureCount.observe(lifecycleOwner, count -> updateBufferStatusBanner());
        appPreferenceViewModel.getAvailableDatasets().observe(lifecycleOwner, datasets -> {
            if (pendingSegment != null && !resultPages.isEmpty()) {
                syncBufferInspectionFromCurrentPage();
            }
        });
    }

    /**
     * Parses a /timeline reply and fills resultPages for the given segment.
     * @return true if the reply contained a group matching the segment
     */
    private boolean renderResult(String json, TrajectorySegment segment) {
        resultPages.clear();
        try {
            JSONObject group = findMatchingGroup(new JSONArray(json), segment);
            if (group != null) {
                String activityLabel = formatActivityLabel(segment);
                tripDetailIdTv.setText(activityLabel != null
                        ? activityLabel
                        : formatTripKey(group.getString("key")));
                buildResultPages(group.getJSONObject("results"));
                return true;
            }
            tripDetailIdTv.setText(fallbackSegmentTitle(segment));
        } catch (JSONException e) {
            LOGGER.error("Failed to parse exposure timeline results: " + e.getMessage(), e);
        }
        return false;
    }

    private void buildResultPages(JSONObject results) throws JSONException {
        Iterator<String> datasetKeys = results.keys();
        while (datasetKeys.hasNext()) {
            String dataset = datasetKeys.next();
            JSONObject calcs = results.optJSONObject(dataset);
            if (calcs == null) continue;
            resultPages.add(parseDataset(dataset, calcs));
        }
    }

    private static boolean isControlKey(String key) {
        return key.equals("collapse") || key.equals("display_order");
    }

    private static final class Leaf {
        final List<String> path;
        final String value;

        Leaf(List<String> path, String value) {
            this.path = path;
            this.value = value;
        }
    }

    private void collectLeaves(JSONObject node, List<String> path, List<Leaf> out) {
        Iterator<String> keys = node.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (isControlKey(key)) continue;
            Object child = node.opt(key);
            if (child == null || child == JSONObject.NULL || child instanceof JSONArray) continue;

            List<String> next = new ArrayList<>(path);
            next.add(key);
            if (child instanceof JSONObject) {
                collectLeaves((JSONObject) child, next, out);
            } else {
                out.add(new Leaf(next, String.valueOf(child)));
            }
        }
    }

    private ResultPage parseDataset(String dataset, JSONObject root) throws JSONException {
        List<Leaf> leaves = new ArrayList<>();
        collectLeaves(root, new ArrayList<>(), leaves);

        List<String[]> entries = new ArrayList<>();
        for (Leaf leaf : leaves) {
            int distanceIdx = -1;
            for (int i = 0; i < leaf.path.size(); i++) {
                String key = leaf.path.get(i);
                if (key.equals("-") || STRICT_DISTANCE_KEY.matcher(key).matches()) {
                    distanceIdx = i;
                    break;
                }
            }
            String column;
            String row;
            if (distanceIdx < 0) {
                column = String.join(" ", leaf.path);
                row = "-";
            } else {
                column = String.join(" ", leaf.path.subList(0, distanceIdx));
                row = leaf.path.get(distanceIdx);
            }
            if (column.isEmpty()) column = dataset;
            entries.add(new String[]{column, row, cleanValue(leaf.value), extractUnit(leaf.value)});
        }

        List<String> calcNames = new ArrayList<>();
        for (String[] e : entries) if (!calcNames.contains(e[0])) calcNames.add(e[0]);
        calcNames.sort(String.CASE_INSENSITIVE_ORDER);

        String[] detectedUnits = new String[calcNames.size()];
        Map<String, String[]> valuesByDistance = new HashMap<>();
        for (String[] e : entries) {
            String[] cells = valuesByDistance.get(e[1]);
            if (cells == null) {
                cells = new String[calcNames.size()];
                Arrays.fill(cells, EMPTY_CELL);
                valuesByDistance.put(e[1], cells);
            }
            int col = calcNames.indexOf(e[0]);
            if (cells[col].equals(EMPTY_CELL)) cells[col] = e[2];
            if (detectedUnits[col] == null && !e[3].isEmpty()) {
                detectedUnits[col] = e[3];
            }
        }

        List<String> calcUnits = new ArrayList<>(calcNames.size());
        for (String u : detectedUnits) {
            calcUnits.add(u != null ? u : "");
        }

        List<String> distances = new ArrayList<>(valuesByDistance.keySet());
        distances.sort(BottomSheetManager::compareDistanceKeys);
        List<String[]> rows = new ArrayList<>();
        double[][] numericRows = new double[distances.size()][calcNames.size()];
        for (int r = 0; r < distances.size(); r++) {
            String[] rowVals = valuesByDistance.get(distances.get(r));
            rows.add(rowVals);
            for (int c = 0; c < calcNames.size(); c++) {
                numericRows[r][c] = parseFlexibleDouble(rowVals[c]);
            }
        }
        return new ResultPage(dataset, calcNames, calcUnits, distances, rows, numericRows);
    }

    private void showCurrentPage() {
        boolean hasPages = !resultPages.isEmpty();
        boolean canSwitch = resultPages.size() > 1;

        if (tripDetailProgress != null) {
            tripDetailProgress.setVisibility(refreshing ? View.VISIBLE : View.GONE);
        }

        tripDetailPrevBt.setEnabled(canSwitch);
        tripDetailNextBt.setEnabled(canSwitch);
        tripDetailPrevBt.setAlpha(canSwitch ? 1.0f : 0.35f);
        tripDetailNextBt.setAlpha(canSwitch ? 1.0f : 0.35f);

        renderDatasetChips();

        tripDetailBufferHeader.removeAllViews();
        tripDetailTableHeader.removeAllViews();
        tripDetailBufferColumn.removeAllViews();
        tripDetailTableRows.removeAllViews();
        tripDetailScroll.scrollTo(0, 0);
        tripDetailCalcHeaderScroll.scrollTo(0, 0);
        tripDetailCalcRowsScroll.scrollTo(0, 0);

        if (!hasPages) {
            tripDetailTableHeaderGroup.setVisibility(View.GONE);
            tripDetailTableBody.setVisibility(View.GONE);
            tripDetailCalcScrollHint.setVisibility(View.GONE);
            if (tripDetailFooter != null) tripDetailFooter.setVisibility(View.GONE);
            if (tripDetailBufferStatusTv != null) tripDetailBufferStatusTv.setVisibility(View.GONE);
            tripDetailDistanceTv.setVisibility(View.VISIBLE);
            tripDetailDistanceTv.setText(refreshing
                    ? "Fetching exposure metrics for this segment…"
                    : "No calculated exposure data for this segment");
            tripDetailPageIndicatorTv.setText("");
            updateScrollHeightForRowCount(0);
            exposureBufferViewModel.setInspectionTarget(null, null, null);
            return;
        }

        ResultPage page = resultPages.get(currentPageIndex);
        activeBufferMeters = resolveActiveBufferForPage(page);

        tripDetailDistanceTv.setVisibility(View.GONE);
        tripDetailTableHeaderGroup.setVisibility(View.VISIBLE);
        tripDetailTableBody.setVisibility(View.VISIBLE);
        if (tripDetailFooter != null) {
            tripDetailFooter.setVisibility(canSwitch ? View.VISIBLE : View.GONE);
        }

        updateScrollHeightForRowCount(page.distances.size());

        int onSurface = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorOnSurface, 0xFF191C1D);
        int onSurfaceVariant = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);
        int surfaceVariant = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorSurfaceVariant, 0xFFDBE4E7);
        int primary = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorPrimary, 0xFF00687C);
        int primaryContainer = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorPrimaryContainer, 0xFFB0ECFF);
        int onPrimaryContainer = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF001F27);

        int colCount = page.calcNames.size();
        int viewportWidth = tripDetailCalcRowsScroll.getWidth();
        if (viewportWidth <= 0) {
            int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
            // Outer margins (24dp) + bubble padding (28dp) + pinned Buffer (82dp) + divider (1dp) + borders (3dp)
            viewportWidth = Math.max(dp(180), screenWidth - dp(138));
        }
        int minColWidth = dp(96);
        int colWidth = (colCount > 0 && colCount * minColWidth <= viewportWidth)
                ? viewportWidth / colCount
                : minColWidth;
        boolean overflowsHorizontally = colCount * colWidth > viewportWidth;

        tripDetailBufferHeader.addView(makeBufferHeaderCell(onSurfaceVariant));
        for (int c = 0; c < colCount; c++) {
            tripDetailTableHeader.addView(makeCalcHeaderCell(
                    page.calcNames.get(c), page.calcUnits.get(c), colWidth, onSurfaceVariant));
        }

        double[] colMin = new double[colCount];
        double[] colMax = new double[colCount];
        boolean[] hasColRange = new boolean[colCount];
        for (int c = 0; c < colCount; c++) {
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            int valid = 0;
            for (int r = 0; r < page.distances.size(); r++) {
                double v = page.numericRows[r][c];
                if (!Double.isNaN(v)) {
                    min = Math.min(min, v);
                    max = Math.max(max, v);
                    valid++;
                }
            }
            colMin[c] = min;
            colMax[c] = max;
            hasColRange[c] = valid > 1 && max > min && max > 0;
        }

        int zebraColor = Color.argb(65, Color.red(surfaceVariant),
                Color.green(surfaceVariant), Color.blue(surfaceVariant));
        int rowHeight = dp(44);
        int rowCount = page.distances.size();

        if (tripDetailBodyDivider != null) {
            ViewGroup.LayoutParams divLp = tripDetailBodyDivider.getLayoutParams();
            divLp.height = rowCount * rowHeight;
            tripDetailBodyDivider.setLayoutParams(divLp);
        }

        for (int r = 0; r < rowCount; r++) {
            boolean isOddRow = (r % 2 == 1);
            String rawDistanceKey = page.distances.get(r);
            String bufferLabel = formatBufferLabel(rawDistanceKey);
            Double rowBufferMeters = parseNumericBufferMeters(rawDistanceKey);
            boolean isSelected = rowBufferMeters != null && activeBufferMeters != null
                    && Math.abs(rowBufferMeters - activeBufferMeters) < 1e-3;

            tripDetailBufferColumn.addView(makeBufferRowCell(
                    bufferLabel,
                    rowBufferMeters,
                    isSelected,
                    rowHeight,
                    isOddRow ? zebraColor : Color.TRANSPARENT,
                    primary,
                    primaryContainer,
                    onPrimaryContainer,
                    onSurface,
                    onSurfaceVariant,
                    surfaceVariant));

            LinearLayout row = new LinearLayout(context);
            row.setLayoutParams(new LinearLayout.LayoutParams(
                    colCount * colWidth, rowHeight));
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            if (isOddRow) {
                row.setBackgroundColor(zebraColor);
            }

            String[] rowVals = page.rows.get(r);
            for (int c = 0; c < colCount; c++) {
                double num = page.numericRows[r][c];
                float barRatio = -1f;
                if (hasColRange[c] && !Double.isNaN(num)) {
                    double span = colMin[c] < 0 ? (colMax[c] - colMin[c]) : colMax[c];
                    double base = colMin[c] < 0 ? colMin[c] : 0.0;
                    if (span > 1e-9) {
                        barRatio = (float) Math.max(0.08, Math.min(1.0, (num - base) / span));
                    }
                }
                row.addView(makeValueCell(
                        rowVals[c], colWidth, barRatio, primary, onSurface, onSurfaceVariant, surfaceVariant));
            }
            tripDetailTableRows.addView(row);
        }

        if (overflowsHorizontally) {
            tripDetailCalcScrollHint.setVisibility(View.VISIBLE);
            tripDetailCalcScrollHint.setText(String.format(Locale.getDefault(),
                    "← Swipe table across %d calculation types →", colCount));
        } else {
            tripDetailCalcScrollHint.setVisibility(View.GONE);
        }

        tripDetailPageIndicatorTv.setText(String.format(Locale.getDefault(),
                "%d / %d datasets · Tap chip or arrows",
                currentPageIndex + 1, resultPages.size()));

        syncBufferInspectionFromCurrentPage();
    }

    private Double parseNumericBufferMeters(String distanceKey) {
        if (distanceKey == null || !STRICT_DISTANCE_KEY.matcher(distanceKey).matches()) {
            return null;
        }
        double meters = distanceInMetres(distanceKey);
        return (meters > 0 && meters < Double.MAX_VALUE) ? meters : null;
    }

    private Double resolveActiveBufferForPage(ResultPage page) {
        if (page == null || page.distances.isEmpty()) {
            return null;
        }
        Double lastNumeric = null;
        for (String distKey : page.distances) {
            Double meters = parseNumericBufferMeters(distKey);
            if (meters == null) continue;
            if (activeBufferMeters != null && Math.abs(meters - activeBufferMeters) < 1e-3) {
                return meters;
            }
            lastNumeric = meters;
        }
        return lastNumeric;
    }

    private void syncBufferInspectionFromCurrentPage() {
        if (resultPages.isEmpty() || pendingSegment == null) {
            exposureBufferViewModel.setInspectionTarget(null, null, null);
            return;
        }
        ResultPage page = resultPages.get(Math.min(currentPageIndex, resultPages.size() - 1));
        String datasetId = resolveDatasetId(page.dataset);
        exposureBufferViewModel.setInspectionTarget(page.dataset, datasetId, activeBufferMeters);
    }

    private String resolveDatasetId(String datasetKey) {
        if (datasetKey == null) return null;
        String norm = normalizeDatasetKey(datasetKey);
        for (ExposureCalculationPreset preset : ExposureCalculationPreset.getAllPresets()) {
            if (normalizeDatasetKey(preset.getDisplayName()).equals(norm)
                    || normalizeDatasetKey(preset.getId()).equals(norm)
                    || preset.getTableName().equals(norm)) {
                return preset.getTableName();
            }
        }
        List<ExposureDataset> datasets = appPreferenceViewModel.getAvailableDatasets().getValue();
        if (datasets != null) {
            for (ExposureDataset dataset : datasets) {
                if (normalizeDatasetKey(dataset.getLabel()).equals(norm)
                        || normalizeDatasetKey(dataset.getDerivedTableName()).equals(norm)) {
                    return dataset.getDerivedTableName();
                }
            }
        }
        return norm;
    }

    private static String normalizeDatasetKey(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }

    private boolean isRasterDataset(String datasetKey, String datasetId) {
        if (ExposureDisplaySlots.isRaster(datasetId) || ExposureDisplaySlots.isRaster(datasetKey)) {
            return true;
        }
        String normId = normalizeDatasetKey(datasetId);
        String normKey = normalizeDatasetKey(datasetKey);
        return normId.endsWith("_raster")
                || normKey.endsWith("_raster")
                || "ndvi".equals(normId)
                || "ndvi".equals(normKey);
    }

    private void updateBufferStatusBanner() {
        if (tripDetailBufferStatusTv == null) {
            return;
        }
        ExposureBufferViewModel.InspectionState state = exposureBufferViewModel.getInspectionStateValue();
        if (pendingSegment == null || state == null || state.bufferMeters == null || state.bufferMeters <= 0) {
            tripDetailBufferStatusTv.setVisibility(View.GONE);
            return;
        }

        String bufferText = formatMetersForBanner(state.bufferMeters);
        if (isRasterDataset(state.datasetKey, state.datasetId)) {
            tripDetailBufferStatusTv.setText(String.format(Locale.getDefault(),
                    "Showing %s buffer on map · Raster layer", bufferText));
        } else {
            Integer count = exposureBufferViewModel.matchedFeatureCount.getValue();
            if (count == null) {
                tripDetailBufferStatusTv.setText(String.format(Locale.getDefault(),
                        "%s buffer on map · Loading dataset features…", bufferText));
            } else if (count == 0) {
                tripDetailBufferStatusTv.setText(String.format(Locale.getDefault(),
                        "%s buffer on map · 0 features inside", bufferText));
            } else {
                String featureWord = (count == 1) ? "feature inside" : "features inside";
                tripDetailBufferStatusTv.setText(String.format(Locale.getDefault(),
                        "%s buffer on map · %d %s · Tap markers", bufferText, count, featureWord));
            }
        }
        tripDetailBufferStatusTv.setVisibility(View.VISIBLE);
    }

    private static String formatMetersForBanner(double meters) {
        if (meters >= 1000.0) {
            double km = meters / 1000.0;
            if (Math.abs(km - Math.rint(km)) < 1e-6) {
                return Math.round(km) + " km";
            }
            return String.format(Locale.getDefault(), "%.1f km", km);
        }
        return Math.round(meters) + " m";
    }

    private void renderDatasetChips() {
        if (tripDetailDatasetChips == null || tripDetailDatasetScroll == null) return;
        tripDetailDatasetChips.removeAllViews();
        if (resultPages.isEmpty()) {
            tripDetailDatasetScroll.setVisibility(View.GONE);
            return;
        }
        tripDetailDatasetScroll.setVisibility(View.VISIBLE);

        int primaryContainer = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorPrimaryContainer, 0xFFB0ECFF);
        int onPrimaryContainer = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF001F27);
        int surfaceVariant = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorSurfaceVariant, 0xFFDBE4E7);
        int onSurfaceVariant = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);
        int primary = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorPrimary, 0xFF00687C);
        int outlineVariant = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorOutlineVariant, 0xFFBFC8CB);

        for (int i = 0; i < resultPages.size(); i++) {
            final int index = i;
            boolean selected = (i == currentPageIndex);
            TextView chip = new TextView(context);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            if (i > 0) lp.setMarginStart(dp(6));
            chip.setLayoutParams(lp);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(10), 0, dp(10), 0);
            chip.setText(resultPages.get(i).dataset);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            chip.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
            chip.setTextColor(selected ? onPrimaryContainer : onSurfaceVariant);
            chip.setMaxLines(1);
            chip.setEllipsize(TextUtils.TruncateAt.END);

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(9));
            bg.setColor(selected ? primaryContainer : surfaceVariant);
            bg.setStroke(dp(1), selected ? primary : outlineVariant);
            chip.setBackground(bg);

            chip.setOnClickListener(v -> {
                if (currentPageIndex != index) {
                    currentPageIndex = index;
                    showCurrentPage();
                }
            });
            tripDetailDatasetChips.addView(chip);
        }

        tripDetailDatasetScroll.post(() -> {
            View selectedChip = tripDetailDatasetChips.getChildAt(currentPageIndex);
            if (selectedChip != null) {
                int targetX = Math.max(0, selectedChip.getLeft() - dp(24));
                tripDetailDatasetScroll.smoothScrollTo(targetX, 0);
            }
        });
    }

    private void updateScrollHeightForRowCount(int rowCount) {
        if (tripDetailScroll == null) return;
        ViewGroup.LayoutParams lp = tripDetailScroll.getLayoutParams();
        int desired = rowCount > 3 ? dp(148) : ViewGroup.LayoutParams.WRAP_CONTENT;
        if (lp.height != desired) {
            lp.height = desired;
            tripDetailScroll.setLayoutParams(lp);
        }
    }

    private View makeBufferHeaderCell(int mutedColor) {
        TextView titleTv = new TextView(context);
        titleTv.setLayoutParams(new LinearLayout.LayoutParams(
                MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        titleTv.setText("Buffer");
        titleTv.setTextColor(mutedColor);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        titleTv.setTypeface(null, Typeface.BOLD);
        titleTv.setGravity(Gravity.START);
        titleTv.setMaxLines(1);
        return titleTv;
    }

    private View makeCalcHeaderCell(String title, String unit, int colWidth, int mutedColor) {
        LinearLayout box = new LinearLayout(context);
        box.setLayoutParams(new LinearLayout.LayoutParams(
                colWidth, LinearLayout.LayoutParams.WRAP_CONTENT));
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.END);
        box.setPadding(dp(8), 0, dp(10), 0);

        TextView titleTv = new TextView(context);
        titleTv.setText(title);
        titleTv.setTextColor(mutedColor);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        titleTv.setTypeface(null, Typeface.BOLD);
        titleTv.setGravity(Gravity.END);
        titleTv.setMaxLines(2);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(titleTv);

        if (unit != null && !unit.isEmpty()) {
            TextView unitTv = new TextView(context);
            unitTv.setText("(" + unit + ")");
            unitTv.setTextColor(mutedColor);
            unitTv.setAlpha(0.8f);
            unitTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            unitTv.setGravity(Gravity.END);
            unitTv.setMaxLines(1);
            box.addView(unitTv);
        }
        return box;
    }

    private View makeBufferRowCell(
            String label,
            Double bufferMeters,
            boolean isSelected,
            int rowHeight,
            int rowBgColor,
            int primary,
            int primaryContainer,
            int onPrimaryContainer,
            int onSurface,
            int onSurfaceVariant,
            int surfaceVariant) {
        LinearLayout wrap = new LinearLayout(context);
        wrap.setLayoutParams(new LinearLayout.LayoutParams(MATCH_PARENT, rowHeight));
        wrap.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        wrap.setPadding(dp(10), 0, dp(6), 0);
        if (rowBgColor != Color.TRANSPARENT) {
            wrap.setBackgroundColor(rowBgColor);
        }

        TextView tag = new TextView(context);
        tag.setText(label);
        tag.setFontFeatureSettings("tnum");
        tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tag.setTypeface(null, Typeface.BOLD);
        tag.setPadding(dp(7), dp(3), dp(7), dp(3));
        tag.setMaxLines(1);
        tag.setTag(bufferMeters);

        styleBufferRowTag(
                tag,
                "Point".equals(label),
                isSelected,
                primary,
                primaryContainer,
                onPrimaryContainer,
                onSurface,
                onSurfaceVariant,
                surfaceVariant);

        if (bufferMeters != null) {
            wrap.setClickable(true);
            wrap.setFocusable(true);
            wrap.setOnClickListener(v -> {
                activeBufferMeters = bufferMeters;
                refreshBufferRowTags();
                exposureBufferViewModel.setActiveBufferMeters(bufferMeters);
            });
        }

        wrap.addView(tag);
        return wrap;
    }

    private void refreshBufferRowTags() {
        if (tripDetailBufferColumn == null) {
            return;
        }
        int onSurface = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorOnSurface, 0xFF191C1D);
        int onSurfaceVariant = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);
        int surfaceVariant = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorSurfaceVariant, 0xFFDBE4E7);
        int primary = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorPrimary, 0xFF00687C);
        int primaryContainer = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorPrimaryContainer, 0xFFB0ECFF);
        int onPrimaryContainer = MaterialColors.getColor(
                tripDetailBubble, com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF001F27);

        for (int i = 0; i < tripDetailBufferColumn.getChildCount(); i++) {
            View child = tripDetailBufferColumn.getChildAt(i);
            if (!(child instanceof LinearLayout)) continue;
            LinearLayout wrap = (LinearLayout) child;
            if (wrap.getChildCount() == 0 || !(wrap.getChildAt(0) instanceof TextView)) continue;
            TextView tag = (TextView) wrap.getChildAt(0);
            Object tagObj = tag.getTag();
            Double meters = tagObj instanceof Double ? (Double) tagObj : null;
            boolean isPoint = "Point".equals(tag.getText().toString());
            boolean selected = meters != null && activeBufferMeters != null
                    && Math.abs(meters - activeBufferMeters) < 1e-3;
            styleBufferRowTag(
                    tag,
                    isPoint,
                    selected,
                    primary,
                    primaryContainer,
                    onPrimaryContainer,
                    onSurface,
                    onSurfaceVariant,
                    surfaceVariant);
        }
    }

    private void styleBufferRowTag(
            TextView tag,
            boolean isPoint,
            boolean isSelected,
            int primary,
            int primaryContainer,
            int onPrimaryContainer,
            int onSurface,
            int onSurfaceVariant,
            int surfaceVariant) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(6));
        if (isSelected) {
            bg.setColor(primaryContainer);
            bg.setStroke(dp(1), primary);
            tag.setTextColor(onPrimaryContainer);
        } else {
            bg.setColor(Color.argb(120, Color.red(surfaceVariant),
                    Color.green(surfaceVariant), Color.blue(surfaceVariant)));
            tag.setTextColor(isPoint ? onSurfaceVariant : onSurface);
        }
        tag.setBackground(bg);
    }

    private View makeValueCell(
            String text,
            int colWidth,
            float barRatio,
            int primary,
            int onSurface,
            int mutedColor,
            int surfaceVariant) {
        LinearLayout col = new LinearLayout(context);
        col.setLayoutParams(new LinearLayout.LayoutParams(
                colWidth, LinearLayout.LayoutParams.WRAP_CONTENT));
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.END);
        col.setPadding(dp(8), 0, dp(10), 0);

        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setFontFeatureSettings("tnum");
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(null, EMPTY_CELL.equals(text) ? Typeface.NORMAL : Typeface.BOLD);
        tv.setTextColor(EMPTY_CELL.equals(text) ? mutedColor : onSurface);
        tv.setGravity(Gravity.END);
        tv.setMaxLines(1);
        col.addView(tv);

        if (barRatio >= 0f) {
            FrameLayout track = new FrameLayout(context);
            LinearLayout.LayoutParams trkLp = new LinearLayout.LayoutParams(dp(52), dp(3));
            trkLp.topMargin = dp(3);
            trkLp.gravity = Gravity.END;
            track.setLayoutParams(trkLp);
            GradientDrawable trkBg = new GradientDrawable();
            trkBg.setCornerRadius(dp(2));
            trkBg.setColor(surfaceVariant);
            track.setBackground(trkBg);

            View fill = new View(context);
            fill.setLayoutParams(new FrameLayout.LayoutParams(
                    Math.max(dp(4), Math.round(dp(52) * barRatio)),
                    ViewGroup.LayoutParams.MATCH_PARENT));
            GradientDrawable fillBg = new GradientDrawable();
            fillBg.setCornerRadius(dp(2));
            fillBg.setColor(primary);
            fill.setBackground(fillBg);
            track.addView(fill);
            col.addView(track);
        }
        return col;
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private boolean isSameSegmentWindow(TrajectorySegment a, TrajectorySegment b) {
        if (a == null || b == null) return false;
        return a.getId() == b.getId()
                && Objects.equals(a.getSessionId(), b.getSessionId())
                && a.getStartTime() == b.getStartTime()
                && a.getEndTime() == b.getEndTime();
    }

    private void updateTripDetailBubble(TrajectorySegment clickedSegment) {
        if (clickedSegment != null) {
            if (isSameSegmentWindow(pendingSegment, clickedSegment)) {
                pendingSegment = clickedSegment;
                if (tripDetailEyebrowTv != null) {
                    String range = formatTimeRange(clickedSegment.getStartTime(), clickedSegment.getEndTime());
                    String base = context.getString(R.string.exposure_summary_eyebrow);
                    tripDetailEyebrowTv.setText(range.isEmpty() ? base : base + " · " + range);
                }
                if (resultPages.isEmpty()) {
                    tripDetailIdTv.setText(fallbackSegmentTitle(clickedSegment));
                }
                updateSegmentHeader(clickedSegment);
                tripDetailBubble.setVisibility(View.VISIBLE);
                if (!refreshing) {
                    refreshing = true;
                    if (tripDetailProgress != null) tripDetailProgress.setVisibility(View.VISIBLE);
                    exposureFeatureInfoViewModel.getTimelineResults(
                            clickedSegment.getStartTime(), clickedSegment.getEndTime());
                }
                return;
            }

            setTripDetailCollapsed(false, false);
            activeBufferMeters = null;
            if (tripDetailEyebrowTv != null) {
                String range = formatTimeRange(clickedSegment.getStartTime(), clickedSegment.getEndTime());
                String base = context.getString(R.string.exposure_summary_eyebrow);
                tripDetailEyebrowTv.setText(range.isEmpty() ? base : base + " · " + range);
            }
            tripDetailIdTv.setText(fallbackSegmentTitle(clickedSegment));
            updateSegmentHeader(clickedSegment);
            if (tripDetailProgress != null) tripDetailProgress.setVisibility(View.VISIBLE);
            if (tripDetailDatasetScroll != null) tripDetailDatasetScroll.setVisibility(View.GONE);
            if (tripDetailBufferStatusTv != null) tripDetailBufferStatusTv.setVisibility(View.GONE);
            if (tripDetailFooter != null) tripDetailFooter.setVisibility(View.GONE);
            tripDetailTableHeaderGroup.setVisibility(View.GONE);
            tripDetailTableBody.setVisibility(View.GONE);
            tripDetailCalcScrollHint.setVisibility(View.GONE);
            tripDetailBufferHeader.removeAllViews();
            tripDetailTableHeader.removeAllViews();
            tripDetailBufferColumn.removeAllViews();
            tripDetailTableRows.removeAllViews();
            tripDetailDistanceTv.setVisibility(View.VISIBLE);
            tripDetailDistanceTv.setText("Fetching exposure metrics for this segment…");
            tripDetailPageIndicatorTv.setText("");
            tripDetailPrevBt.setEnabled(false);
            tripDetailNextBt.setEnabled(false);
            tripDetailPrevBt.setAlpha(0.35f);
            tripDetailNextBt.setAlpha(0.35f);
            updateScrollHeightForRowCount(0);
            tripDetailBubble.setVisibility(View.VISIBLE);

            pendingSegment = clickedSegment;
            refreshing = true;
            resultPages.clear();
            currentPageIndex = 0;

            // Show the last results we got for this segment straight away (if any), then refresh in the background
            String cached = exposureFeatureInfoViewModel.getCachedTimelineResults(
                    clickedSegment.getStartTime(), clickedSegment.getEndTime());
            if (cached != null && renderResult(cached, clickedSegment)) {
                showCurrentPage();
            } else {
                exposureBufferViewModel.setInspectionTarget(null, null, null);
            }
            exposureFeatureInfoViewModel.getTimelineResults(clickedSegment.getStartTime(), clickedSegment.getEndTime());
        } else {
            pendingSegment = null;
            refreshing = false;
            activeBufferMeters = null;
            exposureFeatureInfoViewModel.cancelPendingRequests();
            exposureBufferViewModel.clearInspection();
            if (tripDetailProgress != null) tripDetailProgress.setVisibility(View.GONE);
            if (tripDetailBufferStatusTv != null) tripDetailBufferStatusTv.setVisibility(View.GONE);
            tripDetailBubble.setVisibility(View.GONE);
        }
    }

    private void updateSegmentHeader(TrajectorySegment segment) {
        String type = segment.getActivityType() != null
                ? segment.getActivityType().trim().toLowerCase(Locale.ROOT)
                : "";
        int color;
        int iconRes;
        switch (type) {
            case "walking":
                color = Color.parseColor("#16A34A");
                iconRes = R.drawable.baseline_directions_walk_24;
                break;
            case "vehicle":
                color = Color.parseColor("#2563EB");
                iconRes = R.drawable.baseline_directions_car_24;
                break;
            case "bike":
                color = Color.parseColor("#D97706");
                iconRes = R.drawable.baseline_directions_bike_24;
                break;
            case "still":
                color = Color.parseColor("#D9483B");
                iconRes = R.drawable.baseline_man_24;
                break;
            default:
                color = Color.parseColor("#64748B");
                iconRes = R.drawable.ic_trending_up_24;
                break;
        }
        if (tripDetailModeIcon != null) {
            tripDetailModeIcon.setImageResource(iconRes);
            tripDetailModeIcon.setColorFilter(color);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(11));
            bg.setColor(Color.argb(34, Color.red(color), Color.green(color), Color.blue(color)));
            tripDetailModeIcon.setBackground(bg);
        }
        if (tripDetailSegmentMetaTv != null) {
            long minutes = Math.max(1, Math.round((segment.getEndTime() - segment.getStartTime()) / 60000.0));
            String durStr = minutes >= 60
                    ? (minutes / 60) + " hr " + (minutes % 60) + " min"
                    : minutes + " min";
            if ("still".equals(type) || segment.getTrip() == 0) {
                tripDetailSegmentMetaTv.setText(durStr + " · Stationary stay");
            } else {
                int meters = Math.max(0, segment.getDistanceTraveled());
                String distStr = meters >= 1000
                        ? String.format(Locale.getDefault(), "%.1f km", meters / 1000.0)
                        : meters + " m";
                tripDetailSegmentMetaTv.setText(durStr + " · " + distStr);
            }
        }
    }

    private String fallbackSegmentTitle(TrajectorySegment segment) {
        if (segment == null) return "";
        String activityLabel = formatActivityLabel(segment);
        if (activityLabel != null) return activityLabel;
        return segment.getTrip() == 0 ? "Dwell" : "Trip " + segment.getTrip();
    }

    private String formatActivityLabel(TrajectorySegment segment) {
        if (segment == null || segment.getActivityType() == null) return null;
        switch (segment.getActivityType().trim().toLowerCase(Locale.ROOT)) {
            case "walking":
                return "Walking";
            case "vehicle":
                return "Vehicle";
            case "bike":
                return "Cycling";
            case "still":
                return "Dwell";
            case "lost_signal":
                return "Lost signal";
            case "":
            case "unknown":
            case "null":
                return null;
            default:
                String clean = segment.getActivityType().replace('_', ' ').trim();
                return Character.toUpperCase(clean.charAt(0)) + clean.substring(1);
        }
    }

    private String formatTimeRange(long startMs, long endMs) {
        if (startMs <= 0 || endMs <= 0) return "";
        ZoneId zone = ZoneId.systemDefault();
        String start = Instant.ofEpochMilli(startMs).atZone(zone).format(TIME_FMT);
        String end = Instant.ofEpochMilli(endMs).atZone(zone).format(TIME_FMT);
        return start + " – " + end;
    }

    private JSONObject findMatchingGroup(JSONArray groups, TrajectorySegment segment) throws JSONException {
        int tripIndex = segment.getTrip();
        for (int i = 0; i < groups.length(); i++) {
            JSONObject group = groups.getJSONObject(i);
            if (group.getInt("trip") != tripIndex) continue;

            if (tripIndex == 0) {
                Instant groupStart = Instant.parse(group.getString("lowerbound"));
                Instant groupEnd = Instant.parse(group.getString("upperbound"));
                Instant segmentStart = Instant.ofEpochMilli(segment.getStartTime());
                Instant segmentEnd = Instant.ofEpochMilli(segment.getEndTime());
                boolean overlaps = !groupEnd.isBefore(segmentStart) && !groupStart.isAfter(segmentEnd);
                if (!overlaps) continue;
            }
            return group;
        }
        return null;
    }

    private void configureDateSelection() {
        normalBottomSheet.getBottomSheet().findViewById(R.id.date_left_bt).setOnClickListener(view ->
                normalBottomSheetViewModel.setToLastDate());

        normalBottomSheet.getBottomSheet().findViewById(R.id.date_right_bt).setOnClickListener(view ->
                normalBottomSheetViewModel.setToNextDate());

        normalBottomSheet.getBottomSheet().findViewById(R.id.date_picker_layout).setOnClickListener(view -> {
            if (normalBottomSheetViewModel.datesWithTrajectory.getValue() == null) {
                normalBottomSheetViewModel.getDatesWithTrajectory(currentUtcOffsetId());
            }
            getDatePicker(normalBottomSheetViewModel).show(fragmentManager, "date_picker");
        });

        normalBottomSheetViewModel.selectedDate.observe(lifecycleOwner, selectedDate -> {
            DateTimeFormatter formatter = DateTimeFormatter.ofPattern("E, MMMM dd, yyyy");
            ((TextView) normalBottomSheet.getBottomSheet().findViewById(R.id.date_tv)).setText(selectedDate.format(formatter));
            connectionViewModel.checkNetworkConnection();
        });

        normalBottomSheetViewModel.datesWithTrajectory.observe(lifecycleOwner, dates -> greyOutDecorator.setDatesWithTrajectory(dates));

        normalBottomSheetViewModel.datesError.observe(lifecycleOwner, error -> {
            if (error == null) return;
            LOGGER.error("Could not load dates with data", error);
            Toast.makeText(context, "Couldn't load dates with data. Will retry next time.", Toast.LENGTH_LONG).show();
            normalBottomSheetViewModel.clearDatesError();
        });

        normalBottomSheetViewModel.getDatesWithTrajectory(currentUtcOffsetId());
    }

    private String currentUtcOffsetId() {
        return ZoneId.systemDefault().getId();
    }

    private MaterialDatePicker<Long> getDatePicker(NormalBottomSheetViewModel normalBottomSheetViewModel) {
        MaterialDatePicker<Long> datePicker = MaterialDatePicker.Builder.datePicker()
                .setTitleText(R.string.select_date)
                .setSelection(normalBottomSheetViewModel.getSelectedDateLong())
                .setDayViewDecorator(greyOutDecorator)
                .build();
        datePicker.addOnPositiveButtonClickListener(o -> normalBottomSheetViewModel.setDate(Instant.ofEpochMilli(o).atZone(ZoneId.of("UTC")).toLocalDate()));
        return datePicker;
    }

    private void initErrorBottomSheet() {
        errorBottomSheet = new ErrorBottomSheet(context, connectionViewModel, userPhoneViewModel);
        configureDragHandle(errorBottomSheet);
        userPhoneViewModel.getError().observe(lifecycleOwner, error -> {
            if (error == null) {
                return;
            }
            if (AccountException.isSessionExpired(error)) {
                sessionExpiredDialog.show();
            } else if (error instanceof SensorCollectionStateException) {
                errorBottomSheet.setErrorType(ErrorBottomSheet.ErrorType.ACCOUNT_ERROR);
            }
        });

        trajectoryViewModel.trajectoryError.observe(lifecycleOwner, error -> {
            if (error == null) {
                // a new fetch has started or succeeded: put the normal panel back if the error one is up
                if (errorBottomSheet.getBottomSheet().getParent() == bottomSheetContainer) {
                    setBottomSheet(normalBottomSheet);
                }
                return;
            }
            // the repository wraps the login error, so look at the cause
            if (AccountException.isSessionExpired(error.getCause())) {
                trajectoryViewModel.clearTrajectoryError();
                sessionExpiredDialog.show();
                return;
            }
            if (error instanceof AccountException) {
                errorBottomSheet.setErrorType(ErrorBottomSheet.ErrorType.ACCOUNT_ERROR);
            } else {
                LOGGER.error("error in trajectory retrieval: " + error.getMessage(), error);
                errorBottomSheet.setErrorType(ErrorBottomSheet.ErrorType.TRAJECTORY_ERROR);
            }
            setAndExtendBottomSheet(errorBottomSheet);
        });
    }

    private void setBottomSheet(BottomSheet bottomSheet) {
        bottomSheetContainer.removeAllViews();
        bottomSheetContainer.addView(bottomSheet.getBottomSheet(), MATCH_PARENT, MATCH_PARENT);
        bottomSheetContainer.post(this::updateSessionsBottomPadding);
    }

    private void setAndExtendBottomSheet(BottomSheet bottomSheet) {
        setBottomSheet(bottomSheet);
        if (bottomSheetBehavior.getState() != BottomSheetBehavior.STATE_EXPANDED &&
                bottomSheetBehavior.getState() != BottomSheetBehavior.STATE_DRAGGING &&
                bottomSheetBehavior.getState() != BottomSheetBehavior.STATE_SETTLING) {
            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_HALF_EXPANDED);
        }
    }

    private String formatTripKey(String key) {
        if (key == null || key.isEmpty()) return key;
        if (key.startsWith("stay")) return "Dwell";
        String withSpace = key.replace("-", " ");
        return Character.toUpperCase(withSpace.charAt(0)) + withSpace.substring(1);
    }

    private static String extractUnit(String rawValue) {
        if (rawValue == null) return "";
        Matcher m = UNIT_BRACKET_PATTERN.matcher(rawValue);
        if (!m.find()) return "";
        String unit = m.group(1);
        if (unit == null) return "";
        unit = unit.trim();
        return "-".equals(unit) ? "" : unit;
    }

    private static String cleanValue(String rawValue) {
        return rawValue == null ? EMPTY_CELL : UNIT_BRACKET_PATTERN.matcher(rawValue).replaceAll("").trim();
    }

    private static double parseFlexibleDouble(String value) {
        if (value == null) return Double.NaN;
        String clean = value.replace(",", "").trim();
        if (clean.isEmpty() || EMPTY_CELL.equals(clean)) return Double.NaN;
        try {
            return Double.parseDouble(clean);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static String formatBufferLabel(String raw) {
        if (raw == null || "-".equals(raw.trim())) return "Point";
        return raw.trim();
    }

    private static double distanceInMetres(String key) {
        Matcher m = DISTANCE_KEY_PATTERN.matcher(key);
        if (!m.find()) return Double.MAX_VALUE;
        double value = Double.parseDouble(m.group(1));
        String unit = m.group(2);
        return (unit != null && unit.equalsIgnoreCase("km")) ? value * 1000 : value;
    }

    private static int compareDistanceKeys(String a, String b) {
        int byDistance = Double.compare(distanceInMetres(a), distanceInMetres(b));
        return byDistance != 0 ? byDistance : a.compareTo(b);
    }

    private void showNextPage() {
        if (resultPages.isEmpty()) return;
        currentPageIndex = (currentPageIndex + 1) % resultPages.size();
        showCurrentPage();
    }

    private void showPreviousPage() {
        if (resultPages.isEmpty()) return;
        currentPageIndex = (currentPageIndex - 1 + resultPages.size()) % resultPages.size();
        showCurrentPage();
    }
}