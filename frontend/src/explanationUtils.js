function extractMetadataFromSegment(segment) {
  if (!segment?.provenanceMetadataJson) return {};
  try {
    return typeof segment.provenanceMetadataJson === 'string'
      ? JSON.parse(segment.provenanceMetadataJson)
      : segment.provenanceMetadataJson;
  } catch {
    return {};
  }
}

function extractRecommendationReason(segment, metadata = {}) {
  return segment?.recommendationBlockReason || segment?.nonPlantableReason || metadata?.recommendationBlockReason || '';
}

export function summarizeBlockedReasonOverview(segments = []) {
  const grouped = new Map();
  (segments || []).forEach((segment) => {
    const metadata = extractMetadataFromSegment(segment);
    const reason = extractRecommendationReason(segment, metadata);
    if (!reason) return;
    const count = grouped.get(reason) || 0;
    grouped.set(reason, count + 1);
  });

  const entries = [...grouped.entries()]
    .map(([reason, count]) => ({ reason, count }))
    .sort((a, b) => {
      if (b.count !== a.count) return b.count - a.count;
      return a.reason.localeCompare(b.reason);
    });

  if (entries.length === 0) return 'Blocked reasons: none surfaced';
  if (entries.length === 1) {
    const { reason, count } = entries[0];
    return `Blocked reasons: ${count} segment${count === 1 ? '' : 's'}: ${reason}`;
  }

  const compact = entries.map(({ reason, count }) => `${count} segment${count === 1 ? '' : 's'}: ${reason}`).join(' | ');
  return `Blocked reasons: ${compact}`;
}

export function buildBlockedSegmentList(segments = []) {
  return (segments || [])
    .filter((segment) => segment?.recommendationBlocked || (segment?.dataOrigin || '').toUpperCase() !== 'REAL')
    .map((segment) => {
      const metadata = extractMetadataFromSegment(segment);
      const reason = extractRecommendationReason(segment, metadata) || 'Recommendation blocked by the publication-safe evidence gate';
      return `S${segment.segmentIndex ?? '?'}: ${reason}`;
    });
}

export function buildSegmentEvidenceLines(segments = []) {
  return (segments || []).map((segment) => {
    const index = segment.segmentIndex ?? '?';
    const origin = (segment.dataOrigin || 'UNKNOWN').toUpperCase();
    const reliability = segment.reliabilityLevel || 'Unverified';
    const reliabilityScore = typeof segment.reliabilityScore === 'number' ? segment.reliabilityScore : 0;

    const metadata = extractMetadataFromSegment(segment);
    let agreementText = '';
    let recommendationReasonText = '';
    const explicitReason = extractRecommendationReason(segment, metadata);
    if (metadata) {
      const parts = [];
      const surfaceAgreement = metadata.surfaceAgreement || metadata.externalSurfaceAgreement || metadata.secondarySurfaceAgreement;
      if (surfaceAgreement) parts.push(`surface agreement: ${surfaceAgreement}`);
      const hazardAgreement = metadata.hazardAgreement;
      if (hazardAgreement) parts.push(`hazard agreement: ${hazardAgreement}`);

      const evidenceSources = Array.isArray(metadata.evidenceSources) ? metadata.evidenceSources : [];
      const sourceSummary = evidenceSources
        .filter((source) => source && source.provider && source.kind)
        .slice(0, 3)
        .map((source) => {
          const requestReference = source.requestReference || source.url || source.requestUrl;
          return requestReference
            ? `${source.kind}:${source.provider} -> ${requestReference}`
            : `${source.kind}:${source.provider}`;
        })
        .join(', ');
      if (sourceSummary) parts.push(`evidence sources: ${sourceSummary}`);

      if (parts.length > 0) {
        agreementText = ` Evidence ${parts.join('; ')}.`;
      }
      if (explicitReason) {
        recommendationReasonText = ` Recommendation reason: ${explicitReason}.`;
      }
    }

    const blockedText = segment.recommendationBlocked
      ? ' Recommendation is blocked by the publication-safe evidence gate.'
      : '';

    if (origin !== 'REAL') {
      return `S${index}: unverified ${origin.toLowerCase()} evidence; no recommendation is shown until the scan is verified real-source data. Reliability ${reliabilityScore}% (${reliability}).${blockedText}${recommendationReasonText}${agreementText}`;
    }

    const surface = segment.surfaceType || 'UNKNOWN';
    const probability = typeof segment.plantableProbability === 'number'
      ? Math.round(segment.plantableProbability * 100)
      : 0;
    const hazard = segment.terrainHazard || segment.externalFloodProne || segment.externalLandslideProne;
    const hazardText = hazard ? 'hazard flags present' : 'no hard hazard flags';
    return `S${index}: verified ${surface.toLowerCase()} evidence with ${probability}% plantability. Reliability ${reliabilityScore}% (${reliability}); ${hazardText}.${blockedText}${recommendationReasonText}${agreementText}`;
  });
}

export function formatConformalUncertaintySummary(evalItem) {
  if (!evalItem) return 'Uncalibrated (rule-only)';
  if (typeof evalItem.conformal90Lower === 'number' && typeof evalItem.conformal90Upper === 'number') {
    const lo = Math.round(evalItem.conformal90Lower * 100);
    const hi = Math.round(evalItem.conformal90Upper * 100);
    const aoa = evalItem.insideAoa == null ? '' : (evalItem.insideAoa ? ' · Inside AOA' : ' · Outside AOA');
    const dec = evalItem.threeWayDecision ? ` · ${evalItem.threeWayDecision}` : '';
    return `90% CI [${lo}–${hi}%]${aoa}${dec}`;
  }
  return evalItem.threeWayDecision || 'RULE_ONLY';
}
