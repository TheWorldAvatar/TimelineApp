package uk.ac.cam.cares.jps.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ExposureDataset {
    private final String label;
    private final String iri;
    private final List<String> permittedCalculationTypes;

    public ExposureDataset(String label, String iri) {
        this(label, iri, Collections.emptyList());
    }

    public ExposureDataset(String label, String iri, List<String> permittedCalculationTypes) {
        this.label = label;
        this.iri = iri;
        this.permittedCalculationTypes = Collections.unmodifiableList(new ArrayList<>(permittedCalculationTypes));
    }

    public String getLabel() { return label; }
    public String getIri() { return iri; }
    public String getDerivedTableName() {
        return label.trim().toLowerCase().replaceAll("\\s+", "_");
    }

    /** The permitted types the agent can run on a timeline: only the Trajectory... ones. */
    public List<String> getTimelineCalculationTypes() {
        List<String> types = new ArrayList<>();
        for (String type : permittedCalculationTypes) {
            if (shortName(type).startsWith("Trajectory")) types.add(type);
        }
        return types;
    }

    /** e.g. ".../ontoexposure/TrajectoryCount" -> "TrajectoryCount" */
    public static String shortName(String typeIri) {
        return typeIri.substring(typeIri.lastIndexOf('/') + 1);
    }

    @Override
    public String toString() {
        return label; // shown in the dropdown
    }
}
