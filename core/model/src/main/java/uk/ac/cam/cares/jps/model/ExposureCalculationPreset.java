package uk.ac.cam.cares.jps.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Scanner;
import java.util.Set;

/**
 * Hardcoded catalog of exposure calculation options shown as a simple checklist
 * in settings. Only {@link #getDisplayName()} is shown in the UI; each checked
 * item maps directly in code to its dataset IRI, calculation type(s), and distance(s).
 */
public class ExposureCalculationPreset {

    public static class CalculationRequestSpec {
        private final String rdfTypeShortName;
        private final String distanceMeters;

        private final String unit;

        public CalculationRequestSpec(String rdfTypeShortName, String distanceMeters) {
            this(rdfTypeShortName, distanceMeters, "");
        }

        public CalculationRequestSpec(String rdfTypeShortName, String distanceMeters, String unit) {
            this.unit = unit;
            this.rdfTypeShortName = rdfTypeShortName;
            this.distanceMeters = distanceMeters;
        }

        public String getRdfTypeShortName() {
            return rdfTypeShortName;
        }

        /** Shown when the server sends no unit; empty if not set in the config. */
        public String getUnit() {
            return unit;
        }

        public String getDistanceMeters() {
            return distanceMeters;
        }
    }

    private static final String CONFIG_FILE = "exposure_datasets.json";

    /** Checklist entries, read from src/main/resources/exposure_datasets.json in this module. */
    private static final List<ExposureCalculationPreset> ALL_PRESETS = loadPresets();

    private static List<ExposureCalculationPreset> loadPresets() {
        try (InputStream in = ExposureCalculationPreset.class.getClassLoader()
                .getResourceAsStream(CONFIG_FILE)) {
            if (in == null) {
                throw new IllegalStateException(CONFIG_FILE + " is missing");
            }
            String text = new Scanner(in, "UTF-8").useDelimiter("\\A").next();
            JSONArray datasets = new JSONObject(text).getJSONArray("datasets");
            List<ExposureCalculationPreset> presets = new ArrayList<>();
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < datasets.length(); i++) {
                JSONObject dataset = datasets.getJSONObject(i);
                JSONArray calculations = dataset.getJSONArray("calculations");
                List<CalculationRequestSpec> requests = new ArrayList<>();
                for (int j = 0; j < calculations.length(); j++) {
                    JSONObject calculation = calculations.getJSONObject(j);
                    requests.add(new CalculationRequestSpec(
                            calculation.getString("type"), calculation.getString("distance"),
                            calculation.optString("unit", "")));
                }
                String id = dataset.getString("id");
                if (!ids.add(id)) {
                    throw new IllegalStateException("Duplicate id in " + CONFIG_FILE + ": " + id);
                }
                presets.add(new ExposureCalculationPreset(id, dataset.getString("name"),
                        dataset.getString("iri"), requests, dataset.optBoolean("raster", false),
                        dataset.optString("layer", "")));
            }
            return Collections.unmodifiableList(presets);
        } catch (IOException | JSONException e) {
            throw new IllegalStateException("Cannot read " + CONFIG_FILE, e);
        }
    }

    private final String id;
    private final String displayName;
    private final String datasetIri;
    private final List<CalculationRequestSpec> requests;
    private final boolean raster;
    private final String layer;

    public ExposureCalculationPreset(String id,
                                     String displayName,
                                     String datasetIri,
                                     List<CalculationRequestSpec> requests) {
        this(id, displayName, datasetIri, requests, false, "");
    }

    public ExposureCalculationPreset(String id,
                                     String displayName,
                                     String datasetIri,
                                     List<CalculationRequestSpec> requests,
                                     boolean raster,
                                     String layer) {
        this.id = id;
        this.displayName = displayName;
        this.datasetIri = datasetIri;
        this.requests = Collections.unmodifiableList(new ArrayList<>(requests));
        this.raster = raster;
        this.layer = layer.trim();
    }

    public boolean isRaster() {
        return raster;
    }

    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDatasetIri() {
        return datasetIri;
    }

    public List<CalculationRequestSpec> getRequests() {
        return requests;
    }

    /** GeoServer layer name: "layer" from the config if given, otherwise derived from the name. */
    public String getTableName() {
        if (!layer.isEmpty()) return layer;
        return displayName.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", "_");
    }

    public static List<ExposureCalculationPreset> getAllPresets() {
        return ALL_PRESETS;
    }

    /** Ids of every available preset, in catalog order. Used as the default selection. */
    public static List<String> getAllPresetIds() {
        List<String> ids = new ArrayList<>();
        for (ExposureCalculationPreset preset : ALL_PRESETS) {
            ids.add(preset.getId());
        }
        return ids;
    }

    public static ExposureCalculationPreset findById(String id) {
        if (id == null) return null;
        for (ExposureCalculationPreset preset : ALL_PRESETS) {
            if (preset.getId().equals(id)) {
                return preset;
            }
        }
        return null;
    }

    public static List<ExposureCalculationPreset> fromIds(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> idSet = new LinkedHashSet<>(ids);
        List<ExposureCalculationPreset> matched = new ArrayList<>();
        for (ExposureCalculationPreset preset : ALL_PRESETS) {
            if (idSet.contains(preset.getId())) {
                matched.add(preset);
            }
        }
        return matched;
    }

    public static String serializeIds(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return "";
        }
        Set<String> cleaned = new LinkedHashSet<>();
        for (String id : ids) {
            if (id != null && !id.trim().isEmpty()) {
                cleaned.add(id.trim());
            }
        }
        return String.join(",", cleaned);
    }

    public static List<String> parseIds(String serialized) {
        if (serialized == null || serialized.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String[] parts = serialized.split(",");
        List<String> ids = new ArrayList<>();
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty() && findById(trimmed) != null && !ids.contains(trimmed)) {
                ids.add(trimmed);
            }
        }
        return ids;
    }
}