package uk.ac.cam.cares.jps.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Adds a configured unit to exposure results that arrive without one. A unit sent by the server
 * is never replaced.
 */
final class ExposureUnitFiller {

    /** A number with no unit (or "[-]"), optionally followed by a percentile. */
    private static final Pattern NO_UNIT = Pattern.compile(
            "^\\s*([-+]?\\d+(?:\\.\\d+)?(?:[eE][-+]?\\d+)?)\\s*(?:\\[-\\])?\\s*(\\(percentile:[^)]*\\))?\\s*$");

    private ExposureUnitFiller() {
    }

    /**
     * @param json     reply of exposure-feature-info-agent /timeline
     * @param datasets dataset names as they may appear in the reply
     * @param type     calculation type, e.g. TrajectoryAreaWeightedSum
     */
    static String fill(String json, String[] datasets, String type, String unit) {
        try {
            JSONArray groups = new JSONArray(json);
            for (int i = 0; i < groups.length(); i++) {
                JSONObject group = groups.optJSONObject(i);
                JSONObject results = group == null ? null : group.optJSONObject("results");
                if (results == null) continue;
                Iterator<String> names = results.keys();
                while (names.hasNext()) {
                    String name = names.next();
                    JSONObject dataset = results.optJSONObject(name);
                    if (dataset == null) continue;
                    for (String wanted : datasets) {
                        if (normalise(name).equals(normalise(wanted))) {
                            visit(dataset, normalise(type), unit, false);
                            break;
                        }
                    }
                }
            }
            return groups.toString();
        } catch (JSONException e) {
            return json;
        }
    }

    private static void visit(JSONObject node, String type, String unit, boolean inType)
            throws JSONException {
        Iterator<String> keys = node.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Object value = node.opt(key);
            boolean matched = inType || normalise(key).startsWith(type);
            if (value instanceof JSONObject) {
                visit((JSONObject) value, type, unit, matched);
            } else if (matched && value instanceof String) {
                Matcher m = NO_UNIT.matcher((String) value);
                if (m.matches()) {
                    String suffix = m.group(2) == null ? "" : " " + m.group(2);
                    // replacing the value of an existing key is safe while iterating
                    node.put(key, m.group(1) + " " + unit + suffix);
                }
            }
        }
    }

    private static String normalise(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }
}
