package com.smartlandanalysis.controller;

import com.smartlandanalysis.dto.LandSegmentResponseDTO;
import com.smartlandanalysis.service.LandSegmentService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LandSegmentControllerProvenanceTest {

    @Test
    void controllerExposesProvenanceMetadataInDtoResponses() {
        LandSegmentResponseDTO dto = new LandSegmentResponseDTO(
                1L,
                0,
                12.97,
                77.59,
                100.0,
                2.5,
                "loamy",
                1200.0,
                27.2,
                0.42,
                "FARMLAND",
                "",
                0.9,
                false,
                "PLANTABLE",
                "REAL",
                86,
                "High",
                java.util.List.of(),
                0.1,
                0.85,
                "",
                "recommendation blocked: verified real-source evidence is required before a recommendation is shown",
                false,
                1.0,
                1.0,
                "[]",
                "WMS_HAZARD",
                "{\"surfaceAgreement\":\"surface-evidence-agrees\",\"hazardAgreement\":\"external-signal-available\"}",
                false,
                false,
                false,
                1200.0,
                27.2,
                0.0,
                0.0,
                1L
        );

        LandSegmentService service = new StubLandSegmentService(dto);
        LandSegmentController controller = new LandSegmentController(service);

        List<LandSegmentResponseDTO> generated = controller.generate(1L);
        List<LandSegmentResponseDTO> fetched = controller.get(1L);

        assertNotNull(generated);
        assertEquals(1, generated.size());
        assertNotNull(generated.get(0).getProvenanceMetadataJson());
        assertTrue(generated.get(0).getProvenanceMetadataJson().contains("surface-evidence-agrees"));
        assertTrue(generated.get(0).getProvenanceMetadataJson().contains("external-signal-available"));
        assertTrue(fetched.get(0).getProvenanceMetadataJson().contains("surface-evidence-agrees"));
    }

    private static class StubLandSegmentService extends LandSegmentService {
        private final LandSegmentResponseDTO dto;

        private StubLandSegmentService(LandSegmentResponseDTO dto) {
            super(null, null, null, null);
            this.dto = dto;
        }

        @Override
        public List<LandSegmentResponseDTO> generateSegments(Long landPlotId) {
            return List.of(dto);
        }

        @Override
        public List<LandSegmentResponseDTO> getSegmentsByLandPlot(Long landPlotId) {
            return List.of(dto);
        }
    }
}
