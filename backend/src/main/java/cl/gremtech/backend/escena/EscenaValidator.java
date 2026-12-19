package cl.gremtech.backend.escena;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.plan.PlanActivoStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;

/**
 * Revisa `POST /api/escenas` (contrato v1.3, 1b). Si algo falla responde `400 ERROR_VALIDACION`
 * con la lista de campos, igual que los eventos.
 */
@Component
public class EscenaValidator {

    /** Solo estos dos objetos dan escena (tabla de objetos del contrato). */
    public static final Set<String> PELIGROS_DE_ESCENA = Set.of("silla", "escalera");

    /** Tope de tamaño de cada imagen ya decodificada. Criterio: una escena pesa unos 250 KB en total. */
    static final int MAX_FONDO_BYTES = 1_500_000;
    static final int MAX_PROFUNDIDAD_BYTES = 512_000;
    /** Ancho máximo de la profundidad, del contrato. */
    static final int MAX_PROFUNDIDAD_ANCHO = 384;

    private final PlanActivoStore planActivoStore;
    private final Integer horaSimulada;

    public EscenaValidator(
            PlanActivoStore planActivoStore,
            @Value("${gremtech.eventos.hora-simulada:}") String horaSimuladaRaw
    ) {
        this.planActivoStore = planActivoStore;
        this.horaSimulada = parseHoraSimulada(horaSimuladaRaw);
    }

    public EscenaValidada validar(EscenaPeticion req) {
        if (req == null) {
            throw new EventoValidacionException(List.of(
                    new ValidationFieldError("body", null, "El cuerpo de la escena es obligatorio")
            ));
        }
        List<ValidationFieldError> errores = new ArrayList<>();

        if (!"escena".equals(req.tipo())) {
            errores.add(new ValidationFieldError("tipo", req.tipo(), "El campo 'tipo' debe ser \"escena\""));
        }

        OffsetDateTime ts = null;
        if (req.ts() == null || req.ts().isBlank()) {
            errores.add(new ValidationFieldError("ts", req.ts(), "El campo 'ts' (ISO-8601 con zona horaria) es obligatorio"));
        } else {
            try {
                ts = OffsetDateTime.parse(req.ts().trim());
            } catch (DateTimeParseException ex) {
                errores.add(new ValidationFieldError("ts", req.ts(),
                        "Formato de fecha/hora invalido. Debe ser ISO-8601 con zona horaria (ej. 2026-12-19T11:42:05.120-03:00)"));
            }
        }

        String fuente = req.fuente() == null || req.fuente().isBlank() ? "webcam" : req.fuente().trim();
        if (!ContratoConstantes.FUENTES_EVENTO.contains(fuente)) {
            errores.add(new ValidationFieldError("fuente", req.fuente(), "La fuente debe ser webcam, video o fija"));
        }

        // La escena se asigna a una zona: sin zona (o con una zona que el plan no conoce) no se guarda.
        if (req.zona() == null || req.zona().isBlank()) {
            errores.add(new ValidationFieldError("zona", req.zona(), "El campo 'zona' es obligatorio en una escena"));
        } else if (!planActivoStore.getZonasValidas().contains(req.zona().trim())) {
            errores.add(new ValidationFieldError("zona", req.zona(), "La zona no existe en el plan activo"));
        }

        if (req.ancho() == null || req.ancho() <= 0) {
            errores.add(new ValidationFieldError("ancho", req.ancho(), "'ancho' debe ser un entero positivo"));
        }
        if (req.alto() == null || req.alto() <= 0) {
            errores.add(new ValidationFieldError("alto", req.alto(), "'alto' debe ser un entero positivo"));
        }
        if (req.profundidadAncho() == null || req.profundidadAncho() <= 0
                || req.profundidadAncho() > MAX_PROFUNDIDAD_ANCHO) {
            errores.add(new ValidationFieldError("profundidad_ancho", req.profundidadAncho(),
                    "'profundidad_ancho' debe estar entre 1 y " + MAX_PROFUNDIDAD_ANCHO));
        }
        if (req.profundidadAlto() == null || req.profundidadAlto() <= 0) {
            errores.add(new ValidationFieldError("profundidad_alto", req.profundidadAlto(),
                    "'profundidad_alto' debe ser un entero positivo"));
        }

        validarImagen("fondo_jpg", req.fondoJpg(), new int[]{0xFF, 0xD8, 0xFF}, "JPEG", MAX_FONDO_BYTES, errores);
        validarImagen("profundidad_png", req.profundidadPng(), new int[]{0x89, 0x50, 0x4E, 0x47}, "PNG",
                MAX_PROFUNDIDAD_BYTES, errores);

        List<PeligroEscena> peligros = new ArrayList<>();
        if (req.peligros() == null || req.peligros().isEmpty()) {
            errores.add(new ValidationFieldError("peligros", null, "Debe venir al menos un peligro (silla o escalera)"));
        } else {
            for (int i = 0; i < req.peligros().size(); i++) {
                EscenaPeticion.PeligroEscenaDto p = req.peligros().get(i);
                String campo = "peligros[" + i + "]";
                if (p == null || p.codigo() == null || !PELIGROS_DE_ESCENA.contains(p.codigo())) {
                    errores.add(new ValidationFieldError(campo + ".codigo", p == null ? null : p.codigo(),
                            "El código de una escena solo puede ser silla o escalera"));
                    continue;
                }
                if (p.caja() != null && p.caja().size() != 4) {
                    errores.add(new ValidationFieldError(campo + ".caja", p.caja(),
                            "'caja' debe ser [x1, y1, x2, y2]"));
                    continue;
                }
                peligros.add(new PeligroEscena(p.codigo(), p.confianza(), p.caja()));
            }
        }

        if (!errores.isEmpty()) {
            throw new EventoValidacionException(errores);
        }

        int hora = ts.getHour();
        boolean simulada = false;
        if (horaSimulada != null) {
            hora = horaSimulada;
            simulada = true;
        }
        return new EscenaValidada(ts, ts.toLocalDate(), hora, simulada, fuente, List.copyOf(peligros));
    }

    private static void validarImagen(
            String campo, String base64, int[] magia, String formato, int maxBytes, List<ValidationFieldError> errores
    ) {
        if (base64 == null || base64.isBlank()) {
            errores.add(new ValidationFieldError(campo, null, "El campo '" + campo + "' es obligatorio"));
            return;
        }
        if (base64.startsWith("data:")) {
            errores.add(new ValidationFieldError(campo, "data:...", "Debe ir en base64 puro, sin el prefijo 'data:'"));
            return;
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException ex) {
            errores.add(new ValidationFieldError(campo, null, "No es base64 válido"));
            return;
        }
        if (bytes.length > maxBytes) {
            errores.add(new ValidationFieldError(campo, bytes.length + " bytes",
                    "La imagen supera el máximo de " + maxBytes + " bytes"));
            return;
        }
        boolean ok = bytes.length >= magia.length;
        for (int i = 0; ok && i < magia.length; i++) {
            ok = (bytes[i] & 0xFF) == magia[i];
        }
        if (!ok) {
            errores.add(new ValidationFieldError(campo, null, "La imagen no es un " + formato + " válido"));
        }
    }

    private static Integer parseHoraSimulada(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            return parsed >= 8 && parsed <= 17 ? parsed : null;
        } catch (NumberFormatException ex) {
            return null; // EventoValidator ya rechaza un valor inválido al arrancar
        }
    }
}
