package cl.gremtech.backend.escena;

import java.util.List;

/** Peligro detectado en la escena: `codigo` (`silla` o `escalera`), `confianza` y `caja` [x1,y1,x2,y2] en píxeles de `fondo_jpg`. */
public record PeligroEscena(String codigo, Double confianza, List<Number> caja) {
}
