package com.smartlandanalysis.geo.reliability;

import java.util.List;

/**
 * Evidence quality for one scan segment. This is not model accuracy or a
 * probability that a plantation recommendation will succeed.
 */
public record ReliabilityAssessment(
        int score,
        String level,
        List<String> factors
) {}
