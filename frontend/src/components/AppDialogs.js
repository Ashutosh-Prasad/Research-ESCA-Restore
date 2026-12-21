import React, { useEffect, useState } from 'react';
import * as api from '../services/api';
import { Spinner, ErrorBox } from './SharedComponents';

function DeleteConfirmDialog({ plotId, onConfirm, onCancel, loading }) {
  return (
    <div className="dialog-overlay" onClick={onCancel}>
      <div className="dialog-card" onClick={e => e.stopPropagation()}>
        <div className="dialog-icon">🗑️</div>
        <h3>Delete Plot #{plotId}?</h3>
        <p>
          This will permanently delete the land plot, all its segments,
          and all suitability results. This cannot be undone.
        </p>
        <div className="dialog-actions">
          <button className="btn-ghost" onClick={onCancel} disabled={loading}>Cancel</button>
          <button className="btn-danger" onClick={onConfirm} disabled={loading}>
            {loading ? <><Spinner size={14} /> Deleting…</> : 'Yes, delete it'}
          </button>
        </div>
      </div>
    </div>
  );
}

function PlotPickerDialog({ plots, onPick, onCancel, title = 'Select a Plot' }) {
  return (
    <div className="dialog-overlay" onClick={onCancel}>
      <div className="dialog-card" onClick={e => e.stopPropagation()} style={{ width: 520 }}>
        <div className="dialog-icon">📋</div>
        <h3>{title}</h3>
        <p>Select a plot to view analysis history.</p>
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8, marginTop: 16, maxHeight: 320, overflowY: 'auto' }}>
          {plots.map(p => (
            <button
              key={p.id}
              className="btn-ghost"
              style={{ justifyContent: 'space-between' }}
              onClick={() => onPick(p)}
              title={`Plot #${p.id}`}
            >
              <span>Plot #{p.id} ({p.regionType})</span>
              <span style={{ color: 'var(--text3)', fontFamily: 'var(--font-mono)', fontSize: 12 }}>
                {p.latitude?.toFixed?.(4)}, {p.longitude?.toFixed?.(4)}
              </span>
            </button>
          ))}
        </div>
        <div className="dialog-actions" style={{ marginTop: 18 }}>
          <button className="btn-ghost" onClick={onCancel}>Close</button>
        </div>
      </div>
    </div>
  );
}

function GlobalHistoryDialog({ plots, onOpenPlotHistory, onClose }) {
  const [rows, setRows] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  useEffect(() => {
    let mounted = true;
    setLoading(true);
    setError('');
    api.getSuitabilityHistory()
      .then(res => { if (mounted) setRows(Array.isArray(res.data) ? res.data : []); })
      .catch(err => { if (mounted) setError(err.response?.data?.message || 'Could not load history.'); })
      .finally(() => { if (mounted) setLoading(false); });
    return () => { mounted = false; };
  }, []);

  const fmt = (iso) => {
    if (!iso) return '—';
    try { return new Date(iso).toLocaleString(undefined, { day:'numeric', month:'short', year:'numeric', hour:'2-digit', minute:'2-digit' }); }
    catch { return iso; }
  };

  return (
    <div className="dialog-overlay" onClick={onClose}>
      <div className="dialog-card" onClick={e => e.stopPropagation()} style={{ width: 620 }}>
        <div className="dialog-icon">📜</div>
        <h3>All Analysis History</h3>
        <p>Latest runs appear first. Click any plot to open its stored results.</p>

        {loading && <div className="history-loading" style={{ padding: 14 }}><Spinner size={22} /><p>Loading…</p></div>}
        {error && !loading && <div className="history-empty" style={{ padding: 14 }}><p>{error}</p></div>}

        {!loading && !error && rows.length === 0 && (
          <div className="history-empty" style={{ padding: 14 }}>
            <p>No previous analysis data found yet.</p>
            <p className="subtle">Run an analysis once; it will then appear here for quick access.</p>
          </div>
        )}

        {!loading && !error && rows.length > 0 && (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 8, marginTop: 16, maxHeight: 360, overflowY: 'auto' }}>
            {rows.map(r => {
              const p = plots.find(x => x.id === r.landPlotId) || { id: r.landPlotId };
              return (
                <button
                  key={r.landPlotId}
                  className="btn-ghost"
                  style={{ justifyContent: 'space-between' }}
                  onClick={() => onOpenPlotHistory(p)}
                  title={`Open history for Plot #${r.landPlotId}`}
                >
                  <span>Plot #{r.landPlotId}</span>
                  <span style={{ display: 'flex', gap: 10, alignItems: 'center' }}>
                    <span style={{ color: 'var(--text3)', fontFamily: 'var(--font-mono)', fontSize: 12 }}>
                      {fmt(r.lastAnalysedAt)}
                    </span>
                    <span style={{ color: 'var(--text3)', fontFamily: 'var(--font-mono)', fontSize: 12 }}>
                      {r.plantCount} plants
                    </span>
                  </span>
                </button>
              );
            })}
          </div>
        )}

        <div className="dialog-actions" style={{ marginTop: 18 }}>
          <button className="btn-ghost" onClick={onClose}>Close</button>
        </div>
      </div>
    </div>
  );
}

function HistoryPanel({ plot, onClose, onSelectPlot }) {
  const [history, setHistory] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [opening, setOpening] = useState(false);
  const [deleteConfirm, setDeleteConfirm] = useState(false);
  const [deleteLoading, setDeleteLoading] = useState(false);

  useEffect(() => {
    api.getResults(plot.id)
      .then(res => {
        if (!Array.isArray(res.data) || res.data.length === 0) {
          setError('No previous analysis found for this plot.');
          setHistory([]);
          return;
        }
        const grouped = {};
        res.data.forEach(r => {
          if (!grouped[r.plantName]) {
            grouped[r.plantName] = { scores: [], feasible: 0, total: 0, lastRun: r.analysedAt };
          }
          grouped[r.plantName].scores.push(r.hybridScore);
          grouped[r.plantName].total++;
          if (r.economicallyFeasible) grouped[r.plantName].feasible++;
          if (Date.parse(r.analysedAt) > Date.parse(grouped[r.plantName].lastRun))
            grouped[r.plantName].lastRun = r.analysedAt;
        });
        const entries = Object.entries(grouped).map(([name, d]) => ({
          plantName: name,
          avgScore: d.scores.reduce((a, b) => a + b, 0) / d.scores.length,
          feasiblePct: Math.round(d.feasible / d.total * 100),
          segments: d.total,
          lastRun: d.lastRun,
        })).sort((a, b) => b.avgScore - a.avgScore);
        setHistory(entries);
      })
      .catch(err => setError(err.response?.data?.message || 'Could not load history for this plot.'))
      .finally(() => setLoading(false));
  }, [plot.id]);

  const fmt = (iso) => {
    if (!iso) return '—';
    try { return new Date(iso).toLocaleDateString(undefined, { day:'numeric', month:'short', year:'numeric' }); }
    catch { return iso; }
  };

  return (
    <div className="dialog-overlay" onClick={onClose}>
      <div className="history-panel" onClick={e => e.stopPropagation()}>
        <div className="history-header">
          <div>
            <h3>Analysis History</h3>
            <p className="subtle">Plot #{plot.displayNumber || plot.id} — {plot.latitude?.toFixed(4)}, {plot.longitude?.toFixed(4)}</p>
          </div>
          <button className="btn-ghost small" onClick={onClose}>✕ Close</button>
        </div>

        {loading && <div className="history-loading"><Spinner size={24} /><p>Loading history…</p></div>}
        {error && <div className="history-empty"><p>{error}</p>
                      <button className="btn-primary small" style={{marginTop:12}}
                              onClick={() => { onClose(); onSelectPlot(plot); }}>
                        Run first analysis →
                      </button>
                    </div>}

        {!loading && !error && history.length === 0 && (
          <div className="history-empty">
            <p>No previous analysis found for this plot.</p>
            <button className="btn-primary small" style={{marginTop:12}}
                    onClick={() => { onClose(); onSelectPlot(plot); }}>
              Run first analysis →
            </button>
          </div>
        )}

        {!loading && !error && history.length > 0 && (
          <>
            <p className="tab-desc" style={{ marginBottom: 12 }}>
              {history.length} plant{history.length > 1 ? 's' : ''} previously analysed.
              Scores are averages across all segments.
            </p>
            <div className="history-list">
              {history.map(h => (
                <div key={h.plantName} className="history-row">
                  <div className="history-plant">{h.plantName}</div>
                  <div className="history-score-bar">
                    <div className="history-bar-fill"
                         style={{ width: `${h.avgScore}%`, background: '#22c55e' }} />
                  </div>
                  <div className="history-score-num"
                       style={{ color: '#22c55e' }}>
                    {h.avgScore.toFixed(1)}
                  </div>
                  <div className="history-feasible">{h.feasiblePct}% viable</div>
                  <div className="history-date">{fmt(h.lastRun)}</div>
                </div>
              ))}
            </div>
            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 10, marginTop: 18 }}>
              <button
                className="btn-ghost full"
                onClick={async () => {
                  setOpening(true);
                  try {
                    const segRes = await api.getSegments(plot.id);
                    const explainRes = await api.explainablePlanStored(plot.id);
                    onClose();
                    onSelectPlot(plot, { segments: segRes.data, storedExplain: explainRes.data });
                  } catch {
                    setError('Could not load stored results. Try re-running analysis.');
                  } finally {
                    setOpening(false);
                  }
                }}
                disabled={opening}
                title="Open the last stored analysis results without re-running"
              >
                {opening ? <><Spinner size={14} /> Opening…</> : 'View Stored Results'}
              </button>
              <button className="btn-primary full"
                      onClick={() => { onClose(); onSelectPlot(plot); }}>
                Re-run Analysis →
              </button>
            </div>
            <div style={{ marginTop: 12, paddingTop: 12, borderTop: '1px solid var(--border)' }}>
              <button
                className="btn-ghost full"
                style={{ color: '#ef4444' }}
                onClick={() => setDeleteConfirm(true)}
                disabled={deleteLoading}
                title="Delete all analysis results for this plot"
              >
                {deleteLoading ? <><Spinner size={14} /> Deleting…</> : '🗑 Delete All History'}
              </button>
              {deleteConfirm && (
                <div style={{
                  marginTop: 12,
                  padding: 12,
                  background: '#fee2e2',
                  border: '1px solid #fecaca',
                  borderRadius: 4,
                  fontSize: 13
                }}>
                  <p style={{ margin: '0 0 10px 0' }}>⚠ Delete all {history.length} analysis result{history.length !== 1 ? 's' : ''} for this plot?</p>
                  <div style={{ display: 'flex', gap: 8 }}>
                    <button
                      className="btn-ghost"
                      onClick={() => setDeleteConfirm(false)}
                      disabled={deleteLoading}
                      style={{ flex: 1, fontSize: 12 }}
                    >
                      Cancel
                    </button>
                    <button
                      className="btn-danger"
                      onClick={async () => {
                        setDeleteLoading(true);
                        try {
                          await api.deleteHistoryForPlot(plot.id);
                          setHistory([]);
                          setDeleteConfirm(false);
                          setError('All history deleted.');
                        } catch (err) {
                          setError(err.response?.data?.message || 'Failed to delete history.');
                        } finally {
                          setDeleteLoading(false);
                        }
                      }}
                      disabled={deleteLoading}
                      style={{ flex: 1, fontSize: 12 }}
                    >
                      {deleteLoading ? 'Deleting…' : 'Yes, Delete'}
                    </button>
                  </div>
                </div>
              )}
            </div>
          </>
        )}
      </div>
    </div>
  );
}

function AddPlantModal({ onClose, onSaved, showToast }) {
  const emptyForm = {
    name: '', soilType: 'loamy',
    minTemperature: '', maxTemperature: '',
    minRainfall: '', maxRainfall: '',
    maxSlope: '', plantSpacing: '', rowSpacing: '',
    yieldFactor: '0.80',
  };
  const [form, setForm] = useState(emptyForm);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  const set = (k) => (e) => setForm(f => ({ ...f, [k]: e.target.value }));

  const validate = () => {
    if (!form.name.trim()) return 'Plant name is required.';
    if (!form.minTemperature) return 'Min temperature is required.';
    if (!form.maxTemperature) return 'Max temperature is required.';
    if (parseFloat(form.minTemperature) >= parseFloat(form.maxTemperature)) return 'Min temperature must be less than max.';
    if (!form.minRainfall) return 'Min rainfall is required.';
    if (!form.maxRainfall) return 'Max rainfall is required.';
    if (parseFloat(form.minRainfall) >= parseFloat(form.maxRainfall)) return 'Min rainfall must be less than max.';
    if (!form.maxSlope) return 'Max slope is required.';
    if (!form.plantSpacing) return 'Plant spacing is required.';
    if (!form.rowSpacing) return 'Row spacing is required.';
    if (!form.yieldFactor) return 'Yield factor is required.';
    const yf = parseFloat(form.yieldFactor);
    if (isNaN(yf) || yf <= 0 || yf > 1) return 'Yield factor must be between 0 and 1.';
    return null;
  };

  const handleSave = async () => {
    const err = validate();
    if (err) { setError(err); return; }
    setError(''); setLoading(true);
    try {
      const payload = {
        name: form.name.trim(),
        soilType: form.soilType,
        minTemperature: parseFloat(form.minTemperature),
        maxTemperature: parseFloat(form.maxTemperature),
        minRainfall: parseFloat(form.minRainfall),
        maxRainfall: parseFloat(form.maxRainfall),
        maxSlope: parseFloat(form.maxSlope),
        plantSpacing: parseFloat(form.plantSpacing),
        rowSpacing: parseFloat(form.rowSpacing),
        yieldFactor: parseFloat(form.yieldFactor),
      };
      const res = await api.addPlant(payload);
      showToast(`Plant '${payload.name}' added successfully!`, 'success');
      onSaved(res.data);
      onClose();
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to save plant. Check backend.');
    } finally { setLoading(false); }
  };

  return (
    <div className="dialog-overlay" onClick={onClose}>
      <div className="add-plant-modal" onClick={e => e.stopPropagation()}>
        <div className="history-header">
          <h3>Add Custom Plant</h3>
          <button className="btn-ghost small" onClick={onClose}>✕</button>
        </div>

        <div className="add-plant-grid">
          <div className="field add-plant-full">
            <label>Plant Name *</label>
            <input value={form.name} onChange={set('name')} placeholder="e.g. Guava" />
          </div>

          <div className="field">
            <label>Preferred Soil *</label>
            <select value={form.soilType} onChange={set('soilType')}>
              {['loamy', 'sandy', 'clay'].map(s => <option key={s}>{s}</option>)}
            </select>
          </div>
          <div className="field">
            <label>Yield Factor * (0–1)</label>
            <input type="number" step="0.01" min="0.01" max="1"
                   value={form.yieldFactor} onChange={set('yieldFactor')} placeholder="0.80" />
          </div>

          <div className="field">
            <label>Min Temperature (°C) *</label>
            <input type="number" value={form.minTemperature} onChange={set('minTemperature')} placeholder="18" />
          </div>
          <div className="field">
            <label>Max Temperature (°C) *</label>
            <input type="number" value={form.maxTemperature} onChange={set('maxTemperature')} placeholder="38" />
          </div>

          <div className="field">
            <label>Min Rainfall (mm/yr) *</label>
            <input type="number" value={form.minRainfall} onChange={set('minRainfall')} placeholder="600" />
          </div>
          <div className="field">
            <label>Max Rainfall (mm/yr) *</label>
            <input type="number" value={form.maxRainfall} onChange={set('maxRainfall')} placeholder="1800" />
          </div>

          <div className="field">
            <label>Max Slope (°) *</label>
            <input type="number" value={form.maxSlope} onChange={set('maxSlope')} placeholder="12" />
          </div>
          <div className="field">
            <label>Plant Spacing (m) *</label>
            <input type="number" step="0.5" value={form.plantSpacing} onChange={set('plantSpacing')} placeholder="6" />
          </div>
          <div className="field">
            <label>Row Spacing (m) *</label>
            <input type="number" step="0.5" value={form.rowSpacing} onChange={set('rowSpacing')} placeholder="6" />
          </div>
        </div>

        {error && <div className="form-error" style={{ marginTop: 12 }}>{error}</div>}

        <div style={{ display: 'flex', gap: 10, marginTop: 20 }}>
          <button className="btn-ghost" onClick={onClose} disabled={loading}>Cancel</button>
          <button className="btn-primary" onClick={handleSave} disabled={loading} style={{ flex: 1 }}>
            {loading ? <><Spinner size={14} /> Saving…</> : '✓ Save Plant'}
          </button>
        </div>
      </div>
    </div>
  );
}

function ExportOptionsModal({ explain, segments, onExport, onClose }) {
  const [selectedPlants, setSelectedPlants] = useState([]);
  const [includeGeoData, setIncludeGeoData] = useState(true);
  const [includeNonPlantable, setIncludeNonPlantable] = useState(false);
  const [search, setSearch] = useState('');

  const allPlants = Array.from(new Set(
    (explain || []).map(e => e.plantName).filter(Boolean)
  )).sort();

  const filtered = allPlants.filter(p => p.toLowerCase().includes(search.toLowerCase()));

  useEffect(() => {
    if (selectedPlants.length === 0 && allPlants.length > 0) {
      setSelectedPlants(allPlants);
    }
  }, [allPlants, selectedPlants.length]);

  const togglePlant = (plantName) => {
    if (selectedPlants.includes(plantName)) {
      setSelectedPlants(selectedPlants.filter(p => p !== plantName));
    } else {
      setSelectedPlants([...selectedPlants, plantName]);
    }
  };

  const handleSelectAll = () => setSelectedPlants(allPlants);
  const handleClearAll = () => setSelectedPlants([]);
  const handleSelectVisible = () => {
    const visiblePlants = filtered.filter(p => !selectedPlants.includes(p));
    setSelectedPlants([...selectedPlants, ...visiblePlants]);
  };

  return (
    <div className="dialog-overlay" onClick={onClose}>
      <div className="dialog-card" onClick={e => e.stopPropagation()} style={{ width: 520 }}>
        <div className="history-header">
          <h3>⬇️ Export CSV — Select Options</h3>
          <button className="btn-ghost small" onClick={onClose}>✕</button>
        </div>

        <p className="tab-desc" style={{ marginBottom: 12 }}>
          Choose which plants and data sections to include in the export.
        </p>

        <div style={{ marginBottom: 12 }}>
          <label style={{ display: 'flex', gap: 8, marginBottom: 8 }}>
            <input
              type="checkbox"
              checked={includeGeoData}
              onChange={e => setIncludeGeoData(e.target.checked)}
            />
            <span>Include raw geo/environmental data</span>
          </label>
          <label style={{ display: 'flex', gap: 8 }}>
            <input
              type="checkbox"
              checked={includeNonPlantable}
              onChange={e => setIncludeNonPlantable(e.target.checked)}
            />
            <span>Include non-plantable surface details</span>
          </label>
        </div>

        <h4 style={{ fontSize: 12, marginBottom: 8 }}>Select Plants</h4>

        <div style={{ marginBottom: 8 }}>
          <input
            type="text"
            placeholder="Search plants…"
            value={search}
            onChange={e => setSearch(e.target.value)}
            style={{
              width: '100%',
              padding: '6px 10px',
              border: '1px solid var(--border)',
              borderRadius: 3,
              fontSize: 12,
              marginBottom: 8,
            }}
          />
        </div>

        <div style={{ display: 'flex', gap: 8, marginBottom: 12, flexWrap: 'wrap' }}>
          <button className="btn-primary small" onClick={handleSelectAll} style={{ flex: 1, minWidth: 90 }}>
            Select All
          </button>
          <button className="btn-ghost small" onClick={handleSelectVisible} style={{ flex: 1, minWidth: 110 }}>
            Select Visible
          </button>
          <button className="btn-ghost small" onClick={handleClearAll} style={{ flex: 1, minWidth: 90 }}>
            Clear All
          </button>
          <span style={{ color: 'var(--text3)', fontSize: 11, alignSelf: 'center', minWidth: 50 }}>
            {selectedPlants.length}/{allPlants.length}
          </span>
        </div>

        <div style={{
          maxHeight: 240,
          overflowY: 'auto',
          border: '1px solid var(--border)',
          borderRadius: 3,
          padding: 8,
          marginBottom: 12,
        }}>
          {filtered.length === 0 ? (
            <p style={{ color: 'var(--text3)', padding: 4, fontSize: 12 }}>
              No plants matching "{search}"
            </p>
          ) : (
            filtered.map(plantName => (
              <label
                key={plantName}
                style={{
                  display: 'flex',
                  gap: 8,
                  padding: '4px 6px',
                  cursor: 'pointer',
                  fontSize: 12,
                  marginBottom: 3,
                }}
              >
                <input
                  type="checkbox"
                  checked={selectedPlants.includes(plantName)}
                  onChange={() => togglePlant(plantName)}
                />
                <span>{plantName}</span>
              </label>
            ))
          )}
        </div>

        <div style={{ display: 'flex', gap: 10 }}>
          <button className="btn-ghost" onClick={onClose} style={{ flex: 1 }}>
            Cancel
          </button>
          <button
            className="btn-primary"
            onClick={() => onExport({ selectedPlants, includeGeoData, includeNonPlantable })}
            disabled={selectedPlants.length === 0}
            style={{ flex: 1 }}
          >
            ⬇️ Export CSV
          </button>
        </div>
      </div>
    </div>
  );
}

function PlantSelectorModal({ explain, selectedPlants, onSelect, onClose }) {
  const [search, setSearch] = useState('');

  const allPlants = Array.from(new Set(
    (explain || []).map(e => e.plantName).filter(Boolean)
  )).sort();

  const filtered = allPlants.filter(p => p.toLowerCase().includes(search.toLowerCase()));

  const handleSelectAll = () => {
    onSelect(allPlants);
    setSearch('');
  };

  const handleSelectVisible = () => {
    const visiblePlants = filtered.filter(p => !selectedPlants.includes(p));
    onSelect([...selectedPlants, ...visiblePlants]);
    setSearch('');
  };

  const handleClearAll = () => {
    onSelect([]);
    setSearch('');
  };

  const togglePlant = (plantName) => {
    if (selectedPlants.includes(plantName)) {
      onSelect(selectedPlants.filter(p => p !== plantName));
    } else {
      onSelect([...selectedPlants, plantName]);
    }
  };

  return (
    <div className="dialog-overlay" onClick={onClose}>
      <div className="dialog-card" onClick={e => e.stopPropagation()} style={{ width: 480 }}>
        <div className="history-header">
          <h3>📋 Select Plants to Display</h3>
          <button className="btn-ghost small" onClick={onClose}>✕</button>
        </div>

        <p className="tab-desc" style={{ marginBottom: 12 }}>
          Choose which plants to include in analysis results and CSV export.
        </p>

        <div style={{ marginBottom: 12 }}>
          <input
            type="text"
            placeholder="Search plants…"
            value={search}
            onChange={e => setSearch(e.target.value)}
            style={{
              width: '100%',
              padding: '8px 12px',
              border: '1px solid var(--border)',
              borderRadius: '4px',
              fontSize: 13,
            }}
          />
        </div>

        <div style={{ marginBottom: 12, display: 'flex', gap: 8, flexWrap: 'wrap' }}>
          <button className="btn-primary small" onClick={handleSelectAll} style={{ flex: 1, minWidth: 90 }}>
            Select All
          </button>
          <button className="btn-ghost small" onClick={handleSelectVisible} style={{ flex: 1, minWidth: 110 }}>
            Select Visible
          </button>
          <button className="btn-ghost small" onClick={handleClearAll} style={{ flex: 1, minWidth: 90 }}>
            Clear All
          </button>
          <span style={{ color: 'var(--text3)', fontSize: 12, alignSelf: 'center' }}>
            {selectedPlants.length}/{allPlants.length}
          </span>
        </div>

        <div style={{
          maxHeight: 280,
          overflowY: 'auto',
          border: '1px solid var(--border)',
          borderRadius: 4,
          padding: 8,
          marginBottom: 12,
        }}>
          {filtered.length === 0 ? (
            <p style={{ color: 'var(--text3)', padding: 8 }}>No plants matching "{search}"</p>
          ) : (
            filtered.map(plantName => (
              <label
                key={plantName}
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  gap: 8,
                  padding: '6px 8px',
                  cursor: 'pointer',
                  borderRadius: 2,
                  marginBottom: 4,
                }}
              >
                <input
                  type="checkbox"
                  checked={selectedPlants.includes(plantName)}
                  onChange={() => togglePlant(plantName)}
                  style={{ cursor: 'pointer' }}
                />
                <span>{plantName}</span>
              </label>
            ))
          )}
        </div>

        <div style={{ display: 'flex', gap: 10 }}>
          <button className="btn-ghost" onClick={onClose} style={{ flex: 1 }}>
            Close
          </button>
          <button className="btn-primary" onClick={onClose} style={{ flex: 1 }}>
            ✓ Apply
          </button>
        </div>
      </div>
    </div>
  );
}

export {
  DeleteConfirmDialog,
  PlotPickerDialog,
  GlobalHistoryDialog,
  HistoryPanel,
  AddPlantModal,
  ExportOptionsModal,
  PlantSelectorModal,
};
