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
    private static final double MATCH_TOLERANCE_DEG = 0.0002;

    private final String trajectoryString;
    private final LocalDate date;
    private final List<Session> sessions;
    private final List<ActivitySummary> activitySummaries;

    public TrajectoryByDate(String trajectoryStr, LocalDate date) {
        this.trajectoryString = trajectoryStr;
        this.date = date;
        this.sessions = parseForUniqueSessions(trajectoryStr);
        this.activitySummaries = summarizeSessions(this.sessions);
    }

    private TrajectoryByDate(String trajectoryStr, LocalDate date, List<Session> sessions) {
        this.trajectoryString = trajectoryStr;
        this.date = date;
        this.sessions = sessions;
        this.activitySummaries = summarizeSessions(this.sessions);
    }

    public boolean hasUnknownActivity() {
        for (TrajectorySegment segment : getTrajectorySegments()) {
            if (isUnknownActivity(segment.getActivityType())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Fills any "unknown" segment activityType using features from the activity-split GeoJSON
     * (twa:trajectoryUserIdByActivity) and recomputes the day's ActivitySummary totals.
     */
    public TrajectoryByDate withEnrichedActivities(String activityGeojson) {
        if (activityGeojson == null || activityGeojson.isEmpty() || sessions.isEmpty()) {
            return this;
        }
        List<ActivityFeature> activityFeatures = parseActivityFeatures(activityGeojson);
        if (activityFeatures.isEmpty()) {
            return this;
        }

        boolean changed = false;
        List<Session> updatedSessions = new ArrayList<>(sessions.size());
        for (Session session : sessions) {
            List<TrajectorySegment> updatedSegments = new ArrayList<>(session.getTrajectorySegments().size());
            for (TrajectorySegment seg : session.getTrajectorySegments()) {
                String currentType = seg.getActivityType();
                String resolved = isUnknownActivity(currentType)
                        ? resolveActivityForSegment(seg, activityFeatures)
                        : canonicalActivityType(currentType);

                if (resolved != null && !resolved.equals(currentType)) {
                    changed = true;
                    updatedSegments.add(new TrajectorySegment(
                            seg.getStartTime(),
                            seg.getEndTime(),
                            seg.getId(),
                            resolved,
                            seg.getSessionId(),
                            seg.getTrip(),
                            seg.getGeom(),
                            seg.getBbox(),
                            seg.getDistanceTraveled(),
                            seg.getUserIri(),
                            seg.getSessionNumber(),
                            seg.getNumberInSession()
                    ));
                } else {
                    updatedSegments.add(seg);
                }
            }
            updatedSessions.add(new Session(session.getSessionId(), session.getSessionTitle(), updatedSegments));
        }

        return changed ? new TrajectoryByDate(trajectoryString, date, updatedSessions) : this;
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
                            String rawActivity = properties2.optString("activity_type", "unknown");
                            String activityType = isUnknownActivity(rawActivity)
                                    ? "unknown"
                                    : canonicalActivityType(rawActivity);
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

    // --- Activity GeoJSON enrichment helpers ---

    private static final class ActivityFeature {
        final String activityType;
        final long startTime;
        final long endTime;
        final List<double[]> sampleVertices;

        ActivityFeature(String activityType, long startTime, long endTime, List<double[]> sampleVertices) {
            this.activityType = activityType;
            this.startTime = startTime;
            this.endTime = endTime;
            this.sampleVertices = sampleVertices;
        }
    }

    private static boolean isUnknownActivity(String raw) {
        if (raw == null) return true;
        String t = raw.trim().toLowerCase(Locale.ROOT);
        return t.isEmpty() || "unknown".equals(t) || "null".equals(t);
    }

    private static List<ActivityFeature> parseActivityFeatures(String geojsonStr) {
        List<ActivityFeature> out = new ArrayList<>();
        try {
            JSONArray features = new JSONObject(geojsonStr).optJSONArray("features");
            if (features == null) return out;
            for (int i = 0; i < features.length(); i++) {
                JSONObject feature = features.optJSONObject(i);
                if (feature == null) continue;
                JSONObject props = feature.optJSONObject("properties");
                if (props == null) continue;

                String type = extractActivityType(props);
                if (isUnknownActivity(type)) continue;

                long start = props.optLong("start_time", 0L);
                long end = props.optLong("end_time", 0L);
                List<double[]> vertices = flattenVertices(feature.optJSONObject("geometry"));
                out.add(new ActivityFeature(type, start, end, vertices));
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    private static String extractActivityType(JSONObject props) {
        Object rawType = getValueIgnoreCase(props, "activity_type");
        if (rawType != null && rawType != JSONObject.NULL) {
            String canonical = canonicalActivityType(rawType.toString());
            if (!isUnknownActivity(canonical)) return canonical;
        }
        Object rawProps = getValueIgnoreCase(props, "activity_proportions");
        JSONObject proportions = parseProportions(rawProps);
        return getDominantActivityType(proportions);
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

    private static String getDominantActivityType(JSONObject proportions) {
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

    private static String resolveActivityForSegment(TrajectorySegment segment, List<ActivityFeature> features) {
        // 1. Prefer weighted time overlap when timestamps exist
        Map<String, Long> overlapMsByActivity = new HashMap<>();
        long segStart = segment.getStartTime();
        long segEnd = segment.getEndTime();
        if (segEnd > segStart) {
            for (ActivityFeature f : features) {
                if (f.startTime > 0 && f.endTime > f.startTime) {
                    long overlap = Math.min(f.endTime, segEnd) - Math.max(f.startTime, segStart);
                    if (overlap > 0) {
                        overlapMsByActivity.merge(f.activityType, overlap, Long::sum);
                    }
                }
            }
        }
        if (!overlapMsByActivity.isEmpty()) {
            String best = null;
            long bestMs = 0;
            for (Map.Entry<String, Long> e : overlapMsByActivity.entrySet()) {
                if (e.getValue() > bestMs) {
                    bestMs = e.getValue();
                    best = e.getKey();
                }
            }
            if (best != null) return best;
        }

        // 2. Fallback: nearest activity feature to segment geometry
        List<double[]> segVertices = flattenVertices(segment.getGeom());
        if (segVertices.isEmpty()) {
            return segment.getTrip() == 0 ? "still" : "unknown";
        }
        double cosLat = Math.cos(Math.toRadians(segVertices.get(0)[1]));
        String closestType = null;
        double closestDist = Double.MAX_VALUE;
        for (ActivityFeature f : features) {
            if (f.sampleVertices.isEmpty()) continue;
            double[] mid = f.sampleVertices.get(f.sampleVertices.size() / 2);
            double dist = minPointToVerticesDistance(mid[0], mid[1], segVertices, cosLat);
            if (dist < closestDist) {
                closestDist = dist;
                closestType = f.activityType;
            }
        }
        if (closestType != null && closestDist <= MATCH_TOLERANCE_DEG) {
            return closestType;
        }
        return segment.getTrip() == 0 ? "still" : "unknown";
    }

    private static double minPointToVerticesDistance(double lon, double lat, List<double[]> vertices, double cosLat) {
        double min = Double.MAX_VALUE;
        for (double[] v : vertices) {
            double dx = (v[0] - lon) * cosLat;
            double dy = v[1] - lat;
            double d = Math.hypot(dx, dy);
            if (d < min) min = d;
        }
        return min;
    }

    private static List<double[]> flattenVertices(JSONObject geom) {
        List<double[]> out = new ArrayList<>();
        if (geom == null) return out;
        try {
            String type = geom.optString("type");
            JSONArray coords = geom.optJSONArray("coordinates");
            if (coords == null) return out;
            if ("Point".equals(type) && coords.length() >= 2) {
                out.add(new double[]{coords.getDouble(0), coords.getDouble(1)});
            } else if ("LineString".equals(type)) {
                for (int i = 0; i < coords.length(); i++) {
                    JSONArray c = coords.getJSONArray(i);
                    out.add(new double[]{c.getDouble(0), c.getDouble(1)});
                }
            } else if ("MultiLineString".equals(type)) {
                for (int p = 0; p < coords.length(); p++) {
                    JSONArray part = coords.getJSONArray(p);
                    for (int i = 0; i < part.length(); i++) {
                        JSONArray c = part.getJSONArray(i);
                        out.add(new double[]{c.getDouble(0), c.getDouble(1)});
                    }
                }
            }
        } catch (JSONException ignored) {
        }
        return out;
    }
}