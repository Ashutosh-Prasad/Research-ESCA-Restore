export const parseNodePoints = (nodePointsJson) => {
  if (!nodePointsJson) return [];
  try {
    const parsed = JSON.parse(nodePointsJson);
    return Array.isArray(parsed) ? parsed : [];
  } catch (e) {
    return [];
  }
};

export const buildSegmentGeoRows = (segments, includeNonPlantable = false) => {
  const headers = [
    'Segment Index',
    'Lat',
    'Lng',
    'Elevation (m)',
    'Slope (°)',
    'Soil Type',
    'Land Use',
    'Surface Type',
  ];

  if (includeNonPlantable) {
    headers.push('Plantable %', 'Impervious Score', 'Non-Plantable Reason', 'Recommendation Blocked', 'Block Reason');
  }

  headers.push(
    'Hazard',
    'Hazard Reason',
    'Rainfall (mm)',
    'Temp (°C)',
    'NDVI',
    'Confidence',
    'Node Count',
    'Node Points',
    'Reliability',
    'Provenance'
  );

  const rows = segments.map((s) => {
    const nodePoints = parseNodePoints(s.nodePointsJson);
    const provenance = (() => {
      if (!s.provenanceMetadataJson) return s.recommendationBlockReason || '';
      try {
        const metadata = JSON.parse(s.provenanceMetadataJson);
        const summaryPieces = [];
        if (metadata.surfaceValidationSource) summaryPieces.push(`surface:${metadata.surfaceValidationSource}`);
        if (metadata.terrainValidationSource) summaryPieces.push(`terrain:${metadata.terrainValidationSource}`);
        if (metadata.hazardVerificationSource) summaryPieces.push(`hazard:${metadata.hazardVerificationSource}`);
        if (metadata.surfaceAgreement) summaryPieces.push(`surfaceAgreement:${metadata.surfaceAgreement}`);
        if (metadata.hazardAgreement) summaryPieces.push(`hazardAgreement:${metadata.hazardAgreement}`);
        const evidenceSources = Array.isArray(metadata.evidenceSources) ? metadata.evidenceSources : [];
        evidenceSources.forEach((source) => {
          if (source?.requestReference) {
            summaryPieces.push(`requestReference:${source.requestReference}`);
          }
        });
        if (metadata.recommendationBlockReason) summaryPieces.push(`recommendationBlockReason:${metadata.recommendationBlockReason}`);
        else if (s.recommendationBlockReason) summaryPieces.push(`recommendationBlockReason:${s.recommendationBlockReason}`);
        return summaryPieces.join(' | ') || s.recommendationBlockReason || '';
      } catch {
        return s.recommendationBlockReason || s.provenanceMetadataJson;
      }
    })();

    const row = [
      s.segmentIndex,
      s.segmentLat?.toFixed(6),
      s.segmentLng?.toFixed(6),
      s.elevation?.toFixed(1),
      s.slope?.toFixed(2),
      s.soilType,
      s.landUseType || 'UNKNOWN',
      s.surfaceType || 'UNKNOWN',
    ];

    if (includeNonPlantable) {
      row.push(
        typeof s.plantableProbability === 'number' ? Math.round(s.plantableProbability * 100) : '',
        s.imperviousScore?.toFixed?.(2) ?? '',
        s.nonPlantableReason || '',
        s.recommendationBlocked ? 'YES' : 'NO',
        s.recommendationBlockReason || ''
      );
    }

    row.push(
      s.terrainHazard ? 'YES' : 'NO',
      s.terrainHazardReason || '',
      s.rainfall?.toFixed(0),
      s.temperature?.toFixed(1),
      s.vegetationIndex?.toFixed(3),
      s.dataConfidence?.toFixed(2),
      nodePoints.length,
      nodePoints.map((node) => `${Number(node.lat).toFixed(6)}, ${Number(node.lng).toFixed(6)}`).join(' | '),
      `${s.reliabilityScore ?? 0}% ${s.reliabilityLevel || 'Unverified'}`,
      provenance
    );

    return row;
  });

  return { headers, rows };
};
