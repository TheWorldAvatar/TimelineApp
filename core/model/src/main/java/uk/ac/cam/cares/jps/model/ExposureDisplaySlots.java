package uk.ac.cam.cares.jps.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Which datasets are drawn on the map, and in which colour.
 *
 * The map can show up to {@link #MAX_SLOTS} datasets at once. Each dataset sits in a fixed "slot", and each slot
 * has its own colour. A dataset keeps its slot (and so its colour) for as long as it stays selected, so
 * unticking one dataset never changes the colour of the others.
 *
 * A selection is a list of exactly MAX_SLOTS entries; an empty string means "slot free". Entries are dataset
 * table names, e.g. ["hawker_centre", "", "dengue_clusters"]. It is saved as the comma separated string
 * "hawker_centre,,dengue_clusters".
 */
public final class ExposureDisplaySlots {

    public static final int MAX_SLOTS = 3;

    /** One colour per slot (orange, blue, purple). Chosen to stay distinguishable from each other on the map. */
    public static final String[] COLOURS = {"#FF6B35", "#1E88E5", "#8E24AA"};

    private static final String RASTER_SUFFIX = "_raster";

    private ExposureDisplaySlots() {}

    /** A list of MAX_SLOTS empty slots. */
    public static List<String> empty() {
        return parse(null);
    }

    /** Parses the saved string. Always returns exactly MAX_SLOTS entries, with duplicates blanked. */
    public static List<String> parse(String serialized) {
        List<String> slots = new ArrayList<>();
        String[] parts = serialized == null ? new String[0] : serialized.split(",", -1);
        for (int i = 0; i < MAX_SLOTS; i++) {
            String id = i < parts.length ? parts[i].trim() : "";
            if (!id.isEmpty() && slots.contains(id)) id = "";
            slots.add(id);
        }
        return slots;
    }

    public static String serialize(List<String> slots) {
        return String.join(",", parse(String.join(",", slots)));
    }

    /** @return index of the first empty slot, or -1 if all slots are taken */
    public static int firstFreeSlot(List<String> slots) {
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i).isEmpty()) return i;
        }
        return -1;
    }

    /** @return the slot holding this dataset, or -1 if it is not selected */
    public static int slotOf(List<String> slots, String datasetId) {
        return slots.indexOf(datasetId);
    }

    public static int countSelected(List<String> slots) {
        int n = 0;
        for (String id : slots) if (!id.isEmpty()) n++;
        return n;
    }

    /** Returns true if this dataset is configured as a raster (WMS) layer rather than vector (WFS). */
    public static boolean isRaster(String datasetId) {
        if (datasetId == null) return false;
        String normalized = datasetId.trim().toLowerCase(Locale.ROOT);
        for (ExposureCalculationPreset preset : ExposureCalculationPreset.getAllPresets()) {
            if (preset.getTableName().equals(normalized)) {
                return preset.isRaster();
            }
        }
        return false;
    }
}
