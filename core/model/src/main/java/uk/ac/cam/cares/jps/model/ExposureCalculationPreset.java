package uk.ac.cam.cares.jps.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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

        public CalculationRequestSpec(String rdfTypeShortName, String distanceMeters) {
            this.rdfTypeShortName = rdfTypeShortName;
            this.distanceMeters = distanceMeters;
        }

        public String getRdfTypeShortName() {
            return rdfTypeShortName;
        }

        public String getDistanceMeters() {
            return distanceMeters;
        }
    }

    /**
     * Central hardcoded checklist configuration.
     * Update the dataset IRIs, calculation types, and distances here as needed.
     */
    private static final List<ExposureCalculationPreset> ALL_PRESETS = Collections.unmodifiableList(
            Arrays.asList(
                    new ExposureCalculationPreset(
                            "hawker_centre",
                            "Hawker Centre",
                            "https://theworldavatar.io/kg/952db046-2282-4af1-a351-be715b6d8c95",
                            Collections.singletonList(
                                    new CalculationRequestSpec("TrajectoryCount", "400")
                            )
                    ),
                    new ExposureCalculationPreset(
                            "sports_facility",
                            "Sports Facility",
                            "https://theworldavatar.io/kg/41be7f37-3181-427b-ba02-8101e2f1e636",
                            Collections.singletonList(
                                    new CalculationRequestSpec("TrajectoryCount", "400")
                            )
                    ),
                    new ExposureCalculationPreset(
                            "dengue_clusters",
                            "Dengue Clusters",
                            "https://theworldavatar.io/kg/e43a556a-5968-464d-864a-c122987a2dc2",
                            Arrays.asList(
                                    new CalculationRequestSpec("TrajectoryArea", "400"),
                                    new CalculationRequestSpec("TrajectoryCount", "400")
                            )
                    ),
                    new ExposureCalculationPreset(
                            "ndvi_raster",
                            "NDVI",
                            "https://theworldavatar.io/kg/aaa43af6-e7cc-43c8-9f27-07499b0b47c3",
                            Arrays.asList(
                                    new CalculationRequestSpec("TrajectoryRasterArea", "100"),
                                    new CalculationRequestSpec("TrajectoryAreaWeightedSum", "100")
                            ),
                            true
                    )
            )
    );

    private final String id;
    private final String displayName;
    private final String datasetIri;
    private final List<CalculationRequestSpec> requests;
    private final boolean raster;

    public ExposureCalculationPreset(String id,
                                     String displayName,
                                     String datasetIri,
                                     List<CalculationRequestSpec> requests) {
        this(id, displayName, datasetIri, requests, false);
    }

    public ExposureCalculationPreset(String id,
                                     String displayName,
                                     String datasetIri,
                                     List<CalculationRequestSpec> requests,
                                     boolean raster) {
        this.id = id;
        this.displayName = displayName;
        this.datasetIri = datasetIri;
        this.requests = Collections.unmodifiableList(new ArrayList<>(requests));
        this.raster = raster;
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

    public String getTableName() {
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