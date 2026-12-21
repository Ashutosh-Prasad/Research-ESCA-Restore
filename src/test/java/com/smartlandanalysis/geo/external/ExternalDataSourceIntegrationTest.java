package com.smartlandanalysis.geo.external;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.service.ThirdPartyVerificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * HTTP-contract and fail-closed verification tests for ESA WorldCover,
 * JRC Global Surface Water, and ThirdPartyVerificationService using MockRestServiceServer.
 */
@SpringBootTest
@ActiveProfiles("test")
public class ExternalDataSourceIntegrationTest {

    @Autowired
    private EsaWorldCoverClient autowiredEsaClient;

    @Autowired
    private JrcGlobalSurfaceWaterClient autowiredJrcClient;

    private RestTemplate testRestTemplate;
    private MockRestServiceServer mockServer;
    private EsaWorldCoverClient esaWorldCoverClient;
    private JrcGlobalSurfaceWaterClient jrcWaterClient;
    private ThirdPartyVerificationService verificationService;

    @BeforeEach
    public void setUp() {
        assertNotNull(autowiredEsaClient);
        assertNotNull(autowiredJrcClient);

        testRestTemplate = new RestTemplate();
        mockServer = MockRestServiceServer.createServer(testRestTemplate);

        esaWorldCoverClient = new EsaWorldCoverClient(testRestTemplate);
        ReflectionTestUtils.setField(esaWorldCoverClient, "esaWorldCoverEnabled", true);
        ReflectionTestUtils.setField(esaWorldCoverClient, "esaEndpoint", "http://eo-proxy.local/worldcover");
        ReflectionTestUtils.setField(esaWorldCoverClient, "esaApiKey", "");

        jrcWaterClient = new JrcGlobalSurfaceWaterClient(testRestTemplate);
        ReflectionTestUtils.setField(jrcWaterClient, "jrcWaterEnabled", true);
        ReflectionTestUtils.setField(jrcWaterClient, "jrcEndpoint", "http://eo-proxy.local/jrc-gsw");

        verificationService = new ThirdPartyVerificationService(esaWorldCoverClient, jrcWaterClient);
        ReflectionTestUtils.setField(verificationService, "realOutcomeValidationApproved", false);
        ReflectionTestUtils.setField(verificationService, "externalSurfaceEnabled", false);
        ReflectionTestUtils.setField(verificationService, "externalHazardEnabled", false);
        ReflectionTestUtils.setField(verificationService, "copernicusEnabled", false);
        ReflectionTestUtils.setField(verificationService, "jrcEnabled", false);
    }

    @Test
    public void testEsaWorldCoverBuildingFromHttp() {
        mockServer.expect(once(), requestTo(containsString("http://eo-proxy.local/worldcover")))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "{\"landCoverClass\":50,\"classification\":\"built-up\",\"reliability\":0.85}",
                        MediaType.APPLICATION_JSON));

        EsaWorldCoverClient.EsaWorldCoverResult result =
                esaWorldCoverClient.querySurfaceClass(13.0019, 77.5965);

        mockServer.verify();
        assertTrue(result.available);
        assertEquals(50, result.landCoverClass);
        assertEquals("built-up", result.classification);
        assertEquals(0.85, result.reliability, 1e-6);
    }

    @Test
    public void testEsaWorldCoverWaterAndStacFailClosed() {
        mockServer.expect(once(), requestTo(containsString("http://eo-proxy.local/worldcover")))
                .andRespond(withSuccess("{\"landCoverClass\":80}", MediaType.APPLICATION_JSON));
        mockServer.expect(once(), requestTo("https://planetarycomputer.microsoft.com/api/stac/v1/search"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"type\":\"FeatureCollection\",\"features\":[{\"id\":\"ESA_WorldCover_10m_2021\",\"properties\":{}}]}",
                        MediaType.APPLICATION_JSON));

        EsaWorldCoverClient.EsaWorldCoverResult waterRes =
                esaWorldCoverClient.querySurfaceClass(21.8145, 73.1460);
        assertTrue(waterRes.available);
        assertEquals("water", waterRes.classification);

        // STAC item metadata without decoded raster class fails closed rather than fabricating a class
        EsaWorldCoverClient stacClient = new EsaWorldCoverClient(testRestTemplate);
        ReflectionTestUtils.setField(stacClient, "esaWorldCoverEnabled", true);
        ReflectionTestUtils.setField(stacClient, "esaEndpoint", "https://planetarycomputer.microsoft.com/api/stac/v1/search");

        EsaWorldCoverClient.EsaWorldCoverResult stacRes = stacClient.querySurfaceClass(23.18, 77.41);
        mockServer.verify();
        assertFalse(stacRes.available);
        assertTrue(stacRes.reason.contains("raster verification"));
    }

    @Test
    public void testEsaWorldCoverServerErrorFailsClosed() {
        mockServer.expect(once(), requestTo(containsString("http://eo-proxy.local/worldcover")))
                .andRespond(withServerError());

        EsaWorldCoverClient.EsaWorldCoverResult result =
                esaWorldCoverClient.querySurfaceClass(13.0, 77.5);

        mockServer.verify();
        assertFalse(result.available);
        assertTrue(result.reason.contains("failed"));
    }

    @Test
    public void testEsaWorldCoverClassificationMapping() {
        assertEquals("forest", esaWorldCoverClient.classifyEsaCode(10));
        assertEquals("shrubland", esaWorldCoverClient.classifyEsaCode(20));
        assertEquals("herbaceous", esaWorldCoverClient.classifyEsaCode(30));
        assertEquals("cropland", esaWorldCoverClient.classifyEsaCode(40));
        assertEquals("built-up", esaWorldCoverClient.classifyEsaCode(50));
        assertEquals("barren", esaWorldCoverClient.classifyEsaCode(60));
        assertEquals("water", esaWorldCoverClient.classifyEsaCode(80));
        assertEquals("unknown", esaWorldCoverClient.classifyEsaCode(999));
    }

    @Test
    public void testJrcWaterHazardFromHttpAndFailClosedOnError() {
        mockServer.expect(once(), requestTo(containsString("http://eo-proxy.local/jrc-gsw")))
                .andRespond(withSuccess("{\"waterOccurrence\":95,\"reliability\":0.90}", MediaType.APPLICATION_JSON));
        mockServer.expect(once(), requestTo(containsString("http://eo-proxy.local/jrc-gsw")))
                .andRespond(withServerError());

        JrcGlobalSurfaceWaterClient.JrcWaterResult floodRes =
                jrcWaterClient.queryWaterHazard(21.8145, 73.1460);
        assertTrue(floodRes.available);
        assertEquals(95, floodRes.waterOccurrence);
        assertEquals(1, floodRes.hazardClassification);
        assertEquals("flood", jrcWaterClient.getHazardStatus(floodRes.waterOccurrence));

        JrcGlobalSurfaceWaterClient.JrcWaterResult failRes =
                jrcWaterClient.queryWaterHazard(13.0, 77.5);
        mockServer.verify();
        assertFalse(failRes.available);
    }

    @Test
    public void testMultiSourceAgreementAndAuditTrail() {
        ReflectionTestUtils.setField(verificationService, "externalSurfaceEnabled", true);
        ReflectionTestUtils.setField(verificationService, "externalHazardEnabled", true);

        mockServer.expect(once(), requestTo(containsString("http://eo-proxy.local/worldcover")))
                .andRespond(withSuccess("{\"landCoverClass\":80,\"classification\":\"water\"}", MediaType.APPLICATION_JSON));
        mockServer.expect(once(), requestTo(containsString("http://eo-proxy.local/jrc-gsw")))
                .andRespond(withSuccess("{\"waterOccurrence\":92}", MediaType.APPLICATION_JSON));

        LandSegment segment = new LandSegment();
        segment.setId(5L);
        segment.setSegmentLat(21.8145);
        segment.setSegmentLng(73.1460);
        segment.setLandUseType("water");
        segment.setSurfaceType("water");
        segment.setPlantableProbability(0.0);
        segment.setPlantableAreaFraction(0.0);

        ThirdPartyVerificationService.VerificationResult result =
                verificationService.verifySegmentAgainstThirdParties(segment);

        mockServer.verify();
        assertNotNull(result);
        assertEquals(3, result.sourcesAvailableCount);
        assertTrue(result.agreementRatio >= 0.66);
        assertTrue(result.confidenceScore >= 0.60);
        assertEquals(result.confidenceScore, result.sourceEvidenceReliability, 1e-6);
        for (ThirdPartyVerificationService.SourceEvidence ev : result.evidenceSources) {
            if (ev.available) {
                assertNotNull(ev.requestReference);
            }
        }
    }

    @Test
    public void testExternalDataDisabledUsesOnlyOsm() {
        ReflectionTestUtils.setField(esaWorldCoverClient, "esaWorldCoverEnabled", false);
        ReflectionTestUtils.setField(jrcWaterClient, "jrcWaterEnabled", false);

        LandSegment segment = new LandSegment();
        segment.setId(6L);
        segment.setSegmentLat(13.0019);
        segment.setSegmentLng(77.5965);
        segment.setSurfaceType("building");

        ThirdPartyVerificationService.VerificationResult result =
                verificationService.verifySegmentAgainstThirdParties(segment);

        assertEquals(1, result.sourcesAvailableCount);
        assertEquals(0.5, result.confidenceScore, 1e-6);
    }
}
