import { buildBlockedSegmentList, buildSegmentEvidenceLines, formatConformalUncertaintySummary, summarizeBlockedReasonOverview } from './explanationUtils';

describe('buildSegmentEvidenceLines', () => {
  it('returns a clear unverified warning for partial evidence', () => {
    const lines = buildSegmentEvidenceLines([
      {
        segmentIndex: 0,
        dataOrigin: 'PARTIAL',
        surfaceType: 'UNKNOWN',
        nonPlantableReason: 'surface is rejected for recommendation because the scan is not verified real-source evidence',
        reliabilityScore: 0,
        reliabilityLevel: 'Unverified',
      },
    ]);

    expect(lines[0]).toContain('S0');
    expect(lines[0]).toContain('Unverified');
    expect(lines[0]).toContain('partial');
  });

  it('summarises verified plantable evidence with reliability and probability', () => {
    const lines = buildSegmentEvidenceLines([
      {
        segmentIndex: 2,
        dataOrigin: 'REAL',
        surfaceType: 'PLANTABLE',
        plantableProbability: 0.88,
        reliabilityScore: 92,
        reliabilityLevel: 'High',
        terrainHazard: false,
        externalFloodProne: false,
        externalLandslideProne: false,
        terrainHazardReason: '',
        hazardVerificationSource: 'OVERPASS_OSM_SURFACE',
      },
    ]);

    expect(lines[0]).toContain('S2');
    expect(lines[0]).toContain('88%');
    expect(lines[0]).toContain('High');
    expect(lines[0]).toContain('verified');
  });

  it('mentions evidence agreement when provenance metadata reports it', () => {
    const lines = buildSegmentEvidenceLines([
      {
        segmentIndex: 4,
        dataOrigin: 'REAL',
        surfaceType: 'PLANTABLE',
        plantableProbability: 0.79,
        reliabilityScore: 91,
        reliabilityLevel: 'High',
        provenanceMetadataJson: '{"surfaceAgreement":"surface-evidence-agree"}',
      },
    ]);

    expect(lines[0]).toContain('agree');
  });

  it('surfaces both surface and hazard agreement details from provenance metadata', () => {
    const lines = buildSegmentEvidenceLines([
      {
        segmentIndex: 5,
        dataOrigin: 'REAL',
        surfaceType: 'PLANTABLE',
        plantableProbability: 0.64,
        reliabilityScore: 88,
        reliabilityLevel: 'Medium',
        provenanceMetadataJson: '{"surfaceAgreement":"surface-evidence-agrees","hazardAgreement":"external-signal-available"}',
      },
    ]);

    expect(lines[0]).toContain('surface-evidence-agrees');
    expect(lines[0]).toContain('external-signal-available');
  });

  it('handles provenance metadata that arrives as an object', () => {
    const lines = buildSegmentEvidenceLines([
      {
        segmentIndex: 6,
        dataOrigin: 'REAL',
        surfaceType: 'PLANTABLE',
        plantableProbability: 0.72,
        reliabilityScore: 90,
        reliabilityLevel: 'High',
        provenanceMetadataJson: {
          surfaceAgreement: 'independent-surface-signal-available',
          hazardAgreement: 'external-signal-available',
        },
      },
    ]);

    expect(lines[0]).toContain('independent-surface-signal-available');
    expect(lines[0]).toContain('external-signal-available');
  });

  it('includes concise evidence-source summaries when provenance includes an evidence ledger', () => {
    const lines = buildSegmentEvidenceLines([
      {
        segmentIndex: 7,
        dataOrigin: 'REAL',
        surfaceType: 'PLANTABLE',
        plantableProbability: 0.71,
        reliabilityScore: 89,
        reliabilityLevel: 'High',
        provenanceMetadataJson: {
          surfaceAgreement: 'surface-evidence-agrees',
          hazardAgreement: 'external-signal-available',
          evidenceSources: [
            { kind: 'surface', provider: 'OVERPASS_OSM_SURFACE', status: 'present' },
            { kind: 'hazard', provider: 'WMS_HAZARD', status: 'present' },
          ],
        },
      },
    ]);

    expect(lines[0]).toContain('evidence sources');
    expect(lines[0]).toContain('surface:OVERPASS_OSM_SURFACE');
    expect(lines[0]).toContain('hazard:WMS_HAZARD');
  });

  it('surfaces the concrete request reference from the evidence ledger when available', () => {
    const lines = buildSegmentEvidenceLines([
      {
        segmentIndex: 10,
        dataOrigin: 'REAL',
        surfaceType: 'PLANTABLE',
        plantableProbability: 0.71,
        reliabilityScore: 89,
        reliabilityLevel: 'High',
        provenanceMetadataJson: {
          surfaceAgreement: 'surface-evidence-agrees',
          hazardAgreement: 'external-signal-available',
          evidenceSources: [
            {
              kind: 'hazard',
              provider: 'WMS_HAZARD',
              status: 'present',
              requestReference: 'https://example.test/hazard?lat=12.97&lng=77.59',
            },
          ],
        },
      },
    ]);

    expect(lines[0]).toContain('https://example.test/hazard');
  });

  it('uses a direct recommendation-block reason when the DTO exposes it explicitly', () => {
    const lines = buildSegmentEvidenceLines([
      {
        segmentIndex: 9,
        dataOrigin: 'PARTIAL',
        reliabilityScore: 0,
        reliabilityLevel: 'Unverified',
        recommendationBlocked: true,
        recommendationBlockReason: 'real-source verification is required before recommendation generation',
        provenanceMetadataJson: {
          surfaceAgreement: 'unavailable',
          hazardAgreement: 'heuristic-only',
        },
      },
    ]);

    expect(lines[0]).toContain('real-source verification is required before recommendation generation');
  });

  it('mentions when a segment is blocked by the publication-safe evidence gate', () => {
    const lines = buildSegmentEvidenceLines([
      {
        segmentIndex: 8,
        dataOrigin: 'PARTIAL',
        reliabilityScore: 0,
        reliabilityLevel: 'Unverified',
        recommendationBlocked: true,
        provenanceMetadataJson: {
          surfaceAgreement: 'unavailable',
          hazardAgreement: 'heuristic-only',
        },
      },
    ]);

    expect(lines[0]).toContain('publication-safe evidence gate');
  });

  it('summarises blocked reasons from direct and provenance-ledger fields', () => {
    const summary = summarizeBlockedReasonOverview([
      {
        segmentIndex: 11,
        dataOrigin: 'PARTIAL',
        recommendationBlocked: true,
        recommendationBlockReason: 'real-source verification is required before recommendation generation',
        provenanceMetadataJson: {
          recommendationBlockReason: 'verified real-source evidence is required before a recommendation is shown',
        },
      },
      {
        segmentIndex: 12,
        dataOrigin: 'PARTIAL',
        recommendationBlocked: true,
        provenanceMetadataJson: '{"recommendationBlockReason":"verified real-source evidence is required before a recommendation is shown"}',
      },
    ]);

    expect(summary).toContain('1 segment');
    expect(summary).toContain('1 segment');
    expect(summary).toContain('real-source verification is required before recommendation generation');
    expect(summary).toContain('verified real-source evidence is required before a recommendation is shown');
  });

  it('sorts blocked reasons by most common segment count before rendering', () => {
    const summary = summarizeBlockedReasonOverview([
      {
        segmentIndex: 11,
        dataOrigin: 'PARTIAL',
        recommendationBlocked: true,
        recommendationBlockReason: 'real-source verification is required before recommendation generation',
      },
      {
        segmentIndex: 12,
        dataOrigin: 'PARTIAL',
        recommendationBlocked: true,
        recommendationBlockReason: 'real-source verification is required before recommendation generation',
      },
      {
        segmentIndex: 13,
        dataOrigin: 'PARTIAL',
        recommendationBlocked: true,
        provenanceMetadataJson: '{"recommendationBlockReason":"verified real-source evidence is required before a recommendation is shown"}',
      },
    ]);

    expect(summary.indexOf('2 segments')).toBeLessThan(summary.indexOf('1 segment'));
    expect(summary).toContain('2 segments: real-source verification is required before recommendation generation');
    expect(summary).toContain('1 segment: verified real-source evidence is required before a recommendation is shown');
  });

  it('collapses repeated blocked reasons into a compact one-line summary', () => {
    const summary = summarizeBlockedReasonOverview([
      {
        segmentIndex: 21,
        dataOrigin: 'PARTIAL',
        recommendationBlocked: true,
        recommendationBlockReason: 'real-source verification is required before recommendation generation',
      },
      {
        segmentIndex: 22,
        dataOrigin: 'PARTIAL',
        recommendationBlocked: true,
        recommendationBlockReason: 'real-source verification is required before recommendation generation',
      },
      {
        segmentIndex: 23,
        dataOrigin: 'PARTIAL',
        recommendationBlocked: true,
        recommendationBlockReason: 'real-source verification is required before recommendation generation',
      },
    ]);

    expect(summary).toBe('Blocked reasons: 3 segments: real-source verification is required before recommendation generation');
  });

  it('builds a concise per-segment blocked list when a segment is explicitly refused by the evidence gate', () => {
    const list = buildBlockedSegmentList([
      {
        segmentIndex: 31,
        dataOrigin: 'PARTIAL',
        recommendationBlocked: true,
        recommendationBlockReason: 'real-source verification is required before recommendation generation',
      },
      {
        segmentIndex: 32,
        dataOrigin: 'REAL',
        recommendationBlocked: true,
        provenanceMetadataJson: '{"recommendationBlockReason":"verified real-source evidence is required before a recommendation is shown"}',
      },
    ]);

    expect(list).toEqual(expect.arrayContaining([
      expect.stringContaining('S31: real-source verification is required before recommendation generation'),
      expect.stringContaining('S32: verified real-source evidence is required before a recommendation is shown'),
    ]));
  });

  it('formats ESCA 90% conformal uncertainty, AOA state, and three-way decision cleanly', () => {
    const summary = formatConformalUncertaintySummary({
      conformal90Lower: 0.54,
      conformal90Upper: 0.88,
      insideAoa: true,
      threeWayDecision: 'RECOMMEND',
    });
    expect(summary).toBe('90% CI [54–88%] · Inside AOA · RECOMMEND');
    expect(formatConformalUncertaintySummary({ threeWayDecision: 'RULE_ONLY' })).toBe('RULE_ONLY');
  });
});
