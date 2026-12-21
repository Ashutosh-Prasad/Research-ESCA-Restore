package com.smartlandanalysis.plantation.service;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.model.FeatureVector;
import com.smartlandanalysis.plantation.model.PlantProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class MLServiceEscaIntegrationTest {

    private MLService mlService;
    private MockRestServiceServer mockServer;

    @BeforeEach
    void setUp() {
        RestTemplate rt = new RestTemplate();
        mockServer = MockRestServiceServer.createServer(rt);
        mlService = new MLService(rt);
        ReflectionTestUtils.setField(mlService, "mlServiceUrl", "http://esca-ml.local");
    }

    @Test
    void parsesEscaScreenPredictSurvivalAndOptimizePortfolioPayloads() {
        mockServer.expect(once(), requestTo("http://esca-ml.local/esca/screen"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"plantableProbability\":0.812,\"surfaceType\":\"PLANTABLE\",\"beliefPlantable\":0.71,\"plausibilityPlantable\":0.92,\"conflictMassK\":0.08,\"epistemicVacuityTheta\":0.12,\"surfaceDecision\":\"PLANTABLE\"}",
                        MediaType.APPLICATION_JSON));
        mockServer.expect(once(), requestTo("http://esca-ml.local/esca/predict-survival"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"speciesResolved\":\"Tectona grandis\",\"treegoerMatched\":true,\"predictedSurvivalProb\":0.715,\"survivalScore100\":71.5,\"conformal90Lower\":0.51,\"conformal90Upper\":0.89,\"aoaDissimilarityIndex\":0.42,\"insideAoa\":true,\"threeWayDecision\":\"RECOMMEND\"}",
                        MediaType.APPLICATION_JSON));
        mockServer.expect(once(), requestTo("http://esca-ml.local/esca/optimize-portfolio"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"expectedLowerBoundSurvival\":0.52,\"expectedMeanSurvival\":0.69,\"raoTraitDiversity\":0.48,\"allocation\":[{\"species\":\"Tectona grandis\",\"weight\":0.45}]}",
                        MediaType.APPLICATION_JSON));

        MLService.EscaStage0Result stage0 = mlService.screenStage0(Map.of("imperviousScore", 0.05));
        assertEquals(0.812, stage0.plantableProbability(), 1e-6);
        assertEquals(0.08, stage0.conflictMassK(), 1e-6);
        assertEquals("PLANTABLE", stage0.surfaceDecision());

        LandSegment seg = new LandSegment();
        seg.setElevation(320.0);
        PlantProfile teak = new PlantProfile();
        teak.setName("Teak");
        teak.setScientificName("Tectona grandis");
        FeatureVector fv = new FeatureVector(3, 26.5, 1350.0, 4.0, 0.55);

        MLService.EscaSurvivalPrediction pred = mlService.predictSpeciesSurvival(seg, fv, teak);
        assertEquals("Tectona grandis", pred.speciesResolved());
        assertTrue(pred.treegoerMatched());
        assertTrue(pred.insideAoa());
        assertEquals("RECOMMEND", pred.threeWayDecision());

        Map<String, Object> opt = mlService.optimizePortfolio(seg, List.of("Tectona grandis", "Azadirachta indica"), 0.45);
        assertEquals(0.48, ((Number) opt.get("raoTraitDiversity")).doubleValue(), 1e-6);
        mockServer.verify();
    }
}
