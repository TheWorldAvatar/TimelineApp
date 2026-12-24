package uk.ac.cam.cares.jps.timeline.model.trajectory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import uk.ac.cam.cares.jps.timeline.model.bottomsheet.ActivitySummary;
import uk.ac.cam.cares.jps.timeline.model.bottomsheet.Session;

public class TrajectoryByDate {
    private final String trajectoryString;
    private final LocalDate date;
    private final List<Session> sessions;
    private final List<ActivitySummary> activitySummaries;
    private static final int SHORT_TRIP_METRES = 50;

    public TrajectoryByDate(String trajectoryStr, LocalDate date) {
        this.trajectoryString = markShortStillTripsAsDwells(trajectoryStr);
        this.date = date;
        this.sessions = parseForUniqueSessions(this.trajectoryString);
        this.activitySummaries = summarizeSessions(this.sessions);
    }

    /**
     * A "trip" that covered very little ground and only has still activity is shown as a dwell.
     * Only the activity is changed; the trip number is kept so exposure results still match.
     */
    private static String markShortStillTripsAsDwells(String trajectory) {
        try {
            JSONObject geojson = new JSONObject(trajectory);
            JSONArray features = geojson.getJSONArray("features");
            for (int i = 0; i < features.length(); i++) {
                JSONObject props = features.getJSONObject(i).optJSONObject("properties");
                if (props == null || props.optInt("trip", 0) == 0
                        || !props.has("distance_traveled")
                        || props.optInt("distance_traveled", 0) >= SHORT_TRIP_METRES
                        || extractActivityType(props) != null) {
                    continue;
                }
                JSONObject proportions = parseProportions(getValueIgnoreCase(props, "activity_proportions"));
                if ("still".equals(getDominantActivityType(proportions, false))) {
                    props.put("activity_type", "still");
                }
            }
            return geojson.toString();
        } catch (JSONException e) {
            // leave it as received; parsing reports the problem
            return trajectory;
        }
    }

    private List<ActivitySummary> summarizeSessions(List<Session> sessions) {
        List<ActivitySummary> summaries = new ArrayList<>();
        Map<String, List<Integer>> distancePerActivityType = new HashMap<>();
        Map<String, List<Long>> timePerActivityType = new HashMap<>();

        List<TrajectorySegment> trajectorySegments = new ArrayList<>();
        for (Session s : sessions) {
            trajectorySegments.addAll(s.getTrajectorySegments());
        }

        for (TrajectorySegment segment : trajectorySegments) {
            String activityType = segment.getActivityType();
            long startTime = segment.getStartTime();
            long endTime = segment.getEndTime();
            int distance = segment.getDistanceTraveled();

            long minutes = (endTime > startTime) ? differenceInTime(startTime, endTime) : 0;
            timePerActivityType.putIfAbsent(activityType, new ArrayList<>());
            Objects.requireNonNull(timePerActivityType.get(activityType)).add(minutes);
            distancePerActivityType.putIfAbsent(activityType, new ArrayList<>());
            Objects.requireNonNull(distancePerActivityType.get(activityType)).add(distance);
        }

        for (String activity : distancePerActivityType.keySet()) {
            int totalDistance = Objects.requireNonNull(distancePerActivityType.get(activity))
                    .stream().mapToInt(Integer::intValue).sum();
            long totalTime = Objects.requireNonNull(timePerActivityType.get(activity))
                    .stream().mapToLong(Long::longValue).sum();
            summaries.add(new ActivitySummary(activity, totalDistance, totalTime));
        }
        return summaries;
    }

    private List<Session> parseForUniqueSessions(String trajectory) {
        List<Session> sessions = new ArrayList<>();
        try {
            JSONObject trajectoryStr = new JSONObject(trajectory);
            JSONArray features = trajectoryStr.getJSONArray("features");

            List<String> parsedSessionIds = new ArrayList<>();
            int sessionTitleNumber = 0;

            for (int i = 0; i < features.length(); i++) {
                JSONObject feature = features.getJSONObject(i);
                JSONObject properties = feature.getJSONObject("properties");
                String sessionId = properties.optString("session_id", "unknown");

                if (!parsedSessionIds.contains(sessionId)) {
                    List<TrajectorySegment> segmentsInSession = new ArrayList<>();
                    parsedSessionIds.add(sessionId);
                    sessionTitleNumber++;
                    int numberInSession = 0;
                    String sessionTitle = "Session " + sessionTitleNumber;

                    for (int j = i; j < features.length(); j++) {
                        JSONObject feature2 = features.getJSONObject(j);
                        JSONObject properties2 = feature2.getJSONObject("properties");
                        if (properties2.optString("session_id", "unknown").equals(sessionId)) {
                            numberInSession++;
                            long startTime = properties2.optLong("start_time", 0);
                            long endTime = properties2.optLong("end_time", 0);
                            int id = properties2.optInt("id", 0);
                            String dominantActivity = extractActivityType(properties2);
                            String activityType = isUnknownActivity(dominantActivity)
                                    ? "unknown"
                                    : dominantActivity;
                            JSONObject geom = feature2.optJSONObject("geometry");
                            JSONArray bbox = feature2.optJSONArray("bbox");
                            int distanceTraveled = properties2.optInt("distance_traveled", 0);
                            int trip = properties2.optInt("trip", -1);
                            String iri = properties2.optString("iri", "unknown");

                            segmentsInSession.add(new TrajectorySegment(
                                    startTime, endTime, id, activityType, sessionId, trip,
                                    geom, bbox, distanceTraveled, iri, sessionTitleNumber, numberInSession
                            ));
                        }
                    }
                    sessions.add(new Session(sessionId, sessionTitle, segmentsInSession));
                }
            }
        } catch (JSONException e) {
            e.printStackTrace();
        }
        return sessions;
    }

    public List<Session> getSessions() {
        return this.sessions;
    }

    public LocalDate getDate() {
        return this.date;
    }

    public String getTrajectoryStr() {
        return this.trajectoryString;
    }

    private long differenceInTime(long startTime, long endTime) {
        return ChronoUnit.MINUTES.between(
                Instant.ofEpochMilli(startTime).atZone(ZoneId.systemDefault()).toLocalDateTime(),
                Instant.ofEpochMilli(endTime).atZone(ZoneId.systemDefault()).toLocalDateTime()
        );
    }

    public List<TrajectorySegment> getTrajectorySegments() {
        List<TrajectorySegment> segments = new ArrayList<>();
        for (Session s : sessions) {
            segments.addAll(s.getTrajectorySegments());
        }
        return segments;
    }

    public List<ActivitySummary> getActivitySummary() {
        return this.activitySummaries;
    }

    // --- Activity helpers ---

    private static boolean isUnknownActivity(String raw) {
        if (raw == null) return true;
        String t = raw.trim().toLowerCase(Locale.ROOT);
        return t.isEmpty() || "unknown".equals(t) || "null".equals(t);
    }

    private static String extractActivityType(JSONObject props) {
        Object rawType = getValueIgnoreCase(props, "activity_type");
        if (rawType != null && rawType != JSONObject.NULL) {
            String canonical = canonicalActivityType(rawType.toString());
            if (!isUnknownActivity(canonical)) return canonical;
        }
        Object rawProps = getValueIgnoreCase(props, "activity_proportions");
        JSONObject proportions = parseProportions(rawProps);
        // a moving trip (trip != 0) is never labelled "still": use the next largest activity
        return getDominantActivityType(proportions, props.optInt("trip", 0) != 0);
    }

    private static Object getValueIgnoreCase(JSONObject object, String target) {
        Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            if (k.equalsIgnoreCase(target)) {
                return object.opt(k);
            }
        }
        return null;
    }

    private static JSONObject parseProportions(Object raw) {
        if (raw instanceof JSONObject) return (JSONObject) raw;
        if (raw instanceof String) {
            try {
                return new JSONObject((String) raw);
            } catch (JSONException ignored) {
            }
        }
        return null;
    }

    private static String getDominantActivityType(JSONObject proportions, boolean isMoving) {
        if (proportions == null) return null;
        Map<String, Double> totals = new HashMap<>();
        Iterator<String> keys = proportions.keys();
        while (keys.hasNext()) {
            String rawKey = keys.next();
            String canonical = canonicalActivityType(rawKey);
            Object val = proportions.opt(rawKey);
            double proportion;
            if (val instanceof Number) {
                proportion = ((Number) val).doubleValue();
            } else if (val instanceof String) {
                try {
                    proportion = Double.parseDouble((String) val);
                } catch (NumberFormatException e) {
                    continue;
                }
            } else {
                continue;
            }
            if (!Double.isNaN(proportion) && !Double.isInfinite(proportion)) {
                totals.merge(canonical, proportion, Double::sum);
            }
        }
        String best = null;
        double bestScore = 0;
        for (Map.Entry<String, Double> entry : totals.entrySet()) {
            if (isMoving && ("still".equals(entry.getKey()) || isUnknownActivity(entry.getKey()))) {
                continue;
            }
            if (entry.getValue() > bestScore) {
                bestScore = entry.getValue();
                best = entry.getKey();
            }
        }
        return best;
    }

    private static String canonicalActivityType(String raw) {
        String t = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        switch (t) {
            case "in_vehicle":
            case "invehicle":
            case "driving":
            case "car":
            case "bus":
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
            case "dwell":
            case "stay":
                return "still";
            default:
                return t;
        }
    }
}
