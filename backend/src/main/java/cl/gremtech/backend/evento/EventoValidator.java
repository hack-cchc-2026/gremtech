package cl.gremtech.backend.evento;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.plan.PlanActivoStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class EventoValidator {

    private static final String FUENTE_DEFAULT = "webcam";
    private static final String FUENTE_AREA_DEFAULT = "area";

    private final PlanActivoStore planActivoStore;
    private final boolean soloHorarioJornada;
    private final Integer horaSimulada;

    public EventoValidator(
            PlanActivoStore planActivoStore,
            boolean soloHorarioJornada
    ) {
        this(planActivoStore, soloHorarioJornada, null);
    }

    @Autowired
    public EventoValidator(
            PlanActivoStore planActivoStore,
            @Value("${gremtech.eventos.solo-horario-jornada:false}") boolean soloHorarioJornada,
            @Value("${gremtech.eventos.hora-simulada:}") String horaSimuladaRaw
    ) {
        this.planActivoStore = planActivoStore;
        this.soloHorarioJornada = soloHorarioJornada;
        this.horaSimulada = parseHoraSimulada(horaSimuladaRaw);
    }

    private Integer parseHoraSimulada(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        final int parsed;
        try {
            parsed = Integer.parseInt(trimmed);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(
                    "gremtech.eventos.hora-simulada (EVENTOS_HORA_SIMULADA) debe ser un entero entre 8 y 17, recibido: " + raw
            );
        }
        if (parsed < 8 || parsed > 17) {
            throw new IllegalArgumentException(
                    "gremtech.eventos.hora-simulada (EVENTOS_HORA_SIMULADA) debe estar entre 8 y 17, recibido: " + parsed
            );
        }
        return parsed;
    }

    public EventoValidado validar(EventoObservacionRequest req) {
        if (req == null) {
            throw new EventoValidacionException(List.of(
                    new ValidationFieldError("body", null, "El payload del evento es obligatorio")
            ));
        }

        List<ValidationFieldError> errores = new ArrayList<>();

        // 1. tipo
        if (req.tipo() == null || req.tipo().isBlank()) {
            errores.add(new ValidationFieldError(
                    "tipo",
                    req.tipo(),
                    "El campo 'tipo' es obligatorio y debe ser 'observacion'"
            ));
        } else if (!"observacion".equals(req.tipo())) {
            errores.add(new ValidationFieldError(
                    "tipo",
                    req.tipo(),
                    "El campo 'tipo' debe ser exactamente 'observacion'"
            ));
        }

        // 2. ts (fecha y hora)
        TsValidado tsValidado = validarTs(req.ts(), errores);

        // 3. camara
        validarCamara(req.camara(), errores);

        // 4. fuente (opcional, default "webcam")
        String fuenteNormalizada = validarFuente(req.fuente(), FUENTE_DEFAULT, errores);

        // 5. zona (obligatoria y valida en PlanActivoStore)
        Set<String> zonasValidas = planActivoStore.getZonasValidas();
        if (req.zona() == null || req.zona().isBlank()) {
            errores.add(new ValidationFieldError(
                    "zona",
                    req.zona(),
                    "El campo 'zona' es obligatorio. Zonas validas: " + zonasValidas
            ));
        } else if (!zonasValidas.contains(req.zona())) {
            errores.add(new ValidationFieldError(
                    "zona",
                    req.zona(),
                    "Zona no registrada en el plan activo. Zonas validas: " + zonasValidas
            ));
        }

        // 6. fps (opcional, >= 0 y finito)
        validarFps(req.fps(), errores);

        // 7. personas (obligatorio, puede ser [])
        if (req.personas() == null) {
            errores.add(new ValidationFieldError(
                    "personas",
                    null,
                    "El campo 'personas' es obligatorio (puede ser lista vacia [])"
            ));
        } else {
            validarPersonas(req.personas(), errores);
        }

        // 8. peligros (obligatorio, puede ser [])
        if (req.peligros() == null) {
            errores.add(new ValidationFieldError(
                    "peligros",
                    null,
                    "El campo 'peligros' es obligatorio (puede ser lista vacia [])"
            ));
        } else {
            validarPeligros(req.peligros(), errores);
        }

        // 9. ambiente (opcional)
        if (req.ambiente() != null) {
            validarAmbiente(req.ambiente(), errores);
        }

        if (!errores.isEmpty()) {
            throw new EventoValidacionException(errores);
        }

        return new EventoValidado(
                tsValidado.parsedTs(),
                tsValidado.fecha(),
                tsValidado.hora(),
                fuenteNormalizada,
                tsValidado.horaSimuladaAplicada(),
                tsValidado.horaSimuladaAplicada() ? tsValidado.tsOriginal() : null
        );
    }

    public EventoValidado validarArea(EventoObservacionRequest req) {
        if (req == null) {
            throw new EventoValidacionException(List.of(
                    new ValidationFieldError("body", null, "El payload del evento de area es obligatorio")
            ));
        }

        List<ValidationFieldError> errores = new ArrayList<>();

        if (req.tipo() == null || req.tipo().isBlank()) {
            errores.add(new ValidationFieldError(
                    "tipo",
                    req.tipo(),
                    "El campo 'tipo' es obligatorio y debe ser 'area'"
            ));
        } else if (!"area".equals(req.tipo())) {
            errores.add(new ValidationFieldError(
                    "tipo",
                    req.tipo(),
                    "El campo 'tipo' debe ser exactamente 'area'"
            ));
        }

        TsValidado tsValidado = validarTs(req.ts(), errores);
        validarCamara(req.camara(), errores);
        String fuenteNormalizada = validarFuente(req.fuente(), FUENTE_AREA_DEFAULT, errores);
        validarFps(req.fps(), errores);

        if (req.zonas() == null || req.zonas().isEmpty()) {
            errores.add(new ValidationFieldError(
                    "zonas",
                    req.zonas(),
                    "El campo 'zonas' es obligatorio y debe contener al menos una zona"
            ));
        } else {
            validarZonasArea(req.zonas(), errores);
        }

        if (!errores.isEmpty()) {
            throw new EventoValidacionException(errores);
        }

        return new EventoValidado(
                tsValidado.parsedTs(),
                tsValidado.fecha(),
                tsValidado.hora(),
                fuenteNormalizada,
                tsValidado.horaSimuladaAplicada(),
                tsValidado.horaSimuladaAplicada() ? tsValidado.tsOriginal() : null
        );
    }

    private TsValidado validarTs(String tsRaw, List<ValidationFieldError> errores) {
        OffsetDateTime parsedTs = null;
        OffsetDateTime tsOriginal = null;
        boolean horaSimuladaAplicada = false;
        LocalDate fecha = null;
        int hora = 0;

        if (tsRaw == null || tsRaw.isBlank()) {
            errores.add(new ValidationFieldError(
                    "ts",
                    tsRaw,
                    "El campo 'ts' (fecha y hora ISO-8601 con zona horaria) es obligatorio"
            ));
        } else {
            String tsTrimmed = tsRaw.trim();
            parsedTs = parseStrictOffsetDateTime(tsTrimmed);
            if (parsedTs == null) {
                errores.add(new ValidationFieldError(
                        "ts",
                        tsRaw,
                        "Formato de fecha/hora invalido. Debe ser ISO-8601 valido con zona horaria (ej. 2026-12-19T11:42:05.120-03:00)"
                ));
            } else {
                tsOriginal = parsedTs;
                fecha = parsedTs.toLocalDate();
                hora = parsedTs.getHour();

                if (horaSimulada != null) {
                    parsedTs = parsedTs.withHour(horaSimulada);
                    hora = horaSimulada;
                    horaSimuladaAplicada = true;
                }

                int year = fecha.getYear();
                if (year < 2020 || year > 2100) {
                    errores.add(new ValidationFieldError(
                            "fecha",
                            fecha.toString(),
                            "El año de la fecha debe estar entre 2020 y 2100"
                    ));
                }

                if (soloHorarioJornada && (hora < 8 || hora > 17)) {
                    errores.add(new ValidationFieldError(
                            "hora",
                            hora,
                            "La hora del evento debe estar dentro del horario de jornada (08:00 a 17:59)"
                    ));
                }
            }
        }
        return new TsValidado(parsedTs, tsOriginal, horaSimuladaAplicada, fecha, hora);
    }

    private void validarCamara(String camara, List<ValidationFieldError> errores) {
        if (camara == null || camara.isBlank()) {
            errores.add(new ValidationFieldError(
                    "camara",
                    camara,
                    "El campo 'camara' es obligatorio"
            ));
        }
    }

    private String validarFuente(String fuente, String fuenteDefault, List<ValidationFieldError> errores) {
        if (fuente == null || fuente.isBlank()) {
            return fuenteDefault;
        }
        if (!ContratoConstantes.FUENTES_EVENTO.contains(fuente)) {
            errores.add(new ValidationFieldError(
                    "fuente",
                    fuente,
                    "Fuente de evento invalida. Valores permitidos: " + ContratoConstantes.FUENTES_EVENTO
            ));
            return fuenteDefault;
        }
        return fuente;
    }

    private void validarFps(Double fps, List<ValidationFieldError> errores) {
        if (fps != null && (!Double.isFinite(fps) || fps < 0.0)) {
            errores.add(new ValidationFieldError(
                    "fps",
                    fps,
                    "El campo 'fps' debe ser un numero finito mayor o igual a 0"
            ));
        }
    }

    private void validarZonasArea(
            List<EventoObservacionRequest.ZonaAreaDto> zonas,
            List<ValidationFieldError> errores
    ) {
        Set<String> zonasValidas = planActivoStore.getZonasValidas();
        for (int i = 0; i < zonas.size(); i++) {
            EventoObservacionRequest.ZonaAreaDto z = zonas.get(i);
            String prefix = "zonas[" + i + "]";
            if (z == null) {
                errores.add(new ValidationFieldError(prefix, null, "El elemento de zona no puede ser null"));
                continue;
            }

            if (z.zona() == null || z.zona().isBlank()) {
                errores.add(new ValidationFieldError(
                        prefix + ".zona",
                        z.zona(),
                        "El campo 'zona' es obligatorio. Zonas validas: " + zonasValidas
                ));
            } else if (!zonasValidas.contains(z.zona())) {
                errores.add(new ValidationFieldError(
                        prefix + ".zona",
                        z.zona(),
                        "Zona no registrada en el plan activo. Zonas validas: " + zonasValidas
                ));
            }

            if (z.personas() == null || z.personas() < 0) {
                errores.add(new ValidationFieldError(
                        prefix + ".personas",
                        z.personas(),
                        "El campo 'personas' es obligatorio y debe ser un entero >= 0"
                ));
            }

            if (z.maquinaria() != null) {
                for (Map.Entry<String, Integer> entry : z.maquinaria().entrySet()) {
                    String tipoMaq = entry.getKey();
                    Integer cantidad = entry.getValue();
                    if (tipoMaq == null || tipoMaq.isBlank()) {
                        errores.add(new ValidationFieldError(
                                prefix + ".maquinaria",
                                tipoMaq,
                                "El tipo de maquinaria no puede ser vacio"
                        ));
                    } else if (cantidad == null || cantidad < 0) {
                        errores.add(new ValidationFieldError(
                                prefix + ".maquinaria." + tipoMaq,
                                cantidad,
                                "La cantidad de maquinaria '" + tipoMaq + "' debe ser un entero >= 0"
                        ));
                    }
                }
            }

            if (z.peligros() != null) {
                for (int j = 0; j < z.peligros().size(); j++) {
                    String codigo = z.peligros().get(j);
                    if (codigo == null || codigo.isBlank() || !ContratoConstantes.PELIGROS_VALIDOS.contains(codigo)) {
                        errores.add(new ValidationFieldError(
                                prefix + ".peligros[" + j + "]",
                                codigo,
                                "Codigo de peligro invalido. Valores permitidos: " + ContratoConstantes.PELIGROS_VALIDOS
                        ));
                    }
                }
            }

            if (z.alturaPersonaPx() != null && (!Double.isFinite(z.alturaPersonaPx()) || z.alturaPersonaPx() < 0.0)) {
                errores.add(new ValidationFieldError(
                        prefix + ".altura_persona_px",
                        z.alturaPersonaPx(),
                        "El campo 'altura_persona_px' debe ser un numero finito mayor o igual a 0"
                ));
            }
        }
    }

    private record TsValidado(
            OffsetDateTime parsedTs,
            OffsetDateTime tsOriginal,
            boolean horaSimuladaAplicada,
            LocalDate fecha,
            int hora
    ) {
    }

    private OffsetDateTime parseStrictOffsetDateTime(String ts) {
        int tIndex = ts.indexOf('T');
        if (tIndex < 0) {
            tIndex = ts.indexOf('t');
        }
        if (tIndex != 10) {
            return null;
        }
        String datePart = ts.substring(0, 10);
        try {
            OffsetDateTime parsed = OffsetDateTime.parse(ts, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
            // Verificar estrictamente que no haya ajuste silencioso de calendario (ej. 2026-02-30 -> 2026-02-28)
            if (!parsed.toLocalDate().toString().equals(datePart)) {
                return null;
            }
            return parsed;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private void validarPersonas(
            List<EventoObservacionRequest.PersonaObservadaDto> personas,
            List<ValidationFieldError> errores
    ) {
        Set<Integer> tracksVistos = new HashSet<>();
        for (int i = 0; i < personas.size(); i++) {
            EventoObservacionRequest.PersonaObservadaDto p = personas.get(i);
            String prefix = "personas[" + i + "]";
            if (p == null) {
                errores.add(new ValidationFieldError(prefix, null, "El elemento de persona no puede ser null"));
                continue;
            }

            if (p.track() == null || p.track() < 0) {
                errores.add(new ValidationFieldError(
                        prefix + ".track",
                        p.track(),
                        "El campo 'track' es obligatorio y debe ser un entero >= 0"
                ));
            } else if (!tracksVistos.add(p.track())) {
                errores.add(new ValidationFieldError(
                        prefix + ".track",
                        p.track(),
                        "Track duplicado dentro del mismo evento: " + p.track()
                ));
            }

            if (p.consentimiento() == null) {
                errores.add(new ValidationFieldError(
                        prefix + ".consentimiento",
                        null,
                        "El campo 'consentimiento' es obligatorio"
                ));
            }

            if (p.epp() == null) {
                if (p.casco() == null) {
                    errores.add(new ValidationFieldError(
                            prefix + ".casco",
                            null,
                            "El campo 'casco' es obligatorio"
                    ));
                }

                if (p.chaleco() == null) {
                    errores.add(new ValidationFieldError(
                            prefix + ".chaleco",
                            null,
                            "El campo 'chaleco' es obligatorio"
                    ));
                }
            }

            if (Boolean.TRUE.equals(p.consentimiento()) && (p.trabajador() == null || p.trabajador().isBlank())) {
                errores.add(new ValidationFieldError(
                        prefix + ".trabajador",
                        p.trabajador(),
                        "No puede tener consentimiento vigente sin código de trabajador"
                ));
            }

            if (p.rol() != null && !p.rol().isBlank() && !ContratoConstantes.ROLES_VALIDOS.contains(p.rol())) {
                errores.add(new ValidationFieldError(
                        prefix + ".rol",
                        p.rol(),
                        "Rol invalido. Valores permitidos: " + ContratoConstantes.ROLES_VALIDOS
                ));
            }

            if (p.cercaDe() != null) {
                for (int j = 0; j < p.cercaDe().size(); j++) {
                    String peligro = p.cercaDe().get(j);
                    if (peligro == null || peligro.isBlank() || !ContratoConstantes.PELIGROS_VALIDOS.contains(peligro)) {
                        errores.add(new ValidationFieldError(
                                prefix + ".cerca_de[" + j + "]",
                                peligro,
                                "Codigo de peligro invalido en cerca_de. Valores permitidos: " + ContratoConstantes.PELIGROS_VALIDOS
                        ));
                    }
                }
            }
        }
    }

    private void validarPeligros(
            List<EventoObservacionRequest.PeligroObservadoDto> peligros,
            List<ValidationFieldError> errores
    ) {
        for (int i = 0; i < peligros.size(); i++) {
            EventoObservacionRequest.PeligroObservadoDto pel = peligros.get(i);
            String prefix = "peligros[" + i + "]";
            if (pel == null) {
                errores.add(new ValidationFieldError(prefix, null, "El elemento de peligro no puede ser null"));
                continue;
            }

            if (pel.codigo() == null || pel.codigo().isBlank() || !ContratoConstantes.PELIGROS_VALIDOS.contains(pel.codigo())) {
                errores.add(new ValidationFieldError(
                        prefix + ".codigo",
                        pel.codigo(),
                        "Codigo de peligro invalido. Valores permitidos: " + ContratoConstantes.PELIGROS_VALIDOS
                ));
            }

            if (pel.fuente() == null || pel.fuente().isBlank() || !ContratoConstantes.FUENTES_PELIGRO.contains(pel.fuente())) {
                errores.add(new ValidationFieldError(
                        prefix + ".fuente",
                        pel.fuente(),
                        "Fuente de peligro invalida. Valores permitidos: " + ContratoConstantes.FUENTES_PELIGRO
                ));
            }
        }
    }

    private void validarAmbiente(
            EventoObservacionRequest.AmbienteDto ambiente,
            List<ValidationFieldError> errores
    ) {
        if (ambiente.temperaturaC() != null) {
            if (!Double.isFinite(ambiente.temperaturaC())
                    || ambiente.temperaturaC() < -20.0
                    || ambiente.temperaturaC() > 60.0) {
                errores.add(new ValidationFieldError(
                        "ambiente.temperatura_c",
                        ambiente.temperaturaC(),
                        "La temperatura debe estar entre -20.0 y 60.0 C"
                ));
            }
        }

        if (ambiente.humedad() != null) {
            if (!Double.isFinite(ambiente.humedad())
                    || ambiente.humedad() < 0.0
                    || ambiente.humedad() > 100.0) {
                errores.add(new ValidationFieldError(
                        "ambiente.humedad",
                        ambiente.humedad(),
                        "La humedad debe estar entre 0.0 y 100.0 %"
                ));
            }
        }

        if (ambiente.fuente() != null && !ambiente.fuente().isBlank()
                && !ContratoConstantes.FUENTES_AMBIENTE.contains(ambiente.fuente())) {
            errores.add(new ValidationFieldError(
                    "ambiente.fuente",
                    ambiente.fuente(),
                    "Fuente de ambiente invalida. Valores permitidos: " + ContratoConstantes.FUENTES_AMBIENTE
            ));
        }
    }
}
