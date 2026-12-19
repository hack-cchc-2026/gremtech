# Integración local del frontend

La entrada muestra una única obra del plan del equipo. Al entrar, la app
conecta la API y el WebSocket del backend local. No hay selector de empresas.
Los datos y la planificación proceden del backend; el nombre inicial usa
`docs/ejemplos/plan.json` hasta cargar el plan activo.

Desde `web/`:

```powershell
npm.cmd install
npm.cmd run dev
```

Vite dirige `/api` y `/ws` a `http://127.0.0.1:8080`.
Para otro puerto, configura la dirección antes de iniciar Vite:

```powershell
$env:GREMTECH_BACKEND_URL = 'http://127.0.0.1:18080'
npm.cmd run dev -- --port 5175
```

El modo backend requiere Spring Boot, PostgreSQL y el motor activos.
Los botones de registro, consentimiento y decisión escriben en el backend.
La observación de prueba genera eventos en su base de datos.
Usar una base de prueba y alias ficticios.

La cámara sigue pendiente de definir su transmisión. Las recomendaciones
dependen de la implementación del agente disponible en el backend.
