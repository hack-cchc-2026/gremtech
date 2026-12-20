import { riskChanges } from './riskData';
import { appendAgentMessage, unirMensajes } from './agentData';
import { areaGuardada, unirArea } from './areaData';
import { criteriosEpp } from './eppData';
import { captureEmpresa, scopeIsCurrent, empresaHeaders, companySocketPath } from './empresaScope.js';
import { useEffect, useState } from 'react';

export async function apiRaw(path, options = {}) {
  const scope = captureEmpresa();
  const signal = options.signal ? AbortSignal.any([scope.signal, options.signal]) : scope.signal;
  const response = await fetch('/api' + path, {
    ...options,
    signal,
    headers: { ...(options.body ? { 'Content-Type': 'application/json' } : {}), ...options.headers, ...empresaHeaders(scope.id) }
  });
  if (!scopeIsCurrent(scope)) throw new Error('La empresa activa cambió.');
  if (!response.ok) throw Object.assign(new Error('API ' + response.status + ' · ' + path), { status: response.status });
  return response;
}
export async function api(path, options = {}) {
  const scope = captureEmpresa();
  const response = await apiRaw(path, options);
  const data = await response.json();
  if (!scopeIsCurrent(scope)) throw new Error('La empresa activa cambió.');
  return data;
}

const empty = () => ({ cells: [], riskExample: null, alerts: [], workers: [], plan: null, recommendation: null, recommendations: [], instruction: null, riskChanges: [], area: null, areaReceivedAt: null, agentMessages: [], agentHistory: false, eppCriteria: null, observation: null, observationReceivedAt: null });
export function useBackend(active) {
  const [data, setData] = useState(empty);
  const [status, setStatus] = useState('Desconectado');
  const [error, setError] = useState('');
  useEffect(() => {
    if (!active) { setData(empty()); setStatus('Desconectado'); setError(''); return; }
    let disposed = false, socket, retry;
    const update = patch => { if (!disposed) setData(old => ({ ...old, ...patch })); };
    async function load() {
      const requests = [
        ['/riesgo', r => ({ cells: r.celdas || [], riskExample: typeof r.es_ejemplo === 'boolean' ? r.es_ejemplo : null })],
        ['/alertas', r => ({ alerts: r })],
        ['/trabajadores', r => ({ workers: r })],
        ['/plan', r => ({ plan: r })],
        ['/recomendaciones', r => ({ recommendation: r[0] || null, recommendations: Array.isArray(r) ? r : [] })]
      ];
      const results = await Promise.allSettled(requests.map(async ([path, transform]) => {
        update(transform(await api(path)));
      }));
      // Contrato v1.4: un backend anterior responde 404 y la app sigue solo con lo que llega en vivo.
      const opcionales = [
        ['/agentes/conversacion?limit=100', r => old => ({ agentMessages: unirMensajes(old.agentMessages, r), agentHistory: Array.isArray(r) })],
        ['/eventos/area', r => old => ({ area: unirArea(old.area, areaGuardada(r)) })],
        ['/epp/por-rol', r => () => ({ eppCriteria: criteriosEpp(r) })],
        // Una instrucción enviada antes de abrir la página (o durante un corte) no se pierde.
        ['/instrucciones/pendientes', r => old => ({ instruction: old.instruction || (Array.isArray(r) && r[0]) || null })]
      ];
      const extras = await Promise.allSettled(opcionales.map(async ([path, cambio]) => {
        const aplicar = cambio(await api(path));
        if (!disposed) setData(old => ({ ...old, ...aplicar(old) }));
      }));
      const fallas = [...results, ...extras.filter(r => r.reason?.status !== 404)].filter(r => r.status === 'rejected');
      if (!disposed) setError(fallas.map(r => r.reason.message).join(' · '));
    }
    function connect() {
      if (disposed) return;
      socket = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + companySocketPath());
      socket.onopen = () => { if (!disposed) setStatus('WebSocket conectado'); load(); };
      socket.onmessage = event => {
        if (disposed) return;
        try {
          const msg = JSON.parse(event.data);
          if (msg.tipo === 'alerta') setData(old => ({ ...old, alerts: [msg, ...old.alerts.filter(a => a.id !== msg.id)] }));
          if (msg.tipo === 'instruccion') update({ instruction: msg });
          if (msg.tipo === 'agente') setData(old => ({ ...old, agentMessages: appendAgentMessage(old.agentMessages, msg) }));
          if (msg.tipo === 'observacion' && msg.fuente !== 'area' && Array.isArray(msg.personas))
            update({ observation: msg, observationReceivedAt: Date.now() });
          // El contrato reenvía las observaciones por WS. La vista de área no contiene identidades.
          const area = msg.tipo === 'area' || (msg.tipo === 'observacion' && msg.fuente === 'area') ? msg : null;
          if (area && Array.isArray(area.zonas)) setData(old => ({ ...old, area: unirArea(old.area, area, true), areaReceivedAt: Date.now() }));
          if (msg.tipo === 'riesgo' && Array.isArray(msg.despues)) {
            setData(old => {
              const key = c => c.zona + '#' + c.hora;
              const merged = new Map(old.cells.map(c => [key(c), c]));
              msg.despues.forEach(c => merged.set(key(c), c));
              const changes = riskChanges(msg.antes, msg.despues, msg.ts);
              const keyChange = c => c.after.zona + '#' + c.after.hora;
              const latest = new Map(old.riskChanges.map(c => [keyChange(c), c]));
              changes.forEach(c => { latest.delete(keyChange(c)); latest.set(keyChange(c), c); });
              return { ...old, cells: [...merged.values()], riskChanges: [...latest.values()].slice(-100) };
            });
          }
        } catch { /* Heartbeats may not contain application data. */ }
      };
      socket.onclose = () => {
        if (!disposed) { setStatus('Reconectando'); retry = setTimeout(connect, 3000); }
      };
      socket.onerror = () => socket.close();
    }
    setStatus('Conectando');
    connect();
    return () => { disposed = true; clearTimeout(retry); if (socket) socket.close(); };
  }, [active]);
  async function refreshWorkers() {
    const workers = await api('/trabajadores');
    setData(old => ({ ...old, workers }));
  }
  async function createRecommendation() {
    const recommendation = await api('/recomendaciones', {
      method: 'POST', body: JSON.stringify({ origen: 'boton', alerta_id: null })
    });
    setData(old => ({ ...old, recommendation, recommendations: [recommendation, ...old.recommendations.filter(r => r.id !== recommendation.id)] }));
  }
  async function decide(decision, motivo) {
    if (!data.recommendation?.id) throw new Error('Primero genera una recomendación');
    const recommendation = await api('/recomendaciones/' + data.recommendation.id + '/decision', {
      method: 'POST', body: JSON.stringify({ decision, motivo, usuario: 'jefe_obra' })
    });
    setData(old => ({ ...old, recommendation, recommendations: old.recommendations.map(r => r.id === recommendation.id ? recommendation : r) }));
  }
  return { ...data, status, error, refreshWorkers, createRecommendation, decide };
}
