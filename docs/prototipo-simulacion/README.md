# Simulación de peligro: página de referencia

`index.html` lee una escena del contrato v1.3 (`docs/ejemplos/escena.json`, sintética) y simula a un maniquí que tropieza con una silla o una escalera, con física (cannon.js) sobre la foto censurada y su profundidad (three.js). Es la referencia para construir el componente de la app; no se despliega.

```powershell
cd docs
python -m http.server 8766
# abrir http://127.0.0.1:8766/prototipo-simulacion/index.html
# otra escena: ...index.html?escena=http://127.0.0.1:8766/ejemplos/otra.json
```

## Qué hace
- Malla 3D con la foto como textura y la profundidad como relieve; el piso se ajusta con RANSAC.
- Maniquí virtual (no hay persona real): camina, se engancha con el peligro y cae con cuerpos articulados.
- Controles: desde dónde llega, peligro (silla, escalera o solo la caja detectada), velocidad, girar la vista (±12°), altura de la cámara (calibra la escala), escala de profundidad.
- Clic en el suelo: pone el peligro en otro punto. Si lo pones sobre la silla de la foto, el maniquí queda tapado por ella.

## Límites que la pantalla debe decir
- Es ilustrativa: no predice lesiones ni probabilidades. Las cifras salen del motor (`GET /api/escenas/{id}/impacto`).
- La escala es aproximada y la profundidad de una sola foto tiene errores; con poco piso visible el plano falla.
- Hay un resorte que mantiene la caída en su carril: es una ayuda de encuadre, no física.

## Para pasarlo a la app (React)
- Instalar `three@0.128` y `cannon` por npm (aquí vienen de un CDN).
- Un componente `SimulacionPeligro` con `escena` como entrada y un botón "Repetir"; cargar la escena con `GET /api/escenas/{id}`.
- `ESPERA`, velocidades y masas están en el código sin parámetros: dejarlas como constantes con nombre.
