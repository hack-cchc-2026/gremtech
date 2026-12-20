import { BarChart3, Building2, LayoutDashboard, Map, MessagesSquare, Radio, Scale, Smartphone, Users } from 'lucide-react';

// Nombre, explicación y continuación de cada sección. El menú y los encabezados usan la misma fuente.
export const secciones = {
  home: { label: 'Inicio', icon: LayoutDashboard, resumen: 'Estado de la obra y tareas pendientes' },
  area: { label: 'Obra desde arriba', icon: Building2, resumen: 'Personas y maquinaria por zona',
    intro: 'Recorre la obra en una escena 3D simulada y mira el riesgo y las alertas de cada zona. Elige una zona para ver su detalle y saber si conviene inspeccionarla.',
    siguiente: 'risk' },
  agents: { label: 'Agentes', icon: MessagesSquare, resumen: 'Conversación entre los asistentes digitales',
    intro: 'Los agentes son asistentes digitales. Uno mira la obra desde arriba y pide revisiones; el otro responde con lo que encuentra en terreno. Aquí puedes leer esa conversación.',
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
  metrics: { label: 'Métricas', icon: BarChart3, resumen: 'Resultados y metas de las mediciones' },
  workers: { label: 'Trabajadores', icon: Users, resumen: 'Registro, consentimiento y código QR',
    intro: 'Registra a las personas de la obra, gestiona su consentimiento y descarga el código QR que las identifica ante la cámara.',
    siguiente: 'live' },
  mobile: { label: 'Vista del portador', icon: Smartphone, resumen: 'Lo que ve la persona en terreno',
    intro: 'Esta es la pantalla de quien lleva el celular en terreno. Muestra el último aviso y permite responder las instrucciones.',
    siguiente: 'live' }
};

// Lo que dice el agente al entrar a cada sección: la idea principal, en una o dos frases.
export const frasesAgente = {
  home: 'Este es el estado de la obra. Si algo necesita atención, lo verás primero aquí.',
  area: 'Aquí ves cuántas personas y máquinas se observan en cada zona.',
  agents: 'Aquí puedes leer lo que conversamos los agentes sobre la obra.',
  live: 'Esta es la cámara de la obra. Las personas se ven censuradas.',
  'live:alertas': 'Revisa cada alerta y decide qué tan grave es.',
  'live:epp': 'Aquí ves qué elementos de protección detecta la cámara.',
  risk: 'Elige una zona del plano y te muestro qué aumenta su riesgo.',
  'risk:detalle': 'Estos son los factores que más aumentan el riesgo de la zona.',
  scenarios: 'Pide una propuesta para bajar el riesgo y compárala. Tú decides si se aplica.',
  workers: 'Registra a las personas y gestiona su consentimiento y su código QR.',
  mobile: 'Así ve los avisos quien trabaja en terreno. Desde aquí también responde.',
  'mobile:instruccion': 'Responde la instrucción para que el equipo sepa en qué va.'
};

// La barra inferior ya ofrece En vivo, Mapa de riesgo y Escenarios. El menú del celular los muestra todos.
const enBarraInferior = ['live', 'risk', 'scenarios'];
export const pages = Object.entries(secciones).map(([id, s]) => [id, s.label]);
export const pagesSuperiores = pages.filter(([id]) => !enBarraInferior.includes(id));
export const pageIcons = Object.fromEntries(Object.entries(secciones).map(([id, s]) => [id, s.icon]));
