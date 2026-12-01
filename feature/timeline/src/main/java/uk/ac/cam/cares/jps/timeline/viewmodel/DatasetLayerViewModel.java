package uk.ac.cam.cares.jps.timeline.viewmodel;

import android.graphics.Bitmap;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import uk.ac.cam.cares.jps.data.DatasetLayerRepository;
import uk.ac.cam.cares.jps.model.ExposureDisplaySlots;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

/**
 * Loads the data for the datasets shown on the map. Several datasets can be shown at once (see
 * ExposureDisplaySlots), so instead of one "current dataset" this exposes everything loaded so far as maps:
 * dataset id -> GeoJSON (vector datasets) and dataset id -> image (raster datasets).
 *
 * Each LiveData always holds the complete current state, so it does not matter if several loads finish close
 * together and LiveData merges the updates: the observer simply looks at the map and paints what is there.
 */
@HiltViewModel
public class DatasetLayerViewModel extends ViewModel {

    private final DatasetLayerRepository datasetLayerRepository;
    private final Object lock = new Object();

    // Vector datasets: small and static, so every one that was loaded is kept.
    private final Map<String, String> geoJsonCache = new HashMap<>();
    private final MutableLiveData<Map<String, String>> _geoJsonById = new MutableLiveData<>(new HashMap<>());

    // Raster datasets: each image is around 12 MB, so only the rasters that are currently selected are kept
    // (at most 3, see retainRasters). Switching back to an unselected raster downloads it again.
    private final Map<String, Bitmap> rasterCache = new HashMap<>();
    private final MutableLiveData<Map<String, Bitmap>> _rasterById = new MutableLiveData<>(new HashMap<>());

    private final Set<String> pendingIds = new HashSet<>();   // requests currently running (vector and raster)
    private final MutableLiveData<Throwable> _error = new MutableLiveData<>();

    /** Dataset id -> GeoJSON for every vector dataset loaded so far. */
    public LiveData<Map<String, String>> geoJsonById = _geoJsonById;
    /** Dataset id -> rendered image for every selected raster dataset loaded so far. */
    public LiveData<Map<String, Bitmap>> rasterById = _rasterById;
    public LiveData<Throwable> error = _error;

    @Inject
    public DatasetLayerViewModel(DatasetLayerRepository datasetLayerRepository) {
        this.datasetLayerRepository = datasetLayerRepository;
    }

    /** True if this dataset id is a raster layer (GeoServer name ends in "_raster"). */
    public static boolean isRasterDataset(String datasetId) {
        return ExposureDisplaySlots.isRaster(datasetId);
    }

    /** Vector datasets: fetch the GeoJSON unless we already have it or are already fetching it. */
    public void loadDataset(String datasetId) {
        if (datasetId == null || datasetId.isEmpty()) return;
        synchronized (lock) {
            if (geoJsonCache.containsKey(datasetId) || !pendingIds.add(datasetId)) return;
        }

        datasetLayerRepository.getDatasetLayer(datasetId, new RepositoryCallback<>() {
            @Override
            public void onSuccess(String result) {
                synchronized (lock) {
                    pendingIds.remove(datasetId);
                    geoJsonCache.put(datasetId, result);
                    _geoJsonById.postValue(new HashMap<>(geoJsonCache));
                }
            }

            @Override
            public void onFailure(Throwable error) {
                synchronized (lock) { pendingIds.remove(datasetId); }
                _error.postValue(error);
            }
        });
    }

    /**
     * Raster datasets: fetch the rendered image unless we already have it or are already fetching it.
     *
     * @param bbox {minLon, minLat, maxLon, maxLat} in WGS84 degrees
     */
    public void loadRaster(String datasetId, double[] bbox) {
        if (datasetId == null || datasetId.isEmpty()) return;
        synchronized (lock) {
            if (rasterCache.containsKey(datasetId) || !pendingIds.add(datasetId)) return;
        }

        datasetLayerRepository.getRasterOverlay(datasetId, bbox, new RepositoryCallback<>() {
            @Override
            public void onSuccess(Bitmap result) {
                synchronized (lock) {
                    pendingIds.remove(datasetId);
                    rasterCache.put(datasetId, result);
                    _rasterById.postValue(new HashMap<>(rasterCache));
                }
            }

            @Override
            public void onFailure(Throwable error) {
                synchronized (lock) { pendingIds.remove(datasetId); }
                _error.postValue(error);
            }
        });
    }

    /** Drops every cached raster that is not in {@code keep}, to free memory. Call with the selected rasters. */
    public void retainRasters(Set<String> keep) {
        synchronized (lock) {
            if (rasterCache.keySet().retainAll(keep)) {
                _rasterById.postValue(new HashMap<>(rasterCache));
            }
        }
    }
}
