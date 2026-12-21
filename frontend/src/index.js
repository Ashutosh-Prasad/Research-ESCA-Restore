import React from 'react';
import ReactDOM from 'react-dom/client';
import App from './App';

// Leaflet CSS — must be imported before any Leaflet component renders
import 'leaflet/dist/leaflet.css';

const root = ReactDOM.createRoot(document.getElementById('root'));
root.render(
  <React.StrictMode>
    <App />
  </React.StrictMode>
);
