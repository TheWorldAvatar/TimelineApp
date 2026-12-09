package uk.ac.cam.cares.jps.timeline.viewmodel;

import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;

@HiltViewModel
public class ExposureBufferViewModel extends ViewModel {

    public static final class InspectionState {
        @Nullable public final String datasetKey;
        @Nullable public final String datasetId;
        @Nullable public final Double bufferMeters;

        public InspectionState(@Nullable String datasetKey,
                               @Nullable String datasetId,
                               @Nullable Double bufferMeters) {
            this.datasetKey = datasetKey;
            this.datasetId = datasetId;
            this.bufferMeters = bufferMeters;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof InspectionState)) return false;
            InspectionState that = (InspectionState) o;
            return Objects.equals(datasetKey, that.datasetKey)
                    && Objects.equals(datasetId, that.datasetId)
                    && Objects.equals(bufferMeters, that.bufferMeters);
        }

        @Override
        public int hashCode() {
            return Objects.hash(datasetKey, datasetId, bufferMeters);
        }
    }

    public static final class FeatureTapRequest {
        public final String datasetId;
        public final int featureIndex;
        public final long sequence;

        public FeatureTapRequest(String datasetId, int featureIndex, long sequence) {
            this.datasetId = datasetId;
            this.featureIndex = featureIndex;
            this.sequence = sequence;
        }
    }

    public static final class TappedDatasetFeature {
        public final String datasetId;
        public final String datasetLabel;
        public final String accentColorHex;
        public final String title;
        public final Map<String, String> attributes;
        public final double distanceMeters;
        @Nullable public final Double bufferMeters;
        public final boolean insideBuffer;
        public final JSONObject featureJson;

        public TappedDatasetFeature(String datasetId,
                                    String datasetLabel,
                                    String accentColorHex,
                                    String title,
                                    Map<String, String> attributes,
                                    double distanceMeters,
                                    @Nullable Double bufferMeters,
                                    boolean insideBuffer,
                                    JSONObject featureJson) {
            this.datasetId = datasetId;
            this.datasetLabel = datasetLabel;
            this.accentColorHex = accentColorHex;
            this.title = title;
            this.attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
            this.distanceMeters = distanceMeters;
            this.bufferMeters = bufferMeters;
            this.insideBuffer = insideBuffer;
            this.featureJson = featureJson;
        }
    }

    private final AtomicLong tapSequence = new AtomicLong(0);

    private final MutableLiveData<InspectionState> _inspectionState = new MutableLiveData<>(null);
    private final MutableLiveData<Integer> _matchedFeatureCount = new MutableLiveData<>(null);
    private final MutableLiveData<List<String>> _tappableDatasetLayers = new MutableLiveData<>(Collections.emptyList());
    private final MutableLiveData<FeatureTapRequest> _featureTapRequest = new MutableLiveData<>(null);
    private final MutableLiveData<TappedDatasetFeature> _tappedFeature = new MutableLiveData<>(null);

    public final LiveData<InspectionState> inspectionState = _inspectionState;
    public final LiveData<Integer> matchedFeatureCount = _matchedFeatureCount;
    public final LiveData<List<String>> tappableDatasetLayers = _tappableDatasetLayers;
    public final LiveData<FeatureTapRequest> featureTapRequest = _featureTapRequest;
    public final LiveData<TappedDatasetFeature> tappedFeature = _tappedFeature;

    @Inject
    public ExposureBufferViewModel() {
    }

    public void setInspectionTarget(@Nullable String datasetKey,
                                    @Nullable String datasetId,
                                    @Nullable Double bufferMeters) {
        InspectionState next = (datasetKey == null && datasetId == null && bufferMeters == null)
                ? null
                : new InspectionState(datasetKey, datasetId, bufferMeters);
        InspectionState current = _inspectionState.getValue();
        if (!Objects.equals(current, next)) {
            _inspectionState.setValue(next);
            if (next == null || next.bufferMeters == null || next.bufferMeters <= 0) {
                _matchedFeatureCount.setValue(null);
            }
        }
    }

    public void setActiveBufferMeters(@Nullable Double bufferMeters) {
        InspectionState current = _inspectionState.getValue();
        if (current == null) return;
        InspectionState next = new InspectionState(current.datasetKey, current.datasetId, bufferMeters);
        if (!Objects.equals(current, next)) {
            _inspectionState.setValue(next);
            if (bufferMeters == null || bufferMeters <= 0) {
                _matchedFeatureCount.setValue(null);
            }
        }
    }

    @Nullable
    public InspectionState getInspectionStateValue() {
        return _inspectionState.getValue();
    }

    public void setMatchedFeatureCount(@Nullable Integer count) {
        if (!Objects.equals(_matchedFeatureCount.getValue(), count)) {
            _matchedFeatureCount.postValue(count);
        }
    }

    public void setTappableDatasetLayers(@Nullable List<String> layers) {
        List<String> copy = layers == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(layers));
        if (!Objects.equals(_tappableDatasetLayers.getValue(), copy)) {
            _tappableDatasetLayers.postValue(copy);
        }
    }

    public List<String> getTappableDatasetLayersValue() {
        List<String> value = _tappableDatasetLayers.getValue();
        return value != null ? value : Collections.emptyList();
    }

    public void requestFeatureInspection(String datasetId, int featureIndex) {
        if (datasetId == null || datasetId.isEmpty() || featureIndex < 0) return;
        _featureTapRequest.postValue(new FeatureTapRequest(datasetId, featureIndex, tapSequence.incrementAndGet()));
    }

    public void clearFeatureTapRequest() {
        if (_featureTapRequest.getValue() != null) {
            _featureTapRequest.setValue(null);
        }
    }

    public void setTappedFeature(@Nullable TappedDatasetFeature feature) {
        _tappedFeature.postValue(feature);
    }

    @Nullable
    public TappedDatasetFeature getTappedFeatureValue() {
        return _tappedFeature.getValue();
    }

    public void clearTappedFeature() {
        if (_tappedFeature.getValue() != null) {
            _tappedFeature.postValue(null);
        }
    }

    public void clearInspection() {
        _inspectionState.setValue(null);
        _matchedFeatureCount.setValue(null);
        _featureTapRequest.setValue(null);
        _tappedFeature.setValue(null);
    }
}