import axios from 'axios';

const BASE = process.env.REACT_APP_API_BASE_URL || '';  // empty => CRA proxy (dev) / same-origin (prod)

// ── Token Management ──────────────────────────────────────────────────────────
const TOKEN_KEY = 'smartland_auth_token';
const TOKEN_EXPIRY_KEY = 'smartland_token_expiry';
const USER_KEY = 'smartland_user';

/**
 * Store token in localStorage with expiry time
 */
export const setToken = (token, expiresIn) => {
  localStorage.setItem(TOKEN_KEY, token);
  const expiryTime = Date.now() + (expiresIn * 1000);  // expiresIn is in seconds
  localStorage.setItem(TOKEN_EXPIRY_KEY, expiryTime.toString());
};

export const setStoredUser = (user) => {
  localStorage.setItem(USER_KEY, JSON.stringify(user));
};

export const getStoredUser = () => {
  const raw = localStorage.getItem(USER_KEY);
  if (!raw) return null;

  try {
    return JSON.parse(raw);
  } catch {
    localStorage.removeItem(USER_KEY);
    return null;
  }
};

/**
 * Get token from localStorage if still valid
 */
export const getToken = () => {
  const token = localStorage.getItem(TOKEN_KEY);
  const expiry = localStorage.getItem(TOKEN_EXPIRY_KEY);
  
  if (!token || !expiry) return null;
  
  // Check if token has expired
  if (Date.now() > parseInt(expiry)) {
    clearToken();
    return null;
  }
  
  return token;
};

/**
 * Clear token from localStorage
 */
export const clearToken = () => {
  localStorage.removeItem(TOKEN_KEY);
  localStorage.removeItem(TOKEN_EXPIRY_KEY);
  localStorage.removeItem(USER_KEY);
};

/**
 * Check if user is authenticated (has valid token)
 */
export const isAuthenticated = () => {
  return getToken() !== null;
};

// ── Axios Interceptor to add token to requests ────────────────────────────────
axios.interceptors.request.use(
  (config) => {
    const token = getToken();
    if (token) {
      config.headers.Authorization = `Bearer ${token}`;
    }
    return config;
  },
  (error) => Promise.reject(error)
);

// Handle token expiration (401 Unauthorized)
axios.interceptors.response.use(
  (response) => response,
  (error) => {
    if (error.response?.status === 401) {
      clearToken();
      // Dispatch logout event or redirect to login
      window.dispatchEvent(new CustomEvent('unauthorized'));
    }
    return Promise.reject(error);
  }
);

// ── Auth ──────────────────────────────────────────────────────────────────────
export const register = (name, email, password) =>
  axios.post(`${BASE}/auth/register`, { name, email, password, role: 'USER' });

export const login = (email, password) =>
  axios.post(`${BASE}/auth/login`, { email, password });

// ── Land Plot ─────────────────────────────────────────────────────────────────
export const createCircularPlot = (userId, latitude, longitude, area) =>
  axios.post(`${BASE}/land/create/${userId}`, {
    latitude, longitude, area, regionType: 'CIRCULAR'
  });

export const createPolygonPlot = (userId, latitude, longitude, polygonCoords) =>
  axios.post(`${BASE}/land/create/${userId}`, {
    latitude, longitude,
    regionType: 'POLYGON',
    polygonCoordinatesJson: JSON.stringify(polygonCoords)
  });

export const getUserPlots = (userId) =>
  axios.get(`${BASE}/land/user/${userId}`);

// Step 2: Delete a land plot (cascades to segments + results)
export const deletePlot = (landPlotId, userId) =>
  axios.delete(`${BASE}/land/${landPlotId}/${userId}`);

/**
 * Delete all analysis results (history) for a land plot
 */
export const deleteHistoryForPlot = (landPlotId) =>
  axios.delete(`${BASE}/suitability/${landPlotId}`);

// ── Segments ──────────────────────────────────────────────────────────────────
export const generateSegments = (landPlotId) =>
  axios.post(`${BASE}/segment/generate/${landPlotId}`);

export const getSegments = (landPlotId) =>
  axios.get(`${BASE}/segment/${landPlotId}`);

// ── Plantation Analysis ───────────────────────────────────────────────────────
export const evaluatePlant = (landPlotId, plantName) =>
  axios.get(`${BASE}/plantation/evaluate`, { params: { landPlotId, plantName } });

export const recommendPlants = (landPlotId) =>
  axios.get(`${BASE}/plantation/recommend/${landPlotId}`);

export const globalRanking = (landPlotId) =>
  axios.get(`${BASE}/plantation/global-ranking/${landPlotId}`);

export const optimizedPlan = (landPlotId) =>
  axios.get(`${BASE}/plantation/optimized/${landPlotId}`);

export const explainablePlan = (landPlotId) =>
  axios.get(`${BASE}/plantation/explain/${landPlotId}`);

export const optimizeEscaPortfolio = (landPlotId, wMax = 0.45) =>
  axios.get(`${BASE}/plantation/esca-portfolio/${landPlotId}`, { params: { wMax } });

// ── Stored analysis (historic) ───────────────────────────────────────────────
export const explainablePlanStored = (landPlotId) =>
  axios.get(`${BASE}/plantation/explain-stored/${landPlotId}`);

export const explainablePlanStoredByPlant = (landPlotId, plantName) =>
  axios.get(`${BASE}/plantation/explain-stored/${landPlotId}/plant/${encodeURIComponent(plantName)}`);

// ── Stored Results ────────────────────────────────────────────────────────────
export const getResults = (landPlotId) =>
  axios.get(`${BASE}/suitability/${landPlotId}`);

export const getResultsByPlant = (landPlotId, plantName) =>
  axios.get(`${BASE}/suitability/${landPlotId}/plant/${encodeURIComponent(plantName)}`);

export const getSuitabilityHistory = () =>
  axios.get(`${BASE}/suitability/history`);

// ── Chatbot ───────────────────────────────────────────────────────────────────
export const chat = (userMessage, landPlotId, plantName) =>
  axios.post(`${BASE}/chat`, { userMessage, landPlotId, plantName });

// Plants catalogue
export const getPlants = () =>
  axios.get(`${BASE}/plantation/plants`);

// Publication validation and confidence-gate status
export const getValidationStatus = () =>
  axios.get(`${BASE}/plantation/validation-status`);

// Verified ESCA-Restore runtime benchmark metrics
export const getModelAccuracy = () =>
  axios.get(`${BASE}/plantation/model-accuracy`);

// Step 7: Add / delete custom plants
export const addPlant = (plantProfile) =>
  axios.post(`${BASE}/plantation/plants`, plantProfile);

export const deleteCustomPlant = (plantName) =>
  axios.delete(`${BASE}/plantation/plants/${encodeURIComponent(plantName)}`);
