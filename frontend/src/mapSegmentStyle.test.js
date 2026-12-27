import {
  hardNonPlantableSurface,
  segmentBoundaryStyle,
  shouldRenderPlantingNodes,
} from './mapSegmentStyle';

describe('segment map judgement', () => {
  test.each(['WATER', 'ROAD', 'BUILDING', 'CONCRETE', 'URBAN', 'RAIL'])
    ('%s is always non-plantable and cannot display nodes', surfaceType => {
      const segment = { surfaceType, dataOrigin: 'REAL', plantableAreaFraction: 1, nodePointsJson: '[{}]' };

      expect(hardNonPlantableSurface(surfaceType)).toBe(true);
      expect(segmentBoundaryStyle(segment, true).status).toBe('Non-plantable');
      expect(shouldRenderPlantingNodes(segment, true)).toBe(false);
    });

  test('clearly plantable feasible land uses a green boundary and can display nodes', () => {
    const segment = { surfaceType: 'PLANTABLE', dataOrigin: 'REAL', plantableAreaFraction: 0.9, nodePointsJson: '[{}]' };

    expect(segmentBoundaryStyle(segment, true).status).toBe('Plantable');
    expect(shouldRenderPlantingNodes(segment, true)).toBe(true);
  });

  test('mixed or infeasible land never receives a green node state', () => {
    const mixed = { surfaceType: 'PLANTABLE', dataOrigin: 'REAL', plantableAreaFraction: 0.5, nodePointsJson: '[{}]' };
    const infeasible = { surfaceType: 'PLANTABLE', dataOrigin: 'REAL', plantableAreaFraction: 0.9, nodePointsJson: '[{}]' };

    expect(segmentBoundaryStyle(mixed, true).status).toBe('Mixed/limited');
    expect(shouldRenderPlantingNodes(mixed, true)).toBe(false);
    expect(segmentBoundaryStyle(infeasible, false).status).toBe('Non-plantable');
    expect(shouldRenderPlantingNodes(infeasible, false)).toBe(false);
  });

  test('low-plantable land remains visually uncertain', () => {
    expect(segmentBoundaryStyle({ surfaceType: 'PLANTABLE', dataOrigin: 'REAL', plantableAreaFraction: 0.1 }, true).status)
      .toBe('Uncertain');
  });

  test('mock geography is unverified and cannot display nodes', () => {
    const mock = {
      surfaceType: 'PLANTABLE', dataOrigin: 'MOCK', plantableAreaFraction: 0.9, nodePointsJson: '[{}]',
    };

    expect(segmentBoundaryStyle(mock, true).status).toBe('Unverified');
    expect(shouldRenderPlantingNodes(mock, true)).toBe(false);
  });

  test('partial live data without surface evidence is unverified and cannot display nodes', () => {
    const partial = {
      surfaceType: 'PLANTABLE', dataOrigin: 'PARTIAL', plantableAreaFraction: 0.9, nodePointsJson: '[{}]',
    };

    expect(segmentBoundaryStyle(partial, true).status).toBe('Unverified');
    expect(shouldRenderPlantingNodes(partial, true)).toBe(false);
  });
});
