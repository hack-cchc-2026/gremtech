package cl.gremtech.backend.evento;

import cl.gremtech.backend.agente.AgenteAreaService;
import cl.gremtech.backend.alerta.AlertaDispatchService;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.epp.EppPorRolService;
import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.restriccion.RestriccionEntity;
import cl.gremtech.backend.restriccion.RestriccionRepository;
import cl.gremtech.backend.riesgo.RiesgoRealtimeService;
import cl.gremtech.backend.trabajador.TrabajadorEntity;
import cl.gremtech.backend.trabajador.TrabajadorRepository;
import cl.gremtech.backend.ws.ObraWebSocketHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
public class EventoService {

    private static final Logger log = LoggerFactory.getLogger(EventoService.class);
    private static final double ALTURA_PERSONA_DETALLE_SUFICIENTE_PX = 40.0;

    private final EventoValidator eventoValidator;
    private final ObservacionRepository observacionRepository;
    private final ObservacionAreaRepository observacionAreaRepository;
    private final RestriccionRepository restriccionRepository;
    private final PlanActivoStore planActivoStore;
    private final ObraWebSocketHandler obraWebSocketHandler;
    private final ObjectMapper objectMapper;
    private final AlertaDispatchService alertaDispatchService;
    private final RiesgoRealtimeService riesgoRealtimeService;
    private final TrabajadorRepository trabajadorRepository;
    private final EppPorRolService eppPorRolService;
    private final EmpresaRegistryService empresaRegistryService;
    private final AgenteAreaService agenteAreaService;

    public EventoService(
            EventoValidator eventoValidator,
            ObservacionRepository observacionRepository,
            ObservacionAreaRepository observacionAreaRepository,
            RestriccionRepository restriccionRepository,
            PlanActivoStore planActivoStore,
            ObraWebSocketHandler obraWebSocketHandler,
            ObjectMapper objectMapper,
            AlertaDispatchService alertaDispatchService,
            RiesgoRealtimeService riesgoRealtimeService,
            TrabajadorRepository trabajadorRepository,
            EppPorRolService eppPorRolService,
            EmpresaRegistryService empresaRegistryService,
            AgenteAreaService agenteAreaService
    ) {
        this.eventoValidator = eventoValidator;
        this.observacionRepository = observacionRepository;
        this.observacionAreaRepository = observacionAreaRepository;
        this.restriccionRepository = restriccionRepository;
        this.planActivoStore = planActivoStore;
        this.obraWebSocketHandler = obraWebSocketHandler;
        this.objectMapper = objectMapper;
        this.alertaDispatchService = alertaDispatchService;
        this.riesgoRealtimeService = riesgoRealtimeService;
        this.trabajadorRepository = trabajadorRepository;
        this.eppPorRolService = eppPorRolService;
        this.empresaRegistryService = empresaRegistryService;
        this.agenteAreaService = agenteAreaService;
    }

    public Map<String, Object> procesarEvento(EventoObservacionRequest request) {
        if (request != null && request.camara() != null && !request.camara().isBlank()) {
            empresaRegistryService.validarORegistrarCamara(
                    request.camara(),
                    empresaRegistryService.obtenerTenantActual().empresaId()
            );
        }
        if (request != null && "area".equals(request.tipo())) {
            return procesarEventoArea(request);
        }

        EventoValidado validado = eventoValidator.validar(request);

        PersonasResueltas personasResueltas = resolverFichaYConsentimientoDesdeBD(request.personas());
        List<EventoObservacionRequest.PersonaObservadaDto> personas = personasResueltas.personas();
        Map<String, TrabajadorEntity> fichasPorId = personasResueltas.fichasPorId();
        List<EventoObservacionRequest.PeligroObservadoDto> peligros = request.peligros();

        int personasCount = personas.size();
        int noIdentificadas = 0;
        int sinCasco = 0;
        int sinChaleco = 0;
        int cercaDePeligro = 0;

        for (EventoObservacionRequest.PersonaObservadaDto p : personas) {
            if (Boolean.FALSE.equals(p.consentimiento()) && !esTrabajadorRegistrado(p, fichasPorId)) {
                noIdentificadas++;
            }
            if (p.epp() != null) {
                if (Boolean.FALSE.equals(p.epp().casco())) {
                    sinCasco++;
                }
                if (Boolean.FALSE.equals(p.epp().chaleco())) {
                    sinChaleco++;
                }
            } else {
                if (Boolean.FALSE.equals(p.casco())) {
                    sinCasco++;
                }
                if (Boolean.FALSE.equals(p.chaleco())) {
                    sinChaleco++;
                }
            }
            if (p.cercaDe() != null && !p.cercaDe().isEmpty()) {
                cercaDePeligro++;
            }
        }

        Map<String, Object> observacionNormalizada = buildObservacionPayload(request, validado, personas);

        ObservacionEntity entity = new ObservacionEntity();
        entity.setTs(validado.ts());
        entity.setFecha(validado.fecha());
        entity.setHora(validado.hora());
        entity.setCamara(request.camara());
        entity.setFuente(validado.fuenteNormalizada());
        entity.setZona(request.zona());
        entity.setFps(request.fps());
        entity.setPersonasCount(personasCount);
        entity.setNoIdentificadas(noIdentificadas);
        entity.setSinCasco(sinCasco);
        entity.setSinChaleco(sinChaleco);
        entity.setCercaDePeligro(cercaDePeligro);
        if (request.ambiente() != null) {
            entity.setTemperaturaC(request.ambiente().temperaturaC());
            entity.setHumedad(request.ambiente().humedad());
        }
        entity.setPayloadJson(toJson(observacionNormalizada));

        ObservacionEntity saved = observacionRepository.save(entity);

        // Broadcast de la observacion en vivo
        obraWebSocketHandler.broadcast(observacionNormalizada);

        // Evaluacion de reglas de alerta
        List<Map<String, Object>> alertasGeneradas = evaluarYRegistrarAlertas(request, validado, personas, fichasPorId);

        // Solicitar recalculo debounced de riesgo en tiempo real
        riesgoRealtimeService.solicitarRecalculo(request.zona(), validado.hora(), validado.fecha(), "observacion");

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", true);
        response.put("id", saved.getId());
        response.put("ts", ContratoConstantes.formatIso(validado.ts()));
        if (validado.horaSimulada()) {
            response.put("hora_simulada", true);
            response.put("ts_original", ContratoConstantes.formatIso(validado.tsOriginal()));
        }
        response.put("fecha", validado.fecha().toString());
        response.put("hora", validado.hora());
        response.put("zona", request.zona());
        response.put("fuente", validado.fuenteNormalizada());
        response.put("personas_count", personasCount);
        response.put("peligros_count", peligros.size());
        response.put("alertas_generadas", alertasGeneradas.size());
        response.put("alertas", alertasGeneradas);
        return response;
    }

    public Map<String, Object> procesarEventoArea(EventoObservacionRequest request) {
        EventoValidado validado = eventoValidator.validarArea(request);

        List<Map<String, Object>> zonasNormalizadas = new ArrayList<>();
        List<Long> observacionesIds = new ArrayList<>();
        List<Map<String, Object>> alertasGeneradas = new ArrayList<>();

        for (EventoObservacionRequest.ZonaAreaDto z : request.zonas()) {
            boolean detalleSuficiente = z.detalleSuficiente() != null
                    ? z.detalleSuficiente()
                    : (z.alturaPersonaPx() != null && z.alturaPersonaPx() >= ALTURA_PERSONA_DETALLE_SUFICIENTE_PX);

            Map<String, Integer> maquinaria = z.maquinaria() != null
                    ? new LinkedHashMap<>(z.maquinaria())
                    : Map.of();
            List<String> peligros = z.peligros() != null
                    ? new ArrayList<>(z.peligros())
                    : List.of();

            Map<String, Object> zonaPayload = new LinkedHashMap<>();
            zonaPayload.put("zona", z.zona());
            zonaPayload.put("personas", z.personas());
            zonaPayload.put("maquinaria", maquinaria);
            zonaPayload.put("peligros", peligros);
            zonaPayload.put("altura_persona_px", z.alturaPersonaPx());
            zonaPayload.put("detalle_suficiente", detalleSuficiente);
            zonasNormalizadas.add(zonaPayload);

            ObservacionAreaEntity areaEntity = new ObservacionAreaEntity();
            areaEntity.setTs(validado.ts());
            areaEntity.setFecha(validado.fecha());
            areaEntity.setHora(validado.hora());
            areaEntity.setCamara(request.camara());
            areaEntity.setFuente(validado.fuenteNormalizada());
            areaEntity.setZona(z.zona());
            areaEntity.setFps(request.fps());
            areaEntity.setPersonasCount(z.personas());
            areaEntity.setMaquinariaJson(toJson(maquinaria));
            areaEntity.setPeligrosJson(toJson(peligros));
            areaEntity.setAlturaPersonaPx(z.alturaPersonaPx());
            areaEntity.setDetalleSuficiente(detalleSuficiente);
            areaEntity.setPayloadJson(toJson(zonaPayload));
            ObservacionAreaEntity savedArea = observacionAreaRepository.save(areaEntity);
            observacionesIds.add(savedArea.getId());

            // Tambien persistir en observaciones para que MotorClient.construirObservado() tome personas y peligros
            Map<String, Object> obsAreaMotorPayload = new LinkedHashMap<>();
            obsAreaMotorPayload.put("tipo", "area");
            obsAreaMotorPayload.put("peligros", peligros);
            obsAreaMotorPayload.put("maquinaria", maquinaria);
            obsAreaMotorPayload.put("altura_persona_px", z.alturaPersonaPx());
            obsAreaMotorPayload.put("detalle_suficiente", detalleSuficiente);

            ObservacionEntity obsEntity = new ObservacionEntity();
            obsEntity.setTs(validado.ts());
            obsEntity.setFecha(validado.fecha());
            obsEntity.setHora(validado.hora());
            obsEntity.setCamara(request.camara());
            obsEntity.setFuente(validado.fuenteNormalizada());
            obsEntity.setZona(z.zona());
            obsEntity.setFps(request.fps());
            obsEntity.setPersonasCount(z.personas());
            obsEntity.setNoIdentificadas(0);
            obsEntity.setSinCasco(0);
            obsEntity.setSinChaleco(0);
            obsEntity.setCercaDePeligro(0);
            obsEntity.setPayloadJson(toJson(obsAreaMotorPayload));
            observacionRepository.save(obsEntity);

            evaluarAlertasZona(alertasGeneradas, z.zona(), z.personas(), peligros, validado.ts());

            riesgoRealtimeService.solicitarRecalculo(z.zona(), validado.hora(), validado.fecha(), "area");

            // El agente de área decide si esta zona necesita que el terreno la inspeccione.
            agenteAreaService.evaluarZona(z.zona(), z.personas(), maquinaria, detalleSuficiente);
        }

        Map<String, Object> wsPayload = new LinkedHashMap<>();
        wsPayload.put("tipo", "area");
        wsPayload.put("ts", ContratoConstantes.formatIso(validado.ts()));
        wsPayload.put("camara", request.camara());
        wsPayload.put("fuente", validado.fuenteNormalizada());
        wsPayload.put("fps", request.fps());
        wsPayload.put("zonas", zonasNormalizadas);
        obraWebSocketHandler.broadcast(wsPayload);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", true);
        response.put("tipo", "area");
        response.put("ts", ContratoConstantes.formatIso(validado.ts()));
        if (validado.horaSimulada()) {
            response.put("hora_simulada", true);
            response.put("ts_original", ContratoConstantes.formatIso(validado.tsOriginal()));
        }
        response.put("fecha", validado.fecha().toString());
        response.put("hora", validado.hora());
        response.put("camara", request.camara());
        response.put("fuente", validado.fuenteNormalizada());
        response.put("zonas_procesadas", zonasNormalizadas.size());
        response.put("observaciones_ids", observacionesIds);
        response.put("alertas_generadas", alertasGeneradas.size());
        response.put("alertas", alertasGeneradas);
        return response;
    }

    public List<Map<String, Object>> listarObservacionesArea(String zona) {
        String zonaFiltro = (zona != null && !zona.isBlank()) ? zona.trim() : null;
        return observacionAreaRepository.findUltimasPorZona().stream()
                .filter(e -> zonaFiltro == null || zonaFiltro.equals(e.getZona()))
                .map(this::toObservacionAreaResumen)
                .toList();
    }

    public List<Map<String, Object>> listarEventos(String zona, String fechaStr, int limit) {
        LocalDate fechaFiltro = null;
        if (fechaStr != null && !fechaStr.isBlank()) {
            try {
                fechaFiltro = LocalDate.parse(fechaStr.trim());
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("Formato de fecha invalido, se esperaba YYYY-MM-DD: " + fechaStr);
            }
        }

        int limite = Math.max(1, Math.min(limit, 100));
        boolean tieneZona = zona != null && !zona.isBlank();

        List<ObservacionEntity> base;
        if (fechaFiltro == null && limite <= 50) {
            base = tieneZona
                    ? observacionRepository.findTop50ByZonaOrderByTsDesc(zona)
                    : observacionRepository.findTop50ByOrderByTsDesc();
        } else {
            base = observacionRepository.findAll(Sort.by(Sort.Direction.DESC, "ts"));
        }

        LocalDate finalFechaFiltro = fechaFiltro;
        return base.stream()
                .filter(e -> !tieneZona || zona.equals(e.getZona()))
                .filter(e -> finalFechaFiltro == null || finalFechaFiltro.equals(e.getFecha()))
                .limit(limite)
                .map(this::toObservacionResumen)
                .toList();
    }

    private List<Map<String, Object>> evaluarYRegistrarAlertas(
            EventoObservacionRequest request,
            EventoValidado validado,
            List<EventoObservacionRequest.PersonaObservadaDto> personas,
            Map<String, TrabajadorEntity> fichasPorId
    ) {
        List<Map<String, Object>> alertas = new ArrayList<>();
        String zona = request.zona();
        String nombreZona = resolverNombreZona(zona);
        OffsetDateTime ts = validado.ts();

        List<RestriccionEntity> restriccionesActivas = restriccionRepository.findByActivaTrueAndZona(zona);
        LocalTime horaEvento = ts.toLocalTime();

        // 1. Reglas por persona
        for (EventoObservacionRequest.PersonaObservadaDto p : personas) {
            if (Boolean.FALSE.equals(p.consentimiento())) {
                TrabajadorEntity ficha = p.trabajador() == null ? null : fichasPorId.get(p.trabajador());
                if (ficha == null) {
                    String mensaje = (p.trabajador() == null || p.trabajador().isBlank())
                            ? "Persona sin QR en " + nombreZona
                            : "Persona con QR no registrado (" + p.trabajador() + ") en " + nombreZona;
                    alertaDispatchService.emitirAlertaSiCorresponde(
                            alertas,
                            "PERSONA_NO_IDENTIFICADA",
                            zona,
                            "alta",
                            p.track(),
                            p.trabajador(),
                            p.rol(),
                            mensaje,
                            List.of("supervisor", "portador"),
                            ts
                    );
                } else {
                    LocalDate hoy = LocalDate.now(ContratoConstantes.ZONA_CHILE);
                    boolean vigenteEfectivo = ContratoConstantes.consentimientoEfectivoVigente(
                            ficha.isConsentimiento(),
                            ficha.getValidoHasta(),
                            hoy
                    );
                    String mensaje;
                    if (vigenteEfectivo) {
                        mensaje = "Trabajador " + ficha.getId()
                                + " con QR registrado pero consentimiento no confirmado por cámara en " + nombreZona;
                    } else if (ficha.isConsentimiento()) {
                        mensaje = "Trabajador " + ficha.getId()
                                + " con consentimiento expirado en " + nombreZona;
                    } else if (ficha.getRevocadoEn() != null) {
                        mensaje = "Trabajador " + ficha.getId()
                                + " con consentimiento revocado en " + nombreZona;
                    } else {
                        mensaje = "Trabajador " + ficha.getId()
                                + " con QR pero sin consentimiento vigente en " + nombreZona;
                    }
                    alertaDispatchService.emitirAlertaSiCorresponde(
                            alertas,
                            "SIN_CONSENTIMIENTO",
                            zona,
                            "media",
                            p.track(),
                            p.trabajador(),
                            p.rol(),
                            mensaje,
                            List.of("supervisor", "portador"),
                            ts
                    );
                }
            }

            if (p.epp() != null) {
                List<String> faltantes = eppPorRolService.evaluarFaltantes(p.rol(), p.epp());
                if (!faltantes.isEmpty()) {
                    String severidad = faltantes.contains("casco") ? "alta" : "media";
                    String sujeto = (p.rol() != null && !p.rol().isBlank())
                            ? capitalizar(p.rol().replace('_', ' '))
                            : "Persona";
                    String mensaje = sujeto + " sin " + formatearListaEspanol(faltantes) + " en " + nombreZona;
                    alertaDispatchService.emitirAlertaEppFaltante(
                            alertas,
                            zona,
                            severidad,
                            p.track(),
                            p.trabajador(),
                            p.rol(),
                            faltantes,
                            mensaje,
                            List.of("supervisor", "prevencionista", "portador"),
                            ts
                    );
                }
            } else {
                if (Boolean.FALSE.equals(p.casco())) {
                    alertaDispatchService.emitirAlertaSiCorresponde(
                            alertas,
                            "SIN_CASCO",
                            zona,
                            "alta",
                            p.track(),
                            p.trabajador(),
                            p.rol(),
                            "Persona sin casco en " + nombreZona,
                            List.of("supervisor", "portador"),
                            ts
                    );
                }

                if (Boolean.FALSE.equals(p.chaleco())) {
                    alertaDispatchService.emitirAlertaSiCorresponde(
                            alertas,
                            "SIN_CHALECO",
                            zona,
                            "media",
                            p.track(),
                            p.trabajador(),
                            p.rol(),
                            "Persona sin chaleco reflectante en " + nombreZona,
                            List.of("supervisor", "portador"),
                            ts
                    );
                }
            }

            if (p.cercaDe() != null && !p.cercaDe().isEmpty()) {
                String peligrosTexto = String.join(", ", p.cercaDe());
                alertaDispatchService.emitirAlertaSiCorresponde(
                        alertas,
                        "CERCA_DE_PELIGRO",
                        zona,
                        "alta",
                        p.track(),
                        p.trabajador(),
                        p.rol(),
                        "Persona cerca de peligro (" + peligrosTexto + ") en " + nombreZona,
                        List.of("supervisor", "portador"),
                        ts
                );
            }

            // 2. Restricciones de zona activas
            for (RestriccionEntity r : restriccionesActivas) {
                if (!cubreHorario(r, horaEvento)) {
                    continue;
                }
                List<String> rolesPermitidos = parseStringList(r.getRolesPermitidosJson());
                String rolPersona = p.rol();
                boolean permitido = rolPersona != null && !rolPersona.isBlank() && rolesPermitidos.contains(rolPersona);
                if (!permitido) {
                    String etiquetaRol = (rolPersona != null && !rolPersona.isBlank())
                            ? capitalizar(rolPersona)
                            : "Persona sin rol autorizado";
                    String motivo = (r.getMotivo() != null && !r.getMotivo().isBlank())
                            ? r.getMotivo()
                            : "restriccion vigente " + r.getId();
                    String mensaje = etiquetaRol + " en " + nombreZona + " con restriccion activa (" + motivo
                            + "): solo " + String.join(", ", rolesPermitidos);
                    alertaDispatchService.emitirAlertaSiCorresponde(
                            alertas,
                            "ZONA_RESTRINGIDA",
                            zona,
                            "alta",
                            p.track(),
                            p.trabajador(),
                            rolPersona,
                            mensaje,
                            List.of("supervisor", "portador"),
                            ts
                    );
                    break;
                }
            }
        }

        List<String> peligrosCodigos = request.peligros().stream()
                .map(EventoObservacionRequest.PeligroObservadoDto::codigo)
                .toList();
        evaluarAlertasZona(alertas, zona, request.personas().size(), peligrosCodigos, ts);

        return alertas;
    }

    private void evaluarAlertasZona(
            List<Map<String, Object>> alertas,
            String zona,
            int personasCount,
            List<String> peligrosCodigos,
            OffsetDateTime ts
    ) {
        String nombreZona = resolverNombreZona(zona);

        // 3. Capacidad de zona
        int capacidad = planActivoStore.getCapacidadZona(zona);
        if (personasCount > capacidad) {
            alertaDispatchService.emitirAlertaSiCorresponde(
                    alertas,
                    "ZONA_SOBRE_CAPACIDAD",
                    zona,
                    "alta",
                    null,
                    null,
                    null,
                    "Sobrecapacidad en " + nombreZona + ": " + personasCount
                            + " personas (maximo " + capacidad + ")",
                    List.of("supervisor", "prevencionista"),
                    ts
            );
        }

        // 4. Material desordenado
        boolean hayDesorden = peligrosCodigos != null && peligrosCodigos.stream()
                .anyMatch(cod -> "material_desordenado".equals(cod)
                        || "PELIGRO:DESORDEN".equals(cod));
        if (hayDesorden) {
            alertaDispatchService.emitirAlertaSiCorresponde(
                    alertas,
                    "MATERIAL_DESORDENADO",
                    zona,
                    "media",
                    null,
                    null,
                    null,
                    "Material desordenado detectado en " + nombreZona,
                    List.of("supervisor", "prevencionista"),
                    ts
            );
        }
    }

    private boolean esTrabajadorRegistrado(
            EventoObservacionRequest.PersonaObservadaDto persona,
            Map<String, TrabajadorEntity> fichasPorId
    ) {
        return persona.trabajador() != null && fichasPorId.containsKey(persona.trabajador());
    }

    private record PersonasResueltas(
            List<EventoObservacionRequest.PersonaObservadaDto> personas,
            Map<String, TrabajadorEntity> fichasPorId
    ) {
    }

    private PersonasResueltas resolverFichaYConsentimientoDesdeBD(
            List<EventoObservacionRequest.PersonaObservadaDto> personas
    ) {
        if (personas == null || personas.isEmpty()) {
            return new PersonasResueltas(List.of(), Map.of());
        }
        Set<String> ids = new LinkedHashSet<>();
        for (EventoObservacionRequest.PersonaObservadaDto p : personas) {
            String workerId = ContratoConstantes.normalizarTrabajadorId(p.trabajador());
            if (workerId != null) {
                ids.add(workerId);
            }
        }
        if (ids.isEmpty()) {
            return new PersonasResueltas(personas, Map.of());
        }
        Map<String, TrabajadorEntity> fichasPorId = new HashMap<>();
        for (TrabajadorEntity entity : trabajadorRepository.findAllById(ids)) {
            if (entity.getId() != null) {
                fichasPorId.put(entity.getId(), entity);
            }
        }

        LocalDate hoy = LocalDate.now(ContratoConstantes.ZONA_CHILE);
        List<EventoObservacionRequest.PersonaObservadaDto> resueltas = new ArrayList<>(personas.size());
        for (EventoObservacionRequest.PersonaObservadaDto p : personas) {
            String workerId = ContratoConstantes.normalizarTrabajadorId(p.trabajador());
            if (workerId == null) {
                resueltas.add(p);
                continue;
            }
            TrabajadorEntity ficha = fichasPorId.get(workerId);

            String rolEfectivo = p.rol();
            if (ficha != null && ficha.getRol() != null && !ficha.getRol().isBlank()) {
                rolEfectivo = ficha.getRol();
                if (p.rol() != null && !p.rol().isBlank() && !rolEfectivo.equals(p.rol())) {
                    log.debug(
                            "Rol de {} actualizado desde ficha del trabajador: '{}' -> '{}'",
                            workerId,
                            p.rol(),
                            rolEfectivo
                    );
                }
            }

            boolean consentimientoOriginal = Boolean.TRUE.equals(p.consentimiento());
            boolean vigenteEfectivo = ficha != null && ContratoConstantes.consentimientoEfectivoVigente(
                    ficha.isConsentimiento(),
                    ficha.getValidoHasta(),
                    hoy
            );
            boolean consentimientoEfectivo;
            if (!vigenteEfectivo) {
                consentimientoEfectivo = false;
                if (consentimientoOriginal) {
                    log.info(
                            "Consentimiento forzado a false (fail-closed) para trabajador '{}' (fichaEncontrada={}, consentimientoBD={}, validoHasta={})",
                            workerId,
                            ficha != null,
                            ficha != null && ficha.isConsentimiento(),
                            ficha != null ? ficha.getValidoHasta() : null
                    );
                }
            } else {
                consentimientoEfectivo = consentimientoOriginal;
            }

            boolean trabajadorCambio = !workerId.equals(p.trabajador());
            boolean rolCambio = !Objects.equals(rolEfectivo, p.rol());
            boolean consentimientoCambio = !Objects.equals(p.consentimiento(), consentimientoEfectivo);
            if (trabajadorCambio || rolCambio || consentimientoCambio) {
                resueltas.add(new EventoObservacionRequest.PersonaObservadaDto(
                        p.track(),
                        workerId,
                        rolEfectivo,
                        consentimientoEfectivo,
                        p.casco(),
                        p.colorCasco(),
                        p.chaleco(),
                        p.cercaDe(),
                        p.epp()
                ));
            } else {
                resueltas.add(p);
            }
        }
        return new PersonasResueltas(resueltas, fichasPorId);
    }

    private Map<String, Object> buildObservacionPayload(
            EventoObservacionRequest req,
            EventoValidado validado,
            List<EventoObservacionRequest.PersonaObservadaDto> personas
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("tipo", req.tipo());
        map.put("ts", ContratoConstantes.formatIso(validado.ts()));
        map.put("camara", req.camara());
        map.put("fuente", validado.fuenteNormalizada());
        map.put("zona", req.zona());
        map.put("fps", req.fps());
        map.put("personas", personas);
        map.put("peligros", req.peligros());
        if (req.ambiente() != null) {
            map.put("ambiente", req.ambiente());
        }
        return map;
    }

    private Map<String, Object> toObservacionResumen(ObservacionEntity e) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", e.getId());
        map.put("ts", ContratoConstantes.formatIso(e.getTs()));
        map.put("fecha", e.getFecha() != null ? e.getFecha().toString() : null);
        map.put("hora", e.getHora());
        map.put("camara", e.getCamara());
        map.put("fuente", e.getFuente());
        map.put("zona", e.getZona());
        map.put("fps", e.getFps());
        map.put("personas_count", e.getPersonasCount());
        map.put("no_identificadas", e.getNoIdentificadas());
        map.put("sin_casco", e.getSinCasco());
        map.put("sin_chaleco", e.getSinChaleco());
        map.put("cerca_de_peligro", e.getCercaDePeligro());
        map.put("temperatura_c", e.getTemperaturaC());
        map.put("humedad", e.getHumedad());
        return map;
    }

    private boolean cubreHorario(RestriccionEntity r, LocalTime horaEvento) {
        LocalTime desde = parseHora(r.getDesde());
        LocalTime hasta = parseHora(r.getHasta());
        if (desde == null || hasta == null) {
            return true;
        }
        if (!desde.isAfter(hasta)) {
            return !horaEvento.isBefore(desde) && !horaEvento.isAfter(hasta);
        }
        return !horaEvento.isBefore(desde) || !horaEvento.isAfter(hasta);
    }

    private LocalTime parseHora(String valor) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        try {
            return LocalTime.parse(valor.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private String resolverNombreZona(String zonaId) {
        Object zonasObj = planActivoStore.getPlan().get("zonas");
        if (zonasObj instanceof List<?> zonasList) {
            for (Object item : zonasList) {
                if (item instanceof Map<?, ?> zMap && zonaId.equals(zMap.get("id"))) {
                    Object nombre = zMap.get("nombre");
                    if (nombre instanceof String s && !s.isBlank()) {
                        return s;
                    }
                }
            }
        }
        if (zonaId != null && zonaId.startsWith("Z-") && zonaId.length() > 2) {
            return "Zona " + zonaId.substring(2);
        }
        return zonaId;
    }

    private String capitalizar(String texto) {
        if (texto == null || texto.isEmpty()) {
            return texto;
        }
        return Character.toUpperCase(texto.charAt(0)) + texto.substring(1);
    }

    private Map<String, Object> toObservacionAreaResumen(ObservacionAreaEntity e) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", e.getId());
        map.put("ts", ContratoConstantes.formatIso(e.getTs()));
        map.put("fecha", e.getFecha() != null ? e.getFecha().toString() : null);
        map.put("hora", e.getHora());
        map.put("camara", e.getCamara());
        map.put("fuente", e.getFuente());
        map.put("zona", e.getZona());
        map.put("fps", e.getFps());
        map.put("personas", e.getPersonasCount());
        map.put("maquinaria", parseMaquinaria(e.getMaquinariaJson()));
        map.put("peligros", parseStringList(e.getPeligrosJson()));
        map.put("altura_persona_px", e.getAlturaPersonaPx());
        map.put("detalle_suficiente", e.isDetalleSuficiente());
        return map;
    }

    private String formatearListaEspanol(List<String> items) {
        if (items == null || items.isEmpty()) {
            return "";
        }
        if (items.size() == 1) {
            return items.getFirst();
        }
        if (items.size() == 2) {
            return items.get(0) + " y " + items.get(1);
        }
        return String.join(", ", items.subList(0, items.size() - 1)) + " y " + items.getLast();
    }

    private Map<String, Integer> parseMaquinaria(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Integer> parsed = objectMapper.readValue(
                    json,
                    new TypeReference<Map<String, Integer>>() {}
            );
            return parsed != null ? parsed : Map.of();
        } catch (Exception e) {
            log.warn("No se pudo deserializar maquinariaJson '{}': {}", json, e.getMessage());
            return Map.of();
        }
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(json, new TypeReference<List<String>>() {});
            return parsed != null ? parsed : List.of();
        } catch (Exception e) {
            log.warn("No se pudo deserializar lista JSON '{}': {}", json, e.getMessage());
            return List.of();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.error("Error serializando objeto a JSON", e);
            return "{}";
        }
    }
}
