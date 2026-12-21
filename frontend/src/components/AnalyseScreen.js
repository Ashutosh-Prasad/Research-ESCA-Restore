import React, { useEffect, useState } from 'react';
import * as api from '../services/api';
import { AddPlantModal } from './AppDialogs';
import { Spinner, ErrorBox } from './SharedComponents';

const SOIL_TYPES = ['loamy', 'sandy', 'clay'];
const STEPS_SPECIFIC = [
  { id: 'cluster',  label: 'Assigning De Martonne & AOA regime'     },
  { id: 'score',    label: 'Scoring survival with ESCA/rule engine' },
  { id: 'feasible', label: 'Evaluating agronomic feasibility'       },
  { id: 'explain',  label: 'Generating explanations'                },
];
const STEPS_BEST = [
  { id: 'cluster',  label: 'Assigning De Martonne & AOA regime'     },
  { id: 'score',    label: 'Evaluating all species across segments' },
  { id: 'rank',     label: 'Building global species ranking'        },
  { id: 'optimise', label: 'Optimizing spacing & surviving stems'   },
  { id: 'explain',  label: 'Generating explanations'                },
];

export function AnalyseScreen({ plot, segments: initSegs, plants, onBack, onResults, showToast, onPlantsUpdated }) {
  const [mode, setMode] = useState('');
  const [plant, setPlant] = useState(plants[0]?.name || 'Mango');
  const [segments, setSegments] = useState(initSegs);
  const [loading, setLoading] = useState(false);
  const [regenLoading, setRegenLoading] = useState(false);
  const [error, setError] = useState('');
  const [showAddPlant, setShowAddPlant] = useState(false);
  const [storedAvailable, setStoredAvailable] = useState(false);
  const [storedLoading, setStoredLoading] = useState(false);
  const [steps, setSteps] = useState([]);
  const [activeStep, setActiveStep] = useState(-1);
  const [doneSteps, setDoneSteps] = useState([]);

  useEffect(() => {
    let mounted = true;
    api.explainablePlanStored(plot.id)
      .then(res => { if (mounted) setStoredAvailable(Array.isArray(res.data) && res.data.length > 0); })
      .catch(() => { if (mounted) setStoredAvailable(false); });
    return () => { mounted = false; };
  }, [plot.id]);

  useEffect(() => {
    api.getValidationStatus()
      .then(res => setValidationStatus(res.data))
      .catch(() => setValidationStatus(null));
    api.getModelAccuracy()
      .then(res => setEscaBenchmarks(res.data))
      .catch(() => setEscaBenchmarks(null));
  }, []);

  const [validationStatus, setValidationStatus] = useState(null);
  const [escaBenchmarks, setEscaBenchmarks] = useState(null);

  const advanceStep = (idx, stepList) => {
    setActiveStep(idx);
    setDoneSteps(stepList.slice(0, idx).map((_, i) => i));
  };

  const regenerate = async () => {
    setRegenLoading(true);
    try {
      const res = await api.generateSegments(plot.id);
      setSegments(res.data);
      showToast(`✓ ${res.data.length} segments regenerated`, 'success');
    } catch (err) {
      showToast(err.response?.data?.message || 'Regeneration failed', 'error');
    } finally {
      setRegenLoading(false);
    }
  };

  const runAnalysis = async () => {
    if (!mode) {
      setError('Choose an analysis mode first.');
      return;
    }
    if (!segments.length) {
      setError('No segments found. Click Regenerate first.');
      return;
    }

    setError('');
    setLoading(true);

    const stepList = mode === 'specific' ? STEPS_SPECIFIC : STEPS_BEST;
    setSteps(stepList);
    setDoneSteps([]);
    setActiveStep(0);

    try {
      if (mode === 'specific') {
        advanceStep(0, stepList);
        const explainRes = await api.explainablePlan(plot.id);

        advanceStep(1, stepList);
        const evalRes = await api.evaluatePlant(plot.id, plant);

        advanceStep(2, stepList);
        await new Promise(r => setTimeout(r, 300));

        advanceStep(3, stepList);
        await new Promise(r => setTimeout(r, 400));

        setDoneSteps(stepList.map((_, idx) => idx));
        setActiveStep(-1);
        onResults({ mode, plant, explain: explainRes.data, evaluate: evalRes.data, plotId: plot.id, segments });
      } else {
        advanceStep(0, stepList);
        const rankRes = await api.globalRanking(plot.id);

        advanceStep(1, stepList);
        const explainRes = await api.explainablePlan(plot.id);

        advanceStep(2, stepList);
        await new Promise(r => setTimeout(r, 250));

        advanceStep(3, stepList);
        const optRes = await api.optimizedPlan(plot.id);
        const portRes = await api.optimizeEscaPortfolio(plot.id).catch(() => ({ data: null }));

        advanceStep(4, stepList);
        await new Promise(r => setTimeout(r, 300));

        setDoneSteps(stepList.map((_, idx) => idx));
        setActiveStep(-1);
        onResults({
          mode,
          explain: explainRes.data,
          ranking: rankRes.data,
          optimized: optRes.data,
          portfolio: portRes?.data,
          plotId: plot.id,
          segments,
        });
      }
    } catch (err) {
      setSteps([]);
      setActiveStep(-1);
      setDoneSteps([]);
      setError(err.response?.data?.message || 'Analysis failed. Is the Flask ML service running on port 5000?');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="screen">
      <div className="screen-header">
        <button className="btn-ghost" onClick={onBack}>← Back</button>
        <h2>Analyse — Plot #{plot.displayNumber || plot.id}</h2>
        <div style={{ marginLeft: 'auto', display: 'flex', gap: 8, alignItems: 'center' }}>
          <span className="plot-type-badge">{plot.regionType}</span>
          {plot.area > 0 && <span className="plot-type-badge">{plot.area} ha</span>}
          {storedAvailable && (
            <button
              className="btn-ghost small"
              disabled={storedLoading}
              title="Open last stored analysis results (no re-analysis)"
              onClick={async () => {
                setStoredLoading(true);
                try {
                  const explainRes = await api.explainablePlanStored(plot.id);
                  onResults({ mode: 'best', explain: explainRes.data, plotId: plot.id, segments, evaluate: [] });
                } catch {
                  showToast('Could not load stored results for this plot.', 'error');
                } finally {
                  setStoredLoading(false);
                }
              }}
            >
              {storedLoading ? <Spinner size={14} /> : '📂 View Stored'}
            </button>
          )}
        </div>
      </div>

      <div className="analyse-layout">
        <div className="segments-panel">
          <div className="panel-header">
            <h3>Land Segments ({segments.length})</h3>
            <button className="btn-ghost small" onClick={regenerate} disabled={regenLoading}>
              {regenLoading ? <Spinner /> : '↺ Regenerate'}
            </button>
          </div>

          {segments.length === 0 ? (
            <div className="empty-state" style={{ padding: 32 }}>
              <p>No segments yet.<br />Click Regenerate to create them.</p>
            </div>
          ) : (
            <div className="segments-list">
              {segments.map(s => (
                <div key={s.id} className="segment-item">
                  <div className="seg-index">S{s.segmentIndex}</div>
                  <div className="seg-details">
                    <div className="seg-row">
                      <span title="Temperature">🌡 {s.temperature?.toFixed(1)}°C</span>
                      <span title="Annual rainfall">🌧 {s.rainfall?.toFixed(0)}mm</span>
                      <span title="Slope">⛰ {s.slope?.toFixed(1)}°</span>
                    </div>
                    <div className="seg-row">
                      <span title="NDVI vegetation index">🌿 NDVI {s.vegetationIndex?.toFixed(2)}</span>
                      <span title="Soil type">🪨 {s.soilType}</span>
                      {s.landUseType && s.landUseType !== 'UNKNOWN' && (
                        <span className="landuse-tag" title="Land use classification (best-effort)">
                          🗺 {s.landUseType}
                        </span>
                      )}
                      {s.surfaceType && s.surfaceType !== 'UNKNOWN' && s.surfaceType !== 'PLANTABLE' && (
                        <span
                          className="surface-tag"
                          title={s.nonPlantableReason || 'Surface classified as non-plantable'}
                        >
                          🧱 {s.surfaceType}
                        </span>
                      )}
                      {typeof s.plantableProbability === 'number' && (
                        <span className="plantable-tag" title="Estimated physical plantability (best-effort)">
                          🌱 {Math.round(s.plantableProbability * 100)}%
                        </span>
                      )}
                      {s.terrainHazard && (
                        <span
                          className="hazard-tag"
                          title={
                            (s.terrainHazardReason || 'Terrain hazard detected') +
                            (s.hazardVerificationSource ? `\nSource: ${s.hazardVerificationSource}` : '')
                            + (typeof s.externalFloodProne === 'boolean' ? `\nExternal flood: ${s.externalFloodProne ? 'YES' : 'NO'}` : '')
                            + (typeof s.externalLandslideProne === 'boolean' ? `\nExternal landslide: ${s.externalLandslideProne ? 'YES' : 'NO'}` : '')
                          }
                        >
                          ⚠ Hazard
                        </span>
                      )}
                      {s.recommendationBlocked && (
                        <span
                          className="surface-tag"
                          title={s.recommendationBlockReason || s.nonPlantableReason || 'Recommendation blocked by the publication-safe evidence gate'}
                        >
                          🚫 Blocked
                        </span>
                      )}
                      {s.crossValidationFlag && (
                        <span
                          className="cv-flag-tag"
                          title={
                            `Two climate sources disagreed — confidence reduced.\n` +
                            `Open-Meteo: ${s.rainfall?.toFixed?.(0) ?? 'n/a'}mm, ${s.temperature?.toFixed?.(1) ?? 'n/a'}°C\n` +
                            `NASA POWER: ${s.nasaRainfallMm?.toFixed?.(0) ?? 'n/a'}mm, ${s.nasaTemperatureC?.toFixed?.(1) ?? 'n/a'}°C\n` +
                            `Diff: ΔRain ${s.crossValidationRainDiffMm?.toFixed?.(0) ?? 'n/a'}mm, ΔTemp ${s.crossValidationTempDiffC?.toFixed?.(1) ?? 'n/a'}°C`
                          }
                        >
                          🔍 CV
                        </span>
                      )}
                    </div>
                    <div className="confidence-bar-row">
                      <div className="conf-track">
                        <div className="conf-fill" style={{ width: `${((s.dataConfidence || 0.9) * 100).toFixed(0)}%` }} />
                      </div>
                      <span className="conf-label">{((s.dataConfidence || 0.9) * 100).toFixed(0)}% data confidence</span>
                    </div>
                    
                    {/* Phase 3: 4-Component Confidence Breakdown */}
                    <div className="confidence-breakdown">
                      <div className="breakdown-label">Confidence Breakdown:</div>
                      
                      {/* Component 1: Source Evidence Reliability (Multi-source Agreement) */}
                      <div className="breakdown-component">
                        <div className="comp-header">
                          <span className="comp-icon">🔗</span>
                          <span className="comp-title">Multi-Source Agreement</span>
                          <span className="comp-value">
                            {s.sourceEvidenceReliability !== undefined 
                              ? `${(s.sourceEvidenceReliability * 100).toFixed(0)}%` 
                              : 'N/A'}
                          </span>
                        </div>
                        <div className="comp-bar">
                          <div 
                            className="comp-fill source-reliability" 
                            style={{ width: `${(s.sourceEvidenceReliability ?? 0) * 100}%` }} 
                          />
                        </div>
                        <div className="comp-description">
                          {s.sourceEvidenceReliability !== undefined 
                            ? (s.sourceEvidenceReliability > 0.8 
                                ? 'Strong agreement from OSM, satellite, and water sources'
                                : s.sourceEvidenceReliability > 0.6 
                                  ? 'Moderate multi-source agreement'
                                  : s.sourceEvidenceReliability > 0.4
                                    ? 'Weak agreement; sources partially disagree'
                                    : 'Conflicting evidence from sources')
                            : 'Single source or no verification'}
                        </div>
                      </div>
                      
                      {/* Component 2: Prediction Uncertainty (Model Confidence) */}
                      <div className="breakdown-component">
                        <div className="comp-header">
                          <span className="comp-icon">🤖</span>
                          <span className="comp-title">Model Prediction Confidence</span>
                          <span className="comp-value">
                            {s.predictionUncertainty !== undefined 
                              ? `${((1 - s.predictionUncertainty) * 100).toFixed(0)}%` 
                              : 'N/A'}
                          </span>
                        </div>
                        <div className="comp-bar">
                          <div 
                            className="comp-fill prediction-confidence" 
                            style={{ width: `${(1 - (s.predictionUncertainty ?? 0.5)) * 100}%` }} 
                          />
                        </div>
                        <div className="comp-description">
                          {s.predictionUncertainty !== undefined
                            ? (s.predictionUncertainty < 0.3
                                ? 'High model confidence on plantability prediction'
                                : s.predictionUncertainty < 0.6
                                  ? 'Moderate model confidence'
                                  : 'High model uncertainty; multiple factors conflict')
                            : 'Ready for next phase'}
                        </div>
                      </div>
                      
                      {/* Component 3: Calibration Status (Climate Zone Match) */}
                      <div className="breakdown-component">
                        <div className="comp-header">
                          <span className="comp-icon">🌍</span>
                          <span className="comp-title">Model Calibration (Climate Zone)</span>
                          <span className="comp-value">
                            {s.calibrationStatus ? '✓ Calibrated' : '⏳ Ready'}
                          </span>
                        </div>
                        <div className="comp-bar">
                          <div 
                            className="comp-fill calibration-status" 
                            style={{ width: `${s.calibrationStatus ? 100 : 50}%` }} 
                          />
                        </div>
                        <div className="comp-description">
                          {s.calibrationStatus 
                            ? 'Model trained on similar climate zones (higher confidence)'
                            : 'Awaiting field calibration data (Phase 5)'}
                        </div>
                      </div>
                      
                      {/* Component 4: Holdout Evaluation Status (Geographic Validation) */}
                      <div className="breakdown-component publication-gate">
                        <div className="comp-header">
                          <span className="comp-icon">🔐</span>
                          <span className="comp-title">Publication Gate (Holdout Test)</span>
                          <span className="comp-value">
                            {s.holdoutEvaluationStatus ? '✓ CLEARED' : '🔒 BLOCKED'}
                          </span>
                        </div>
                        <div className="comp-bar">
                          <div 
                            className="comp-fill holdout-status" 
                            style={{ width: `${s.holdoutEvaluationStatus ? 100 : 0}%` }} 
                          />
                        </div>
                        <div className="comp-description">
                          {s.holdoutEvaluationStatus 
                            ? 'Geographic held-out test passed; accuracy claims permitted'
                            : 'Requires 100+ plantation sites with 18+ month outcomes (Phase 5)'}
                        </div>
                      </div>
                    </div>
                    
                    {/* Aggregate source reliability bar */}
                    <div className="confidence-bar-row">
                      <div className="conf-track">
                        <div className="conf-fill reliability-fill" style={{ width: `${s.reliabilityScore ?? 0}%` }} />
                      </div>
                      <span className="conf-label" title={(s.reliabilityFactors || []).join('\n')}>
                        {s.reliabilityScore ?? 0}% source reliability: {s.reliabilityLevel || 'Unverified'}
                      </span>
                    </div>
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>

        <div className="config-panel">
          <h3>Choose Analysis Mode</h3>
          <div className="mode-cards">
            <div className={`mode-card ${mode === 'specific' ? 'selected' : ''}`} onClick={() => setMode('specific')}>
              <div className="mode-icon">🌿</div>
              <h4>Evaluate a Specific Plant</h4>
              <p>Know exactly which plant you want to grow? Check how suitable your land is for it.</p>
            </div>
            <div className={`mode-card ${mode === 'best' ? 'selected' : ''}`} onClick={() => setMode('best')}>
              <div className="mode-icon">🏆</div>
              <h4>Find the Best Plant</h4>
              <p>Let the system test all {plants.length} plants and rank them — find the optimal choice automatically.</p>
            </div>
          </div>

          {mode === 'specific' && (
            <div style={{ marginTop: 20 }}>
              {showAddPlant && (
                <AddPlantModal
                  onClose={() => setShowAddPlant(false)}
                  onSaved={(updatedList) => {
                    onPlantsUpdated(updatedList);
                    setShowAddPlant(false);
                  }}
                  showToast={showToast}
                />
              )}
              <div className="field">
                <label>Select Plant</label>
                <div className="plant-select-row">
                  <select value={plant} onChange={e => setPlant(e.target.value)} className="plant-select">
                    {plants.map(p => (
                      <option key={p.name} value={p.name}>
                        {p.name}{p.scientificName ? ` (${p.scientificName})` : ''} ({p.soilType}, {p.minTemperature}–{p.maxTemperature}°C)
                      </option>
                    ))}
                  </select>
                  <button className="btn-add-plant" onClick={() => setShowAddPlant(true)} title="Add a custom plant to the database">
                    + Add Plant
                  </button>
                </div>
              </div>
            </div>
          )}

          <ErrorBox msg={error} />

          {loading && steps.length > 0 && (
            <div className="progress-steps">
              {steps.map((s, i) => {
                const done = doneSteps.includes(i);
                const active = activeStep === i;
                return (
                  <div key={s.id} className={`progress-step ${done ? 'done' : active ? 'active' : 'pending'}`}>
                    <div className="step-icon">
                      {done ? '✓' : active ? <Spinner size={12} /> : '○'}
                    </div>
                    <span className="step-label">{s.label}</span>
                  </div>
                );
              })}
            </div>
          )}

          <button className="btn-primary full" style={{ marginTop: loading ? 8 : 20 }} onClick={runAnalysis} disabled={loading || !mode}>
            {loading ? <><Spinner size={14} /> Running analysis…</> : '🔍 Run Full Analysis'}
          </button>

          {validationStatus && (
            <div className={`model-accuracy-badge ${validationStatus.publicationMlAllowed ? 'good' : 'warn'}`}>
              <div className="acc-row">
                <span className="acc-label">Publication Validation Gate</span>
                <span className={`acc-status ${validationStatus.publicationMlAllowed ? 'pass' : 'fail'}`}>
                  {validationStatus.publicationMlAllowed ? 'Predictive ML approved' : 'Predictive accuracy blocked'}
                </span>
              </div>
              <div className="acc-row">
                <span className="acc-metric">{validationStatus.confidenceMetricName}</span>
                <span className="acc-metric">
                  {validationStatus.thirdPartyVerificationConfigured ? 'Third-party configured' : 'Third-party pending'}
                </span>
                <span className="acc-metric">{validationStatus.approvedDataset}</span>
              </div>
              <div className="acc-note">{validationStatus.confidenceMetricDescription}</div>
              <div className="acc-note">{validationStatus.accuracyClaimStatus}</div>
              {escaBenchmarks?.framework === 'ESCA-Restore' && (
                <div className="acc-row" style={{ marginTop: 6, flexWrap: 'wrap', gap: 6 }}>
                  <span className="acc-metric">
                    ESCA Spatial-Block wBrier: {escaBenchmarks.stage2Survival?.spatialBlockWeightedBrier ?? '—'}
                  </span>
                  <span className="acc-metric">
                    DST Conflict AUROC: {escaBenchmarks.stage0NonCircular?.conflictDisagreementAuroc ?? '—'}
                  </span>
                  {escaBenchmarks.stage3Conformal90?.marginalCoverage != null && (
                    <span className="acc-metric">
                      Conformal 90% Cov: {(escaBenchmarks.stage3Conformal90.marginalCoverage * 100).toFixed(1)}%
                    </span>
                  )}
                </div>
              )}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
