import React, { useEffect } from 'react';
import { CircleAlert, CircleCheck, CloudOff, Info, LoaderCircle, MapPin, Minus, TrendingDown, TriangleAlert, X } from 'lucide-react';
import { EmpresaSelector } from './EmpresaGate';
import { InfoHelp } from './UiHelp';
import { enumerar, estadoConexion, nivelRiesgo, recursosFallidos } from './mensajes.js';

// Estado vacío, de carga o de error: qué pasa y qué puede hacer la persona.
export function Estado({ tono = 'vacio', icon, titulo, children, accion }) {
  const Icon = icon || { cargando: LoaderCircle, error: CloudOff, vacio: Info, listo: CircleCheck }[tono];
  return <div className={'estado estado-' + tono} role={tono === 'error' ? 'alert' : 'status'}>
    <Icon size={26} aria-hidden="true"/><strong>{titulo}</strong>{children && <p>{children}</p>}{accion}
  </div>;
}

const iconoNivel = { alto: TriangleAlert, medio: Minus, bajo: TrendingDown };
export function Nivel({ indice, corto = false }) {
  const nivel = nivelRiesgo(indice);
  if (!nivel) return <span className="nivel nivel-sin">Sin medición</span>;
  const Icon = iconoNivel[nivel];
  return <span className={'nivel nivel-' + nivel}><Icon size={16} aria-hidden="true"/>{corto ? nivel[0].toUpperCase() + nivel.slice(1) : 'Riesgo ' + nivel}</span>;
}

// Resultado de una acción. Los errores quedan hasta cerrarlos; las confirmaciones se retiran solas.
export function Aviso({ aviso, onClose }) {
  useEffect(() => {
    if (!aviso || aviso.error) return;
    const timer = setTimeout(onClose, 7000);
    return () => clearTimeout(timer);
  }, [aviso]);
  return <div className="avisos" role="status" aria-live="polite">
    {aviso && <div className={'aviso ' + (aviso.error ? 'aviso-error' : 'aviso-listo')}>
      {aviso.error ? <CircleAlert size={22} aria-hidden="true"/> : <CircleCheck size={22} aria-hidden="true"/>}
      <div><strong>{aviso.error ? 'No se completó la acción' : 'Listo'}</strong><p>{aviso.texto}</p>
        {aviso.detalle && <details><summary>Detalle técnico</summary><code>{aviso.detalle}</code></details>}</div>
      <button type="button" onClick={onClose} aria-label="Cerrar aviso"><X size={18} aria-hidden="true"/></button>
    </div>}
  </div>;
}

// Obra y empresa activas, conexión y origen de los datos. Visible en todas las secciones.
export function BarraObra({ obra, fecha, backend, empresa, empresas, onChangeEmpresa, legacy }) {
  const conexion = estadoConexion(backend.status);
  const fallidos = recursosFallidos(backend.error);
  const ejemplo = (!backend.plan && !empresa) || backend.riskExample === true;
  return <>
    <div className="barraobra">
      <div className="obraactiva"><MapPin size={20} aria-hidden="true"/><strong>{obra}</strong></div>
      {!legacy && <EmpresaSelector empresas={empresas} empresa={empresa} onChange={onChangeEmpresa}/>}
      <div className="obraorigen">
        {ejemplo && <span className="etiquetaejemplo">Datos de ejemplo</span>}
        <div className={'conexion conexion-' + conexion.clave} role="status"><i aria-hidden="true"/>{conexion.titulo}
          <InfoHelp label={conexion.titulo}><span>{conexion.texto}</span>
            <span><b>Plan{fecha ? ' del ' + fecha.split('-').reverse().join('-') : ''}:</b> {backend.plan ? 'recibido del sistema de la obra.' : empresa ? 'esperando el plan de la empresa.' : 'ejemplo incluido en la aplicación, mientras llega el plan real.'}</span>
            <span><b>Riesgo:</b> {backend.riskExample === true ? 'calculado con datos de ejemplo.' : backend.riskExample === false ? 'estimado por el motor de riesgo simulando la jornada muchas veces.' : 'todavía no lo hemos recibido.'}</span>
            {!legacy && <span><b>Empresa:</b> solo ves la información de la empresa elegida.</span>}
          </InfoHelp></div>
      </div>
    </div>
    {conexion.clave === 'sin-conexion' && <div className="franja franja-aviso" role="alert"><CloudOff size={22} aria-hidden="true"/>
      <p><strong>Perdimos la conexión con la obra.</strong> Lo intentamos de nuevo automáticamente. Mientras tanto, confirma en terreno antes de decidir: la información puede no estar al día.</p></div>}
    {conexion.clave !== 'sin-conexion' && backend.error && <div className="franja franja-aviso" role="alert"><CircleAlert size={22} aria-hidden="true"/>
      <div><p><strong>Falta parte de la información.</strong> {fallidos.length ? 'No pudimos cargar ' + enumerar(fallidos) + '.' : 'Algunos datos no se pudieron cargar.'} El resto de la aplicación sigue disponible.</p>
        <details><summary>Detalle técnico</summary><code>{backend.error}</code></details></div>
      <button type="button" onClick={() => window.location.reload()}>Volver a cargar</button></div>}
  </>;
}
