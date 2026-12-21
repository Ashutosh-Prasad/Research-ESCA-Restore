import React, { useState, useCallback } from 'react';
import * as api from '../services/api';
import { InteractiveMap } from './MapComponents';
import { Spinner, ErrorBox } from './SharedComponents';

function NewPlotScreen({ user, onBack, onCreated, showToast }) {
  const [lat, setLat] = useState('');
  const [lng, setLng] = useState('');
  const [area, setArea] = useState('');
  const [regionType, setRegionType] = useState('CIRCULAR');
  const [polygonCoords, setPolygonCoords] = useState(null);
  const [showMap, setShowMap] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [geoLoading, setGeoLoading] = useState(false);

  const handleAutoDetect = useCallback(() => {
    if (!navigator.geolocation) {
      showToast('Your browser does not support geolocation.', 'error');
      return;
    }
    setGeoLoading(true);
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        const detectedLat = pos.coords.latitude.toFixed(6);
        const detectedLng = pos.coords.longitude.toFixed(6);
        setLat(detectedLat);
        setLng(detectedLng);
        setGeoLoading(false);
        showToast(`📍 Location detected: ${detectedLat}, ${detectedLng}`, 'success');
      },
      (err) => {
        setGeoLoading(false);
        const messages = {
          1: 'Location access denied. Please allow location permission in your browser.',
          2: 'Location unavailable. Try entering coordinates manually.',
          3: 'Location request timed out. Try again.',
        };
        showToast(messages[err.code] || 'Could not detect location.', 'error');
      },
      { enableHighAccuracy: true, timeout: 10000, maximumAge: 0 }
    );
  }, [showToast]);

  const handleCenterPicked = useCallback((latitude, longitude) => {
    setLat(latitude.toFixed(6));
    setLng(longitude.toFixed(6));
  }, []);

  const handlePolygonDrawn = useCallback((coords) => {
    setPolygonCoords(coords);
    setRegionType('POLYGON');
    showToast(`✓ Polygon set — ${coords.length} vertices`, 'success');
  }, [showToast]);

  const handleCreate = async () => {
    setError('');
    if (!lat || !lng) {
      setError('Enter or pick a latitude and longitude.');
      return;
    }
    if (regionType === 'CIRCULAR' && (!area || parseFloat(area) <= 0)) {
      setError('Enter a valid area in hectares (e.g. 5.0).');
      return;
    }
    if (regionType === 'POLYGON' && !polygonCoords) {
      setError('Draw a polygon on the map first (at least 3 points).');
      return;
    }
    setLoading(true);
    try {
      let res;
      if (regionType === 'CIRCULAR') {
        res = await api.createCircularPlot(user.id, parseFloat(lat), parseFloat(lng), parseFloat(area));
      } else {
        res = await api.createPolygonPlot(user.id, parseFloat(lat), parseFloat(lng), polygonCoords);
      }
      onCreated(res.data);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to create plot. Check backend is running.');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="screen">
      <div className="screen-header">
        <button className="btn-ghost" onClick={onBack}>← Back</button>
        <h2>Define Land Plot</h2>
      </div>

      <div className={`two-col ${showMap ? '' : 'one-col'}`}>
        <div className="form-panel">
          <div className="region-toggle">
            <button className={`toggle-btn ${regionType === 'CIRCULAR' ? 'active' : ''}`} onClick={() => setRegionType('CIRCULAR')}>
              ⭕ Circular (area)
            </button>
            <button className={`toggle-btn ${regionType === 'POLYGON' ? 'active' : ''}`} onClick={() => setRegionType('POLYGON')}>
              ✏️ Polygon (draw)
            </button>
          </div>

          <div className="field-row">
            <div className="field">
              <label>Latitude</label>
              <input type="number" step="any" value={lat} onChange={(e) => setLat(e.target.value)} placeholder="e.g. 12.9716" />
            </div>
            <div className="field">
              <label>Longitude</label>
              <input type="number" step="any" value={lng} onChange={(e) => setLng(e.target.value)} placeholder="e.g. 77.5946" />
            </div>
          </div>

          <button className="btn-geo" onClick={handleAutoDetect} disabled={geoLoading} type="button">
            {geoLoading ? <><Spinner size={14} /> Detecting location…</> : <><span className="geo-icon">📍</span> Auto-detect my location</>}
          </button>

          {lat && lng && (
            <div className="geo-confirmed">
              ✓ Coordinates set: {parseFloat(lat).toFixed(5)}, {parseFloat(lng).toFixed(5)}
            </div>
          )}

          {regionType === 'CIRCULAR' && (
            <div className="field">
              <label>Area (hectares)</label>
              <input type="number" step="0.1" min="0.1" max="10000" value={area} onChange={(e) => setArea(e.target.value)} placeholder="e.g. 5.0" />
              <span className="field-hint">
                5 ha → 10 segments | 25 ha → 50 segments | 100+ ha → 100 segments (max)
              </span>
            </div>
          )}

          {regionType === 'POLYGON' && polygonCoords && (
            <div className="polygon-confirm">
              <span>✓ Polygon set — {polygonCoords.length} vertices</span>
              <button className="btn-ghost small" onClick={() => setPolygonCoords(null)}>Change</button>
            </div>
          )}

          <button className="btn-ghost full map-toggle-btn" onClick={() => setShowMap((prev) => !prev)}>
            {showMap ? '⌨️ Hide map' : '🗺️ Pick location on map'}
          </button>

          <ErrorBox msg={error} />

          <button className="btn-primary full" onClick={handleCreate} disabled={loading}>
            {loading ? <><Spinner /> Creating &amp; generating segments…</> : '✓ Create Land Plot & Generate Segments'}
          </button>

          <div className="info-box">
            <strong>How it works:</strong><br />
            After creation, land segments are auto-generated based on area size.
            Each segment gets its own elevation, soil, climate and NDVI data for precise analysis.
          </div>
        </div>

        {showMap && (
          <div className="map-panel">
            <InteractiveMap
              initialCenter={lat && lng ? [parseFloat(lat), parseFloat(lng)] : null}
              onCenterPicked={handleCenterPicked}
              onPolygonDrawn={handlePolygonDrawn}
            />
          </div>
        )}
      </div>
    </div>
  );
}

export { NewPlotScreen };
