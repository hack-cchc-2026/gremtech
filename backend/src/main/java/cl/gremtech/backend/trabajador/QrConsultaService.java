package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.restriccion.RestriccionEntity;
import cl.gremtech.backend.restriccion.RestriccionRepository;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;

@Service
public class QrConsultaService {

    private static final int MAX_LOTE_CODIGOS = 100;

    private final TrabajadorRepository trabajadorRepository;
    private final PlanActivoStore planActivoStore;
    private final RestriccionRepository restriccionRepository;
    private final ObjectMapper objectMapper;
    private final ConsentimientoVisionSyncService visionSyncService;

    public QrConsultaService(
            TrabajadorRepository trabajadorRepository,
            PlanActivoStore planActivoStore,
            RestriccionRepository restriccionRepository,
            ObjectMapper objectMapper,
            ConsentimientoVisionSyncService visionSyncService
    ) {
        this.trabajadorRepository = trabajadorRepository;
        this.planActivoStore = planActivoStore;
        this.restriccionRepository = restriccionRepository;
        this.objectMapper = objectMapper;
        this.visionSyncService = visionSyncService;
    }

    public Map<String, Object> consultar(String rawCodigo) {
        return consultar(rawCodigo, null);
    }

    public Map<String, Object> consultar(String rawCodigo, String camara) {
        visionSyncService.registrarConsultaQr(camara);
        return consultarInterno(rawCodigo);
    }

    private Map<String, Object> consultarInterno(String rawCodigo) {
        String normalizado = rawCodigo == null ? "" : rawCodigo.trim().toUpperCase(Locale.ROOT);
        String ts = ContratoConstantes.nowIso();

        Matcher trabajadorQrMatcher = ContratoConstantes.QR_TRABAJADOR_PATTERN.matcher(normalizado);
        Matcher trabajadorIdMatcher = ContratoConstantes.TRABAJADOR_ID_PATTERN.matcher(normalizado);
        if (trabajadorQrMatcher.matches() || trabajadorIdMatcher.matches()) {
            String trabajadorId = trabajadorQrMatcher.matches() ? trabajadorQrMatcher.group(1) : normalizado;
            return consultarTrabajador(ts, rawCodigo, trabajadorId);
        }

        Matcher zonaMatcher = ContratoConstantes.QR_ZONA_PATTERN.matcher(normalizado);
        if (zonaMatcher.matches()) {
            return consultarZona(ts, rawCodigo, normalizado, zonaMatcher.group(1));
        }

        Matcher peligroMatcher = ContratoConstantes.QR_PELIGRO_PATTERN.matcher(normalizado);
        if (peligroMatcher.matches()) {
            return consultarPeligro(ts, rawCodigo, normalizado);
        }

        Map<String, Object> respuesta = new LinkedHashMap<>();
        respuesta.put("ts", ts);
        respuesta.put("codigo_consultado", rawCodigo);
        respuesta.put("codigo_normalizado", normalizado);
        respuesta.put("valido", false);
        respuesta.put("tipo", "desconocido");
        respuesta.put("encontrado", false);
        respuesta.put("censurar", true);
        respuesta.put("mensaje", "Formato de codigo QR no reconocido");
        return respuesta;
    }

    public Map<String, Object> consultarLote(List<String> codigos) {
        return consultarLote(codigos, null);
    }

    public Map<String, Object> consultarLote(List<String> codigos, String camara) {
        if (codigos == null) {
            throw new EventoValidacionException(
                    "Error de validacion en consulta de QR por lote",
                    List.of(new ValidationFieldError("codigos", null, "El campo 'codigos' es obligatorio"))
            );
        }
        if (codigos.size() > MAX_LOTE_CODIGOS) {
            throw new EventoValidacionException(
                    "Error de validacion en consulta de QR por lote",
                    List.of(new ValidationFieldError(
                            "codigos",
                            codigos.size(),
                            "Se permite un maximo de " + MAX_LOTE_CODIGOS + " codigos por consulta"
                    ))
            );
        }

        visionSyncService.registrarConsultaQr(camara);

        List<Map<String, Object>> resultados = new ArrayList<>(codigos.size());
        int validos = 0;
        int trabajadoresAutorizados = 0;
        int trabajadoresCensurados = 0;

        for (String codigo : codigos) {
            Map<String, Object> resultado = consultarInterno(codigo);
            resultados.add(resultado);
            if (Boolean.TRUE.equals(resultado.get("valido"))) {
                validos++;
            }
            if ("trabajador".equals(resultado.get("tipo"))) {
                if (Boolean.FALSE.equals(resultado.get("censurar"))) {
                    trabajadoresAutorizados++;
                } else {
                    trabajadoresCensurados++;
                }
            }
        }

        Map<String, Object> respuesta = new LinkedHashMap<>();
        respuesta.put("ts", ContratoConstantes.nowIso());
        respuesta.put("version_consentimientos", visionSyncService.getVersionActual());
        respuesta.put("total", resultados.size());
        respuesta.put("validos", validos);
        respuesta.put("trabajadores_autorizados", trabajadoresAutorizados);
        respuesta.put("trabajadores_censurados", trabajadoresCensurados);
        respuesta.put("resultados", resultados);
        return respuesta;
    }

    private Map<String, Object> consultarTrabajador(String ts, String rawCodigo, String trabajadorId) {
        String codigoNormalizado = ContratoConstantes.QR_PREFIJO_TRABAJADOR + trabajadorId;
        Optional<TrabajadorEntity> entityOpt = trabajadorRepository.findById(trabajadorId);

        boolean encontrado = entityOpt.isPresent();
        boolean consentimientoVigente = false;
        String estadoConsentimiento = "no_registrado";
        Map<String, Object> trabajadorMap = null;

        if (encontrado) {
            TrabajadorEntity entity = entityOpt.get();
            LocalDate hoy = LocalDate.now(ContratoConstantes.ZONA_CHILE);
            consentimientoVigente = ContratoConstantes.consentimientoEfectivoVigente(
                    entity.isConsentimiento(),
                    entity.getValidoHasta(),
                    hoy
            );
            estadoConsentimiento = ContratoConstantes.estadoConsentimiento(
                    entity.isConsentimiento(),
                    entity.getRevocadoEn(),
                    entity.getValidoHasta(),
                    hoy
            );
            trabajadorMap = new LinkedHashMap<>();
            trabajadorMap.put("id", entity.getId());
            trabajadorMap.put("alias", entity.getAlias());
            trabajadorMap.put("rol", entity.getRol());
            trabajadorMap.put("cuadrilla", entity.getCuadrilla());
            trabajadorMap.put(
                    "fecha_consentimiento",
                    entity.getFechaConsentimiento() == null ? null : entity.getFechaConsentimiento().toString()
            );
            trabajadorMap.put(
                    "valido_hasta",
                    entity.getValidoHasta() == null ? null : entity.getValidoHasta().toString()
            );
            trabajadorMap.put("version_consentimiento", entity.getVersionConsentimiento());
            trabajadorMap.put("alias_alternativos", parseStringList(entity.getAliasAlternativosJson()));
            trabajadorMap.put("revocado_en", ContratoConstantes.formatIso(entity.getRevocadoEn()));
            trabajadorMap.put("motivo_revocacion", entity.getMotivoRevocacion());
        }

        Map<String, Object> respuesta = new LinkedHashMap<>();
        respuesta.put("ts", ts);
        respuesta.put("version_consentimientos", visionSyncService.getVersionActual());
        respuesta.put("codigo_consultado", rawCodigo);
        respuesta.put("codigo_normalizado", codigoNormalizado);
        respuesta.put("valido", true);
        respuesta.put("tipo", "trabajador");
        respuesta.put("encontrado", encontrado);
        respuesta.put("consentimiento_vigente", consentimientoVigente);
        respuesta.put("estado_consentimiento", estadoConsentimiento);
        respuesta.put("censurar", !consentimientoVigente);
        respuesta.put("trabajador", trabajadorMap);
        return respuesta;
    }

    private Map<String, Object> consultarZona(String ts, String rawCodigo, String normalizado, String zonaId) {
        boolean encontrada = planActivoStore.getZonasValidas().contains(zonaId);
        Map<String, Object> zonaMap = null;

        if (encontrada) {
            Map<?, ?> meta = buscarZonaEnPlan(zonaId);
            List<Map<String, Object>> restricciones = restriccionRepository.findByActivaTrueAndZona(zonaId).stream()
                    .map(this::toRestriccionMap)
                    .toList();

            zonaMap = new LinkedHashMap<>();
            zonaMap.put("id", zonaId);
            zonaMap.put("nombre", meta == null ? null : meta.get("nombre"));
            zonaMap.put("exterior", meta == null ? null : meta.get("exterior"));
            zonaMap.put(
                    "capacidad_personas",
                    meta != null && meta.get("capacidad_personas") instanceof Number n
                            ? n.intValue()
                            : planActivoStore.getCapacidadZona(zonaId)
            );
            zonaMap.put("restricciones_activas", restricciones);
        }

        Map<String, Object> respuesta = new LinkedHashMap<>();
        respuesta.put("ts", ts);
        respuesta.put("version_consentimientos", visionSyncService.getVersionActual());
        respuesta.put("codigo_consultado", rawCodigo);
        respuesta.put("codigo_normalizado", normalizado);
        respuesta.put("valido", encontrada);
        respuesta.put("tipo", "zona");
        respuesta.put("encontrado", encontrada);
        respuesta.put("censurar", true);
        respuesta.put("zona", zonaMap);
        return respuesta;
    }

    private Map<String, Object> consultarPeligro(String ts, String rawCodigo, String normalizado) {
        boolean peligroValido = ContratoConstantes.PELIGROS_VALIDOS.contains(normalizado);
        Map<String, Object> peligroMap = null;

        if (peligroValido) {
            peligroMap = new LinkedHashMap<>();
            peligroMap.put("codigo", normalizado);
            peligroMap.put("conocido_en_contrato", true);
        }

        Map<String, Object> respuesta = new LinkedHashMap<>();
        respuesta.put("ts", ts);
        respuesta.put("version_consentimientos", visionSyncService.getVersionActual());
        respuesta.put("codigo_consultado", rawCodigo);
        respuesta.put("codigo_normalizado", normalizado);
        respuesta.put("valido", peligroValido);
        respuesta.put("tipo", "peligro");
        respuesta.put("encontrado", peligroValido);
        respuesta.put("censurar", true);
        respuesta.put("peligro", peligroMap);
        return respuesta;
    }

    private Map<?, ?> buscarZonaEnPlan(String zonaId) {
        Map<String, Object> plan = planActivoStore.getPlan();
        if (plan == null) {
            return null;
        }
        Object zonasObj = plan.get("zonas");
        if (!(zonasObj instanceof List<?> zonasList)) {
            return null;
        }
        for (Object item : zonasList) {
            if (item instanceof Map<?, ?> zonaMap && zonaId.equals(zonaMap.get("id"))) {
                return zonaMap;
            }
        }
        return null;
    }

    private Map<String, Object> toRestriccionMap(RestriccionEntity r) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", r.getId());
        map.put("desde", r.getDesde());
        map.put("hasta", r.getHasta());
        map.put("roles_permitidos", parseStringList(r.getRolesPermitidosJson()));
        map.put("motivo", r.getMotivo());
        map.put("origen", r.getOrigen());
        return map;
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }
}
