import React, { useEffect, useRef, useState } from 'react';
import * as api from '../services/api';
import { Spinner } from './SharedComponents';

export function ChatScreen({ onBack, initialPlotId, initialPlant, plants }) {
  const [messages, setMessages] = useState([{ role: 'bot', text: 'Hello! I can explain your land analysis results in plain language.\n\nTry asking:\n• "Which plant is best for my land?"\n• "Why are some segments infeasible?"\n• "What does the suitability score mean?"\n• "How many plants can I fit per hectare?"' }]);
  const [input, setInput] = useState('');
  const [loading, setLoading] = useState(false);
  const [plotId, setPlotId] = useState(initialPlotId ? String(initialPlotId) : '');
  const [plant, setPlant] = useState(initialPlant || '');
  const bottomRef = useRef(null);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages]);

  const send = async () => {
    const msg = input.trim();
    if (!msg || loading) return;
    setInput('');
    setMessages(prev => [...prev, { role: 'user', text: msg }]);
    setLoading(true);

    try {
      const res = await api.chat(msg, plotId ? parseInt(plotId, 10) : null, plant || null);
      setMessages(prev => [...prev, {
        role: 'bot',
        text: res.data.reply,
        aiEnhanced: res.data.aiEnhanced,
        ctx: res.data.contextSummary,
      }]);
    } catch {
      setMessages(prev => [...prev, {
        role: 'bot',
        text: 'Could not connect to the backend. Make sure Spring Boot is running.',
      }]);
    } finally {
      setLoading(false);
    }
  };

  const aiActive = messages.some(m => m.aiEnhanced === true);

  return (
    <div className="screen chat-screen">
      <div className="screen-header">
        <button className="btn-ghost" onClick={onBack}>← Back</button>
        <h2>💬 AI Explanation Assistant</h2>
        <span className={`ai-status-badge ${aiActive ? 'ai-on' : 'ai-off'}`}>
          {aiActive ? '🟢 AI Active' : '🟡 Structured Mode'}
        </span>
      </div>

      <div className="chat-context-bar">
        <div className="field inline">
          <label>Plot ID (optional)</label>
          <input value={plotId} onChange={e => setPlotId(e.target.value)} placeholder="e.g. 1" style={{ width: 90 }} />
        </div>
        <div className="field inline">
          <label>Plant focus (optional)</label>
          <select value={plant} onChange={e => setPlant(e.target.value)} style={{ width: 140 }}>
            <option value="">All plants</option>
            {plants.map(p => <option key={p.name} value={p.name}>{p.name}</option>)}
          </select>
        </div>
      </div>

      <div className="chat-messages">
        {messages.map((m, i) => (
          <div key={i} className={`chat-msg ${m.role}`}>
            <div className="msg-bubble">
              <pre className="msg-text">{m.text}</pre>
              {m.ctx && <div className="msg-meta">📎 Context: {m.ctx}</div>}
            </div>
          </div>
        ))}
        {loading && (
          <div className="chat-msg bot">
            <div className="msg-bubble typing"><span /><span /><span /></div>
          </div>
        )}
        <div ref={bottomRef} />
      </div>

      <div className="chat-input-bar">
        <input
          value={input}
          onChange={e => setInput(e.target.value)}
          onKeyDown={e => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); send(); } }}
          placeholder="Ask about your land analysis…"
          disabled={loading}
        />
        <button className="btn-primary" onClick={send} disabled={loading || !input.trim()}>
          {loading ? <Spinner /> : 'Send'}
        </button>
      </div>
    </div>
  );
}
