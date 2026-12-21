const HARD_NON_PLANTABLE_SURFACES = [
  'WATER', 'ROAD', 'BUILDING', 'CONCRETE', 'ASPHALT', 'TARMAC',
  'PAVEMENT', 'ROOF', 'URBAN', 'RAIL', 'INDUSTRIAL',
];

export const hardNonPlantableSurface = (surfaceType) => {
  const value = (surfaceType || '').toUpperCase();
  return HARD_NON_PLANTABLE_SURFACES.some(type => value.includes(type));
};

export const segmentBoundaryStyle = (segment, feasible) => {
  const surfaceType = segment?.surfaceType || 'UNKNOWN';
  const plantableFraction = typeof segment?.plantableAreaFraction === 'number'
    ? segment.plantableAreaFraction
    : 0;
  const hardBlocked = hardNonPlantableSurface(surfaceType) || segment?.terrainHazard;

  if (hardBlocked) {
    return { stroke: '#dc2626', fill: '#ef4444', status: 'Non-plantable', fillOpacity: 0.08 };
  }
  if ((segment?.dataOrigin || '').toUpperCase() !== 'REAL') {
    return { stroke: '#6b7280', fill: '#9ca3af', status: 'Unverified', fillOpacity: 0.04 };
  }
  if (!feasible || plantableFraction <= 0.05) {
    return { stroke: '#dc2626', fill: '#ef4444', status: 'Non-plantable', fillOpacity: 0.08 };
  }
  if (plantableFraction >= 0.75 && surfaceType === 'PLANTABLE') {
    return { stroke: '#16a34a', fill: '#22c55e', status: 'Plantable', fillOpacity: 0.10 };
  }
  if (plantableFraction >= 0.25) {
    return { stroke: '#d97706', fill: '#f59e0b', status: 'Mixed/limited', fillOpacity: 0.08 };
  }
  return { stroke: '#6b7280', fill: '#9ca3af', status: 'Uncertain', fillOpacity: 0.06 };
};

export const shouldRenderPlantingNodes = (segment, feasible) =>
  feasible
  && segmentBoundaryStyle(segment, feasible).status === 'Plantable'
  && Boolean(segment?.nodePointsJson);
