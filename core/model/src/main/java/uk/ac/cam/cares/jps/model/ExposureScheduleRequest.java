package uk.ac.cam.cares.jps.model;

/** One automatic calculation to register: a dataset, a calculation type and a radius. */
public class ExposureScheduleRequest {
    public final String datasetName;
    public final String datasetIri;
    public final String calculationTypeIri;
    public final double distanceMeters;

    public ExposureScheduleRequest(String datasetName, String datasetIri,
                                   String calculationTypeIri, double distanceMeters) {
        this.datasetName = datasetName;
        this.datasetIri = datasetIri;
        this.calculationTypeIri = calculationTypeIri;
        this.distanceMeters = distanceMeters;
    }
}
