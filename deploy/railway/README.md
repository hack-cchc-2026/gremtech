# Versión publicada en Railway

Una sola obra en vivo para todos: el equipo con la cámara corre la visión y sube a la nube solo lo ya
censurado; cualquier teléfono con el link y la clave ve la misma cámara, las alertas y los riesgos, y
puede responder (aprobar, marcar «Cumplida», etc.).

```
equipo de la cámara (visión)  ──HTTPS + X-Gremtech-Clave──▶  app (web + backend)  ◀── teléfonos
   eventos y cuadros censurados                                │  motor (red privada) · Postgres
```

## Servicios
| Servicio | Origen | Variables clave |
|---|---|---|
| `Postgres` | base de Railway | — |
| `motor` | `motor/Dockerfile` | `RAILWAY_DOCKERFILE_PATH=motor/Dockerfile`, `MOTOR_HOST=::`, `PORT=8000`, `MOTOR_MODO=real` |
| `app` | `deploy/railway/app.Dockerfile` (web compilada + backend) | `RAILWAY_DOCKERFILE_PATH`, `PORT=8080`, `POSTGRES_*=${{Postgres.PG*}}`, `MOTOR_URL=http://${{motor.RAILWAY_PRIVATE_DOMAIN}}:8000`, `JAVA_TOOL_OPTIONS=-Djava.net.preferIPv6Addresses=true`, `GREMTECH_CLAVE_ACCESO`, `ANTHROPIC_API_KEY`, `EVENTOS_HORA_SIMULADA` |

La red privada de Railway es IPv6: el motor escucha en `::` y el backend prefiere IPv6 al resolverlo.

## Desplegar (desde la raíz del repo, con la CLI enlazada al proyecto)
```
railway up --service motor --detach
railway up --service app --detach
```

## Clave de acceso
- `GREMTECH_CLAVE_ACCESO` en el servicio `app`. Sin ella la app queda abierta (solo para desarrollo local).
- Navegador: `/acceso` pide la clave y deja una cookie (HMAC, no la clave). `/acceso?clave=...` entra directo
  (útil como QR para el público de la demo).
- Visión y scripts: cabecera `X-Gremtech-Clave`, que `vision/empresa.py` agrega sola si existe la variable.

## Visión hacia la nube
```
set BACKEND_URL=https://<dominio>        (PowerShell: $env:BACKEND_URL='https://<dominio>')
set GREMTECH_CLAVE_ACCESO=<clave>
python main.py --modo terreno --fuente 0 ... --empresa EMP-01 --video-remoto casco
python main.py --modo area --fuente altura.mp4 --repetir --tiempo-real ... --empresa EMP-01 --video-remoto altura
```
`--video-remoto` sube como máximo 8 cuadros por segundo de 960 px de ancho, ya censurados. El backend
guarda solo el último cuadro en memoria (nada en disco) y lo reparte a cada espectador
(`GET /api/video/{casco|altura}`, `/api/video/estado`).

## Ensayo
`GREMTECH_CLAVE_ACCESO=<clave> python scripts/ensayo_demo.py --backend https://<dominio> --motor ""`
recorre el guion completo, pero deja datos en la base: mejor contra un stack de ensayo.
