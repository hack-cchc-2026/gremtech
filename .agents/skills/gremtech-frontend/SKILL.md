---
name: gremtech-frontend
description: Diseña y revisa la interfaz React de Gremtech para el prevencionista y el portador. Úsala al modificar pantallas, navegación, mapas de riesgo o estilos en web/.
---

# Frontend de Gremtech

La aplicación ayuda a revisar riesgos y actuar sobre una obra. Lee los componentes y el contrato de datos antes de cambiar una pantalla.

- Da prioridad al riesgo por zona y hora, las alertas y las decisiones pendientes. Mantén visibles la obra activa y el estado de conexión.
- Conserva el casco y la identidad azul de Gremtech. Reserva el amarillo para acciones destacadas y los colores de riesgo para sus niveles. Acompaña cada color con texto.
- Usa la geometría disponible para el mapa. Si el contrato solo entrega zonas, identifica la vista como esquema y evita inventar posiciones físicas.
- Usa nombres claros para acciones y estados. Distingue datos ausentes, conexión perdida y resultados vacíos. No generes empresas ni mediciones para llenar espacios.
- Mantén React, CSS y los servicios existentes. Revisa navegación por teclado, contraste y pantalla móvil. Respeta la preferencia de movimiento reducido.
- Comprueba la compilación y, cuando sea posible, revisa la pantalla con datos del backend de prueba.

## Referencia de diseño

Guía propia del proyecto, inspirada en [frontend-design de Anthropic](https://github.com/anthropics/skills/tree/main/skills/frontend-design), distribuida bajo Apache 2.0. El contenido anterior está redactado para Gremtech.
