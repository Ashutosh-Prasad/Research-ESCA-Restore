import { buildSegmentGeoRows } from './exportUtils';

describe('buildSegmentGeoRows', () => {
  test('includes exact coordinates, node points, and provenance details', () => {
    const segment = {
      segmentIndex: 7,
      segmentLat: 12.9716,
      segmentLng: 77.5946,
      elevation: 100.2,
      slope: 2.5,
      soilType: 'loamy',
      landUseType: 'FARMLAND',
      surfaceType: 'PLANTABLE',
      terrainHazard: false,
      terrainHazardReason: '',
      rainfall: 1200,
      temperature: 27.2,
      vegetationIndex: 0.42,
      dataConfidence: 0.9,
      plantableProbability: 0.86,
      imperviousScore: 0.1,
      nonPlantableReason: '',
      recommendationBlocked: true,
      recommendationBlockReason: 'real-source verification is required before recommendation generation',
      hazardVerificationSource: 'WMS_HAZARD',
      provenanceMetadataJson: '{"surfaceValidationSource":"OVERPASS_OSM_SURFACE","terrainValidationSource":"OPEN_ELEVATION_GRADIENT","hazardVerificationSource":"WMS_HAZARD","surfaceAgreement":"surface-evidence-agrees","hazardAgreement":"external-signal-available","recommendationBlockReason":"real-source verification is required before recommendation generation"}',
      nodePointsJson: '[{"lat":12.971601,"lng":77.594601,"priority":1}]',
      reliabilityScore: 85,
      reliabilityLevel: 'High',
    };

    const { headers, rows } = buildSegmentGeoRows([segment], true);

    expect(headers).toContain('Segment Index');
    expect(headers).toContain('Lat');
    expect(headers).toContain('Lng');
    expect(headers).toContain('Node Count');
    expect(headers).toContain('Node Points');
    expect(headers).toContain('Provenance');

    expect(rows[0][0]).toBe(7);
    expect(rows[0][1]).toBe('12.971600');
    expect(rows[0][2]).toBe('77.594600');
    expect(rows[0][headers.indexOf('Node Count')]).toBe(1);
    expect(rows[0][headers.indexOf('Node Points')]).toBe('12.971601, 77.594601');
    expect(rows[0][headers.indexOf('Provenance')]).toContain('OVERPASS_OSM_SURFACE');
    expect(rows[0][headers.indexOf('Provenance')]).toContain('OPEN_ELEVATION_GRADIENT');
    expect(rows[0][headers.indexOf('Provenance')]).toContain('surface-evidence-agrees');
    expect(rows[0][headers.indexOf('Provenance')]).toContain('external-signal-available');
    expect(rows[0][headers.indexOf('Provenance')]).toContain('real-source verification is required before recommendation generation');
  });

  test('preserves concrete evidence request references in the provenance summary', () => {
    const segment = {
      segmentIndex: 8,
      segmentLat: 12.9716,
      segmentLng: 77.5946,
      elevation: 100.2,
      slope: 2.5,
      soilType: 'loamy',
      landUseType: 'FARMLAND',
      surfaceType: 'PLANTABLE',
      terrainHazard: false,
      terrainHazardReason: '',
      rainfall: 1200,
      temperature: 27.2,
      vegetationIndex: 0.42,
      dataConfidence: 0.9,
      plantableProbability: 0.86,
      imperviousScore: 0.1,
      nonPlantableReason: '',
      recommendationBlocked: true,
      recommendationBlockReason: 'real-source verification is required before recommendation generation',
      hazardVerificationSource: 'WMS_HAZARD',
      provenanceMetadataJson: '{"surfaceValidationSource":"OVERPASS_OSM_SURFACE","terrainValidationSource":"OPEN_ELEVATION_GRADIENT","hazardVerificationSource":"WMS_HAZARD","surfaceAgreement":"surface-evidence-agrees","hazardAgreement":"external-signal-available","evidenceSources":[{"kind":"hazard","provider":"WMS_HAZARD","requestReference":"https://example.test/hazard?lat=12.97&lng=77.59"}],"recommendationBlockReason":"real-source verification is required before recommendation generation"}',
      nodePointsJson: '[{"lat":12.971601,"lng":77.594601,"priority":1}]',
      reliabilityScore: 85,
      reliabilityLevel: 'High',
    };

    const { headers, rows } = buildSegmentGeoRows([segment], true);
    expect(rows[0][headers.indexOf('Provenance')]).toContain('https://example.test/hazard');
  });
});
