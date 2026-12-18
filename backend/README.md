# Backend

Spring Boot + Postgres (PGVector) + WebSocket. Puerto 8080.

- Recibe eventos de visión, emite alertas, guarda trabajadores y consentimientos, carga el Excel y llama al motor.
- El agente general (Claude + RAG) vive en un paquete propio `agente`.
- Conexión entre agentes: alerta `alta` → `POST /api/recomendaciones` con `origen: escalamiento`; al aprobar una recomendación, enviar sus `instrucciones` por WS (`tipo: instruccion`) y publicarlas en `GET /api/restricciones/vigentes`. Ver "Dos agentes" en el contrato.
- Postgres: `docker compose up -d db` desde la raíz.
- Motor con respuestas de ejemplo: `docker compose up -d motor` o ver `motor/README.md`.

Rutas, mensajes y ejemplos: `docs/contrato.md` y `docs/ejemplos/`.
