import { Building2, LayoutDashboard, Map, MessagesSquare, Radio, Scale, Users } from 'lucide-react';

// Nombre, explicación y continuación de cada sección. El menú y los encabezados usan la misma fuente.
// Las métricas viven dentro del plan recomendado y las instrucciones se responden desde el aviso (ya no hay
// pantalla del portador).
export const secciones = {
  home: { label: 'Inicio', icon: LayoutDashboard, resumen: 'Estado de la obra y tareas pendientes' },
  area: { label: 'Obra desde arriba', icon: Building2, resumen: 'Plano, escena 3D y cámaras por zona',
    intro: 'Elige una zona en el plano y recórrela en la escena 3D simulada: riesgo, alertas y lo que ve la cámara superior. Con las flechas de la escena cambias de cámara.',
    siguiente: 'risk' },
  agents: { label: 'Agentes', icon: MessagesSquare, resumen: 'Chat entre los asistentes digitales',
    intro: 'Los agentes son asistentes digitales. Halcón mira la obra desde arriba y pide revisiones; Baqueano responde con lo que encuentra en terreno. Aquí lees su chat.',
    siguiente: 'live' },
  live: { label: 'En vivo', icon: Radio, resumen: 'Cámara, alertas y elementos de protección',
    intro: 'Mira la cámara censurada y revisa los avisos a medida que llegan. Evalúa cada alerta según lo que veas en terreno.',
    siguiente: 'risk' },
  risk: { label: 'Mapa de riesgo', icon: Map, resumen: 'Riesgo de cada zona, hora por hora',
    intro: 'Compara el riesgo estimado de cada zona durante la jornada. Elige una zona y una hora para saber qué lo aumenta y qué revisar.',
    siguiente: 'live' },
  scenarios: { label: 'Escenarios', icon: Scale, resumen: 'Comparar opciones y decidir',
    intro: 'Pide una propuesta para reducir el riesgo, mira cuánto atrasaría la obra y decide si la apruebas o la rechazas.',
    siguiente: 'risk' },
  workers: { label: 'Trabajadores', icon: Users, resumen: 'Registro, consentimiento y código QR',
    intro: 'Registra a las personas de la obra, gestiona su consentimiento y descarga el código QR que las identifica ante la cámara.',
    siguiente: 'live' }
};

// Lo que dice el agente al entrar a cada sección: la idea principal, en una o dos frases.
export const frasesAgente = {
  home: 'Este es el estado de la obra. Si algo necesita atención, lo verás primero aquí.',
  area: 'Elige una zona en el plano y te la muestro en la obra 3D.',
  'area:escena': 'Usa las flechas de la escena para cambiar de cámara.',
  agents: 'Aquí puedes leer lo que conversamos los agentes sobre la obra.',
  live: 'Esta es la cámara de la obra. Las personas se ven censuradas.',
  'live:alertas': 'Revisa cada alerta y decide qué tan grave es.',
  'live:epp': 'Aquí ves qué elementos de protección detecta la cámara.',
  risk: 'Elige una zona del plano y te muestro qué aumenta su riesgo.',
  'risk:detalle': 'Estos son los factores que más aumentan el riesgo de la zona.',
  scenarios: 'Pide una propuesta para bajar el riesgo y compárala. Tú decides si se aplica.',
  workers: 'Registra a las personas y gestiona su consentimiento y su código QR.'
};

// En vivo, Mapa de riesgo y Escenarios ya están en la barra inferior: el menú no los repite.
export const enBarraInferior = ['live', 'risk', 'scenarios'];
export const pages = Object.entries(secciones).filter(([id]) => !enBarraInferior.includes(id)).map(([id, s]) => [id, s.label]);
export const pagesSuperiores = pages;
export const pageIcons = Object.fromEntries(Object.entries(secciones).map(([id, s]) => [id, s.icon]));
