import React, { useState, useEffect, useCallback } from 'react';
import * as api from './services/api';
import {
  SCREENS,
  AuthScreen,
  HomeScreen,
  NewPlotScreen,
  AnalyseScreen,
  ResultsScreen,
  ChatScreen,
  HistoryPanel,
  Toast,
} from './components/AppParts';
import './styles/App.css';

export default function App() {
  const [screen, setScreen]     = useState(SCREENS.AUTH);
  const [user, setUser]         = useState(null);
  const [plots, setPlots]       = useState([]);
  const [plants, setPlants]     = useState([]);
  const [plotsLoading, setPlotsLoading] = useState(false);
  const [currentPlot, setCurrentPlot]     = useState(null);
  const [currentSegments, setCurrentSegments] = useState([]);
  const [results, setResults]   = useState(null);
  const [chatCtx, setChatCtx]   = useState({});
  const [toast, setToast]       = useState(null);
  const [historyPlot, setHistoryPlot] = useState(null);

  const showToast = useCallback((msg, type = 'info') => setToast({ msg, type }), []);

  const loadPlots = useCallback(async uid => {
    setPlotsLoading(true);
    try {
      const res = await api.getUserPlots(uid);
      setPlots(res.data);
    } catch {
      setPlots([]);
    } finally {
      setPlotsLoading(false);
    }
  }, []);

  useEffect(() => {
    const savedToken = api.getToken();
    if (savedToken) {
      const savedUser = api.getStoredUser();
      if (savedUser?.id) {
        setUser(savedUser);
        loadPlots(savedUser.id);
        setScreen(SCREENS.HOME);
      } else {
        api.clearToken();
      }
    }

    const handleUnauthorized = () => {
      handleLogout();
      showToast('Your session has expired. Please log in again.', 'warning');
    };

    window.addEventListener('unauthorized', handleUnauthorized);
    return () => window.removeEventListener('unauthorized', handleUnauthorized);
  }, [loadPlots, showToast]);

  useEffect(() => {
    if (!user) return;

    const checkTokenExpiry = () => {
      const token = api.getToken();
      if (!token) {
        handleLogout();
        showToast('Your session has expired. Please log in again.', 'warning');
      }
    };

    const interval = setInterval(checkTokenExpiry, 60000);
    return () => clearInterval(interval);
  }, [user, showToast]);

  useEffect(() => {
    api.getPlants()
      .then(res => setPlants(res.data))
      .catch(() => {
        setPlants([
          'Mango','Coconut','Teak','Bamboo','Eucalyptus',
          'Neem','Cashew','Jackfruit','Moringa','Casuarina'
        ].map(name => ({ name })));
      });
  }, []);

  const handleLogin = async userData => {
    if (userData.token && userData.expiresIn) {
      api.setToken(userData.token, userData.expiresIn);
    }
    api.setStoredUser(userData);
    setUser(userData);
    await loadPlots(userData.id);
    setScreen(SCREENS.HOME);
  };

  const handleLogout = () => {
    api.clearToken();
    setUser(null);
    setPlots([]);
    setResults(null);
    setCurrentPlot(null);
    setCurrentSegments([]);
    setScreen(SCREENS.AUTH);
  };

  const handleDeletePlot = async (plotId) => {
    try {
      await api.deletePlot(plotId, user.id);
      showToast(`Plot #${plotId} deleted.`, 'success');
      await loadPlots(user.id);
      if (currentPlot?.id === plotId) {
        setCurrentPlot(null);
        setCurrentSegments([]);
        setResults(null);
        setScreen(SCREENS.HOME);
      }
    } catch (err) {
      showToast(err.response?.data?.message || 'Delete failed. Try again.', 'error');
    }
  };

  const handleSelectPlot = async (plot, opts = null) => {
    const displayNumber = plots.findIndex(p => p.id === plot.id) + 1;
    const plotWithDisplay = { ...plot, displayNumber };
    setCurrentPlot(plotWithDisplay);
    let segs = [];
    try {
      if (opts?.segments) {
        segs = opts.segments;
      } else {
        const res = await api.getSegments(plot.id);
        segs = res.data;
      }
      setCurrentSegments(segs);
    } catch {
      segs = [];
      setCurrentSegments([]);
    }

    if (opts?.storedExplain) {
      setResults({
        mode: 'best',
        explain: opts.storedExplain,
        plotId: plot.id,
        segments: segs,
        evaluate: [],
        ranking: null,
        optimized: null,
      });
      setScreen(SCREENS.RESULTS);
      return;
    }

    setScreen(SCREENS.ANALYSE);
  };

  const handlePlotCreated = async plot => {
    showToast('Generating land segments…', 'info');
    try {
      const segRes = await api.generateSegments(plot.id);
      setCurrentSegments(segRes.data);
      showToast(`✓ Plot created with ${segRes.data.length} segments`, 'success');
    } catch {
      setCurrentSegments([]);
      showToast('Plot created, but segment generation failed. Try Regenerate.', 'error');
    }
    setCurrentPlot(plot);
    await loadPlots(user.id);
    setScreen(SCREENS.ANALYSE);
  };

  return (
    <div className="app">
      {toast && <Toast msg={toast.msg} type={toast.type} onClose={() => setToast(null)} />}

      {historyPlot && (
        <HistoryPanel
          plot={historyPlot}
          onClose={() => setHistoryPlot(null)}
          onSelectPlot={handleSelectPlot}
        />
      )}

      <main className="main-content">
        {screen === SCREENS.AUTH && <AuthScreen onLogin={handleLogin} />}
        {screen === SCREENS.HOME && user && (
          <HomeScreen
            user={user}
            plots={plots}
            loading={plotsLoading}
            onNewPlot={() => setScreen(SCREENS.PLOT)}
            onSelectPlot={handleSelectPlot}
            onShowHistory={p => setHistoryPlot(p)}
            onLogout={handleLogout}
            onDeletePlot={handleDeletePlot}
          />
        )}
        {screen === SCREENS.PLOT && (
          <NewPlotScreen
            user={user}
            showToast={showToast}
            onBack={() => setScreen(SCREENS.HOME)}
            onCreated={handlePlotCreated}
          />
        )}
        {screen === SCREENS.ANALYSE && currentPlot && (
          <AnalyseScreen
            plot={currentPlot}
            segments={currentSegments}
            plants={plants}
            showToast={showToast}
            onBack={() => setScreen(SCREENS.HOME)}
            onResults={r => { setResults(r); setScreen(SCREENS.RESULTS); }}
            onPlantsUpdated={updated => setPlants(updated)}
          />
        )}
        {screen === SCREENS.RESULTS && results && (
          <ResultsScreen
            results={results}
            onBack={() => setScreen(SCREENS.ANALYSE)}
            onChat={(pid, pl) => { setChatCtx({ plotId: pid, plant: pl }); setScreen(SCREENS.CHAT); }}
          />
        )}
        {screen === SCREENS.CHAT && (
          <ChatScreen
            onBack={() => setScreen(results ? SCREENS.RESULTS : SCREENS.HOME)}
            initialPlotId={chatCtx.plotId}
            initialPlant={chatCtx.plant}
            plants={plants}
          />
        )}
      </main>
    </div>
  );
}
