import React, { useEffect, useRef, useState } from 'react';
import L from './LeafletSetup';

function InteractiveMap({ onCenterPicked, onPolygonDrawn, initialCenter }) {
  const mapRef = useRef(null);
  const mapInstance = useRef(null);
  const markerRef = useRef(null);
  const polyRef = useRef(null);

  const [drawMode, setDrawMode] = useState('center');
  const [polyPoints, setPolyPoints] = useState([]);

  useEffect(() => {
    if (mapInstance.current) return;
    const center = initialCenter || [20.5937, 78.9629];
    const zoom = initialCenter ? 14 : 5;
    const map = L.map(mapRef.current, { zoomControl: true }).setView(center, zoom);
    L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
      attribution: '© <a href="https://openstreetmap.org">OpenStreetMap</a> contributors',
      maxZoom: 19,
    }).addTo(map);

    if (initialCenter) {
      markerRef.current = L.marker(initialCenter)
        .addTo(map)
        .bindPopup(`📍 ${initialCenter[0].toFixed(5)}, ${initialCenter[1].toFixed(5)}`)
        .openPopup();
    }

    mapInstance.current = map;
    return () => { map.remove(); mapInstance.current = null; };
  }, []);

  useEffect(() => {
    const map = mapInstance.current;
    if (!map || !initialCenter) return;
    map.flyTo(initialCenter, 14, { animate: true, duration: 1.0 });
    if (markerRef.current) markerRef.current.remove();
    markerRef.current = L.marker(initialCenter)
      .addTo(map)
      .bindPopup(`📍 ${initialCenter[0].toFixed(5)}, ${initialCenter[1].toFixed(5)}`)
      .openPopup();
  }, [initialCenter?.[0], initialCenter?.[1]]);

  useEffect(() => {
    const map = mapInstance.current;
    if (!map) return;
    map.off('click');
    map.on('click', ({ latlng: { lat, lng } }) => {
      if (drawMode === 'center') {
        if (markerRef.current) markerRef.current.remove();
        markerRef.current = L.marker([lat, lng])
          .addTo(map)
          .bindPopup(`📍 ${lat.toFixed(5)}, ${lng.toFixed(5)}`)
          .openPopup();
        onCenterPicked(lat, lng);
      } else {
        setPolyPoints(prev => {
          const next = [...prev, [lat, lng]];
          if (polyRef.current) polyRef.current.remove();
          if (next.length >= 2) polyRef.current = L.polygon(next, { color: '#22c55e', fillOpacity: 0.15 }).addTo(map);
          return next;
        });
      }
    });
  }, [drawMode, onCenterPicked]);

  const finishPolygon = () => {
    if (polyPoints.length >= 3) {
      onPolygonDrawn(polyPoints);
    }
  };

  const clearPolygon = () => {
    if (polyRef.current) { polyRef.current.remove(); polyRef.current = null; }
    setPolyPoints([]);
  };

  const switchMode = mode => {
    setDrawMode(mode);
    if (mode === 'center') clearPolygon();
  };

  return (
    <div className="map-wrapper">
      <div className="map-toolbar">
        <button className={`map-tool-btn ${drawMode === 'center' ? 'active' : ''}`}
                onClick={() => switchMode('center')}>⭕ Click to set center</button>
        <button className={`map-tool-btn ${drawMode === 'polygon' ? 'active' : ''}`}
                onClick={() => switchMode('polygon')}>✏️ Draw polygon</button>
        {drawMode === 'polygon' && polyPoints.length >= 3 && (
          <button className="btn-primary small" onClick={finishPolygon}>
            ✓ Use polygon ({polyPoints.length} pts)
          </button>
        )}
        {drawMode === 'polygon' && polyPoints.length > 0 && (
          <button className="btn-ghost small" onClick={clearPolygon}>Clear</button>
        )}
      </div>
      <div ref={mapRef} className="leaflet-map" />
      {drawMode === 'polygon' && (
        <div className="map-hint">
          Click points on the map to draw your land boundary. Need at least 3 points.
          {polyPoints.length > 0 && ` — ${polyPoints.length} point(s) placed`}
        </div>
      )}
    </div>
  );
}

export { InteractiveMap };
