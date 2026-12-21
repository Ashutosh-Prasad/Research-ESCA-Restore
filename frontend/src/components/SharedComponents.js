import React, { useEffect } from 'react';

function ScoreBadge({ score }) {
  const color = score2color(score);
  return (
    <span className="score-badge" style={{
      background: color + '22',
      color: color,
      border: `1px solid ${color}44`
    }}>
      {(score || 0).toFixed(1)} — {score2label(score || 0)}
    </span>
  );
}

function Spinner({ size = 16 }) {
  return <div className="spinner" style={{ width: size, height: size }} />;
}

function Toast({ msg, type = 'info', onClose }) {
  useEffect(() => {
    const timer = setTimeout(onClose, 4500);
    return () => clearTimeout(timer);
  }, [onClose]);

  return (
    <div className={`toast toast-${type}`} onClick={onClose}>
      {msg} <span className="toast-close">×</span>
    </div>
  );
}

function ErrorBox({ msg }) {
  if (!msg) return null;
  return <div className="form-error">⚠ {msg}</div>;
}

function score2color(score) {
  return score >= 75 ? '#22c55e' : score >= 55 ? '#f59e0b' : score >= 40 ? '#f97316' : '#ef4444';
}

function score2label(score) {
  return score >= 75 ? 'Highly Suitable' : score >= 55 ? 'Moderate' : score >= 40 ? 'Marginal' : 'Poor';
}

export { ScoreBadge, Spinner, Toast, ErrorBox, score2color, score2label };