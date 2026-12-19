package cl.gremtech.backend.seguridad;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Service
public class AuditoriaHerramientaService {

    private static final Logger log = LoggerFactory.getLogger(AuditoriaHerramientaService.class);
    private static final int MAX_ENTRADA_RESUMIDA = 1000;
    private static final int MAX_DETALLE_RESULTADO = 500;

    private final AuditoriaHerramientaRepository repository;
    private final EmpresaRegistryService empresaRegistryService;
    private final ObjectMapper objectMapper;

    public AuditoriaHerramientaService(
            AuditoriaHerramientaRepository repository,
            EmpresaRegistryService empresaRegistryService,
            ObjectMapper objectMapper
    ) {
        this.repository = repository;
        this.empresaRegistryService = empresaRegistryService;
        this.objectMapper = objectMapper;
    }

    public <T> T ejecutarAuditado(
            String herramienta,
            Map<String, Object> entradaResumen,
            Double costoUsd,
            boolean sospechaInyeccion,
            Supplier<T> accion
    ) {
        String empresaId = empresaRegistryService.obtenerTenantActual().empresaId();
        long inicioNs = System.nanoTime();
        String resultado = "ok";
        String detalle = null;
        try {
            T valor = accion.get();
            detalle = resumirResultado(valor);
            return valor;
        } catch (EventoValidacionException ex) {
            resultado = "error_validacion";
            detalle = truncar(ex.getMessage(), MAX_DETALLE_RESULTADO);
            throw ex;
        } catch (RuntimeException ex) {
            resultado = "error";
            detalle = truncar(ex.getMessage(), MAX_DETALLE_RESULTADO);
            throw ex;
        } finally {
            long duracionMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicioNs));
            guardarSeguro(empresaId, herramienta, entradaResumen, resultado, detalle, costoUsd, duracionMs, sospechaInyeccion);
        }
    }

    public void registrar(
            String herramienta,
            Map<String, Object> entradaResumen,
            String resultado,
            String detalleResultado,
            Double costoUsd,
            long duracionMs,
            boolean sospechaInyeccion
    ) {
        String empresaId = empresaRegistryService.obtenerTenantActual().empresaId();
        guardarSeguro(empresaId, herramienta, entradaResumen, resultado, detalleResultado, costoUsd, duracionMs, sospechaInyeccion);
    }

    public List<Map<String, Object>> listarRecientes(int limit) {
        int limite = Math.max(1, Math.min(limit, 200));
        return repository.findAllByOrderByTsDescIdDesc().stream()
                .limit(limite)
                .map(this::toMap)
                .toList();
    }

    private void guardarSeguro(
            String empresaId,
            String herramienta,
            Map<String, Object> entradaResumen,
            String resultado,
            String detalle,
            Double costoUsd,
            long duracionMs,
            boolean sospechaInyeccion
    ) {
        try {
            AuditoriaHerramientaEntity entity = new AuditoriaHerramientaEntity();
            entity.setEmpresaId(empresaId);
            entity.setHerramienta(herramienta == null || herramienta.isBlank() ? "desconocida" : herramienta.trim());
            entity.setEntradaResumida(serializarEntrada(entradaResumen));
            entity.setResultado(resultado == null || resultado.isBlank() ? "ok" : resultado);
            entity.setDetalleResultado(truncar(detalle, MAX_DETALLE_RESULTADO));
            entity.setCostoUsd(costoUsd);
            entity.setDuracionMs(duracionMs);
            entity.setSospechaInyeccion(sospechaInyeccion);
            entity.setTs(OffsetDateTime.now(ContratoConstantes.ZONA_CHILE));
            repository.save(entity);
        } catch (Exception ex) {
            log.warn("No se pudo persistir auditoria de herramienta '{}' para empresa '{}': {}",
                    herramienta, empresaId, ex.getMessage());
        }
    }

    private String serializarEntrada(Map<String, Object> entradaResumen) {
        if (entradaResumen == null || entradaResumen.isEmpty()) {
            return "{}";
        }
        try {
            return truncar(objectMapper.writeValueAsString(entradaResumen), MAX_ENTRADA_RESUMIDA);
        } catch (Exception ex) {
            return truncar(String.valueOf(entradaResumen), MAX_ENTRADA_RESUMIDA);
        }
    }

    private String resumirResultado(Object valor) {
        if (valor == null) {
            return "null";
        }
        if (valor instanceof Map<?, ?> map) {
            Object id = map.get("id");
            if (id != null) {
                return truncar("id=" + id, MAX_DETALLE_RESULTADO);
            }
            return "keys=" + map.size();
        }
        return truncar(valor.getClass().getSimpleName(), MAX_DETALLE_RESULTADO);
    }

    private String truncar(String texto, int max) {
        if (texto == null) {
            return null;
        }
        if (texto.length() <= max) {
            return texto;
        }
        return texto.substring(0, max);
    }

    private Map<String, Object> toMap(AuditoriaHerramientaEntity e) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", e.getId());
        map.put("empresa_id", e.getEmpresaId());
        map.put("herramienta", e.getHerramienta());
        map.put("entrada_resumida", e.getEntradaResumida());
        map.put("resultado", e.getResultado());
        map.put("detalle_resultado", e.getDetalleResultado());
        map.put("costo_usd", e.getCostoUsd());
        map.put("duracion_ms", e.getDuracionMs());
        map.put("sospecha_inyeccion", e.isSospechaInyeccion());
        map.put("ts", ContratoConstantes.formatIso(e.getTs()));
        return map;
    }
}
