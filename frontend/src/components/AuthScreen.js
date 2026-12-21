import React, { useState } from 'react';
import * as api from '../services/api';
import { Spinner, ErrorBox } from './SharedComponents';

function AuthScreen({ onLogin }) {
  const [mode, setMode] = useState('login');
  const [form, setForm] = useState({ name: '', email: '', password: '' });
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  const set = (key) => (event) => setForm((prev) => ({ ...prev, [key]: event.target.value }));

  const submit = async (event) => {
    event.preventDefault();
    setLoading(true);
    setError('');
    try {
      const res = mode === 'login'
        ? await api.login(form.email, form.password)
        : await api.register(form.name, form.email, form.password);
      onLogin(res.data);
    } catch (err) {
      setError(err.response?.data?.message || 'Cannot connect. Is the backend running?');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="auth-wrap">
      <div className="auth-card">
        <div className="auth-brand">
          <div className="brand-icon">🌱</div>
          <h1>Smart Land Analysis</h1>
          <p>Plantation Optimization System</p>
        </div>

        <div className="auth-tabs">
          {['login', 'register'].map((modeKey) => (
            <button
              key={modeKey}
              className={`tab-btn ${mode === modeKey ? 'active' : ''}`}
              onClick={() => { setMode(modeKey); setError(''); }}
            >
              {modeKey === 'login' ? 'Sign In' : 'Create Account'}
            </button>
          ))}
        </div>

        <form onSubmit={submit} className="auth-form">
          {mode === 'register' && (
            <div className="field">
              <label>Full Name</label>
              <input value={form.name} onChange={set('name')} placeholder="Your name" required />
            </div>
          )}

          <div className="field">
            <label>Email</label>
            <input
              type="email"
              value={form.email}
              onChange={set('email')}
              placeholder="you@example.com"
              required
            />
          </div>

          <div className="field">
            <label>Password</label>
            <input
              type="password"
              value={form.password}
              onChange={set('password')}
              placeholder="min 6 characters"
              minLength={6}
              required
            />
          </div>

          <ErrorBox msg={error} />

          <button className="btn-primary full" type="submit" disabled={loading}>
            {loading ? <Spinner /> : mode === 'login' ? 'Sign In' : 'Create Account'}
          </button>
        </form>
      </div>
    </div>
  );
}

export { AuthScreen };
