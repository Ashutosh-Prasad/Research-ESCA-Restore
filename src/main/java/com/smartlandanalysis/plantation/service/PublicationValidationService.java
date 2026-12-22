package com.smartlandanalysis.plantation.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reports the current publication-readiness gates without converting evidence
 * reliability into a predictive accuracy claim.
 */
@Service
public class PublicationValidationService {

    @Value("${ml.suitability.enabled:false}")
    private boolean suitabilityMlEnabled;

    @Value("${real-outcome-validation.approved:false}")
    private boolean realOutcomeValidationApproved;

    @Value("${real-outcome-validation.dataset-validated:false}")
    private boolean realOutcomeDatasetValidated;

    @Value("${surface.secondary.enabled:false}")
    private boolean secondarySurfaceEnabled;

    @Value("${surface.external.enabled:false}")
    private boolean externalSurfaceEnabled;

    @Value("${hazard.external.enabled:false}")
    private boolean externalHazardEnabled;

    @Value("${hazard.wms.enabled:false}")
    private boolean wmsHazardEnabled;

    public boolean isMlScoringAllowed() {
        return suitabilityMlEnabled
                && realOutcomeValidationApproved
                && realOutcomeDatasetValidated;
    }

    public Map<String, Object> getValidationStatus() {
        boolean independentSurfaceConfigured = secondarySurfaceEnabled || externalSurfaceEnabled;
        boolean hazardVerificationConfigured = externalHazardEnabled || wmsHazardEnabled;
        boolean publicationMlAllowed = isMlScoringAllowed();
        boolean thirdPartyVerificationConfigured = independentSurfaceConfigured && hazardVerificationConfigured;

        List<String> confidenceBasis = List.of(
                "source-evidence reliability from live-source availability and agreement",
                "data-confidence penalties from climate cross-validation disagreements",
                "publication-safe recommendation blocking for unverified or partial scans");

        List<String> blockers = new ArrayList<>();
        if (!realOutcomeValidationApproved) {
            blockers.add("real-outcome validation is not approved; predictive accuracy claims remain blocked");
        }
        if (!realOutcomeDatasetValidated) {
            blockers.add("the approved real-outcome dataset validation evidence is absent");
        }
        if (!independentSurfaceConfigured) {
            blockers.add("independent surface evidence is not configured");
        }
        if (!hazardVerificationConfigured) {
            blockers.add("third-party hazard evidence is not configured");
        }

        Map<String, Object> hierarchicalGates = new LinkedHashMap<>();
        hierarchicalGates.put("simulationBenchmarkReady", false);
        hierarchicalGates.put("independentReferenceValidationReady", false);
        hierarchicalGates.put("empiricalOutcomeValidationReady", false);
        hierarchicalGates.put("fullPublicationReady", false);

        Map<String, Object> status = new LinkedHashMap<>();
        status.put("statusDate", LocalDate.now().toString());
        status.put("publicationMlAllowed", publicationMlAllowed);
        status.put("suitabilityMlEnabled", suitabilityMlEnabled);
        status.put("realOutcomeValidationApproved", realOutcomeValidationApproved);
        status.put("realOutcomeDatasetValidated", realOutcomeDatasetValidated);
        status.put("thirdPartyVerificationConfigured", thirdPartyVerificationConfigured);
        status.put("independentSurfaceConfigured", independentSurfaceConfigured);
        status.put("hazardVerificationConfigured", hazardVerificationConfigured);
        status.put("hierarchicalGates", hierarchicalGates);
        status.put("confidenceMetricName", "Source-evidence reliability");
        status.put("confidenceMetricDescription",
                "Shown per segment as evidence quality; it is not model accuracy or field accuracy.");
        status.put("accuracyClaimStatus", publicationMlAllowed
                ? "Allowed only for approved real-outcome evaluation outputs."
                : "Blocked until an audited real-outcome dataset with geographic holdout is approved.");
        status.put("approvedDataset", "ml/plantability_dataset.csv");
        status.put("approvedDatasetLimit",
                "OSM-derived weak labels for surface-classification research only; not field-survey ground truth.");
        status.put("confidenceBasis", confidenceBasis);
        status.put("blockers", blockers);
        return status;
    }

    /**
     * Exposes live-deployment validation status (remains fail-closed by default
     * until deployment gates are explicitly approved, separate from offline
     * open-access ESCA-Restore research artifacts in ml/artifacts/esca/).
     */
    public Map<String, Object> getEmpiricalValidationSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("status", "BLOCKED");
        summary.put("trainingReady", false);
        summary.put("metrics", null);
        summary.put("reason",
                "Fail-closed deployment gate active (real-outcome-validation.approved=false); offline open-access ESCA-Restore research artifacts reside separately in ml/artifacts/esca/.");
        return summary;
    }
}
