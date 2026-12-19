package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ConflictoRecursoException;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.RecursoNoEncontradoException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.ws.ObraWebSocketHandler;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class TrabajadorService {

    public static final String ALCANCE_DEFAULT = "Demo Hack CChC 2026, sin grabación de video";
    public static final String VERSION_TEXTO_DEFAULT = "v1.0-hack-cchc-2026";

    private static final String ALCANCE_PLAN_DEFAULT = "seguridad_y_asistencia_obra";
    private static final String ACTOR_PLAN = "carga_plan";
    private static final String ACTOR_REVOCACION_DEFAULT = "prevencionista";
    private static final Pattern ID_NUMERICO_PATTERN = Pattern.compile("^W-(\\d+)$");

    private final TrabajadorRepository trabajadorRepository;
    private final ConsentimientoHistorialRepository consentimientoHistorialRepository;
    private final ConsentimientoVisionSyncService visionSyncService;
    private final ObraWebSocketHandler obraWebSocketHandler;

    public TrabajadorService(
            TrabajadorRepository trabajadorRepository,
            ConsentimientoHistorialRepository consentimientoHistorialRepository,
            ConsentimientoVisionSyncService visionSyncService,
            ObraWebSocketHandler obraWebSocketHandler
    ) {
        this.trabajadorRepository = trabajadorRepository;
        this.consentimientoHistorialRepository = consentimientoHistorialRepository;
        this.visionSyncService = visionSyncService;
        this.obraWebSocketHandler = obraWebSocketHandler;
    }

    public List<TrabajadorResponse> listar(Boolean consentimiento, String rol, String cuadrilla, String q) {
        String rolFiltro = trimToNull(rol);
        String cuadrillaFiltro = trimToNull(cuadrilla);
        String qFiltro = trimToNull(q);
        String qLower = qFiltro == null ? null : qFiltro.toLowerCase(Locale.ROOT);

        return trabajadorRepository.findAll(Sort.by(Sort.Direction.ASC, "id")).stream()
                .filter(t -> consentimiento == null || t.isConsentimiento() == consentimiento)
                .filter(t -> rolFiltro == null || (t.getRol() != null && rolFiltro.equalsIgnoreCase(t.getRol())))
                .filter(t -> cuadrillaFiltro == null
                        || (t.getCuadrilla() != null && cuadrillaFiltro.equalsIgnoreCase(t.getCuadrilla())))
                .filter(t -> qLower == null || coincideBusqueda(t, qLower))
                .map(TrabajadorResponse::fromEntity)
                .toList();
    }

    public TrabajadorResponse obtenerPorId(String rawId) {
        return TrabajadorResponse.fromEntity(obtenerEntidadPorId(rawId));
    }

    public TrabajadorEntity obtenerEntidadPorId(String rawId) {
        String id = ContratoConstantes.normalizarTrabajadorId(rawId);
        if (id == null) {
            throw new RecursoNoEncontradoException("Trabajador no encontrado: " + rawId);
        }
        return trabajadorRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Trabajador no encontrado: " + id));
    }

    public synchronized Map<String, Object> previsualizarSiguienteId() {
        String siguienteId = generarSiguienteId();
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("id", siguienteId);
        resp.put("qr_codigo", ContratoConstantes.QR_PREFIJO_TRABAJADOR + siguienteId);
        resp.put("qr_url", "/api/trabajadores/" + siguienteId + "/qr");
        return resp;
    }

    @Transactional
    public synchronized TrabajadorResponse crear(CrearTrabajadorRequest request) {
        List<ValidationFieldError> errores = new ArrayList<>();
        if (request == null) {
            errores.add(new ValidationFieldError("body", null, "El cuerpo de la solicitud es obligatorio"));
            throw new EventoValidacionException("Error de validacion en trabajador", errores);
        }

        String alias = trimToNull(request.alias());
        String rol = trimToNull(request.rol());
        String cuadrilla = trimToNull(request.cuadrilla());
        boolean idManual = request.id() != null && !request.id().isBlank();
        String id = idManual ? ContratoConstantes.normalizarTrabajadorId(request.id()) : null;

        if (idManual && (id == null || !ContratoConstantes.TRABAJADOR_ID_PATTERN.matcher(id).matches())) {
            errores.add(new ValidationFieldError(
                    "id",
                    request.id(),
                    "Formato de id invalido. Use W-XXX (ej: W-001) compatible con QR TRAB:W-XXX"
            ));
        }

        validarAlias(alias, request.alias(), errores);
        validarRol(rol, request.rol(), errores);

        if (!errores.isEmpty()) {
            throw new EventoValidacionException("Error de validacion en trabajador", errores);
        }

        if (idManual && trabajadorRepository.existsById(id)) {
            throw new ConflictoRecursoException(
                    "Ya existe un trabajador con id: " + id,
                    List.of(new ValidationFieldError("id", id, "Ya existe un trabajador con id: " + id))
            );
        }
        if (trabajadorRepository.existsByAliasIgnoreCase(alias)) {
            throw new ConflictoRecursoException(
                    "Ya existe un trabajador con alias: " + alias,
                    List.of(new ValidationFieldError("alias", alias, "Ya existe un trabajador con alias: " + alias))
            );
        }

        String idFinal = idManual ? id : generarSiguienteId();
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);

        TrabajadorEntity entity = new TrabajadorEntity();
        entity.setId(idFinal);
        entity.setAlias(alias);
        entity.setRol(rol);
        entity.setCuadrilla(cuadrilla);
        entity.setConsentimiento(false);
        entity.setCreadoEn(ahora);
        entity.setActualizadoEn(ahora);

        TrabajadorEntity saved = trabajadorRepository.save(entity);
        visionSyncService.registrarCambio("trabajador_creado", saved.getId());
        return TrabajadorResponse.fromEntity(saved);
    }

    @Transactional
    public synchronized TrabajadorResponse actualizar(String rawId, ActualizarTrabajadorRequest request) {
        TrabajadorEntity entity = obtenerEntidadPorId(rawId);
        List<ValidationFieldError> errores = new ArrayList<>();
        if (request == null) {
            errores.add(new ValidationFieldError("body", null, "El cuerpo de la solicitud es obligatorio"));
            throw new EventoValidacionException("Error de validacion en trabajador", errores);
        }

        String aliasNuevo = null;
        if (request.alias() != null) {
            aliasNuevo = trimToNull(request.alias());
            validarAlias(aliasNuevo, request.alias(), errores);
        }

        String rolNuevo = null;
        if (request.rol() != null) {
            rolNuevo = trimToNull(request.rol());
            validarRol(rolNuevo, request.rol(), errores);
        }

        if (!errores.isEmpty()) {
            throw new EventoValidacionException("Error de validacion en trabajador", errores);
        }

        if (aliasNuevo != null && trabajadorRepository.existsByAliasIgnoreCaseAndIdNot(aliasNuevo, entity.getId())) {
            throw new ConflictoRecursoException(
                    "Ya existe un trabajador con alias: " + aliasNuevo,
                    List.of(new ValidationFieldError("alias", aliasNuevo, "Ya existe un trabajador con alias: " + aliasNuevo))
            );
        }

        if (aliasNuevo != null) {
            entity.setAlias(aliasNuevo);
        }
        if (rolNuevo != null) {
            entity.setRol(rolNuevo);
        }
        if (request.cuadrilla() != null) {
            entity.setCuadrilla(trimToNull(request.cuadrilla()));
        }

        entity.setActualizadoEn(OffsetDateTime.now(ContratoConstantes.ZONA_CHILE));
        TrabajadorEntity saved = trabajadorRepository.save(entity);
        return TrabajadorResponse.fromEntity(saved);
    }

    @Transactional
    public TrabajadorResponse registrarConsentimiento(String rawId, ConsentimientoRequest request) {
        TrabajadorEntity entity = obtenerEntidadPorId(rawId);

        if (request != null && Boolean.FALSE.equals(request.aceptado())) {
            throw new EventoValidacionException(
                    "Consentimiento no aceptado",
                    List.of(new ValidationFieldError(
                            "aceptado",
                            false,
                            "Debe aceptar el consentimiento para habilitar la identificacion"
                    ))
            );
        }

        String firmadoPor = (request != null && trimToNull(request.firmadoPor()) != null)
                ? request.firmadoPor().trim()
                : (trimToNull(entity.getAlias()) != null ? entity.getAlias().trim() : entity.getId());
        String alcance = (request != null && trimToNull(request.alcance()) != null)
                ? request.alcance().trim()
                : ALCANCE_DEFAULT;
        String versionTexto = (request != null && trimToNull(request.versionTexto()) != null)
                ? request.versionTexto().trim()
                : VERSION_TEXTO_DEFAULT;

        LocalDate fecha;
        if (request != null && trimToNull(request.fecha()) != null) {
            try {
                fecha = LocalDate.parse(request.fecha().trim());
            } catch (DateTimeParseException ex) {
                throw new EventoValidacionException(
                        "Fecha de consentimiento invalida",
                        List.of(new ValidationFieldError("fecha", request.fecha(), "Debe tener formato YYYY-MM-DD"))
                );
            }
        } else {
            fecha = LocalDate.now(ContratoConstantes.ZONA_CHILE);
        }

        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        entity.setConsentimiento(true);
        entity.setFirmadoPor(firmadoPor);
        entity.setAlcanceConsentimiento(alcance);
        entity.setFechaConsentimiento(fecha);
        entity.setVersionConsentimiento(versionTexto);
        entity.setRevocadoEn(null);
        entity.setMotivoRevocacion(null);
        if (entity.getCreadoEn() == null) {
            entity.setCreadoEn(ahora);
        }
        entity.setActualizadoEn(ahora);

        TrabajadorEntity saved = trabajadorRepository.save(entity);
        registrarHistorial(
                saved.getId(),
                "OTORGADO",
                firmadoPor,
                alcance,
                fecha,
                versionTexto,
                null,
                firmadoPor,
                ahora
        );

        long version = visionSyncService.registrarCambio("otorgado", saved.getId());
        emitirEventoConsentimiento("otorgado", saved, null, version, ahora);
        return TrabajadorResponse.fromEntity(saved);
    }

    @Transactional
    public TrabajadorResponse revocarConsentimiento(String rawId, RevocarConsentimientoRequest request) {
        TrabajadorEntity entity = obtenerEntidadPorId(rawId);

        String motivo = request == null ? null : trimToNull(request.motivo());
        String actor = (request != null && trimToNull(request.revocadoPor()) != null)
                ? request.revocadoPor().trim()
                : ACTOR_REVOCACION_DEFAULT;
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);

        entity.setConsentimiento(false);
        entity.setRevocadoEn(ahora);
        entity.setMotivoRevocacion(motivo);
        entity.setActualizadoEn(ahora);

        TrabajadorEntity saved = trabajadorRepository.save(entity);
        registrarHistorial(
                saved.getId(),
                "REVOCADO",
                saved.getFirmadoPor(),
                saved.getAlcanceConsentimiento(),
                saved.getFechaConsentimiento(),
                saved.getVersionConsentimiento(),
                motivo,
                actor,
                ahora
        );

        long version = visionSyncService.registrarCambio("revocado", saved.getId());
        emitirEventoConsentimiento("revocado", saved, motivo, version, ahora);
        return TrabajadorResponse.fromEntity(saved);
    }

    public List<ConsentimientoHistorialResponse> obtenerHistorialConsentimiento(String rawId) {
        TrabajadorEntity entity = obtenerEntidadPorId(rawId);
        return consentimientoHistorialRepository.findByTrabajadorIdOrderByTsDescIdDesc(entity.getId()).stream()
                .map(ConsentimientoHistorialResponse::fromEntity)
                .toList();
    }

    public List<String> obtenerCodigosVigentes() {
        return trabajadorRepository.findByConsentimientoTrueOrderByIdAsc().stream()
                .map(t -> ContratoConstantes.QR_PREFIJO_TRABAJADOR + t.getId())
                .toList();
    }

    public List<TrabajadorEntity> obtenerEntidadesVigentes() {
        return trabajadorRepository.findByConsentimientoTrueOrderByIdAsc();
    }

    @Transactional
    public synchronized void sincronizarDesdePlan(Map<String, Object> plan) {
        if (plan == null) {
            return;
        }
        Object trabajadoresObj = plan.get("trabajadores");
        if (!(trabajadoresObj instanceof List<?> lista)) {
            return;
        }

        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        for (Object item : lista) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            String id = ContratoConstantes.normalizarTrabajadorId(asString(map.get("id")));
            if (id == null) {
                continue;
            }

            Optional<TrabajadorEntity> existenteOpt = trabajadorRepository.findById(id);
            boolean esNuevo = existenteOpt.isEmpty();
            TrabajadorEntity entity = existenteOpt.orElseGet(TrabajadorEntity::new);
            boolean consentimientoPrevio = entity.isConsentimiento();
            boolean explicitamenteRevocado = !esNuevo && entity.getRevocadoEn() != null && !entity.isConsentimiento();
            boolean tieneFirmaActiva = !esNuevo
                    && entity.isConsentimiento()
                    && entity.getFirmadoPor() != null
                    && !ACTOR_PLAN.equals(entity.getFirmadoPor());

            entity.setId(id);
            entity.setAlias(asString(map.get("alias")));
            entity.setRol(asString(map.get("rol")));
            entity.setCuadrilla(asString(map.get("cuadrilla")));
            if (esNuevo || entity.getCreadoEn() == null) {
                entity.setCreadoEn(ahora);
            }
            entity.setActualizadoEn(ahora);

            if (!explicitamenteRevocado && !tieneFirmaActiva) {
                boolean consentimiento = map.get("consentimiento") instanceof Boolean b && b;
                entity.setConsentimiento(consentimiento);
                if (entity.getFirmadoPor() == null) {
                    entity.setFirmadoPor(ACTOR_PLAN);
                }
                if (entity.getAlcanceConsentimiento() == null) {
                    entity.setAlcanceConsentimiento(ALCANCE_PLAN_DEFAULT);
                }
                String fechaStr = asString(map.get("fecha_consentimiento"));
                if (fechaStr != null && !fechaStr.isBlank()) {
                    try {
                        entity.setFechaConsentimiento(LocalDate.parse(fechaStr.trim()));
                    } catch (DateTimeParseException ignored) {
                        // Fecha opcional en Excel
                    }
                }
            }

            TrabajadorEntity saved = trabajadorRepository.save(entity);
            boolean pasoAOtorgado = (esNuevo && saved.isConsentimiento())
                    || (!esNuevo && !consentimientoPrevio && saved.isConsentimiento());
            boolean cambioConsentimiento = !esNuevo && consentimientoPrevio != saved.isConsentimiento();

            if (pasoAOtorgado) {
                registrarHistorial(
                        saved.getId(),
                        "OTORGADO",
                        saved.getFirmadoPor(),
                        saved.getAlcanceConsentimiento(),
                        saved.getFechaConsentimiento(),
                        saved.getVersionConsentimiento(),
                        null,
                        ACTOR_PLAN,
                        ahora
                );
                visionSyncService.registrarCambio(ACTOR_PLAN, saved.getId());
            } else if (esNuevo || cambioConsentimiento) {
                visionSyncService.registrarCambio(ACTOR_PLAN, saved.getId());
            }
        }
    }

    private void validarAlias(String alias, String valorOriginal, List<ValidationFieldError> errores) {
        if (alias == null) {
            errores.add(new ValidationFieldError("alias", valorOriginal, "El campo 'alias' es obligatorio"));
            return;
        }
        if (alias.length() < 2 || alias.length() > 80) {
            errores.add(new ValidationFieldError(
                    "alias",
                    valorOriginal,
                    "El campo 'alias' debe tener entre 2 y 80 caracteres"
            ));
            return;
        }
        if (ContratoConstantes.RUT_CHILENO_PATTERN.matcher(alias).matches()) {
            errores.add(new ValidationFieldError(
                    "alias",
                    valorOriginal,
                    "Por Ley 19.628 no se permite ingresar RUT personal como alias; use un alias no identificatorio"
            ));
        }
    }

    private void validarRol(String rol, String valorOriginal, List<ValidationFieldError> errores) {
        if (rol == null || !ContratoConstantes.ROLES_VALIDOS.contains(rol)) {
            errores.add(new ValidationFieldError(
                    "rol",
                    valorOriginal,
                    "Rol invalido. Valores permitidos: " + ContratoConstantes.ROLES_VALIDOS
            ));
        }
    }

    private String generarSiguienteId() {
        int max = 0;
        for (TrabajadorEntity entity : trabajadorRepository.findAll()) {
            if (entity.getId() == null) {
                continue;
            }
            Matcher matcher = ID_NUMERICO_PATTERN.matcher(entity.getId().trim().toUpperCase(Locale.ROOT));
            if (matcher.matches()) {
                try {
                    int numero = Integer.parseInt(matcher.group(1));
                    if (numero > max) {
                        max = numero;
                    }
                } catch (NumberFormatException ignored) {
                    // Ignorar ids numericos fuera de rango int
                }
            }
        }
        int siguiente = Math.max(1, max + 1);
        String candidato = String.format("W-%03d", siguiente);
        while (trabajadorRepository.existsById(candidato)) {
            siguiente++;
            candidato = String.format("W-%03d", siguiente);
        }
        return candidato;
    }

    private boolean coincideBusqueda(TrabajadorEntity entity, String qLower) {
        String id = entity.getId();
        if (id != null) {
            String idLower = id.toLowerCase(Locale.ROOT);
            if (idLower.contains(qLower)) {
                return true;
            }
            String qrLower = (ContratoConstantes.QR_PREFIJO_TRABAJADOR + id).toLowerCase(Locale.ROOT);
            if (qrLower.contains(qLower)) {
                return true;
            }
        }
        return entity.getAlias() != null && entity.getAlias().toLowerCase(Locale.ROOT).contains(qLower);
    }

    private void registrarHistorial(
            String trabajadorId,
            String accion,
            String firmadoPor,
            String alcance,
            LocalDate fechaConsentimiento,
            String versionTexto,
            String motivo,
            String actor,
            OffsetDateTime ts
    ) {
        ConsentimientoHistorialEntity historial = new ConsentimientoHistorialEntity();
        historial.setTrabajadorId(trabajadorId);
        historial.setAccion(accion);
        historial.setFirmadoPor(firmadoPor);
        historial.setAlcance(alcance);
        historial.setFechaConsentimiento(fechaConsentimiento);
        historial.setVersionTexto(versionTexto);
        historial.setMotivo(motivo);
        historial.setActor(actor);
        historial.setTs(ts);
        consentimientoHistorialRepository.save(historial);
    }

    private void emitirEventoConsentimiento(
            String accion,
            TrabajadorEntity trabajador,
            String motivo,
            long version,
            OffsetDateTime ahora
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tipo", "consentimiento");
        payload.put("accion", accion);
        payload.put("trabajador", trabajador.getId());
        payload.put("qr_codigo", ContratoConstantes.QR_PREFIJO_TRABAJADOR + trabajador.getId());
        payload.put("consentimiento", trabajador.isConsentimiento());
        payload.put(
                "estado_consentimiento",
                ContratoConstantes.estadoConsentimiento(trabajador.isConsentimiento(), trabajador.getRevocadoEn())
        );
        payload.put("rol", trabajador.getRol());
        payload.put("motivo", motivo);
        payload.put("version", version);
        payload.put("codigos_vigentes", obtenerCodigosVigentes());
        payload.put("ts", ContratoConstantes.formatIso(ahora));
        obraWebSocketHandler.broadcast(payload);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String asString(Object value) {
        return value == null ? null : value.toString();
    }
}
