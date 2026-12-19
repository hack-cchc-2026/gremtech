package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ConflictoRecursoException;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.RecursoNoEncontradoException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.ws.ObraWebSocketHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class TrabajadorService {

    private static final Logger log = LoggerFactory.getLogger(TrabajadorService.class);

    public static final String ALCANCE_DEFAULT = "Demo Hack CChC 2026, sin grabación de video";
    public static final String VERSION_TEXTO_DEFAULT = "v1.0-hack-cchc-2026";

    private static final String ALCANCE_PLAN_DEFAULT = "seguridad_y_asistencia_obra";
    private static final String ACTOR_PLAN = "carga_plan";
    private static final String ACTOR_REVOCACION_DEFAULT = "prevencionista";
    private static final Pattern ID_NUMERICO_PATTERN = Pattern.compile("^W-(\\d+)$");
    private static final Set<String> ACCIONES_HISTORIAL_VALIDAS = Set.of("OTORGADO", "REVOCADO");
    private static final String CSV_HEADER =
            "id,trabajador_id,accion,firmado_por,alcance,fecha_consentimiento,version_texto,motivo,actor,ts";

    private final TrabajadorRepository trabajadorRepository;
    private final ConsentimientoHistorialRepository consentimientoHistorialRepository;
    private final ConsentimientoVisionSyncService visionSyncService;
    private final ObraWebSocketHandler obraWebSocketHandler;
    private final ObjectMapper objectMapper;
    private final TrabajadorProperties trabajadorProperties;

    public TrabajadorService(
            TrabajadorRepository trabajadorRepository,
            ConsentimientoHistorialRepository consentimientoHistorialRepository,
            ConsentimientoVisionSyncService visionSyncService,
            ObraWebSocketHandler obraWebSocketHandler,
            ObjectMapper objectMapper,
            TrabajadorProperties trabajadorProperties
    ) {
        this.trabajadorRepository = trabajadorRepository;
        this.consentimientoHistorialRepository = consentimientoHistorialRepository;
        this.visionSyncService = visionSyncService;
        this.obraWebSocketHandler = obraWebSocketHandler;
        this.objectMapper = objectMapper;
        this.trabajadorProperties = trabajadorProperties;
    }

    public List<TrabajadorResponse> listar(Boolean consentimiento, String rol, String cuadrilla, String q) {
        String rolFiltro = trimToNull(rol);
        String cuadrillaFiltro = trimToNull(cuadrilla);
        String qFiltro = trimToNull(q);
        String qLower = qFiltro == null ? null : qFiltro.toLowerCase(Locale.ROOT);
        LocalDate hoy = LocalDate.now(ContratoConstantes.ZONA_CHILE);

        List<TrabajadorResponse> resultado = new ArrayList<>();
        for (TrabajadorEntity t : trabajadorRepository.findAll(Sort.by(Sort.Direction.ASC, "id"))) {
            boolean consentimientoEfectivo = ContratoConstantes.consentimientoEfectivoVigente(
                    t.isConsentimiento(), t.getValidoHasta(), hoy
            );
            if (consentimiento != null && consentimientoEfectivo != consentimiento) {
                continue;
            }
            if (rolFiltro != null && (t.getRol() == null || !rolFiltro.equalsIgnoreCase(t.getRol()))) {
                continue;
            }
            if (cuadrillaFiltro != null
                    && (t.getCuadrilla() == null || !cuadrillaFiltro.equalsIgnoreCase(t.getCuadrilla()))) {
                continue;
            }
            List<String> aliasAlternativos = parseAliasAlternativos(t.getAliasAlternativosJson());
            if (qLower != null && !coincideBusqueda(t, aliasAlternativos, qLower)) {
                continue;
            }
            resultado.add(TrabajadorResponse.fromEntity(t, aliasAlternativos));
        }
        return resultado;
    }

    public TrabajadorResponse obtenerPorId(String rawId) {
        return toResponse(obtenerEntidadPorId(rawId));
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

        String alias = ContratoConstantes.normalizarEspacios(request.alias());
        String rol = trimToNull(request.rol());
        String cuadrilla = ContratoConstantes.normalizarEspacios(request.cuadrilla());
        boolean idManual = request.id() != null && !request.id().isBlank();
        String id = idManual ? ContratoConstantes.normalizarTrabajadorId(request.id()) : null;

        if (idManual && (id == null || !ContratoConstantes.TRABAJADOR_ID_PATTERN.matcher(id).matches())) {
            errores.add(new ValidationFieldError(
                    "id",
                    request.id(),
                    "Formato de id invalido. Use W-XXX (ej: W-001) compatible con QR TRAB:W-XXX"
            ));
        }

        validarAlias(alias, request.alias(), "alias", errores);
        List<String> aliasAlternativos = normalizarYValidarAliasAlternativos(
                request.aliasAlternativos(),
                alias,
                "alias_alternativos",
                errores
        );
        validarRol(rol, request.rol(), "rol", errores);

        if (!errores.isEmpty()) {
            throw new EventoValidacionException("Error de validacion en trabajador", errores);
        }

        if (idManual && trabajadorRepository.existsById(id)) {
            throw new ConflictoRecursoException(
                    "Ya existe un trabajador con id: " + id,
                    List.of(new ValidationFieldError("id", id, "Ya existe un trabajador con id: " + id))
            );
        }

        Map<String, String> aliasOcupados = recopilarAliasOcupados(null);
        String aliasLower = alias.toLowerCase(Locale.ROOT);
        if (aliasOcupados.containsKey(aliasLower)) {
            throw new ConflictoRecursoException(
                    "Ya existe un trabajador con alias: " + alias,
                    List.of(new ValidationFieldError("alias", alias, "Ya existe un trabajador con alias: " + alias))
            );
        }
        for (String alt : aliasAlternativos) {
            if (aliasOcupados.containsKey(alt.toLowerCase(Locale.ROOT))) {
                throw new ConflictoRecursoException(
                        "Ya existe un trabajador con el alias alternativo: " + alt,
                        List.of(new ValidationFieldError(
                                "alias_alternativos",
                                alt,
                                "Ya existe un trabajador con el alias: " + alt
                        ))
                );
            }
        }

        String idFinal = idManual ? id : generarSiguienteId();
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);

        TrabajadorEntity entity = new TrabajadorEntity();
        entity.setId(idFinal);
        entity.setAlias(alias);
        entity.setAliasAlternativosJson(serializeAliasAlternativos(aliasAlternativos));
        entity.setRol(rol);
        entity.setCuadrilla(cuadrilla);
        entity.setConsentimiento(false);
        entity.setCreadoEn(ahora);
        entity.setActualizadoEn(ahora);

        TrabajadorEntity saved = trabajadorRepository.save(entity);
        visionSyncService.registrarCambio("trabajador_creado", saved.getId());
        return TrabajadorResponse.fromEntity(saved, aliasAlternativos);
    }

    @Transactional
    public synchronized Map<String, Object> crearLote(CrearTrabajadoresLoteRequest request) {
        if (request == null || request.trabajadores() == null || request.trabajadores().isEmpty()) {
            throw new EventoValidacionException(
                    "Error de validacion en lote de trabajadores",
                    List.of(new ValidationFieldError(
                            "trabajadores",
                            null,
                            "Debe enviar una lista no vacia de trabajadores"
                    ))
            );
        }

        List<CrearTrabajadorRequest> items = request.trabajadores();
        int maxLote = trabajadorProperties.getMaxLoteCreacion();
        if (items.size() > maxLote) {
            throw new EventoValidacionException(
                    "Error de validacion en lote de trabajadores",
                    List.of(new ValidationFieldError(
                            "trabajadores",
                            items.size(),
                            "El lote supera el maximo permitido de " + maxLote + " trabajadores"
                    ))
            );
        }

        Set<String> idsExistentes = new HashSet<>();
        Map<String, String> aliasOcupadosDb = new HashMap<>();
        for (TrabajadorEntity existing : trabajadorRepository.findAll()) {
            if (existing.getId() != null) {
                idsExistentes.add(existing.getId().trim().toUpperCase(Locale.ROOT));
            }
            if (existing.getAlias() != null) {
                aliasOcupadosDb.put(existing.getAlias().trim().toLowerCase(Locale.ROOT), existing.getId());
            }
            for (String alt : parseAliasAlternativos(existing.getAliasAlternativosJson())) {
                aliasOcupadosDb.put(alt.toLowerCase(Locale.ROOT), existing.getId());
            }
        }

        Set<String> idsLote = new HashSet<>();
        Set<String> aliasesLote = new HashSet<>();
        List<ValidationFieldError> erroresValidacion = new ArrayList<>();
        List<ValidationFieldError> erroresConflicto = new ArrayList<>();
        List<TrabajadorLoteItemPreparado> preparados = new ArrayList<>(items.size());

        for (int i = 0; i < items.size(); i++) {
            CrearTrabajadorRequest item = items.get(i);
            String prefix = "trabajadores[" + i + "].";
            if (item == null) {
                erroresValidacion.add(new ValidationFieldError(
                        "trabajadores[" + i + "]",
                        null,
                        "El elemento del lote no puede ser nulo"
                ));
                continue;
            }

            boolean idManual = item.id() != null && !item.id().isBlank();
            String id = idManual ? ContratoConstantes.normalizarTrabajadorId(item.id()) : null;
            boolean idValido = true;
            if (idManual && (id == null || !ContratoConstantes.TRABAJADOR_ID_PATTERN.matcher(id).matches())) {
                idValido = false;
                erroresValidacion.add(new ValidationFieldError(
                        prefix + "id",
                        item.id(),
                        "Formato de id invalido. Use W-XXX (ej: W-001) compatible con QR TRAB:W-XXX"
                ));
            }

            String alias = ContratoConstantes.normalizarEspacios(item.alias());
            int erroresAntesAlias = erroresValidacion.size();
            validarAlias(alias, item.alias(), prefix + "alias", erroresValidacion);
            boolean aliasValido = erroresValidacion.size() == erroresAntesAlias;

            int erroresAntesAlts = erroresValidacion.size();
            List<String> aliasAlternativos = normalizarYValidarAliasAlternativos(
                    item.aliasAlternativos(),
                    alias,
                    prefix + "alias_alternativos",
                    erroresValidacion
            );
            boolean altsValidos = erroresValidacion.size() == erroresAntesAlts;

            String rol = trimToNull(item.rol());
            validarRol(rol, item.rol(), prefix + "rol", erroresValidacion);

            String cuadrilla = ContratoConstantes.normalizarEspacios(item.cuadrilla());

            if (idManual && idValido) {
                if (idsExistentes.contains(id) || idsLote.contains(id)) {
                    erroresConflicto.add(new ValidationFieldError(
                            prefix + "id",
                            id,
                            "Ya existe o se repite en el lote el id: " + id
                    ));
                } else {
                    idsLote.add(id);
                }
            }

            if (aliasValido) {
                String aliasLower = alias.toLowerCase(Locale.ROOT);
                if (aliasOcupadosDb.containsKey(aliasLower) || aliasesLote.contains(aliasLower)) {
                    erroresConflicto.add(new ValidationFieldError(
                            prefix + "alias",
                            alias,
                            "Ya existe o se repite en el lote el alias: " + alias
                    ));
                } else {
                    aliasesLote.add(aliasLower);
                }
            }

            if (altsValidos) {
                for (String alt : aliasAlternativos) {
                    String altLower = alt.toLowerCase(Locale.ROOT);
                    if (aliasOcupadosDb.containsKey(altLower) || aliasesLote.contains(altLower)) {
                        erroresConflicto.add(new ValidationFieldError(
                                prefix + "alias_alternativos",
                                alt,
                                "Ya existe o se repite en el lote el alias alternativo: " + alt
                        ));
                    } else {
                        aliasesLote.add(altLower);
                    }
                }
            }

            preparados.add(new TrabajadorLoteItemPreparado(idManual ? id : null, alias, aliasAlternativos, rol, cuadrilla));
        }

        if (!erroresValidacion.isEmpty()) {
            throw new EventoValidacionException("Error de validacion en lote de trabajadores", erroresValidacion);
        }
        if (!erroresConflicto.isEmpty()) {
            throw new ConflictoRecursoException("Conflictos detectados en lote de trabajadores", erroresConflicto);
        }

        Set<String> idsReservados = new HashSet<>(idsExistentes);
        idsReservados.addAll(idsLote);
        int siguienteNumero = Math.max(1, calcularMaxNumeroId(idsReservados) + 1);
        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);

        List<TrabajadorEntity> entidades = new ArrayList<>(preparados.size());
        Map<String, List<String>> aliasPorId = new LinkedHashMap<>();
        for (TrabajadorLoteItemPreparado item : preparados) {
            String idFinal = item.id();
            if (idFinal == null) {
                String candidato = String.format("W-%03d", siguienteNumero);
                while (idsReservados.contains(candidato)) {
                    siguienteNumero++;
                    candidato = String.format("W-%03d", siguienteNumero);
                }
                idFinal = candidato;
                idsReservados.add(idFinal);
                siguienteNumero++;
            }

            TrabajadorEntity entity = new TrabajadorEntity();
            entity.setId(idFinal);
            entity.setAlias(item.alias());
            entity.setAliasAlternativosJson(serializeAliasAlternativos(item.aliasAlternativos()));
            entity.setRol(item.rol());
            entity.setCuadrilla(item.cuadrilla());
            entity.setConsentimiento(false);
            entity.setCreadoEn(ahora);
            entity.setActualizadoEn(ahora);
            entidades.add(entity);
            aliasPorId.put(idFinal, item.aliasAlternativos());
        }

        List<TrabajadorEntity> guardados = trabajadorRepository.saveAll(entidades);
        visionSyncService.registrarCambio("trabajadores_lote", "batch:" + guardados.size());

        List<TrabajadorResponse> responses = guardados.stream()
                .map(t -> TrabajadorResponse.fromEntity(t, aliasPorId.getOrDefault(t.getId(), List.of())))
                .toList();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", responses.size());
        result.put("trabajadores", responses);
        return result;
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
            aliasNuevo = ContratoConstantes.normalizarEspacios(request.alias());
            validarAlias(aliasNuevo, request.alias(), "alias", errores);
        }

        String aliasPrincipalEfectivo = aliasNuevo != null ? aliasNuevo : entity.getAlias();
        List<String> aliasAlternativosNuevos = null;
        if (request.aliasAlternativos() != null) {
            aliasAlternativosNuevos = normalizarYValidarAliasAlternativos(
                    request.aliasAlternativos(),
                    aliasPrincipalEfectivo,
                    "alias_alternativos",
                    errores
            );
        }

        String rolNuevo = null;
        if (request.rol() != null) {
            rolNuevo = trimToNull(request.rol());
            validarRol(rolNuevo, request.rol(), "rol", errores);
        }

        if (!errores.isEmpty()) {
            throw new EventoValidacionException("Error de validacion en trabajador", errores);
        }

        if (aliasNuevo != null || aliasAlternativosNuevos != null) {
            Map<String, String> aliasOcupados = recopilarAliasOcupados(entity.getId());
            if (aliasNuevo != null && aliasOcupados.containsKey(aliasNuevo.toLowerCase(Locale.ROOT))) {
                throw new ConflictoRecursoException(
                        "Ya existe un trabajador con alias: " + aliasNuevo,
                        List.of(new ValidationFieldError(
                                "alias",
                                aliasNuevo,
                                "Ya existe un trabajador con alias: " + aliasNuevo
                        ))
                );
            }
            if (aliasAlternativosNuevos != null) {
                for (String alt : aliasAlternativosNuevos) {
                    if (aliasOcupados.containsKey(alt.toLowerCase(Locale.ROOT))) {
                        throw new ConflictoRecursoException(
                                "Ya existe un trabajador con el alias alternativo: " + alt,
                                List.of(new ValidationFieldError(
                                        "alias_alternativos",
                                        alt,
                                        "Ya existe un trabajador con el alias: " + alt
                                ))
                        );
                    }
                }
            }
        }

        String rolAnterior = entity.getRol();
        if (aliasNuevo != null) {
            entity.setAlias(aliasNuevo);
        }
        if (aliasAlternativosNuevos != null) {
            entity.setAliasAlternativosJson(serializeAliasAlternativos(aliasAlternativosNuevos));
        }
        if (rolNuevo != null) {
            entity.setRol(rolNuevo);
        }
        if (request.cuadrilla() != null) {
            entity.setCuadrilla(ContratoConstantes.normalizarEspacios(request.cuadrilla()));
        }

        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        entity.setActualizadoEn(ahora);
        TrabajadorEntity saved = trabajadorRepository.save(entity);

        boolean rolCambio = rolNuevo != null && !Objects.equals(rolAnterior, saved.getRol());
        boolean vigenteEfectivo = ContratoConstantes.consentimientoEfectivoVigente(
                saved.isConsentimiento(),
                saved.getValidoHasta(),
                LocalDate.now(ContratoConstantes.ZONA_CHILE)
        );
        if (rolCambio && vigenteEfectivo) {
            long version = visionSyncService.registrarCambio("rol_actualizado", saved.getId());
            emitirEventoConsentimiento("actualizado", saved, null, version, ahora);
        }

        List<String> altsRespuesta = aliasAlternativosNuevos != null
                ? aliasAlternativosNuevos
                : parseAliasAlternativos(saved.getAliasAlternativosJson());
        return TrabajadorResponse.fromEntity(saved, altsRespuesta);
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

        List<ValidationFieldError> errores = new ArrayList<>();
        String firmadoPor;
        if (request != null && trimToNull(request.firmadoPor()) != null) {
            firmadoPor = ContratoConstantes.normalizarEspacios(request.firmadoPor());
            if (ContratoConstantes.contieneRutChileno(firmadoPor)) {
                errores.add(new ValidationFieldError(
                        "firmado_por",
                        request.firmadoPor(),
                        "Por Ley 19.628 no se permite ingresar RUT personal en 'firmado_por'; use un alias o cargo"
                ));
            }
        } else {
            firmadoPor = trimToNull(entity.getAlias()) != null ? entity.getAlias().trim() : entity.getId();
        }

        String alcance = (request != null && trimToNull(request.alcance()) != null)
                ? request.alcance().trim()
                : ALCANCE_DEFAULT;
        String versionTexto = (request != null && trimToNull(request.versionTexto()) != null)
                ? request.versionTexto().trim()
                : VERSION_TEXTO_DEFAULT;

        LocalDate fecha = null;
        if (request != null && trimToNull(request.fecha()) != null) {
            try {
                fecha = LocalDate.parse(request.fecha().trim());
            } catch (DateTimeParseException ex) {
                errores.add(new ValidationFieldError("fecha", request.fecha(), "Debe tener formato YYYY-MM-DD"));
            }
        } else {
            fecha = LocalDate.now(ContratoConstantes.ZONA_CHILE);
        }

        LocalDate validoHasta = null;
        if (request != null && trimToNull(request.validoHasta()) != null) {
            try {
                validoHasta = LocalDate.parse(request.validoHasta().trim());
                if (fecha != null && validoHasta.isBefore(fecha)) {
                    errores.add(new ValidationFieldError(
                            "valido_hasta",
                            request.validoHasta(),
                            "Debe ser igual o posterior a la fecha de consentimiento"
                    ));
                }
            } catch (DateTimeParseException ex) {
                errores.add(new ValidationFieldError(
                        "valido_hasta",
                        request.validoHasta(),
                        "Debe tener formato YYYY-MM-DD"
                ));
            }
        }

        if (!errores.isEmpty()) {
            throw new EventoValidacionException("Error de validacion en consentimiento", errores);
        }

        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        entity.setConsentimiento(true);
        entity.setFirmadoPor(firmadoPor);
        entity.setAlcanceConsentimiento(alcance);
        entity.setFechaConsentimiento(fecha);
        entity.setValidoHasta(validoHasta);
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
        return toResponse(saved);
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
        return toResponse(saved);
    }

    public List<ConsentimientoHistorialResponse> obtenerHistorialConsentimiento(String rawId) {
        TrabajadorEntity entity = obtenerEntidadPorId(rawId);
        return consentimientoHistorialRepository.findByTrabajadorIdOrderByTsDescIdDesc(entity.getId()).stream()
                .map(ConsentimientoHistorialResponse::fromEntity)
                .toList();
    }

    public List<ConsentimientoHistorialResponse> obtenerHistorialGlobal(
            String trabajadorId,
            String accion,
            String desde,
            String hasta,
            int limit
    ) {
        List<ValidationFieldError> errores = new ArrayList<>();

        boolean filtrarTrabajador = trimToNull(trabajadorId) != null;
        String trabajadorFiltro = filtrarTrabajador ? ContratoConstantes.normalizarTrabajadorId(trabajadorId) : null;

        String accionFiltro = trimToNull(accion);
        if (accionFiltro != null) {
            accionFiltro = accionFiltro.toUpperCase(Locale.ROOT);
            if (!ACCIONES_HISTORIAL_VALIDAS.contains(accionFiltro)) {
                errores.add(new ValidationFieldError(
                        "accion",
                        accion,
                        "Accion invalida. Valores permitidos: OTORGADO, REVOCADO"
                ));
            }
        }

        LocalDate desdeFecha = null;
        if (trimToNull(desde) != null) {
            try {
                desdeFecha = LocalDate.parse(desde.trim());
            } catch (DateTimeParseException ex) {
                errores.add(new ValidationFieldError("desde", desde, "Debe tener formato YYYY-MM-DD"));
            }
        }

        LocalDate hastaFecha = null;
        if (trimToNull(hasta) != null) {
            try {
                hastaFecha = LocalDate.parse(hasta.trim());
            } catch (DateTimeParseException ex) {
                errores.add(new ValidationFieldError("hasta", hasta, "Debe tener formato YYYY-MM-DD"));
            }
        }

        if (desdeFecha != null && hastaFecha != null && desdeFecha.isAfter(hastaFecha)) {
            errores.add(new ValidationFieldError(
                    "desde",
                    desde,
                    "La fecha 'desde' debe ser menor o igual a 'hasta'"
            ));
        }

        if (!errores.isEmpty()) {
            throw new EventoValidacionException("Error de validacion en filtros de historial", errores);
        }

        int limite = Math.max(1, Math.min(limit, 500));
        String finalAccionFiltro = accionFiltro;
        LocalDate finalDesde = desdeFecha;
        LocalDate finalHasta = hastaFecha;

        return consentimientoHistorialRepository.findAllByOrderByTsDescIdDesc().stream()
                .filter(h -> !filtrarTrabajador
                        || (trabajadorFiltro != null && trabajadorFiltro.equals(h.getTrabajadorId())))
                .filter(h -> finalAccionFiltro == null
                        || (h.getAccion() != null && finalAccionFiltro.equalsIgnoreCase(h.getAccion())))
                .filter(h -> {
                    if (finalDesde == null && finalHasta == null) {
                        return true;
                    }
                    if (h.getTs() == null) {
                        return false;
                    }
                    LocalDate fechaTs = h.getTs().withOffsetSameInstant(ContratoConstantes.ZONA_CHILE).toLocalDate();
                    if (finalDesde != null && fechaTs.isBefore(finalDesde)) {
                        return false;
                    }
                    return finalHasta == null || !fechaTs.isAfter(finalHasta);
                })
                .limit(limite)
                .map(ConsentimientoHistorialResponse::fromEntity)
                .toList();
    }

    public String exportarHistorialCsv(
            String trabajadorId,
            String accion,
            String desde,
            String hasta,
            int limit
    ) {
        List<ConsentimientoHistorialResponse> filas = obtenerHistorialGlobal(trabajadorId, accion, desde, hasta, limit);
        StringBuilder sb = new StringBuilder(256 + filas.size() * 120);
        sb.append(CSV_HEADER).append('\n');
        for (ConsentimientoHistorialResponse fila : filas) {
            sb.append(csvCell(fila.id())).append(',')
                    .append(csvCell(fila.trabajadorId())).append(',')
                    .append(csvCell(fila.accion())).append(',')
                    .append(csvCell(fila.firmadoPor())).append(',')
                    .append(csvCell(fila.alcance())).append(',')
                    .append(csvCell(fila.fechaConsentimiento())).append(',')
                    .append(csvCell(fila.versionTexto())).append(',')
                    .append(csvCell(fila.motivo())).append(',')
                    .append(csvCell(fila.actor())).append(',')
                    .append(csvCell(fila.ts()))
                    .append('\n');
        }
        return sb.toString();
    }

    public List<String> obtenerCodigosVigentes() {
        return obtenerEntidadesVigentes().stream()
                .map(t -> ContratoConstantes.QR_PREFIJO_TRABAJADOR + t.getId())
                .toList();
    }

    public List<TrabajadorEntity> obtenerEntidadesVigentes() {
        LocalDate hoy = LocalDate.now(ContratoConstantes.ZONA_CHILE);
        return trabajadorRepository.findByConsentimientoTrueOrderByIdAsc().stream()
                .filter(t -> ContratoConstantes.consentimientoEfectivoVigente(
                        t.isConsentimiento(),
                        t.getValidoHasta(),
                        hoy
                ))
                .toList();
    }

    public long contarVigentesEfectivos() {
        LocalDate hoy = LocalDate.now(ContratoConstantes.ZONA_CHILE);
        long totalTrue = trabajadorRepository.countByConsentimientoTrue();
        long expirados = trabajadorRepository.countByConsentimientoTrueAndValidoHastaBefore(hoy);
        return Math.max(0L, totalTrue - expirados);
    }

    public long contarExpirados() {
        LocalDate hoy = LocalDate.now(ContratoConstantes.ZONA_CHILE);
        return trabajadorRepository.countByConsentimientoTrueAndValidoHastaBefore(hoy);
    }

    public List<String> parseAliasAlternativos(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> raw = objectMapper.readValue(json, new TypeReference<List<String>>() {});
            if (raw == null || raw.isEmpty()) {
                return List.of();
            }
            List<String> resultado = new ArrayList<>();
            Set<String> vistos = new LinkedHashSet<>();
            for (String item : raw) {
                String normalizado = ContratoConstantes.normalizarEspacios(item);
                if (normalizado == null) {
                    continue;
                }
                if (vistos.add(normalizado.toLowerCase(Locale.ROOT))) {
                    resultado.add(normalizado);
                }
            }
            return resultado;
        } catch (Exception ex) {
            log.warn("No se pudo deserializar alias_alternativos_json: {}", ex.getMessage());
            return List.of();
        }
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
        LocalDate hoy = LocalDate.now(ContratoConstantes.ZONA_CHILE);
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
            boolean consentimientoEfectivoPrevio = !esNuevo && ContratoConstantes.consentimientoEfectivoVigente(
                    entity.isConsentimiento(),
                    entity.getValidoHasta(),
                    hoy
            );
            String rolPrevio = entity.getRol();
            boolean explicitamenteRevocado = !esNuevo && entity.getRevocadoEn() != null && !entity.isConsentimiento();
            boolean tieneFirmaActiva = !esNuevo
                    && entity.isConsentimiento()
                    && entity.getFirmadoPor() != null
                    && !ACTOR_PLAN.equals(entity.getFirmadoPor());

            entity.setId(id);
            entity.setAlias(ContratoConstantes.normalizarEspacios(asString(map.get("alias"))));
            entity.setRol(trimToNull(asString(map.get("rol"))));
            entity.setCuadrilla(ContratoConstantes.normalizarEspacios(asString(map.get("cuadrilla"))));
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
            boolean consentimientoEfectivoNuevo = ContratoConstantes.consentimientoEfectivoVigente(
                    saved.isConsentimiento(),
                    saved.getValidoHasta(),
                    hoy
            );
            boolean pasoAOtorgado = (esNuevo && consentimientoEfectivoNuevo)
                    || (!esNuevo && !consentimientoEfectivoPrevio && consentimientoEfectivoNuevo);
            boolean cambioConsentimientoEfectivo = !esNuevo
                    && consentimientoEfectivoPrevio != consentimientoEfectivoNuevo;
            boolean cambioRolEnVigente = !esNuevo
                    && consentimientoEfectivoNuevo
                    && !Objects.equals(rolPrevio, saved.getRol());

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
                long version = visionSyncService.registrarCambio(ACTOR_PLAN, saved.getId());
                emitirEventoConsentimiento("otorgado", saved, null, version, ahora);
            } else if (cambioConsentimientoEfectivo) {
                long version = visionSyncService.registrarCambio(ACTOR_PLAN, saved.getId());
                String accionWs = consentimientoEfectivoNuevo ? "otorgado" : "revocado";
                emitirEventoConsentimiento(accionWs, saved, saved.getMotivoRevocacion(), version, ahora);
            } else if (cambioRolEnVigente) {
                long version = visionSyncService.registrarCambio("rol_actualizado", saved.getId());
                emitirEventoConsentimiento("actualizado", saved, null, version, ahora);
            } else if (esNuevo) {
                visionSyncService.registrarCambio(ACTOR_PLAN, saved.getId());
            }
        }
    }

    private TrabajadorResponse toResponse(TrabajadorEntity entity) {
        return TrabajadorResponse.fromEntity(entity, parseAliasAlternativos(entity.getAliasAlternativosJson()));
    }

    private void validarAlias(
            String alias,
            String valorOriginal,
            String fieldName,
            List<ValidationFieldError> errores
    ) {
        if (alias == null) {
            errores.add(new ValidationFieldError(fieldName, valorOriginal, "El campo 'alias' es obligatorio"));
            return;
        }
        if (alias.length() < 2 || alias.length() > 80) {
            errores.add(new ValidationFieldError(
                    fieldName,
                    valorOriginal,
                    "El campo 'alias' debe tener entre 2 y 80 caracteres"
            ));
            return;
        }
        if (ContratoConstantes.contieneRutChileno(alias)) {
            errores.add(new ValidationFieldError(
                    fieldName,
                    valorOriginal,
                    "Por Ley 19.628 no se permite ingresar RUT personal como alias (exacto o embebido); use un alias no identificatorio"
            ));
        }
    }

    private List<String> normalizarYValidarAliasAlternativos(
            List<String> rawList,
            String aliasPrincipal,
            String fieldName,
            List<ValidationFieldError> errores
    ) {
        if (rawList == null || rawList.isEmpty()) {
            return List.of();
        }

        String principalLower = aliasPrincipal == null ? null : aliasPrincipal.toLowerCase(Locale.ROOT);
        Set<String> vistos = new LinkedHashSet<>();
        List<String> resultado = new ArrayList<>();

        for (String raw : rawList) {
            String normalizado = ContratoConstantes.normalizarEspacios(raw);
            if (normalizado == null) {
                continue;
            }
            String lower = normalizado.toLowerCase(Locale.ROOT);
            if (principalLower != null && principalLower.equals(lower)) {
                continue;
            }
            if (normalizado.length() < 2 || normalizado.length() > 80) {
                errores.add(new ValidationFieldError(
                        fieldName,
                        raw,
                        "Cada alias alternativo debe tener entre 2 y 80 caracteres"
                ));
                continue;
            }
            if (ContratoConstantes.contieneRutChileno(normalizado)) {
                errores.add(new ValidationFieldError(
                        fieldName,
                        raw,
                        "Por Ley 19.628 no se permite ingresar RUT personal en alias alternativos (exacto o embebido)"
                ));
                continue;
            }
            if (vistos.add(lower)) {
                resultado.add(normalizado);
            }
        }

        int maxAlias = trabajadorProperties.getMaxAliasAlternativos();
        if (resultado.size() > maxAlias) {
            errores.add(new ValidationFieldError(
                    fieldName,
                    resultado.size(),
                    "Se permiten como maximo " + maxAlias + " alias alternativos"
            ));
        }
        return resultado;
    }

    private void validarRol(
            String rol,
            String valorOriginal,
            String fieldName,
            List<ValidationFieldError> errores
    ) {
        if (rol == null || !ContratoConstantes.ROLES_VALIDOS.contains(rol)) {
            errores.add(new ValidationFieldError(
                    fieldName,
                    valorOriginal,
                    "Rol invalido. Valores permitidos: " + ContratoConstantes.ROLES_VALIDOS
            ));
        }
    }

    private Map<String, String> recopilarAliasOcupados(String excluirTrabajadorId) {
        Map<String, String> ocupados = new HashMap<>();
        for (TrabajadorEntity entity : trabajadorRepository.findAll()) {
            if (entity.getId() != null && entity.getId().equalsIgnoreCase(excluirTrabajadorId)) {
                continue;
            }
            if (entity.getAlias() != null) {
                ocupados.put(entity.getAlias().trim().toLowerCase(Locale.ROOT), entity.getId());
            }
            for (String alt : parseAliasAlternativos(entity.getAliasAlternativosJson())) {
                ocupados.put(alt.toLowerCase(Locale.ROOT), entity.getId());
            }
        }
        return ocupados;
    }

    private String serializeAliasAlternativos(List<String> aliasAlternativos) {
        if (aliasAlternativos == null || aliasAlternativos.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(aliasAlternativos);
        } catch (Exception ex) {
            log.warn("No se pudo serializar alias_alternativos: {}", ex.getMessage());
            return null;
        }
    }

    private String generarSiguienteId() {
        Set<String> existentes = new HashSet<>();
        for (String id : trabajadorRepository.findAllIds()) {
            if (id != null) {
                existentes.add(id.trim().toUpperCase(Locale.ROOT));
            }
        }
        int siguiente = Math.max(1, calcularMaxNumeroId(existentes) + 1);
        String candidato = String.format("W-%03d", siguiente);
        while (existentes.contains(candidato) || trabajadorRepository.existsById(candidato)) {
            siguiente++;
            candidato = String.format("W-%03d", siguiente);
        }
        return candidato;
    }

    private int calcularMaxNumeroId(Iterable<String> ids) {
        int max = 0;
        for (String rawId : ids) {
            if (rawId == null) {
                continue;
            }
            Matcher matcher = ID_NUMERICO_PATTERN.matcher(rawId.trim().toUpperCase(Locale.ROOT));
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
        return max;
    }

    private boolean coincideBusqueda(TrabajadorEntity entity, List<String> aliasAlternativos, String qLower) {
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
        if (entity.getAlias() != null && entity.getAlias().toLowerCase(Locale.ROOT).contains(qLower)) {
            return true;
        }
        for (String alt : aliasAlternativos) {
            if (alt.toLowerCase(Locale.ROOT).contains(qLower)) {
                return true;
            }
        }
        return false;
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
        LocalDate hoy = LocalDate.now(ContratoConstantes.ZONA_CHILE);
        boolean consentimientoEfectivo = ContratoConstantes.consentimientoEfectivoVigente(
                trabajador.isConsentimiento(),
                trabajador.getValidoHasta(),
                hoy
        );
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tipo", "consentimiento");
        payload.put("accion", accion);
        payload.put("trabajador", trabajador.getId());
        payload.put("qr_codigo", ContratoConstantes.QR_PREFIJO_TRABAJADOR + trabajador.getId());
        payload.put("consentimiento", consentimientoEfectivo);
        payload.put(
                "estado_consentimiento",
                ContratoConstantes.estadoConsentimiento(
                        trabajador.isConsentimiento(),
                        trabajador.getRevocadoEn(),
                        trabajador.getValidoHasta(),
                        hoy
                )
        );
        payload.put("valido_hasta", trabajador.getValidoHasta() == null ? null : trabajador.getValidoHasta().toString());
        payload.put("rol", trabajador.getRol());
        payload.put("motivo", motivo);
        payload.put("version", version);
        payload.put("codigos_vigentes", obtenerCodigosVigentes());
        payload.put("ts", ContratoConstantes.formatIso(ahora));
        obraWebSocketHandler.broadcast(payload);
    }

    private String csvCell(Object value) {
        if (value == null) {
            return "";
        }
        String s = value.toString();
        if (!s.isEmpty()) {
            char first = s.charAt(0);
            String leadingTrimmed = s.stripLeading();
            char firstNonWs = leadingTrimmed.isEmpty() ? '\0' : leadingTrimmed.charAt(0);
            if (first == '\t' || first == '\r'
                    || first == '=' || first == '+' || first == '-' || first == '@'
                    || firstNonWs == '=' || firstNonWs == '+' || firstNonWs == '-' || firstNonWs == '@') {
                s = "'" + s;
            }
        }
        boolean necesitaComillas = s.indexOf(',') >= 0
                || s.indexOf('"') >= 0
                || s.indexOf('\n') >= 0
                || s.indexOf('\r') >= 0;
        if (necesitaComillas) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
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

    private record TrabajadorLoteItemPreparado(
            String id,
            String alias,
            List<String> aliasAlternativos,
            String rol,
            String cuadrilla
    ) {
    }
}
