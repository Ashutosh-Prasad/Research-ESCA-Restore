package com.smartlandanalysis.geo.service;

import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.model.RawGeoData;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;

class GeoDataServiceWireMockIntegrationTest {

    private WireMockServer wire;

    @BeforeEach
    void startWire() {
        wire = new WireMockServer(0);
        wire.start();
    }

    @AfterEach
    void stopWire() {
        if (wire != null && wire.isRunning()) wire.stop();
    }

    /**
     * RestTemplate that rewrites known external hostnames to the WireMock base URL.
     */
    static final class RewritingRestTemplate extends RestTemplate {
        private final String wireBase;

        RewritingRestTemplate(String wireBase) {
            super();
            this.wireBase = wireBase;
        }

        @Override
        public <T> T getForObject(String url, Class<T> responseType, Object... uriVariables) {
            String rewritten = url
                    .replace("https://api.open-meteo.com", wireBase)
                    .replace("https://rest.isric.org", wireBase)
                    .replace("https://overpass-api.de", wireBase)
                    .replace("https://power.larc.nasa.gov", wireBase)
                    .replace("https://api.open-elevation.com", wireBase);
            return super.getForObject(rewritten, responseType, uriVariables);
        }

        @Override
        public <T> T getForObject(java.net.URI uri, Class<T> responseType) {
            return getForObject(uri.toString(), responseType);
        }
    }

    @Test
    void wiremockApisReturnRealDataWhenAvailable() {
        String base = "http://localhost:" + wire.port();

        // Open-Meteo
        wire.stubFor(get(urlPathEqualTo("/v1/forecast"))
                .willReturn(aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"daily\":{\"precipitation_sum\":[8.0,9.0,10.0],\"temperature_2m_mean\":[26.0,26.5,26.2]}}")));

        // Open-Elevation
        wire.stubFor(get(urlPathEqualTo("/api/v1/lookup"))
                .willReturn(aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"results\":[{\"elevation\":100.0}]}")));

        // SoilGrids (mimic structure used by existing unit tests)
        wire.stubFor(get(urlPathEqualTo("/soilgrids/v2.0/properties/query"))
                .willReturn(aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"properties\":{\"layers\":[{\"depths\":[{\"values\":{\"mean\":200}}]}]}}")));

        // Overpass
        wire.stubFor(get(urlPathEqualTo("/api/interpreter"))
                .willReturn(aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"elements\":[{\"tags\":{\"landuse\":\"farmland\"}}]}")));

        // NASA POWER
        wire.stubFor(get(urlPathEqualTo("/api/temporal/climatology/point"))
                .willReturn(aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"properties\":{\"parameter\":{\"T2M\":{\"ANN\":26.0},\"PRECTOTCORR\":{\"ANN\":2.0}}}}")));

        RestTemplate rt = new RewritingRestTemplate(base);
        GeoDataService svc = new GeoDataService(rt);
        svc.setUseRealApis(true);
        // Ensure probe is disabled for this test instance (explicit)
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "realApiProbeEnabled", false);

        RawGeoData r = svc.fetchData(new GeoCoordinate(12.9716, 77.5946));

        // When all upstreams are available via WireMock, annual rainfall should match the stubbed sum (27.0)
        assertEquals(27.0, r.getAnnualRainfallMm(), 0.001);
    }

    @Test
    void openMeteoFailureProducesPartialFallback() {
        String base = "http://localhost:" + wire.port();

        // Open-Meteo returns 500
        wire.stubFor(get(urlPathEqualTo("/v1/forecast"))
                .willReturn(aResponse().withStatus(500)));

        // Provide minimal responses for other endpoints so fallback decision is driven by Open-Meteo
        wire.stubFor(get(urlPathEqualTo("/api/v1/lookup"))
                .willReturn(aResponse().withStatus(200).withBody("{\"results\":[{\"elevation\":100.0}]}")));
        wire.stubFor(get(urlPathEqualTo("/soilgrids/v2.0/properties/query"))
                .willReturn(aResponse().withStatus(200).withBody("{\"properties\":{\"layers\":[{\"depths\":[{\"values\":{\"mean\":200}}]}]}}")));
        wire.stubFor(get(urlPathEqualTo("/api/interpreter"))
                .willReturn(aResponse().withStatus(200).withBody("{\"elements\":[]}")));
        wire.stubFor(get(urlPathEqualTo("/api/temporal/climatology/point"))
                .willReturn(aResponse().withStatus(200).withBody("{\"properties\":{\"parameter\":{\"T2M\":{\"ANN\":26.0},\"PRECTOTCORR\":{\"ANN\":2.0}}}}")));

        RestTemplate rt = new RewritingRestTemplate(base);
        GeoDataService svc = new GeoDataService(rt);
        svc.setUseRealApis(true);
        // enable probe so Open-Meteo failure short-circuits
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "realApiProbeEnabled", true);

        RawGeoData r = svc.fetchData(new GeoCoordinate(12.9716, 77.5946));

        assertEquals("PARTIAL", r.getDataOrigin());
    }
}
