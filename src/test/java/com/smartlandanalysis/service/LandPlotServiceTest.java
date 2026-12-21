package com.smartlandanalysis.service;

import com.smartlandanalysis.entity.LandPlot;
import com.smartlandanalysis.entity.User;
import com.smartlandanalysis.exception.CustomException;
import com.smartlandanalysis.repository.LandPlotRepository;
import com.smartlandanalysis.repository.LandSegmentRepository;
import com.smartlandanalysis.repository.SuitabilityResultRepository;
import com.smartlandanalysis.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LandPlotServiceTest {

    @Test
    void createPolygonComputesAreaAndCentroidFromVertices() {
        LandPlotService service = buildService();

        LandPlot plot = new LandPlot();
        plot.setLatitude(0.0);
        plot.setLongitude(0.0);
        plot.setRegionType("POLYGON");
        plot.setPolygonCoordinatesJson("[[12.97,77.59],[12.98,77.59],[12.98,77.60],[12.97,77.60]]");

        var dto = service.createLandPlot(1L, plot);

        assertEquals("POLYGON", dto.getRegionType());
        assertTrue(dto.getArea() > 0.0);
        assertEquals(12.975, dto.getLatitude(), 0.000001);
        assertEquals(77.595, dto.getLongitude(), 0.000001);
    }

    @Test
    void createPolygonRejectsTooFewVertices() {
        LandPlotService service = buildService();

        LandPlot plot = new LandPlot();
        plot.setLatitude(12.97);
        plot.setLongitude(77.59);
        plot.setRegionType("POLYGON");
        plot.setPolygonCoordinatesJson("[[12.97,77.59],[12.98,77.59]]");

        assertThrows(CustomException.class, () -> service.createLandPlot(1L, plot));
    }

    private LandPlotService buildService() {
        LandPlotRepository landPlotRepository = mock(LandPlotRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        LandSegmentRepository landSegmentRepository = mock(LandSegmentRepository.class);
        SuitabilityResultRepository suitabilityResultRepository = mock(SuitabilityResultRepository.class);

        User user = new User();
        user.setName("A");
        user.setEmail("a@b.com");
        user.setRole("USER");

        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(landPlotRepository.save(any(LandPlot.class))).thenAnswer(inv -> inv.getArgument(0));

        return new LandPlotService(
                landPlotRepository,
                userRepository,
                landSegmentRepository,
                suitabilityResultRepository
        );
    }
}
