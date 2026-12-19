package cl.gremtech.backend.coordinacion;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.multiempresa.TenantInfo;
import cl.gremtech.backend.seguridad.SanitizadorTextoExterno;
import cl.gremtech.backend.ws.ObraWebSocketHandler;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class MensajeAgenteService {

    private static final Logger log = LoggerFactory.getLogger(MensajeAgenteService.class);
    private static final String PREFIJO_ID = "M-";
    private static final int MAX_LIMIT = 200;
    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LARGO_ZONA = 64;
    private static final int MAX_LARGO_REF = 64;
    private static final int MAX_LARGO_MODELO = 120;

    private final MensajeAgenteRepository repository;
    private final EmpresaRegistryService empresaRegistryService;
    private final ObraWebSocketHandler webSocketHandler;
    private final SanitizadorTextoExterno sanitizadorTextoExterno;

    private final ConcurrentHashMap<String, AtomicLong> secuenciasPorEmpresa = new ConcurrentHashMap<>();

    public MensajeAgenteService(
            MensajeAgenteRepository repository,
            EmpresaRegistryService empresaRegistryService,
            ObraWebSocketHandler webSocketHandler,
            SanitizadorTextoExterno sanitizadorTextoExterno
    ) {
        this.repository = repository;
        this.empresaRegistryService = empresaRegistryService;
        this.webSocketHandler = webSocketHandler;
        this.sanitizadorTextoExterno = sanitizadorTextoExterno;
    }

    @PostConstruct
    public void inicializarSecuencias() {
        List<TenantInfo> empresas = empresaRegistryService.listarEmpresas();
        for (TenantInfo empresa : empresas) {
            try {
                TenantContext.runWithTenant(empresa, () ->
                        secuenciasPorEmpresa.put(empresa.empresaId(), new AtomicLong(calcularMaxNumero()))
                );
            } catch (Exception ex) {
                log.warn(
                        "No se pudo inicializar secuencia de mensajes de agente para empresa '{}': {}",
                        empresa.empresaId(),
                        ex.getMessage()
                );
            }
        }
    }

    public Map<String, Object> publicar(
            String de,
            String para,
            String accion,
            String zona,
            String texto,
            String instruccionId,
            String alertaId,
            String recomendacionId,
            String modelo,
            boolean esEjemplo
    ) {
        String deVal = validarCatalogo("de", de, ContratoConstantes.ACTORES_AGENTE);
        String paraVal = validarCatalogo("para", para, ContratoConstantes.ACTORES_AGENTE);
        String accionVal = validarCatalogo("accion", accion, ContratoConstantes.ACCIONES_AGENTE);

        if (texto == null || texto.isBlank()) {
            throw new EventoValidacionException(
                    "Texto de mensaje de agente obligatorio",
                    List.of(new ValidationFieldError("texto", texto, "El campo 'texto' es obligatorio"))
            );
        }
        sanitizadorTextoExterno.validarLargoMaximo("texto", texto, sanitizadorTextoExterno.getMaxLargoTextoAgente());
        String textoVal = texto.trim();

        String zonaVal = normalizarOpcional("zona", zona, MAX_LARGO_ZONA);
        String instruccionVal = normalizarOpcional("refs.instruccion_id", instruccionId, MAX_LARGO_REF);
        String alertaVal = normalizarOpcional("refs.alerta_id", alertaId, MAX_LARGO_REF);
        String recomendacionVal = normalizarOpcional("refs.recomendacion_id", recomendacionId, MAX_LARGO_REF);
        String modeloVal = normalizarOpcional("modelo", modelo, MAX_LARGO_MODELO);
        String modeloEfectivo = modeloVal != null ? modeloVal : "plantilla";

        OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        String id = siguienteId();

        MensajeAgenteEntity entity = new MensajeAgenteEntity();
        entity.setId(id);
        entity.setTs(ahora);
        entity.setFecha(ahora.toLocalDate());
        entity.setDeActor(deVal);
        entity.setParaActor(paraVal);
        entity.setAccion(accionVal);
        entity.setZona(zonaVal);
        entity.setTexto(textoVal);
        entity.setInstruccionId(instruccionVal);
        entity.setAlertaId(alertaVal);
        entity.setRecomendacionId(recomendacionVal);
        entity.setModelo(modeloEfectivo);
        entity.setEsEjemplo(esEjemplo);

        MensajeAgenteEntity saved = repository.save(entity);
        Map<String, Object> payload = toMap(saved);
        webSocketHandler.broadcast(payload);
        return payload;
    }

    public List<Map<String, Object>> listarConversacion(String fechaStr, String zona, Integer limit) {
        LocalDate fecha = null;
        if (fechaStr != null && !fechaStr.isBlank()) {
            try {
                fecha = LocalDate.parse(fechaStr.trim());
            } catch (DateTimeParseException ex) {
                throw new EventoValidacionException(
                        "Fecha invalida",
                        List.of(new ValidationFieldError("fecha", fechaStr, "Debe tener formato YYYY-MM-DD"))
                );
            }
        }

        String zonaFiltro = (zona != null && !zona.isBlank()) ? zona.trim() : null;
        int limite = limit == null ? DEFAULT_LIMIT : Math.max(1, Math.min(limit, MAX_LIMIT));

        List<MensajeAgenteEntity> registros = fecha != null
                ? repository.findByFechaOrderByTsDescIdDesc(fecha)
                : repository.findAllByOrderByTsDescIdDesc();

        return registros.stream()
                .filter(m -> zonaFiltro == null || zonaFiltro.equals(m.getZona()))
                .limit(limite)
                .map(this::toMap)
                .toList();
    }

    private String siguienteId() {
        String empresaId = empresaRegistryService.obtenerTenantActual().empresaId();
        AtomicLong seq = secuenciasPorEmpresa.computeIfAbsent(empresaId, k -> new AtomicLong(calcularMaxNumero()));
        return String.format("%s%04d", PREFIJO_ID, seq.incrementAndGet());
    }

    private long calcularMaxNumero() {
        long max = 0L;
        for (MensajeAgenteEntity entity : repository.findAllByOrderByTsDescIdDesc()) {
            String id = entity.getId();
            if (id != null && id.startsWith(PREFIJO_ID)) {
                try {
                    long num = Long.parseLong(id.substring(PREFIJO_ID.length()));
                    if (num > max) {
                        max = num;
                    }
                } catch (NumberFormatException ignored) {
                    // Ignorar IDs no numericos
                }
            }
        }
        return max;
    }

    private String validarCatalogo(String campo, String raw, Set<String> permitidos) {
        if (raw == null || raw.isBlank()) {
            throw new EventoValidacionException(
                    "Valor invalido en '" + campo + "'",
                    List.of(new ValidationFieldError(campo, raw, "Valores permitidos: " + permitidos))
            );
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (!permitidos.contains(normalized)) {
            throw new EventoValidacionException(
                    "Valor invalido en '" + campo + "'",
                    List.of(new ValidationFieldError(campo, raw, "Valores permitidos: " + permitidos))
            );
        }
        return normalized;
    }

    private String normalizarOpcional(String campo, String raw, int maxLargo) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        sanitizadorTextoExterno.validarLargoMaximo(campo, raw, maxLargo);
        return raw.trim();
    }

    private Map<String, Object> toMap(MensajeAgenteEntity m) {
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("instruccion_id", m.getInstruccionId());
        refs.put("alerta_id", m.getAlertaId());
        refs.put("recomendacion_id", m.getRecomendacionId());

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("tipo", "agente");
        map.put("id", m.getId());
        map.put("ts", ContratoConstantes.formatIso(m.getTs()));
        map.put("de", m.getDeActor());
        map.put("para", m.getParaActor());
        map.put("accion", m.getAccion());
        map.put("zona", m.getZona());
        map.put("texto", m.getTexto());
        map.put("refs", refs);
        map.put("modelo", m.getModelo() != null ? m.getModelo() : "plantilla");
        map.put("es_ejemplo", m.isEsEjemplo());
        return map;
    }
}
