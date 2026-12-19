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
import java.util.Set;

@Component
public class EventoValidator {

    private static final String FUENTE_DEFAULT = "webcam";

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
                    "El campo 'tipo' es obligatorio"
            ));
        } else if (!"observacion".equals(req.tipo()) && !"area".equals(req.tipo())) {
            errores.add(new ValidationFieldError(
                    "tipo",
                    req.tipo(),
                    "El campo 'tipo' debe ser 'observacion' o 'area'"
            ));
        }

        // 2. ts (fecha y hora)
        OffsetDateTime parsedTs = null;
        OffsetDateTime tsOriginal = null;
        boolean horaSimuladaAplicada = false;
        LocalDate fecha = null;
        int hora = 0;

        if (req.ts() == null || req.ts().isBlank()) {
            errores.add(new ValidationFieldError(
                    "ts",
                    req.ts(),
                    "El campo 'ts' (fecha y hora ISO-8601 con zona horaria) es obligatorio"
            ));
        } else {
            String tsTrimmed = req.ts().trim();
            parsedTs = parseStrictOffsetDateTime(tsTrimmed);
            if (parsedTs == null) {
                errores.add(new ValidationFieldError(
                        "ts",
                        req.ts(),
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

        // 3. camara
        if (req.camara() == null || req.camara().isBlank()) {
            errores.add(new ValidationFieldError(
                    "camara",
                    req.camara(),
                    "El campo 'camara' es obligatorio"
            ));
        }

        // 4. fuente (opcional, default "webcam")
        String fuenteNormalizada = FUENTE_DEFAULT;
        if (req.fuente() != null && !req.fuente().isBlank()) {
            if (!ContratoConstantes.FUENTES_EVENTO.contains(req.fuente())) {
                errores.add(new ValidationFieldError(
                        "fuente",
                        req.fuente(),
                        "Fuente de evento invalida. Valores permitidos: " + ContratoConstantes.FUENTES_EVENTO
                ));
            } else {
                fuenteNormalizada = req.fuente();
            }
        }

        // 5. zona (obligatoria y valida en PlanActivoStore)
        Set<String> zonasValidas = planActivoStore.getZonasValidas();
        if ("area".equals(req.tipo())) {
            if (req.zonas() == null || req.zonas().isEmpty()) {
                errores.add(new ValidationFieldError(
                        "zonas",
                        null,
                        "El campo 'zonas' es obligatorio y debe contener al menos una zona"
                ));
            } else {
                for (int i = 0; i < req.zonas().size(); i++) {
                    EventoObservacionRequest.ZonaVistaDto zona = req.zonas().get(i);
                    String prefix = "zonas[" + i + "]";
                    if (zona == null || zona.zona() == null || zona.zona().isBlank()) {
                        errores.add(new ValidationFieldError(prefix + ".zona", null, "El campo 'zona' es obligatorio"));
                    } else if (!zonasValidas.contains(zona.zona())) {
                        errores.add(new ValidationFieldError(prefix + ".zona", zona.zona(),
                                "Zona no registrada en el plan activo. Zonas validas: " + zonasValidas));
                    }
                    if (zona == null || zona.personas() == null || zona.personas() < 0) {
                        errores.add(new ValidationFieldError(prefix + ".personas", zona == null ? null : zona.personas(),
                                "El campo 'personas' debe ser un entero mayor o igual a 0"));
                    }
                    if (zona == null || zona.detalleSuficiente() == null) {
                        errores.add(new ValidationFieldError(prefix + ".detalle_suficiente", null,
                                "El campo 'detalle_suficiente' es obligatorio"));
                    }
                }
            }
        } else {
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
        }

        // 6. fps (opcional, >= 0 y finito)
        if (req.fps() != null) {
            if (!Double.isFinite(req.fps()) || req.fps() < 0.0) {
                errores.add(new ValidationFieldError(
                        "fps",
                        req.fps(),
                        "El campo 'fps' debe ser un numero finito mayor o igual a 0"
                ));
            }
        }

        // 7. personas (obligatorio, puede ser [])
        if ("area".equals(req.tipo())) {
            // Las personas se expresan por zona en el payload de vista de arriba.
        } else if (req.personas() == null) {
            errores.add(new ValidationFieldError(
                    "personas",
                    null,
                    "El campo 'personas' es obligatorio (puede ser lista vacia [])"
            ));
        } else {
            validarPersonas(req.personas(), errores);
        }

        // 8. peligros (obligatorio, puede ser [])
        if ("area".equals(req.tipo())) {
            // Los peligros se expresan dentro de cada zona.
        } else if (req.peligros() == null) {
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
                parsedTs,
                fecha,
                hora,
                fuenteNormalizada,
                horaSimuladaAplicada,
                horaSimuladaAplicada ? tsOriginal : null
        );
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
