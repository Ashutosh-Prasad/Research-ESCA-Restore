import React, { useState } from 'react';
import { DeleteConfirmDialog } from './AppDialogs';
import { Spinner } from './SharedComponents';

function HomeScreen({ user, plots, onNewPlot, onSelectPlot, onShowHistory, onLogout, loading, onDeletePlot }) {
  const [deletingId, setDeletingId] = useState(null);
  const [deleteLoading, setDeleteLoading] = useState(false);

  const handleDeleteConfirm = async () => {
    setDeleteLoading(true);
    await onDeletePlot(deletingId);
    setDeleteLoading(false);
    setDeletingId(null);
  };

  return (
    <div className="screen">
      {deletingId && (
        <DeleteConfirmDialog
          plotId={deletingId}
          onConfirm={handleDeleteConfirm}
          onCancel={() => setDeletingId(null)}
          loading={deleteLoading}
        />
      )}

      <div className="home-header">
        <div>
          <h2>Welcome, {user.name}</h2>
          <p className="subtitle">Select a land plot to analyse, or create a new one.</p>
        </div>
        <div className="header-actions">
          <button className="btn-primary" onClick={onNewPlot}>+ New Land Plot</button>
          <button className="btn-ghost" onClick={onLogout}>Sign Out</button>
        </div>
      </div>

      {loading ? (
        <div className="loading-state"><Spinner size={32} /><p>Loading your plots…</p></div>
      ) : plots.length === 0 ? (
        <div className="empty-state">
          <div className="empty-icon">🗺️</div>
          <h3>No land plots yet</h3>
          <p>Click <strong>+ New Land Plot</strong> to define your first region for analysis.</p>
        </div>
      ) : (
        <div className="plots-grid">
          {plots.map((plot, index) => (
            <div key={plot.id} className="plot-card" onClick={() => onSelectPlot(plot)}>
              <div className="plot-card-header">
                <span className="plot-type-badge">{plot.regionType}</span>
                <div className="plot-card-right">
                  <span className="plot-id">Plot #{index + 1}</span>
                  <button
                    className="btn-delete-plot"
                    title="Delete this plot"
                    onClick={(e) => { e.stopPropagation(); setDeletingId(plot.id); }}
                  >✕</button>
                </div>
              </div>
              <div className="plot-coords">📍 {plot.latitude?.toFixed(4)}, {plot.longitude?.toFixed(4)}</div>
              {plot.area > 0 && <div className="plot-area">📐 {plot.area} ha</div>}

              <div className="plot-card-footer">
                <div className="plot-cta">Analyse this plot →</div>
                <button
                  className="btn-history"
                  title="View previous analysis results"
                  onClick={(e) => { e.stopPropagation(); onShowHistory(plot); }}
                >📋 History</button>
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}

export { HomeScreen };
