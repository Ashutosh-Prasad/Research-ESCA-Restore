import React, { useEffect, useRef, useState } from 'react';
import L from './LeafletSetup';
import { PlantSelectorModal, ExportOptionsModal } from './AppDialogs';
import { Spinner, ScoreBadge } from './SharedComponents';
import { buildSegmentGeoRows } from '../exportUtils';
import { buildBlockedSegmentList, buildSegmentEvidenceLines, summarizeBlockedReasonOverview } from '../explanationUtils';
import { segmentBoundaryStyle, shouldRenderPlantingNodes } from '../mapSegmentStyle';

function surfaceTypeColor(surfaceType) {
  switch (surfaceType?.toUpperCase()) {
    case 'PLANTABLE': return { fill: '#22c55e', stroke: '#166534', label: '🌱 Plantable' };
    case 'WATER': return { fill: '#3b82f6', stroke: '#1e40af', label: '💧 Water' };
    case 'ROAD': return { fill: '#f97316', stroke: '#92400e', label: '🛣️ Road' };
    case 'BUILDING': return { fill: '#6366f1', stroke: '#3730a3', label: '🏢 Building' };
    case 'CONCRETE': return { fill: '#9ca3af', stroke: '#4b5563', label: '🧱 Concrete' };
    case 'URBAN': return { fill: '#c084fc', stroke: '#7c3aed', label: '🏙️ Urban' };
    default: return { fill: '#d1d5db', stroke: '#6b7280', label: '❔ Unknown' };
  }
}

function hasBlockedEscaScoring(result) {
  return (result?.segmentFeasibilityMap || []).some(
    segment => ['ML_UNAVAILABLE_BLOCKED', 'DEFER_FIELD_AUDIT'].includes(segment.threeWayDecision)
  );
}

function compatibilityScoreLabel(result) {
  return hasBlockedEscaScoring(result)
    ? 'ESCA ML Unavailable — Compatibility Proxy'
    : 'Rule-Based Compatibility Proxy';
}

export function ResultsScreen({ results, onBack, onChat }) {
  const [tab, setTab] = useState('overview');
  const [selectedPlants, setSelectedPlants] = useState([]);
  const [showPlantSelector, setShowPlantSelector] = useState(false);
  const [showExportOptions, setShowExportOptions] = useState(false);
  const { mode, plant, explain, evaluate, ranking, optimized, portfolio, plotId, segments } = results;

  useEffect(() => {
    if (selectedPlants.length === 0 && explain?.length > 0) {
      const initialPlant = mode === 'specific'
        ? (explain.find(e => e.plantName?.toLowerCase() === plant?.toLowerCase())?.plantName || explain[0].plantName)
        : explain[0].plantName;
      setSelectedPlants([initialPlant]);
    }
  }, [explain, mode, plant, selectedPlants.length]);

  const filteredExplain = selectedPlants.length > 0
    ? explain.filter(e => selectedPlants.includes(e.plantName))
    : explain;

  const primaryResult = mode === 'specific'
    ? (filteredExplain?.find(e => e.plantName?.toLowerCase() === plant?.toLowerCase()) || filteredExplain?.[0])
    : (filteredExplain ? [...filteredExplain].sort((a, b) => b.averageScore - a.averageScore)[0] : null);

  const hasCalibratedEscaPrimary = (primaryResult?.segmentFeasibilityMap || []).some(
    m => m.conformal90Lower != null && m.threeWayDecision === 'RECOMMEND'
  );

  const tabs = [
    { key: 'overview', label: '📊 Overview' },
    { key: 'segments', label: '🗂 Segment Map' },
    { key: 'yield', label: '🌱 Survival & Stems' },
    { key: 'explanation', label: '💡 Explanation' },
    ...(ranking ? [{ key: 'ranking', label: '🏆 Full Ranking' }] : []),
    ...(optimized ? [{ key: 'spacing', label: '📐 Spacing & Portfolio' }] : []),
  ];

  const generateCSV = (exportOpts) => {
    const rows = [];
    const ts = new Date().toISOString().slice(0, 10);
    const { selectedPlants: plantsToExport, includeGeoData, includeNonPlantable } = exportOpts;
    const plantResults = filteredExplain.filter(e => plantsToExport.includes(e.plantName));

    rows.push(['Smart Land Analysis — Export', ts]);
    rows.push(['Plot ID', plotId]);
    rows.push(['Mode', mode === 'specific' ? `Evaluate: ${plant}` : 'Find Best Plant']);
    rows.push(['Plants Included', plantsToExport.join(', ')]);
    rows.push([]);

    rows.push(['--- PLANTS SUMMARY ---']);
    rows.push([
      'Plant',
      'Avg Score',
      hasCalibratedEscaPrimary ? 'Expected Surviving Stems (24 mo)' : compatibilityScoreLabel(primaryResult),
      'Feasible Segments',
      'Total Segments',
    ]);
    plantResults.forEach(p => {
      rows.push([
        p.plantName,
        p.averageScore?.toFixed(2) || '—',
        p.yieldEstimate?.toFixed(0) || '—',
        p.feasibleSegmentCount || '—',
        p.feasibleSegmentCount + (p.infeasibleSegmentCount || 0),
      ]);
    });
    rows.push([]);

    if (plantResults.some(p => p.segmentYieldMap?.length)) {
      rows.push(['--- SURVIVING STEMS PER SEGMENT ---']);
      rows.push(['Plant', 'Segment#', 'Plantable %', 'Area(ha)', 'Density(plants/ha)', 'Planted Stems', 'Est. Surviving Stems', 'Feasible']);
      plantResults.forEach(p => {
        const yieldSegs = p.segmentYieldMap || [];
        const feasMap = p.segmentFeasibilityMap || [];
        yieldSegs.forEach(sy => {
          const feas = feasMap.find(f => f.segmentIndex === sy.segmentIndex);
          rows.push([
            p.plantName,
            sy.segmentIndex,
            Math.round(sy.plantableAreaFraction * 100),
            sy.plantableAreaHectares?.toFixed(2) || '—',
            sy.densityPlantsPerHectare?.toFixed(0) || '—',
            sy.estimatedPlantCount?.toFixed(0) || '—',
            sy.yieldPerSegment?.toFixed(1) || '—',
            feas?.feasible ? 'YES' : 'NO',
          ]);
        });
      });
      rows.push([]);
    }

    if (plantResults.some(p => p.segmentFeasibilityMap?.length)) {
      rows.push(['--- SEGMENT FEASIBILITY ---']);
      rows.push(['Plant', 'Segment Index', 'Score', 'Feasible', 'Reason']);
      plantResults.forEach(p => {
        (p.segmentFeasibilityMap || []).forEach(s => {
          rows.push([
            p.plantName,
            s.segmentIndex,
            (s.hybridScore || 0).toFixed(2),
            s.feasible ? 'YES' : 'NO',
            s.recommendationBlockReason || s.reason || '',
          ]);
        });
      });
      rows.push([]);
    }

    if (ranking?.length) {
      rows.push(['--- PLANT RANKING ---']);
      rows.push(['Rank', 'Plant', 'Avg Score', 'Global Score', 'Feasible %']);
      ranking.filter(r => plantsToExport.includes(r.plantName)).forEach((r, i) => {
        rows.push([
          i + 1,
          r.plantName,
          r.averageHybridScore?.toFixed(2),
          r.globalScore?.toFixed(2),
          ((r.feasibleSegments / r.totalSegments) * 100).toFixed(0) + '%',
        ]);
      });
      rows.push([]);
    }

    if (optimized?.length && includeGeoData) {
      rows.push(['--- SPACING & SURVIVAL PLAN ---']);
      rows.push(['Plant', 'Avg Score', 'Plant Spacing (m)', 'Row Spacing (m)', 'Density (plants/ha)', 'Total Plantable Area (ha)', 'Total Planted Stems', 'Expected Surviving Stems (24 mo)']);
      optimized.filter(o => plantsToExport.includes(o.plantName)).forEach(o => {
        rows.push([
          o.plantName,
          o.averageScore?.toFixed(2),
          o.recommendedPlantSpacingMetres?.toFixed(2),
          o.recommendedRowSpacingMetres?.toFixed(2),
          o.densityPlantsPerHectare?.toFixed(1),
          o.totalPlantableArea?.toFixed(2) || '—',
          o.totalEstimatedPlantCount?.toFixed(0) || '—',
          o.yieldEstimate?.toFixed(2),
        ]);
      });
      rows.push([]);
    }

    if (includeGeoData && segments?.length) {
      rows.push(['--- SEGMENT GEO DATA ---']);
      const { headers, rows: geoRows } = buildSegmentGeoRows(segments, includeNonPlantable);
      rows.push(headers);
      geoRows.forEach(row => rows.push(row));
    }

    const escape = v => {
      const s = v === null || v === undefined ? '' : String(v);
      return s.includes(',') || s.includes('"') || s.includes('\n')
        ? `"${s.replace(/"/g, '""')}"`
        : s;
    };
    const csv = rows.map(r => r.map(escape).join(',')).join('\r\n');
    const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `smartland-plot${plotId}-${ts}.csv`;
    a.click();
    URL.revokeObjectURL(url);
  };

  const handleExportCSV = () => setShowExportOptions(true);

  return (
    <div className="screen">
      {showPlantSelector && (
        <PlantSelectorModal
          explain={explain}
          selectedPlants={selectedPlants}
          onSelect={setSelectedPlants}
          onClose={() => setShowPlantSelector(false)}
        />
      )}
      {showExportOptions && (
        <ExportOptionsModal
          explain={explain}
          segments={segments}
          onExport={(opts) => {
            generateCSV(opts);
            setShowExportOptions(false);
          }}
          onClose={() => setShowExportOptions(false)}
        />
      )}
      <div className="screen-header">
        <button className="btn-ghost" onClick={onBack}>← New Analysis</button>
        <h2>Analysis Results</h2>
        <div style={{ marginLeft: 'auto', display: 'flex', gap: 8, alignItems: 'center' }}>
          <button
            className="btn-ghost small"
            onClick={() => setShowPlantSelector(true)}
            title="Select which plants to display and export"
          >
            🌿 Plants: {selectedPlants.length}/{explain?.length || 0}
          </button>
          <button className="btn-export" onClick={handleExportCSV} title="Download results as CSV">
            ⬇ Export CSV
          </button>
          <button className="btn-primary small" onClick={() => onChat(plotId, mode === 'specific' ? plant : null)}>
            💬 Ask AI
          </button>
        </div>
      </div>

      {primaryResult && (
        <div className="summary-bar">
          <div className="summary-item">
            <span className="summary-label">{mode === 'best' ? 'Best Plant' : 'Plant Analysed'}</span>
            <span className="summary-value green">
              {mode === 'best' ? `🏆 ${ranking?.[0]?.plantName}` : `🌿 ${plant}`}
            </span>
          </div>
          <div className="summary-item">
            <span className="summary-label">Overall Score</span>
            <span className="summary-value" style={{ color: score2color(primaryResult.averageScore || 0) }}>
              {(primaryResult.averageScore || 0).toFixed(1)}/100
            </span>
          </div>
          <div className="summary-item">
            <span className="summary-label">Plantable Segments</span>
            <span className="summary-value">
              {primaryResult.feasibleSegmentCount}/{primaryResult.feasibleSegmentCount + primaryResult.infeasibleSegmentCount}
            </span>
          </div>
          <div className="summary-item">
            <span className="summary-label">
              {hasCalibratedEscaPrimary
                ? 'Expected Surviving Stems (24 mo)'
                : compatibilityScoreLabel(primaryResult)}
            </span>
            <span className="summary-value">{(primaryResult.yieldEstimate || 0).toFixed(0)} stems</span>
          </div>
        </div>
      )}

      <div className="result-tabs">
        {tabs.map(t => (
          <button key={t.key} className={`result-tab ${tab === t.key ? 'active' : ''}`} onClick={() => setTab(t.key)}>{t.label}</button>
        ))}
      </div>

      <div className="tab-content">
        {tab === 'overview' && <OverviewTab result={primaryResult} segments={segments} evaluate={evaluate} hasCalibratedEsca={hasCalibratedEscaPrimary} />}
        {tab === 'segments' && <SegmentMapTab result={primaryResult} segments={segments || []} />}
        {tab === 'yield' && <YieldTab result={primaryResult} segments={segments || []} />}
        {tab === 'explanation' && <ExplanationTab result={primaryResult} segments={segments || []} />}
        {tab === 'ranking' && ranking && <RankingTab ranking={ranking} />}
        {tab === 'spacing' && optimized && <SpacingTab optimized={optimized} portfolio={portfolio} mode={mode} plant={plant} hasCalibratedEsca={hasCalibratedEscaPrimary} />}
      </div>
    </div>
  );
}

function YieldTab({ result, segments }) {
  if (!result) return <p className="tab-desc">No yield data available.</p>;

  const segs = result.segmentYieldMap || [];
  if (segs.length === 0) {
    return <p className="tab-desc">Yield-per-segment data not available. Ensure analysis included yield calculation.</p>;
  }

  const totalPlantableArea = segs.reduce((sum, s) => sum + (s.plantableAreaHectares || 0), 0);
  const totalYield = segs.reduce((sum, s) => sum + (s.yieldPerSegment || 0), 0);
  const totalPlants = segs.reduce((sum, s) => sum + (s.estimatedPlantCount || 0), 0);

  const feasibleSegs = segs.filter(s => {
    const origSeg = result.segmentFeasibilityMap?.find(m => m.segmentIndex === s.segmentIndex);
    return origSeg?.feasible;
  });

  const hasCalibratedEsca = (result?.segmentFeasibilityMap || []).some(
    m => m.conformal90Lower != null && m.threeWayDecision === 'RECOMMEND'
  );
  const scoreLabel = compatibilityScoreLabel(result);

  return (
    <div>
      <p className="tab-desc">
        {hasCalibratedEsca
          ? 'Detailed planting density and 24-month calibrated surviving stem estimates per segment.'
          : hasBlockedEscaScoring(result)
            ? 'Calibrated ESCA scoring is unavailable; displayed values are compatibility-only proxies.'
            : 'Detailed planting density and rule-based compatibility estimates.'}
      </p>
      <div className="yield-summary" style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(200px, 1fr))', gap: 12, marginBottom: 20 }}>
        <div className="summary-card" style={{ background: '#f0fdf4', border: '1px solid #86efac', borderRadius: 6, padding: 12 }}>
          <div style={{ fontSize: 12, color: '#666', marginBottom: 4 }}>Total Plantable Area</div>
          <div style={{ fontSize: 20, fontWeight: 'bold', color: '#22c55e' }}>{totalPlantableArea.toFixed(2)} ha</div>
        </div>
        <div className="summary-card" style={{ background: '#fef3c7', border: '1px solid #fcd34d', borderRadius: 6, padding: 12 }}>
          <div style={{ fontSize: 12, color: '#666', marginBottom: 4 }}>
            {hasCalibratedEsca ? 'Expected Surviving Stems (24 mo)' : scoreLabel}
          </div>
          <div style={{ fontSize: 20, fontWeight: 'bold', color: '#f59e0b' }}>{totalYield.toFixed(0)} stems</div>
        </div>
        <div className="summary-card" style={{ background: '#fecaca', border: '1px solid #fca5a5', borderRadius: 6, padding: 12 }}>
          <div style={{ fontSize: 12, color: '#666', marginBottom: 4 }}>Total Planted Stems</div>
          <div style={{ fontSize: 20, fontWeight: 'bold', color: '#ef4444' }}>{totalPlants.toFixed(0)}</div>
        </div>
        <div className="summary-card" style={{ background: '#dbeafe', border: '1px solid #93c5fd', borderRadius: 6, padding: 12 }}>
          <div style={{ fontSize: 12, color: '#666', marginBottom: 4 }}>Viable Segments</div>
          <div style={{ fontSize: 20, fontWeight: 'bold', color: '#3b82f6' }}>{feasibleSegs.length}/{segs.length}</div>
        </div>
      </div>
      <div style={{ overflowX: 'auto' }}>
        <table style={{ width: '100%', fontSize: 12, borderCollapse: 'collapse', border: '1px solid var(--border)' }}>
          <thead>
            <tr style={{ background: 'var(--bg2)', borderBottom: '1px solid var(--border)' }}>
              <th style={{ padding: 8, textAlign: 'left' }}>Segment</th>
              <th style={{ padding: 8, textAlign: 'right' }}>Plantable %</th>
              <th style={{ padding: 8, textAlign: 'right' }}>Area (ha)</th>
              <th style={{ padding: 8, textAlign: 'right' }}>Density (p/ha)</th>
              <th style={{ padding: 8, textAlign: 'right' }}>Planted Stems</th>
              <th style={{ padding: 8, textAlign: 'right' }}>Surviving Stems (24m)</th>
              <th style={{ padding: 8, textAlign: 'center' }}>Status</th>
            </tr>
          </thead>
          <tbody>
            {segs.map((s, idx) => {
              const origSeg = result.segmentFeasibilityMap?.find(m => m.segmentIndex === s.segmentIndex);
              const isFeasible = origSeg?.feasible;
              return (
                <tr key={s.segmentId} style={{ borderBottom: '1px solid var(--border)', background: idx % 2 === 0 ? 'transparent' : 'var(--bg2)' }}>
                  <td style={{ padding: 8 }}><strong>S{s.segmentIndex}</strong></td>
                  <td style={{ padding: 8, textAlign: 'right' }}>{Math.round(s.plantableAreaFraction * 100)}%</td>
                  <td style={{ padding: 8, textAlign: 'right' }}>{s.plantableAreaHectares?.toFixed(2) || '—'}</td>
                  <td style={{ padding: 8, textAlign: 'right' }}>{s.densityPlantsPerHectare?.toFixed(0) || '—'}</td>
                  <td style={{ padding: 8, textAlign: 'right' }}>{s.estimatedPlantCount?.toFixed(0) || '—'}</td>
                  <td style={{ padding: 8, textAlign: 'right', fontWeight: 'bold' }}>{s.yieldPerSegment?.toFixed(1) || '—'}</td>
                  <td style={{ padding: 8, textAlign: 'center', color: isFeasible ? '#22c55e' : '#ef4444' }}>
                    {isFeasible ? '✓ Plant' : '✗ Skip'}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </div>
  );
}

function OverviewTab({ result, segments, evaluate, hasCalibratedEsca }) {
  if (!result) return <p className="tab-desc">No data. Run an analysis first.</p>;

  const segs = result.segmentFeasibilityMap || [];
  const good = segs.filter(s => s.feasible).length;
  const total = segs.length;
  const pct = total > 0 ? Math.round(good / total * 100) : 0;
  const score = result.averageScore || 0;
  const scoreLabel = compatibilityScoreLabel(result);

  const allSegs = segments || [];
  const blockedCount = allSegs.filter(s => s.recommendationBlocked || (s.dataOrigin || '').toUpperCase() !== 'REAL').length;
  const cvSegs = allSegs.filter(s => s.crossValidationFlag);
  const hazardSegs = allSegs.filter(s => s.terrainHazard);
  const lowConfSegs = allSegs.filter(s => (s.dataConfidence ?? 1) < 0.65);
  const nonPlantableSegs = allSegs.filter(s => s.surfaceType && s.surfaceType !== 'PLANTABLE' && s.surfaceType !== 'UNKNOWN');

  const avgAbs = (values) => values.length ? (values.reduce((a, b) => a + Math.abs(b || 0), 0) / values.length) : null;
  const avgCvRainDiff = avgAbs(cvSegs.map(s => s.crossValidationRainDiffMm));
  const avgCvTempDiff = avgAbs(cvSegs.map(s => s.crossValidationTempDiffC));

  let mad = null;
  let disagreePct = null;
  if (Array.isArray(evaluate) && evaluate.length) {
    const diffs = evaluate.map(e => Math.abs((e.mlScore ?? 0) - (e.ruleScore ?? 0)));
    mad = diffs.reduce((a, b) => a + b, 0) / diffs.length;
    disagreePct = Math.round(diffs.filter(d => d >= 15).length / diffs.length * 100);
  }

  const reliability = (s) => {
    const base = Math.max(0, Math.min(1, s.dataConfidence ?? 0.9));
    if (!s.crossValidationFlag) return base;
    const rain = Math.abs(s.crossValidationRainDiffMm ?? 0);
    const temp = Math.abs(s.crossValidationTempDiffC ?? 0);
    const rainPenalty = Math.min(0.25, rain / 1200);
    const tempPenalty = Math.min(0.25, temp / 8);
    return Math.max(0.4, base - (rainPenalty + tempPenalty) / 2);
  };

  const avgReliability = allSegs.length ? (allSegs.reduce((sum, s) => sum + reliability(s), 0) / allSegs.length) : null;
  const avgPlantablePct = allSegs.length ? Math.round((allSegs.reduce((sum, s) => sum + (typeof s.plantableProbability === 'number' ? s.plantableProbability : 0.75), 0) / allSegs.length) * 100) : null;

  const topCv = [...cvSegs]
    .map(s => ({
      ...s,
      severity: (Math.abs(s.crossValidationRainDiffMm ?? 0) / 250) + (Math.abs(s.crossValidationTempDiffC ?? 0) * 2),
    }))
    .sort((a, b) => b.severity - a.severity)
    .slice(0, 5);

  return (
    <div className="overview-grid">
      <div className="ov-card">
        <h4>Suitability Score</h4>
        <div className="big-score" style={{ color: score2color(score) }}>
          {score.toFixed(1)}<span>/100</span>
        </div>
        <ScoreBadge score={score} />
      </div>

      <div className="ov-card">
        <h4>Plantable Area</h4>
        <div className="coverage-ring">
          <svg viewBox="0 0 36 36" className="ring-svg">
            <path d="M18 2.0845 a 15.9155 15.9155 0 0 1 0 31.831 a 15.9155 15.9155 0 0 1 0 -31.831" fill="none" stroke="#1a3050" strokeWidth="3" />
            <path d="M18 2.0845 a 15.9155 15.9155 0 0 1 0 31.831 a 15.9155 15.9155 0 0 1 0 -31.831" fill="none" stroke="#22c55e" strokeWidth="3" strokeDasharray={`${pct}, 100`} strokeLinecap="round" />
          </svg>
          <span className="ring-label">{pct}%</span>
        </div>
        <p>{good} of {total} segments are plantable</p>
      </div>

      <div className="ov-card">
        <h4>Segments to Skip</h4>
        <div className="infeasible-count" style={{ color: (total - good) > 0 ? '#ef4444' : '#22c55e' }}>
          {total - good}
        </div>
        <p>{(total - good) === 0 ? 'All segments viable ✓' : 'segments are not economically feasible'}</p>
      </div>

      <div className="ov-card">
        <h4>{hasCalibratedEsca ? 'Expected Surviving Stems' : scoreLabel}</h4>
        <div className="yield-num">{(result.yieldEstimate || 0).toFixed(0)}</div>
        <p>{hasCalibratedEsca ? 'expected surviving stems (24 mo)' : 'Compatibility-only proxy; not an expected survival estimate.'}</p>
      </div>

      <div className="ov-card">
        <h4>Evidence Gate</h4>
        <div className="big-score" style={{ color: blockedCount > 0 ? '#ef4444' : '#22c55e' }}>
          {blockedCount}/{allSegs.length}
        </div>
        <p>{blockedCount === 0 ? 'All scans verified.' : `${blockedCount} blocked by evidence gate.`}</p>
        <p style={{ marginTop: 6, fontSize: 12, color: '#7c2d12' }}>
          {summarizeBlockedReasonOverview(allSegs)}
        </p>
      </div>

      <div className="ov-card">
        <h4>Scan Validation</h4>
        <div className="mini-metrics">
          <div><strong>{cvSegs.length}</strong> segments with source disagreement (CV)</div>
          <div><strong>{hazardSegs.length}</strong> hazard flags</div>
          <div><strong>{lowConfSegs.length}</strong> low-confidence segments</div>
          <div><strong>{nonPlantableSegs.length}</strong> non-plantable surfaces</div>
        </div>
        {avgReliability !== null && (
          <div className="mini-metrics" style={{ marginTop: 8 }}>
            <div><strong>{Math.round(avgReliability * 100)}%</strong> avg reliability</div>
            {avgPlantablePct !== null && <div><strong>{avgPlantablePct}%</strong> avg plantability</div>}
            {avgCvRainDiff !== null && <div><strong>{avgCvRainDiff.toFixed(0)}mm</strong> avg CV rain diff</div>}
            {avgCvTempDiff !== null && <div><strong>{avgCvTempDiff.toFixed(1)}°C</strong> avg CV temp diff</div>}
          </div>
        )}
        {mad !== null && (
          <p style={{ marginTop: 10 }}>
            ML vs Rules: avg |Δ| <strong>{mad.toFixed(1)}</strong> pts; {disagreePct}% segments Δ≥15
          </p>
        )}
        {topCv.length > 0 && (
          <div className="mini-table" style={{ marginTop: 10 }}>
            <div className="mini-table-title">Largest CV disagreements</div>
            {topCv.map(s => (
              <div key={s.id} className="mini-row">
                <span className="mini-left">S{s.segmentIndex}</span>
                <span className="mini-right">ΔRain {Math.abs(s.crossValidationRainDiffMm ?? 0).toFixed(0)}mm · ΔTemp {Math.abs(s.crossValidationTempDiffC ?? 0).toFixed(1)}°C</span>
              </div>
            ))}
          </div>
        )}
      </div>

      {Array.isArray(evaluate) && evaluate.some(e => e.conformal90Lower != null || e.threeWayDecision) && (
        <div className="ov-card">
          <h4>ESCA Conformal &amp; AOA Uncertainty</h4>
          <div className="mini-table">
            {evaluate.slice(0, 6).map(e => (
              <div key={e.segmentId ?? e.segmentIndex} className="mini-row">
                <span className="mini-left">
                  S{e.segmentIndex} · {e.threeWayDecision || 'RULE_ONLY'}
                </span>
                <span className="mini-right">
                  {e.conformal90Lower != null && e.conformal90Upper != null
                    ? `90% CI [${Math.round(e.conformal90Lower * 100)}–${Math.round(e.conformal90Upper * 100)}%]`
                    : 'No CI'}
                  {e.insideAoa != null ? (e.insideAoa ? ' · Inside AOA' : ' · Outside AOA') : ''}
                </span>
              </div>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}

function SegmentMapTab({ result, segments }) {
  const segs = result?.segmentFeasibilityMap || [];
  const infeasible = segs.filter(s => !s.feasible);
  const blockedSegments = segs.filter(s => {
    const segData = segments.find(item => item.id === s.segmentId);
    return !!segData?.recommendationBlocked || (segData?.dataOrigin || '').toUpperCase() !== 'REAL';
  });
  const [view, setView] = useState('grid');
  const [showSurface, setShowSurface] = useState(true);
  const [showNodes, setShowNodes] = useState(false);
  const mapRef = useRef(null);
  const mapInst = useRef(null);

  const segDataMap = {};
  segments.forEach(s => {
    if (s.id) segDataMap[s.id] = s;
  });
  const hasCoords = Object.keys(segDataMap).length > 0;

  const getSegmentBounds = (seg, allSegs) => {
    if (!seg.segmentLat || !seg.segmentLng) return null;
    const distances = allSegs
      .filter(s => s.id !== seg.id && s.segmentLat && s.segmentLng)
      .map(s => ({ seg: s, d: Math.sqrt(Math.pow(s.segmentLat - seg.segmentLat, 2) + Math.pow(s.segmentLng - seg.segmentLng, 2)) }))
      .sort((a, b) => a.d - b.d);
    const cellSize = distances.length > 0 ? Math.max(0.0015, distances[0].d * 0.6) : 0.002;
    return [
      [seg.segmentLat - cellSize, seg.segmentLng - cellSize],
      [seg.segmentLat + cellSize, seg.segmentLng - cellSize],
      [seg.segmentLat + cellSize, seg.segmentLng + cellSize],
      [seg.segmentLat - cellSize, seg.segmentLng + cellSize],
    ];
  };

  useEffect(() => {
    if (view !== 'map' || !mapRef.current || !hasCoords) return;

    const coords = segments.filter(s => s.segmentLat && s.segmentLng);
    if (coords.length === 0) return;
    const avgLat = coords.reduce((s, c) => s + c.segmentLat, 0) / coords.length;
    const avgLng = coords.reduce((s, c) => s + c.segmentLng, 0) / coords.length;

    if (!mapInst.current) {
      const map = L.map(mapRef.current).setView([avgLat, avgLng], 14);
      L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
        attribution: '© OpenStreetMap contributors', maxZoom: 19,
      }).addTo(map);
      mapInst.current = map;
    } else {
      mapInst.current.setView([avgLat, avgLng], 14);
    }

    const map = mapInst.current;
    map.eachLayer(l => {
      if (l instanceof L.Polygon || l instanceof L.Marker || l instanceof L.CircleMarker) {
        map.removeLayer(l);
      }
    });

    segs.forEach(s => {
      const segData = segDataMap[s.segmentId];
      if (!segData) return;
      const bounds = getSegmentBounds(segData, segments);
      if (!bounds) return;
      const surfaceType = segData.surfaceType || 'UNKNOWN';
      const colors = surfaceTypeColor(surfaceType);
      const boundary = segmentBoundaryStyle(segData, s.feasible);
      const showBlockedOverlay = boundary.status === 'Non-plantable';

      const poly = L.polygon(bounds, {
        color: showSurface ? boundary.stroke : colors.stroke,
        fillColor: showSurface ? boundary.fill : colors.fill,
        fillOpacity: showSurface ? boundary.fillOpacity : 0.03,
        weight: showSurface ? 3 : 1,
      }).addTo(map);

      if (showBlockedOverlay) {
        L.polygon([
          bounds[0],
          bounds[1],
          [(bounds[1][0] + bounds[2][0]) / 2, (bounds[1][1] + bounds[2][1]) / 2],
          [(bounds[0][0] + bounds[3][0]) / 2, (bounds[0][1] + bounds[3][1]) / 2],
        ], {
          color: '#ef4444',
          fillColor: '#ef4444',
          fillOpacity: 0.10,
          weight: 1,
          dashArray: '5, 5',
        }).addTo(map);
      }

      const popupHtml = `
        <div style="font-size:12px;max-width:220px;">
          <b>S${s.segmentIndex}</b><br/>
          ${colors.label}<br/>
          Boundary: ${boundary.status}<br/>
          Score: ${(s.hybridScore || 0).toFixed(1)}/100<br/>
          Status: ${s.feasible ? '✓ Plant' : '✗ Skip'}<br/>
          ${segData.plantableAreaFraction != null ? `Plantable: ${Math.round(segData.plantableAreaFraction * 100)}%<br/>` : ''}
          ${segData.dataOrigin ? `Data source: ${segData.dataOrigin}${segData.dataOrigin !== 'REAL' ? ' (surface verification required)' : ''}<br/>` : ''}
          Reliability: ${segData.reliabilityScore ?? 0}% (${segData.reliabilityLevel || 'Unverified'})<br/>
          ${segData.recommendationBlockReason || segData.nonPlantableReason ? `Reason: ${segData.recommendationBlockReason || segData.nonPlantableReason}<br/>` : ''}
          ${s.reason && !s.feasible ? `Skip: ${s.reason}<br/>` : ''}
        </div>
      `;
      poly.bindPopup(popupHtml);

      if (showNodes && shouldRenderPlantingNodes(segData, s.feasible)) {
        try {
          const nodePoints = JSON.parse(segData.nodePointsJson);
          if (Array.isArray(nodePoints)) {
            nodePoints.slice(0, 5).forEach((node, idx) => {
              if (node.lat && node.lng) {
                L.circleMarker([node.lat, node.lng], {
                  radius: 4, color: '#166534', fillColor: '#22c55e', fillOpacity: 0.9, weight: 1,
                }).addTo(map)
                  .bindPopup(`<small>Plant ${idx + 1}<br/>${Number(node.lat).toFixed(6)}, ${Number(node.lng).toFixed(6)}</small>`);
              }
            });
          }
        } catch (e) { }
      }
    });

    const latlngs = segs
      .filter(s => segDataMap[s.segmentId])
      .flatMap(s => getSegmentBounds(segDataMap[s.segmentId], segments) || []);
    if (latlngs.length > 2) map.fitBounds(latlngs, { padding: [30, 30] });
  }, [view, result, segments, showSurface, showNodes]);

  useEffect(() => {
    return () => { if (mapInst.current) { mapInst.current.remove(); mapInst.current = null; } };
  }, []);

  if (segs.length === 0) return <p className="tab-desc">No segment data available.</p>;

  return (
    <div>
      <div className="seg-view-toggle">
        <button className={`seg-view-btn ${view === 'grid' ? 'active' : ''}`} onClick={() => setView('grid')}>⬛ Grid View</button>
        {hasCoords && (
          <button className={`seg-view-btn ${view === 'map' ? 'active' : ''}`} onClick={() => setView('map')}>🗺️ Map Overlay</button>
        )}
        <span className="seg-legend">
          <span className="leg-dot" style={{ background: '#22c55e' }} /> High
          <span className="leg-dot" style={{ background: '#f59e0b' }} /> Medium
          <span className="leg-dot" style={{ background: '#f97316' }} /> Low
          <span className="leg-dot" style={{ background: '#ef4444' }} /> Skip
        </span>
      </div>

      {view === 'map' && (
        <div style={{ marginBottom: 12, display: 'flex', gap: 8, flexWrap: 'wrap' }}>
          <label style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 13 }}>
            <input type="checkbox" checked={showSurface} onChange={e => setShowSurface(e.target.checked)} />
            Show Surface Types
          </label>
          <label style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 13 }}>
            <input type="checkbox" checked={showNodes} onChange={e => setShowNodes(e.target.checked)} />
            Show Planting Nodes
          </label>
        </div>
      )}

      {view === 'grid' && (
        <>
          <p className="tab-desc" style={{ marginBottom: 14 }}>
            Each square is one land segment. Color indicates surface type.<br />
            <span style={{ color: '#22c55e' }}>Green = plant here.</span>{' '}
            <span style={{ color: '#ef4444' }}>Red border = skip this segment.</span>
          </p>
          <div className="segment-grid-map">
            {segs.map(s => {
              const segData = segDataMap[s.segmentId];
              const colors = segData ? surfaceTypeColor(segData.surfaceType) : { fill: '#d1d5db', label: '?' };
              return (
                <div key={s.segmentId} className={`seg-cell ${s.feasible ? 'feasible' : 'infeasible'}`} style={{ background: colors.fill, borderColor: s.feasible ? colors.stroke : '#ef4444', borderWidth: s.feasible ? '1px' : '2px' }} title={`S${s.segmentIndex} — ${colors.label}`}>
                  <div className="seg-cell-index">S{s.segmentIndex}</div>
                  <div className="seg-cell-score">{(s.hybridScore || 0).toFixed(0)}</div>
                  <div className="seg-cell-icon">{s.feasible ? '✓' : '✗'}</div>
                  {segData?.recommendationBlocked && (
                    <div style={{ fontSize: 10, color: '#b91c1c', marginTop: 2 }} title={segData.recommendationBlockReason || 'Recommendation blocked by evidence gate'}>
                      🚫 blocked
                    </div>
                  )}
                  {segData?.plantableAreaFraction != null && segData.plantableAreaFraction < 1.0 && (
                    <div style={{ fontSize: 10, color: '#666', marginTop: 2 }}>
                      {Math.round(segData.plantableAreaFraction * 100)}% plant
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        </>
      )}

      {view === 'map' && (
        <div>
          <p className="tab-desc" style={{ marginBottom: 10 }}>
            Clear segment boundaries colored by surface type. Inplantable regions marked with diagonal lines.<br />
            Click any segment for details.
          </p>
          <div style={{ display: 'flex', gap: 12, marginBottom: 10, flexWrap: 'wrap', fontSize: 12 }}>
            {[
              { type: 'PLANTABLE', icon: '🌱' },
              { type: 'WATER', icon: '💧' },
              { type: 'ROAD', icon: '🛣️' },
              { type: 'BUILDING', icon: '🏢' },
              { type: 'CONCRETE', icon: '🧱' },
            ].map(({ type, icon }) => {
              const c = surfaceTypeColor(type);
              return (
                <span key={type} style={{ display: 'flex', alignItems: 'center', gap: 4, padding: '4px 8px', background: c.fill + '22', border: `1px solid ${c.stroke}`, borderRadius: 3 }}>
                  {icon} {type}
                </span>
              );
            })}
          </div>
          <div ref={mapRef} className="seg-overlay-map" />
        </div>
      )}

      {infeasible.length > 0 && (
        <div className="infeasible-list">
          <h4>⚠️ Segments to Avoid</h4>
          {infeasible.map(s => {
            const reason = s.recommendationBlockReason || s.nonPlantableReason || s.reason || 'Not feasible for this plant';
            return (
              <div key={s.segmentId} className="infeasible-item">
                <span className="seg-badge">S{s.segmentIndex}</span>
                <span>{reason}</span>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}

function ExplanationTab({ result, segments }) {
  const explicitLines = Array.isArray(result?.aggregatedExplanation) && result.aggregatedExplanation.length > 0
    ? result.aggregatedExplanation
    : buildSegmentEvidenceLines(segments || []);
  const blockedOverview = summarizeBlockedReasonOverview(segments || []);
  const blockedDetails = buildBlockedSegmentList(segments || []);

  if (explicitLines.length === 0) return <p className="tab-desc">No explanation data. Run an analysis first.</p>;
  return (
    <div className="explanation-list">
      <p className="tab-desc">Environmental analysis of your land across all segments, grounded in the latest evidence and reliability state.</p>
      {blockedOverview && blockedOverview !== 'Blocked reasons: none surfaced' && (
        <div className="explanation-item warn" style={{ marginBottom: 8 }}>
          {blockedOverview}
        </div>
      )}
      {blockedDetails.length > 0 && (
        <div className="explanation-item warn" style={{ marginBottom: 8 }}>
          <strong>Blocked segments:</strong>
          <ul style={{ margin: '6px 0 0 18px', padding: 0 }}>
            {blockedDetails.map((line, index) => (
              <li key={`${line}-${index}`}>{line}</li>
            ))}
          </ul>
        </div>
      )}
      {explicitLines.map((line, index) => (
        <div key={index} className={`explanation-item ${
          line.includes('✓') || line.includes('verified') ? 'good' : (line.includes('✗') || line.includes('⚠') || line.includes('unverified')) ? 'warn' : ''
        }`}>
          {line}
        </div>
      ))}
    </div>
  );
}

function RankingTab({ ranking }) {
  return (
    <div className="ranking-list">
      <p className="tab-desc">All plants ranked by global score (80% avg suitability + 20% feasibility coverage).</p>
      {ranking.map((r, i) => (
        <div key={r.plantName} className="ranking-row">
          <div className="rank-position" style={{ color: i === 0 ? '#fbbf24' : i === 1 ? '#94a3b8' : i === 2 ? '#b45309' : 'var(--text3)' }}>{i + 1}</div>
          <div className="rank-name">{r.plantName}</div>
          <div className="rank-bars">
            {[
              { label: 'Avg Score', val: r.averageHybridScore, color: score2color(r.averageHybridScore) },
              { label: 'Global', val: r.globalScore, color: '#6366f1' },
            ].map(({ label, val, color }) => (
              <div key={label} className="rank-bar-row">
                <span>{label}</span>
                <div className="bar-track">
                  <div className="bar-fill" style={{ width: `${val || 0}%`, background: color }} />
                </div>
                <span>{(val || 0).toFixed(1)}</span>
              </div>
            ))}
          </div>
          <div className="rank-feasible">{r.feasibleSegments}/{r.totalSegments} viable</div>
        </div>
      ))}
    </div>
  );
}

function SpacingTab({ optimized, portfolio, mode, plant, hasCalibratedEsca }) {
  const items = mode === 'specific'
    ? optimized.filter(o => o.plantName?.toLowerCase() === plant?.toLowerCase())
    : optimized.slice(0, 5);

  return (
    <div>
      {portfolio?.allocation?.length > 0 && (
        <div className="ov-card" style={{ marginBottom: 20 }}>
          <h4>ESCA Stage 4 Conformal-LCB Multi-Species Portfolio (Max Share ≤ 45%)</h4>
          <p className="tab-desc" style={{ marginBottom: 10 }}>
            Expected 90% Lower Bound Survival: <strong>{((portfolio.expectedLowerBoundSurvival || 0) * 100).toFixed(1)}%</strong>
            {' · '}Expected Mean Survival: <strong>{((portfolio.expectedMeanSurvival || 0) * 100).toFixed(1)}%</strong>
            {' · '}Rao Diversity: <strong>{(portfolio.raoTraitDiversity || 0).toFixed(3)}</strong>
          </p>
          <div className="mini-table">
            {portfolio.allocation.map(a => (
              <div key={a.species} className="mini-row">
                <span className="mini-left"><strong>{a.species}</strong> ({a.threeWayDecision})</span>
                <span className="mini-right">
                  Weight {(a.weight * 100).toFixed(1)}% · Surv {(a.predictedSurvivalProb * 100).toFixed(1)}% (LCB {(a.conformal90Lower * 100).toFixed(1)}%)
                </span>
              </div>
            ))}
          </div>
        </div>
      )}
      <p className="tab-desc">Recommended spacing adjusted for your land's average terrain slope.</p>
      <div className="spacing-grid">
        {items.map(o => (
          <div key={o.plantName} className="spacing-card">
            <h4>{o.plantName}</h4>
            {[
              ['Plant spacing', `${(o.recommendedPlantSpacingMetres || 0).toFixed(1)} m`],
              ['Row spacing', `${(o.recommendedRowSpacingMetres || 0).toFixed(1)} m`],
              ['Density', `${(o.densityPlantsPerHectare || 0).toFixed(0)} plants/ha`],
              [hasCalibratedEsca ? 'Expected surviving stems' : 'Rule-only compatibility', `${(o.yieldEstimate || 0).toFixed(0)} stems${hasCalibratedEsca ? ' (24 mo)' : ''}`],
            ].map(([label, value]) => (
              <div key={label} className="spacing-stat">
                <span>{label}</span><strong>{value}</strong>
              </div>
            ))}
            <div className="spacing-score">
              <ScoreBadge score={o.averageScore || 0} />
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}

function score2color(score) {
  return score >= 75 ? '#22c55e' : score >= 55 ? '#f59e0b' : score >= 40 ? '#f97316' : '#ef4444';
}

function score2label(score) {
  return score >= 75 ? 'Highly Suitable' : score >= 55 ? 'Moderate' : score >= 40 ? 'Marginal' : 'Poor';
}
