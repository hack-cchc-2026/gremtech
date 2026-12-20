import React from 'react';
import { BarChart3, CalendarDays, ClipboardList } from 'lucide-react';
import datos from './metricas.json';
import { estadoMetrica, fechaMetrica, valorMetrica } from './metricas.js';
import './metricas.css';

const etiquetas = {
  'sin-medir': 'Sin medir', registrada: 'Registrada', cumple: 'Cumple la meta', fuera: 'Fuera de meta'
};

export default function PanelMetricas() {
  const medidas = datos.metricas.filter(m => estadoMetrica(m) !== 'sin-medir').length;
  return <div className="metricasview">
    <header className="slideseccion"><BarChart3 size={22} aria-hidden="true"/><h1>Métricas</h1></header>
    <p className="metricasintro">Consulta los resultados registrados, sus metas y cómo se midieron. Las mediciones históricas corresponden al contexto indicado en cada tarjeta.</p>
    <p className="metricasresumen" role="status"><strong>{medidas} de {datos.metricas.length}</strong> indicadores con medición registrada</p>
    {datos.categorias.map(categoria => <section className="metricasgrupo" key={categoria.id} aria-labelledby={'metrica-' + categoria.id}>
      <header><h2 id={'metrica-' + categoria.id}>{categoria.nombre}</h2><p>{categoria.descripcion}</p></header>
      <div className="metricasgrid">{datos.metricas.filter(m => m.categoria === categoria.id).map(m => {
        const estado = estadoMetrica(m);
        return <article className="metricatarjeta" key={m.id}>
          <div className="metricatop"><h3>{m.nombre}</h3><span className={'metricaestado ' + estado}>{etiquetas[estado]}</span></div>
          <p className="metricavalor">{valorMetrica(m)}</p>
          <p className="metricameta"><strong>Meta</strong> {m.meta}</p>
          <details><summary><ClipboardList size={16} aria-hidden="true"/> Método y fuente</summary>
            <p>{m.metodo}</p><p><strong>Responsable</strong> · {m.responsable}</p><p><strong>Fuente</strong> · {m.fuente} (Obsidian)</p>
          </details>
          <p className="metricafecha"><CalendarDays size={15} aria-hidden="true"/> {estado === 'sin-medir' ? 'Sin fecha de medición' : fechaMetrica(m.fecha)}</p>
        </article>;
      })}</div>
    </section>)}
  </div>;
}
