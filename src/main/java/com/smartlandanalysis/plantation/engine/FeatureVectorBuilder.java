package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.model.FeatureVector;
import org.springframework.stereotype.Component;

/**
 * FeatureVectorBuilder — converts a LandSegment entity into a numeric
 * FeatureVector suitable for ML model input and engine scoring.
 *
 * Encoding decisions:
 *   Soil type is ordinally encoded (clay=1, sandy=2, loamy=3, unknown=0)
 *   rather than one-hot encoded because the current RandomForest model
 *   and KMeans cluster model both accept this compact representation.
 *   Future models requiring one-hot encoding should extend this class.
 */
@Component
public class FeatureVectorBuilder {

    public FeatureVector build(LandSegment segment) {
        return new FeatureVector(
                encodeSoilType(segment.getSoilType()),
                segment.getTemperature(),
                segment.getRainfall(),
                segment.getSlope(),
                segment.getVegetationIndex()
        );
    }

    /**
     * Maps soil type string to ordinal integer code.
     * "unknown" and null → 0 (neutral / missing).
     */
    public int encodeSoilType(String soilType) {
        if (soilType == null) return 0;
        return switch (soilType.toLowerCase().trim()) {
            case "clay"  -> 1;
            case "sandy" -> 2;
            case "loamy" -> 3;
            default      -> 0;
        };
    }
}
