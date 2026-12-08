package uk.ac.cam.cares.jps.timeline.ui.manager;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class GeoBufferUtils {

    private static final double EARTH_RADIUS_M = 6378137.0;
    private static final int CIRCLE_STEPS = 48;
    private static final int BLOCK_SIZE = 16;
    private static final int MAX_ESTIMATED_CELLS = 180_000;
    private static final long COORD_OFFSET = 1L << 29;
    private static final long COORD_MASK = (1L << 30) - 1L;

    private static final Pattern HTML_ROW_PATTERN = Pattern.compile(
            "<tr[^>]*>\\s*<th[^>]*>(.*?)</th>\\s*<td[^>]*>(.*?)</td>\\s*</tr>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");

    private static final String[] PREFERRED_TITLE_KEYS = {
            "name", "name_of_centre", "centre_name", "facility_name", "sports_facility",
            "title", "locality", "building_name", "address_myenv", "address",
            "street_name", "description", "label"
    };

    private GeoBufferUtils() {
    }

    public static final class SegmentMetricShape {
        public final double originLng;
        public final double originLat;
        public final double metersPerDegLng;
        public final double metersPerDegLat;
        public final List<double[][]> polylines;
        public final double minX;
        public final double minY;
        public final double maxX;
        public final double maxY;

        SegmentMetricShape(double originLng, double originLat,
                           double metersPerDegLng, double metersPerDegLat,
                           List<double[][]> polylines,
                           double minX, double minY, double maxX, double maxY) {
            this.originLng = originLng;
            this.originLat = originLat;
            this.metersPerDegLng = metersPerDegLng;
            this.metersPerDegLat = metersPerDegLat;
            this.polylines = polylines;
            this.minX = minX;
            this.minY = minY;
            this.maxX = maxX;
            this.maxY = maxY;
        }

        public double toX(double lng) { return (lng - originLng) * metersPerDegLng; }
        public double toY(double lat) { return (lat - originLat) * metersPerDegLat; }
        public double toLng(double x) { return originLng + x / metersPerDegLng; }
        public double toLat(double y) { return Math.max(-85.0, Math.min(85.0, originLat + y / metersPerDegLat)); }

        public boolean isWithinMeters(@Nullable JSONObject featureGeom, double maxMeters) {
            return GeoBufferUtils.distanceToFeatureMeters(this, featureGeom, maxMeters) <= maxMeters;
        }
    }

    @Nullable
    public static SegmentMetricShape prepareSegmentMetricShape(@Nullable JSONObject segmentGeom) {
        if (segmentGeom == null) return null;
        try {
            List<List<double[]>> rawPolylines = extractPolylines(segmentGeom);
            if (rawPolylines.isEmpty()) return null;

            double[] first = rawPolylines.get(0).get(0);
            double originLng = first[0];
            double originLat = first[1];
            double metersPerDegLat = Math.PI * EARTH_RADIUS_M / 180.0;
            double metersPerDegLng = Math.max(1.0, metersPerDegLat * Math.cos(Math.toRadians(originLat)));

            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;

            List<double[][]> projected = new ArrayList<>(rawPolylines.size());
            for (List<double[]> line : rawPolylines) {
                double[][] pts = new double[line.size()][2];
                for (int i = 0; i < line.size(); i++) {
                    double x = (line.get(i)[0] - originLng) * metersPerDegLng;
                    double y = (line.get(i)[1] - originLat) * metersPerDegLat;
                    pts[i][0] = x;
                    pts[i][1] = y;
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x);
                    maxY = Math.max(maxY, y);
                }
                projected.add(pts);
            }
            return new SegmentMetricShape(originLng, originLat, metersPerDegLng, metersPerDegLat,
                    projected, minX, minY, maxX, maxY);
        } catch (JSONException e) {
            return null;
        }
    }

    @Nullable
    public static JSONObject buildBufferGeoJson(@Nullable JSONObject segmentGeom, double radiusMeters) {
        if (segmentGeom == null || radiusMeters <= 0 || Double.isNaN(radiusMeters)) return null;
        SegmentMetricShape shape = prepareSegmentMetricShape(segmentGeom);
        if (shape == null) return null;

        try {
            if (shape.polylines.size() == 1 && shape.polylines.get(0).length == 1) {
                double cx = shape.polylines.get(0)[0][0];
                double cy = shape.polylines.get(0)[0][1];
                JSONArray ring = new JSONArray();
                for (int i = 0; i <= CIRCLE_STEPS; i++) {
                    double angle = 2.0 * Math.PI * (i % CIRCLE_STEPS) / CIRCLE_STEPS;
                    ring.put(new JSONArray()
                            .put(shape.toLng(cx + radiusMeters * Math.cos(angle)))
                            .put(shape.toLat(cy + radiusMeters * Math.sin(angle))));
                }
                JSONObject polygon = new JSONObject()
                        .put("type", "Polygon")
                        .put("coordinates", new JSONArray().put(ring));
                return wrapGeometryInFeatureCollection(polygon);
            }

            double simplifyEps = Math.max(1.5, Math.min(radiusMeters * 0.03, 12.0));
            List<double[][]> simplifiedLines = new ArrayList<>(shape.polylines.size());
            double totalLength = 0.0;
            for (double[][] pts : shape.polylines) {
                double[][] simp = simplifyOpenPolyline(pts, simplifyEps);
                simplifiedLines.add(simp);
                for (int i = 0; i + 1 < simp.length; i++) {
                    totalLength += Math.hypot(simp[i + 1][0] - simp[i][0], simp[i + 1][1] - simp[i][1]);
                }
            }

            double cellSize = Math.max(3.0, Math.min(radiusMeters / 10.0, 25.0));
            double bandWidthCells = (2.0 * radiusMeters) / cellSize + 5.0;
            double estimatedCells = (totalLength / cellSize + bandWidthCells) * bandWidthCells;
            if (estimatedCells > MAX_ESTIMATED_CELLS) {
                cellSize *= Math.sqrt(estimatedCells / MAX_ESTIMATED_CELLS);
            }

            Map<Long, float[]> blocks = new HashMap<>();
            double pad = radiusMeters + 2.5 * cellSize;
            for (double[][] pts : simplifiedLines) {
                if (pts.length == 1) {
                    stampSegment(blocks, pts[0][0], pts[0][1], pts[0][0], pts[0][1], pad, cellSize);
                } else {
                    for (int i = 0; i + 1 < pts.length; i++) {
                        stampSegment(blocks, pts[i][0], pts[i][1], pts[i + 1][0], pts[i + 1][1], pad, cellSize);
                    }
                }
            }

            Map<Long, List<ContourStep>> contourGraph = new HashMap<>();
            for (Long blockKey : blocks.keySet()) {
                int bx = (int) (blockKey >> 32);
                int by = (int) (long) (int) (blockKey & 0xFFFFFFFFL);
                int baseX = bx * BLOCK_SIZE;
                int baseY = by * BLOCK_SIZE;
                for (int ly = 0; ly < BLOCK_SIZE; ly++) {
                    for (int lx = 0; lx < BLOCK_SIZE; lx++) {
                        processMarchingCell(blocks, baseX + lx, baseY + ly, cellSize, radiusMeters, contourGraph);
                    }
                }
            }

            List<List<double[]>> outerRings = new ArrayList<>();
            List<List<double[]>> holeRings = new ArrayList<>();
            double ringSimplifyEps = Math.max(1.0, cellSize * 0.18);

            while (!contourGraph.isEmpty()) {
                Long startKey = contourGraph.keySet().iterator().next();
                List<double[]> rawLoop = traceClosedLoop(contourGraph, startKey);
                if (rawLoop.size() < 3) continue;
                List<double[]> cleanLoop = simplifyClosedRing(rawLoop, ringSimplifyEps);
                if (cleanLoop.size() < 3) continue;
                double area = signedArea(cleanLoop);
                if (Math.abs(area) < cellSize * cellSize * 0.25) continue;
                if (area > 0) outerRings.add(cleanLoop);
                else holeRings.add(cleanLoop);
            }

            if (outerRings.isEmpty()) return null;

            List<List<List<double[]>>> polygons = new ArrayList<>(outerRings.size());
            double[] outerAreas = new double[outerRings.size()];
            for (int i = 0; i < outerRings.size(); i++) {
                List<List<double[]>> poly = new ArrayList<>();
                poly.add(outerRings.get(i));
                polygons.add(poly);
                outerAreas[i] = Math.abs(signedArea(outerRings.get(i)));
            }

            for (List<double[]> hole : holeRings) {
                double[] testPt = hole.get(0);
                int bestOuterIdx = -1;
                double bestArea = Double.POSITIVE_INFINITY;
                for (int i = 0; i < outerRings.size(); i++) {
                    if (outerAreas[i] < bestArea && pointInRing(testPt[0], testPt[1], outerRings.get(i))) {
                        bestArea = outerAreas[i];
                        bestOuterIdx = i;
                    }
                }
                if (bestOuterIdx >= 0) polygons.get(bestOuterIdx).add(hole);
            }

            JSONObject geometry;
            if (polygons.size() == 1) {
                geometry = new JSONObject()
                        .put("type", "Polygon")
                        .put("coordinates", ringsToJson(shape, polygons.get(0)));
            } else {
                JSONArray multiCoords = new JSONArray();
                for (List<List<double[]>> poly : polygons) {
                    multiCoords.put(ringsToJson(shape, poly));
                }
                geometry = new JSONObject()
                        .put("type", "MultiPolygon")
                        .put("coordinates", multiCoords);
            }
            return wrapGeometryInFeatureCollection(geometry);
        } catch (JSONException e) {
            return null;
        }
    }

    public static double distanceToSegmentMeters(@Nullable JSONObject segmentGeom,
                                                 @Nullable JSONObject featureGeom) {
        SegmentMetricShape shape = prepareSegmentMetricShape(segmentGeom);
        if (shape == null) return Double.NaN;
        return distanceToFeatureMeters(shape, featureGeom, Double.POSITIVE_INFINITY);
    }

    private static double distanceToFeatureMeters(SegmentMetricShape shape,
                                                  @Nullable JSONObject featureGeom,
                                                  double cullThresholdMeters) {
        if (featureGeom == null) return Double.POSITIVE_INFINITY;
        try {
            String type = featureGeom.optString("type", "");
            JSONArray coords = featureGeom.optJSONArray("coordinates");
            if (coords == null) return Double.POSITIVE_INFINITY;

            switch (type) {
                case "Point": {
                    double x = shape.toX(coords.getDouble(0));
                    double y = shape.toY(coords.getDouble(1));
                    if (cullThresholdMeters < Double.POSITIVE_INFINITY
                            && bboxDistance(x, y, x, y, shape.minX, shape.minY, shape.maxX, shape.maxY) > cullThresholdMeters) {
                        return Double.POSITIVE_INFINITY;
                    }
                    return minDistancePointToPolylines(x, y, shape.polylines);
                }
                case "MultiPoint": {
                    double best = Double.POSITIVE_INFINITY;
                    for (int i = 0; i < coords.length(); i++) {
                        JSONArray pt = coords.getJSONArray(i);
                        double x = shape.toX(pt.getDouble(0));
                        double y = shape.toY(pt.getDouble(1));
                        if (cullThresholdMeters < Double.POSITIVE_INFINITY
                                && bboxDistance(x, y, x, y, shape.minX, shape.minY, shape.maxX, shape.maxY) > cullThresholdMeters) {
                            continue;
                        }
                        best = Math.min(best, minDistancePointToPolylines(x, y, shape.polylines));
                    }
                    return best;
                }
                case "Polygon":
                    return distancePolylinesToPolygon(shape, coords, cullThresholdMeters);
                case "MultiPolygon": {
                    double best = Double.POSITIVE_INFINITY;
                    for (int i = 0; i < coords.length(); i++) {
                        double d = distancePolylinesToPolygon(shape, coords.getJSONArray(i), cullThresholdMeters);
                        best = Math.min(best, d);
                        if (best == 0.0) return 0.0;
                    }
                    return best;
                }
                case "LineString":
                    return distancePolylinesToLineArray(shape, coords, cullThresholdMeters);
                case "MultiLineString": {
                    double best = Double.POSITIVE_INFINITY;
                    for (int i = 0; i < coords.length(); i++) {
                        best = Math.min(best, distancePolylinesToLineArray(shape, coords.getJSONArray(i), cullThresholdMeters));
                        if (best == 0.0) return 0.0;
                    }
                    return best;
                }
                default:
                    return Double.POSITIVE_INFINITY;
            }
        } catch (JSONException e) {
            return Double.POSITIVE_INFINITY;
        }
    }

    public static String extractFeatureTitle(@Nullable JSONObject properties,
                                             String datasetLabel,
                                             int fallbackNumber) {
        if (properties != null) {
            for (String candidateKey : PREFERRED_TITLE_KEYS) {
                String value = findIgnoreCaseString(properties, candidateKey);
                if (isUsefulValue(value) && !looksLikeHtml(value)) return value.trim();
            }
            String desc = findIgnoreCaseString(properties, "description");
            if (desc != null && looksLikeHtml(desc)) {
                Map<String, String> htmlAttrs = parseHtmlTable(desc);
                for (String candidateKey : PREFERRED_TITLE_KEYS) {
                    for (Map.Entry<String, String> entry : htmlAttrs.entrySet()) {
                        if (entry.getKey().equalsIgnoreCase(candidateKey) && isUsefulValue(entry.getValue())) {
                            return entry.getValue().trim();
                        }
                    }
                }
                if (!htmlAttrs.isEmpty()) return htmlAttrs.values().iterator().next();
            }
            Iterator<String> keys = properties.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (shouldSkipPropertyKey(key)) continue;
                Object raw = properties.opt(key);
                if (raw instanceof String) {
                    String s = ((String) raw).trim();
                    if (isUsefulValue(s) && !looksLikeHtml(s) && s.length() <= 80) return s;
                }
            }
        }
        return datasetLabel + " #" + fallbackNumber;
    }

    public static LinkedHashMap<String, String> extractDisplayAttributes(@Nullable JSONObject properties,
                                                                         @Nullable String chosenTitle) {
        LinkedHashMap<String, String> out = new LinkedHashMap<>();
        if (properties == null) return out;

        Iterator<String> keys = properties.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (shouldSkipPropertyKey(key)) continue;
            Object raw = properties.opt(key);
            if (raw == null || raw == JSONObject.NULL) continue;

            String strVal = String.valueOf(raw).trim();
            if (!isUsefulValue(strVal)) continue;

            if (looksLikeHtml(strVal)) {
                Map<String, String> parsed = parseHtmlTable(strVal);
                if (!parsed.isEmpty()) {
                    for (Map.Entry<String, String> entry : parsed.entrySet()) {
                        if (!isUsefulValue(entry.getValue())) continue;
                        if (chosenTitle != null && chosenTitle.equalsIgnoreCase(entry.getValue())
                                && entry.getKey().toLowerCase(Locale.ROOT).contains("name")) {
                            continue;
                        }
                        out.putIfAbsent(humanizeKey(entry.getKey()), entry.getValue());
                    }
                } else {
                    String stripped = stripHtml(strVal);
                    if (isUsefulValue(stripped)) out.putIfAbsent(humanizeKey(key), stripped);
                }
                continue;
            }

            if (chosenTitle != null && chosenTitle.equalsIgnoreCase(strVal)
                    && key.toLowerCase(Locale.ROOT).contains("name")) {
                continue;
            }
            out.putIfAbsent(humanizeKey(key), strVal);
        }
        return out;
    }

    public static String formatDistanceLabel(double meters) {
        if (Double.isNaN(meters) || Double.isInfinite(meters)) return "";
        if (meters < 1.0) return "0 m (direct overlap)";
        if (meters >= 1000.0) return String.format(Locale.getDefault(), "%.2f km", meters / 1000.0);
        return Math.round(meters) + " m";
    }

    private static final class ContourStep {
        final long toKey;
        final double x, y;

        ContourStep(long toKey, double x, double y) {
            this.toKey = toKey;
            this.x = x;
            this.y = y;
        }
    }

    private static void stampSegment(Map<Long, float[]> blocks,
                                     double ax, double ay, double bx, double by,
                                     double pad, double cellSize) {
        int gx0 = (int) Math.floor((Math.min(ax, bx) - pad) / cellSize);
        int gx1 = (int) Math.ceil((Math.max(ax, bx) + pad) / cellSize);
        int gy0 = (int) Math.floor((Math.min(ay, by) - pad) / cellSize);
        int gy1 = (int) Math.ceil((Math.max(ay, by) + pad) / cellSize);

        for (int gy = gy0; gy <= gy1; gy++) {
            double py = gy * cellSize;
            int byIdx = Math.floorDiv(gy, BLOCK_SIZE);
            int ly = Math.floorMod(gy, BLOCK_SIZE);
            for (int gx = gx0; gx <= gx1; gx++) {
                double px = gx * cellSize;
                float d = (float) pointToSegmentDist(px, py, ax, ay, bx, by);
                int bxIdx = Math.floorDiv(gx, BLOCK_SIZE);
                int lx = Math.floorMod(gx, BLOCK_SIZE);
                long bKey = packBlockKey(bxIdx, byIdx);
                float[] block = blocks.get(bKey);
                if (block == null) {
                    block = new float[BLOCK_SIZE * BLOCK_SIZE];
                    Arrays.fill(block, Float.POSITIVE_INFINITY);
                    blocks.put(bKey, block);
                }
                int idx = ly * BLOCK_SIZE + lx;
                if (d < block[idx]) block[idx] = d;
            }
        }
    }

    private static float getGridVal(Map<Long, float[]> blocks, int gx, int gy) {
        float[] block = blocks.get(packBlockKey(Math.floorDiv(gx, BLOCK_SIZE), Math.floorDiv(gy, BLOCK_SIZE)));
        if (block == null) return Float.POSITIVE_INFINITY;
        return block[Math.floorMod(gy, BLOCK_SIZE) * BLOCK_SIZE + Math.floorMod(gx, BLOCK_SIZE)];
    }

    private static long packBlockKey(int bx, int by) {
        return (((long) bx) << 32) | (by & 0xFFFFFFFFL);
    }

    private static long packEdgeKey(int orient, int ex, int ey) {
        long ox = (ex + COORD_OFFSET) & COORD_MASK;
        long oy = (ey + COORD_OFFSET) & COORD_MASK;
        return (((long) (orient & 1)) << 60) | (ox << 30) | oy;
    }

    private static void processMarchingCell(Map<Long, float[]> blocks, int cx, int cy,
                                            double cellSize, double radius,
                                            Map<Long, List<ContourStep>> graph) {
        float v0 = getGridVal(blocks, cx, cy);
        float v1 = getGridVal(blocks, cx + 1, cy);
        float v2 = getGridVal(blocks, cx + 1, cy + 1);
        float v3 = getGridVal(blocks, cx, cy + 1);

        int mask = (v0 <= radius ? 1 : 0) | (v1 <= radius ? 2 : 0)
                | (v2 <= radius ? 4 : 0) | (v3 <= radius ? 8 : 0);
        if (mask == 0 || mask == 15) return;

        switch (mask) {
            case 1: addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 0, 3); break;
            case 2: addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 1, 0); break;
            case 3: addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 1, 3); break;
            case 4: addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 2, 1); break;
            case 5:
                if (0.25 * (v0 + v1 + v2 + v3) <= radius) {
                    addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 0, 1);
                    addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 2, 3);
                } else {
                    addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 0, 3);
                    addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 2, 1);
                }
                break;
            case 6: addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 2, 0); break;
            case 7: addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 2, 3); break;
            case 8: addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 3, 2); break;
            case 9: addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 0, 2); break;
            case 10:
                if (0.25 * (v0 + v1 + v2 + v3) <= radius) {
                    addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 3, 0);
                    addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 1, 2);
                } else {
                    addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 1, 0);
                    addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 3, 2);
                }
                break;
            case 11: addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 1, 2); break;
            case 12: addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 3, 1); break;
            case 13: addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 0, 1); break;
            case 14: addEdge(graph, cx, cy, cellSize, radius, v0, v1, v2, v3, 3, 0); break;
            default: break;
        }
    }

    private static void addEdge(Map<Long, List<ContourStep>> graph, int cx, int cy,
                                double cellSize, double radius,
                                float v0, float v1, float v2, float v3,
                                int fromSide, int toSide) {
        long fromKey = sideKey(cx, cy, fromSide);
        long toKey = sideKey(cx, cy, toSide);
        double[] pFrom = interpolateSide(cx, cy, cellSize, radius, v0, v1, v2, v3, fromSide);
        graph.computeIfAbsent(fromKey, k -> new ArrayList<>(1))
                .add(new ContourStep(toKey, pFrom[0], pFrom[1]));
    }

    private static long sideKey(int cx, int cy, int side) {
        switch (side) {
            case 0: return packEdgeKey(0, cx, cy);
            case 1: return packEdgeKey(1, cx + 1, cy);
            case 2: return packEdgeKey(0, cx, cy + 1);
            default: return packEdgeKey(1, cx, cy);
        }
    }

    private static double[] interpolateSide(int cx, int cy, double cellSize, double radius,
                                            float v0, float v1, float v2, float v3, int side) {
        double x0 = cx * cellSize, y0 = cy * cellSize;
        double x1 = (cx + 1) * cellSize, y1 = (cy + 1) * cellSize;
        switch (side) {
            case 0: return new double[]{x0 + interpT(v0, v1, radius) * cellSize, y0};
            case 1: return new double[]{x1, y0 + interpT(v1, v2, radius) * cellSize};
            case 2: return new double[]{x0 + interpT(v3, v2, radius) * cellSize, y1};
            default: return new double[]{x0, y0 + interpT(v0, v3, radius) * cellSize};
        }
    }

    private static double interpT(float a, float b, double radius) {
        if (Float.isInfinite(a) && Float.isInfinite(b)) return 0.5;
        if (Float.isInfinite(a)) return 0.95;
        if (Float.isInfinite(b)) return 0.05;
        double denom = b - a;
        if (Math.abs(denom) < 1e-6) return 0.5;
        return Math.max(0.02, Math.min(0.98, (radius - a) / denom));
    }

    private static List<double[]> traceClosedLoop(Map<Long, List<ContourStep>> graph, long startKey) {
        List<double[]> points = new ArrayList<>();
        long currKey = startKey;
        int guard = 0;
        while (guard++ < 250_000) {
            List<ContourStep> list = graph.get(currKey);
            if (list == null || list.isEmpty()) break;
            ContourStep step = list.remove(list.size() - 1);
            if (list.isEmpty()) graph.remove(currKey);
            points.add(new double[]{step.x, step.y});
            currKey = step.toKey;
            if (currKey == startKey) break;
        }
        return points;
    }

    private static double[][] simplifyOpenPolyline(double[][] pts, double epsilon) {
        if (pts.length <= 2) return pts;
        boolean[] keep = new boolean[pts.length];
        keep[0] = true;
        keep[pts.length - 1] = true;
        dpRecurse(pts, 0, pts.length - 1, epsilon, keep);
        int count = 0;
        for (boolean k : keep) if (k) count++;
        double[][] out = new double[count][2];
        int j = 0;
        for (int i = 0; i < pts.length; i++) if (keep[i]) out[j++] = pts[i];
        return out;
    }

    private static List<double[]> simplifyClosedRing(List<double[]> ring, double epsilon) {
        if (ring.size() <= 4) return ring;
        double[][] arr = new double[ring.size() + 1][2];
        for (int i = 0; i < ring.size(); i++) arr[i] = ring.get(i);
        arr[ring.size()] = ring.get(0);
        double[][] simp = simplifyOpenPolyline(arr, epsilon);
        List<double[]> out = new ArrayList<>(Math.max(0, simp.length - 1));
        for (int i = 0; i < simp.length - 1; i++) out.add(simp[i]);
        return out;
    }

    private static void dpRecurse(double[][] pts, int start, int end, double eps, boolean[] keep) {
        if (end <= start + 1) return;
        double maxDist = -1;
        int maxIdx = -1;
        double ax = pts[start][0], ay = pts[start][1], bx = pts[end][0], by = pts[end][1];
        for (int i = start + 1; i < end; i++) {
            double d = pointToSegmentDist(pts[i][0], pts[i][1], ax, ay, bx, by);
            if (d > maxDist) {
                maxDist = d;
                maxIdx = i;
            }
        }
        if (maxDist > eps && maxIdx > start) {
            keep[maxIdx] = true;
            dpRecurse(pts, start, maxIdx, eps, keep);
            dpRecurse(pts, maxIdx, end, eps, keep);
        }
    }

    private static double signedArea(List<double[]> ring) {
        double sum = 0.0;
        int n = ring.size();
        for (int i = 0; i < n; i++) {
            double[] a = ring.get(i);
            double[] b = ring.get((i + 1) % n);
            sum += (a[0] * b[1] - b[0] * a[1]);
        }
        return 0.5 * sum;
    }

    private static boolean pointInRing(double px, double py, List<double[]> ring) {
        boolean inside = false;
        int n = ring.size();
        for (int i = 0, j = n - 1; i < n; j = i++) {
            double xi = ring.get(i)[0], yi = ring.get(i)[1];
            double xj = ring.get(j)[0], yj = ring.get(j)[1];
            boolean intersect = ((yi > py) != (yj > py))
                    && (px < (xj - xi) * (py - yi) / ((yj - yi) == 0 ? 1e-12 : (yj - yi)) + xi);
            if (intersect) inside = !inside;
        }
        return inside;
    }

    private static JSONArray ringsToJson(SegmentMetricShape shape, List<List<double[]>> rings) {
        JSONArray out = new JSONArray();
        for (List<double[]> ring : rings) {
            if (ring.isEmpty()) continue;
            JSONArray jsonRing = new JSONArray();
            for (double[] pt : ring) {
                try {
                    jsonRing.put(new JSONArray().put(shape.toLng(pt[0])).put(shape.toLat(pt[1])));
                } catch (JSONException ignored) {
                    // Skip non-finite coordinates
                }
            }
            double[] first = ring.get(0);
            try {
                jsonRing.put(new JSONArray().put(shape.toLng(first[0])).put(shape.toLat(first[1])));
            } catch (JSONException ignored) {
                // Skip non-finite coordinates
            }
            out.put(jsonRing);
        }
        return out;
    }

    private static JSONObject wrapGeometryInFeatureCollection(JSONObject geometry) throws JSONException {
        JSONObject feature = new JSONObject()
                .put("type", "Feature")
                .put("properties", new JSONObject())
                .put("geometry", geometry);
        return new JSONObject()
                .put("type", "FeatureCollection")
                .put("features", new JSONArray().put(feature));
    }

    private static List<List<double[]>> extractPolylines(JSONObject geom) throws JSONException {
        List<List<double[]>> out = new ArrayList<>();
        String type = geom.optString("type", "");
        JSONArray coords = geom.optJSONArray("coordinates");
        if (coords == null) return out;
        if ("Point".equals(type) && coords.length() >= 2) {
            out.add(Collections.singletonList(new double[]{coords.getDouble(0), coords.getDouble(1)}));
        } else if ("LineString".equals(type)) {
            List<double[]> line = new ArrayList<>(coords.length());
            for (int i = 0; i < coords.length(); i++) {
                JSONArray c = coords.getJSONArray(i);
                line.add(new double[]{c.getDouble(0), c.getDouble(1)});
            }
            if (!line.isEmpty()) out.add(line);
        } else if ("MultiLineString".equals(type)) {
            for (int p = 0; p < coords.length(); p++) {
                JSONArray part = coords.getJSONArray(p);
                List<double[]> line = new ArrayList<>(part.length());
                for (int i = 0; i < part.length(); i++) {
                    JSONArray c = part.getJSONArray(i);
                    line.add(new double[]{c.getDouble(0), c.getDouble(1)});
                }
                if (!line.isEmpty()) out.add(line);
            }
        }
        return out;
    }

    private static double distancePolylinesToPolygon(SegmentMetricShape shape, JSONArray ringsJson,
                                                     double cullThresholdMeters) throws JSONException {
        if (ringsJson.length() == 0) return Double.POSITIVE_INFINITY;
        List<List<double[]>> rings = new ArrayList<>(ringsJson.length());
        double pMinX = Double.POSITIVE_INFINITY, pMinY = Double.POSITIVE_INFINITY;
        double pMaxX = Double.NEGATIVE_INFINITY, pMaxY = Double.NEGATIVE_INFINITY;

        for (int r = 0; r < ringsJson.length(); r++) {
            JSONArray ringArr = ringsJson.getJSONArray(r);
            List<double[]> ring = new ArrayList<>(ringArr.length());
            for (int i = 0; i < ringArr.length(); i++) {
                JSONArray c = ringArr.getJSONArray(i);
                double x = shape.toX(c.getDouble(0));
                double y = shape.toY(c.getDouble(1));
                ring.add(new double[]{x, y});
                if (r == 0) {
                    pMinX = Math.min(pMinX, x); pMinY = Math.min(pMinY, y);
                    pMaxX = Math.max(pMaxX, x); pMaxY = Math.max(pMaxY, y);
                }
            }
            if (!ring.isEmpty()) rings.add(ring);
        }
        if (rings.isEmpty()) return Double.POSITIVE_INFINITY;
        if (cullThresholdMeters < Double.POSITIVE_INFINITY
                && bboxDistance(pMinX, pMinY, pMaxX, pMaxY, shape.minX, shape.minY, shape.maxX, shape.maxY) > cullThresholdMeters) {
            return Double.POSITIVE_INFINITY;
        }

        for (double[][] polyLine : shape.polylines) {
            for (double[] pt : polyLine) {
                if (pointInPolygonWithHoles(pt[0], pt[1], rings)) return 0.0;
            }
        }

        double best = Double.POSITIVE_INFINITY;
        for (List<double[]> ring : rings) {
            int n = ring.size();
            for (int i = 0; i < n; i++) {
                double[] ra = ring.get(i), rb = ring.get((i + 1) % n);
                for (double[][] line : shape.polylines) {
                    if (line.length == 1) {
                        best = Math.min(best, pointToSegmentDist(line[0][0], line[0][1], ra[0], ra[1], rb[0], rb[1]));
                    } else {
                        for (int j = 0; j + 1 < line.length; j++) {
                            double d = segmentToSegmentDist(line[j][0], line[j][1], line[j + 1][0], line[j + 1][1],
                                    ra[0], ra[1], rb[0], rb[1]);
                            if (d == 0.0) return 0.0;
                            best = Math.min(best, d);
                        }
                    }
                }
            }
        }
        return best;
    }

    private static double distancePolylinesToLineArray(SegmentMetricShape shape, JSONArray lineArr,
                                                       double cullThresholdMeters) throws JSONException {
        if (lineArr.length() == 0) return Double.POSITIVE_INFINITY;
        double[][] other = new double[lineArr.length()][2];
        double lMinX = Double.POSITIVE_INFINITY, lMinY = Double.POSITIVE_INFINITY;
        double lMaxX = Double.NEGATIVE_INFINITY, lMaxY = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < lineArr.length(); i++) {
            JSONArray c = lineArr.getJSONArray(i);
            double x = shape.toX(c.getDouble(0)), y = shape.toY(c.getDouble(1));
            other[i][0] = x; other[i][1] = y;
            lMinX = Math.min(lMinX, x); lMinY = Math.min(lMinY, y);
            lMaxX = Math.max(lMaxX, x); lMaxY = Math.max(lMaxY, y);
        }
        if (cullThresholdMeters < Double.POSITIVE_INFINITY
                && bboxDistance(lMinX, lMinY, lMaxX, lMaxY, shape.minX, shape.minY, shape.maxX, shape.maxY) > cullThresholdMeters) {
            return Double.POSITIVE_INFINITY;
        }
        double best = Double.POSITIVE_INFINITY;
        for (double[][] line : shape.polylines) {
            if (line.length == 1 && other.length == 1) {
                best = Math.min(best, Math.hypot(line[0][0] - other[0][0], line[0][1] - other[0][1]));
            } else if (line.length == 1) {
                for (int i = 0; i + 1 < other.length; i++) {
                    best = Math.min(best, pointToSegmentDist(line[0][0], line[0][1], other[i][0], other[i][1], other[i + 1][0], other[i + 1][1]));
                }
            } else if (other.length == 1) {
                for (int j = 0; j + 1 < line.length; j++) {
                    best = Math.min(best, pointToSegmentDist(other[0][0], other[0][1], line[j][0], line[j][1], line[j + 1][0], line[j + 1][1]));
                }
            } else {
                for (int j = 0; j + 1 < line.length; j++) {
                    for (int i = 0; i + 1 < other.length; i++) {
                        double d = segmentToSegmentDist(line[j][0], line[j][1], line[j + 1][0], line[j + 1][1],
                                other[i][0], other[i][1], other[i + 1][0], other[i + 1][1]);
                        if (d == 0.0) return 0.0;
                        best = Math.min(best, d);
                    }
                }
            }
        }
        return best;
    }

    private static boolean pointInPolygonWithHoles(double px, double py, List<List<double[]>> rings) {
        if (!pointInRing(px, py, rings.get(0))) return false;
        for (int i = 1; i < rings.size(); i++) {
            if (pointInRing(px, py, rings.get(i))) return false;
        }
        return true;
    }

    private static double minDistancePointToPolylines(double px, double py, List<double[][]> polylines) {
        double best = Double.POSITIVE_INFINITY;
        for (double[][] line : polylines) {
            if (line.length == 1) {
                best = Math.min(best, Math.hypot(px - line[0][0], py - line[0][1]));
            } else {
                for (int i = 0; i + 1 < line.length; i++) {
                    best = Math.min(best, pointToSegmentDist(px, py, line[i][0], line[i][1], line[i + 1][0], line[i + 1][1]));
                }
            }
        }
        return best;
    }

    private static double bboxDistance(double ax0, double ay0, double ax1, double ay1,
                                       double bx0, double by0, double bx1, double by1) {
        return Math.hypot(Math.max(0.0, Math.max(ax0 - bx1, bx0 - ax1)),
                Math.max(0.0, Math.max(ay0 - by1, by0 - ay1)));
    }

    private static double pointToSegmentDist(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay;
        double lenSq = dx * dx + dy * dy;
        double t = lenSq == 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, ((px - ax) * dx + (py - ay) * dy) / lenSq));
        return Math.hypot(px - (ax + t * dx), py - (ay + t * dy));
    }

    private static double segmentToSegmentDist(double ax, double ay, double bx, double by,
                                               double cx, double cy, double dx, double dy) {
        if (segmentsIntersect(ax, ay, bx, by, cx, cy, dx, dy)) return 0.0;
        return Math.min(
                Math.min(pointToSegmentDist(ax, ay, cx, cy, dx, dy), pointToSegmentDist(bx, by, cx, cy, dx, dy)),
                Math.min(pointToSegmentDist(cx, cy, ax, ay, bx, by), pointToSegmentDist(dx, dy, ax, ay, bx, by))
        );
    }

    private static boolean segmentsIntersect(double ax, double ay, double bx, double by,
                                             double cx, double cy, double dx, double dy) {
        double d1 = cross(cx, cy, dx, dy, ax, ay);
        double d2 = cross(cx, cy, dx, dy, bx, by);
        double d3 = cross(ax, ay, bx, by, cx, cy);
        double d4 = cross(ax, ay, bx, by, dx, dy);
        if (((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))) return true;
        return (d1 == 0 && onSegment(cx, cy, dx, dy, ax, ay))
                || (d2 == 0 && onSegment(cx, cy, dx, dy, bx, by))
                || (d3 == 0 && onSegment(ax, ay, bx, by, cx, cy))
                || (d4 == 0 && onSegment(ax, ay, bx, by, dx, dy));
    }

    private static double cross(double ax, double ay, double bx, double by, double px, double py) {
        return (bx - ax) * (py - ay) - (by - ay) * (px - ax);
    }

    private static boolean onSegment(double ax, double ay, double bx, double by, double px, double py) {
        return px >= Math.min(ax, bx) - 1e-9 && px <= Math.max(ax, bx) + 1e-9
                && py >= Math.min(ay, by) - 1e-9 && py <= Math.max(ay, by) + 1e-9;
    }

    @Nullable
    private static String findIgnoreCaseString(JSONObject obj, String targetKey) {
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (key.equalsIgnoreCase(targetKey)) {
                Object val = obj.opt(key);
                return (val == null || val == JSONObject.NULL) ? null : String.valueOf(val);
            }
        }
        return null;
    }

    private static boolean shouldSkipPropertyKey(String key) {
        if (key == null || key.isEmpty() || key.startsWith("_")) return true;
        String lower = key.toLowerCase(Locale.ROOT);
        return lower.equals("geom") || lower.equals("geometry") || lower.equals("bbox")
                || lower.equals("ogc_fid") || lower.equals("gid") || lower.equals("fid");
    }

    private static boolean isUsefulValue(@Nullable String s) {
        if (s == null) return false;
        String t = s.trim();
        return !t.isEmpty() && !t.equalsIgnoreCase("null") && !t.equals("-") && !t.equals("N/A");
    }

    private static boolean looksLikeHtml(String s) {
        return s.contains("<") && (s.contains("</") || s.contains("<br") || s.contains("<tr") || s.contains("<td"));
    }

    private static Map<String, String> parseHtmlTable(String html) {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher matcher = HTML_ROW_PATTERN.matcher(html);
        while (matcher.find()) {
            String key = stripHtml(matcher.group(1));
            String val = stripHtml(matcher.group(2));
            if (!key.isEmpty() && isUsefulValue(val)) out.put(key, val);
        }
        return out;
    }

    private static String stripHtml(String html) {
        if (html == null) return "";
        return HTML_TAG_PATTERN.matcher(html).replaceAll(" ")
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
                .replaceAll("\\s+", " ").trim();
    }

    private static String humanizeKey(String raw) {
        String spaced = raw.replace('_', ' ').replace('-', ' ').trim();
        if (spaced.isEmpty()) return raw;
        StringBuilder sb = new StringBuilder();
        for (String w : spaced.split("\\s+")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0)));
            if (w.length() > 1) sb.append(w.substring(1).toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }
}