package cl.gremtech.backend.epp;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.evento.EventoObservacionRequest;
import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
import cl.gremtech.backend.multiempresa.TenantContext;
import cl.gremtech.backend.multiempresa.TenantInfo;
import cl.gremtech.backend.plan.PlanActivoStore;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

@Service
public class EppPorRolService {

    private static final Logger log = LoggerFactory.getLogger(EppPorRolService.class);

    static final String ROL_SIN_ROL = "sin_rol";

    private static final List<String> ORDEN_PRENDAS = List.of(
            "casco", "chaleco", "calzado", "guantes", "lentes"
    );

    private static final List<String> ORDEN_ROLES = List.of(
            "constructor",
            "soldador",
            "operador_maquinaria",
            "ingeniero",
            "prevencionista",
            "supervisor"
    );

    private static final String DEFAULT_AVISO =
            "Criterio del equipo: el DS 594 (art. 53) obliga a entregar EPP, pero no lo detalla por rol. Validar con el mentor.";
    private static final String DEFAULT_TIPO = "criterio";
    private static final List<String> DEFAULT_BASE = List.of("casco", "chaleco", "calzado");
    private static final List<String> DEFAULT_SOLDADOR = List.of("casco", "chaleco", "calzado", "guantes", "lentes");

    private final EppPorRolRepository repository;
    private final EmpresaRegistryService empresaRegistryService;
    private final ObjectMapper objectMapper;
    private final PlanActivoStore planActivoStore;

    private final Object seedLock = new Object();

    public EppPorRolService(
            EppPorRolRepository repository,
            EmpresaRegistryService empresaRegistryService,
            ObjectMapper objectMapper,
            PlanActivoStore planActivoStore
    ) {
        this.repository = repository;
        this.empresaRegistryService = empresaRegistryService;
        this.objectMapper = objectMapper;
        this.planActivoStore = planActivoStore;
    }

    @PostConstruct
    void inicializar() {
        for (TenantInfo tenant : empresaRegistryService.listarEmpresas()) {
            TenantContext.runWithTenant(tenant, this::sembrarSiVacio);
        }
    }

    public void sembrarSiVacio() {
        if (repository.count() > 0) {
            return;
        }
        synchronized (seedLock) {
            if (repository.count() > 0) {
                return;
            }
            EppSeed seed = cargarSeed();
            OffsetDateTime ahora = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
            List<EppPorRolEntity> entidades = new ArrayList<>();

            for (Map.Entry<String, List<String>> entry : seed.porRol().entrySet()) {
                entidades.add(crearEntidad(entry.getKey(), entry.getValue(), seed.tipo(), seed.aviso(), ahora));
            }
            entidades.add(crearEntidad(ROL_SIN_ROL, seed.sinRol(), seed.tipo(), seed.aviso(), ahora));

            repository.saveAll(entidades);
            log.info(
                    "Tabla epp_por_rol sembrada en empresa {} ({} registros)",
                    empresaRegistryService.obtenerTenantActual().empresaId(),
                    entidades.size()
            );
        }
    }

    public Map<String, Object> obtenerConfiguracion() {
        sembrarSiVacio();
        List<EppPorRolEntity> rows = repository.findAll();

        Map<String, List<String>> rolesEnBd = new LinkedHashMap<>();
        List<String> sinRol = DEFAULT_BASE;
        String aviso = DEFAULT_AVISO;
        String tipo = DEFAULT_TIPO;

        for (EppPorRolEntity entity : rows) {
            if (entity.getAviso() != null && !entity.getAviso().isBlank()) {
                aviso = entity.getAviso();
            }
            if (entity.getTipo() != null && !entity.getTipo().isBlank()) {
                tipo = entity.getTipo();
            }
            List<String> prendas = ordenarPrendas(parsePrendas(entity.getPrendasJson()));
            if (ROL_SIN_ROL.equals(entity.getRol())) {
                sinRol = prendas;
            } else if (entity.getRol() != null && !entity.getRol().isBlank()) {
                rolesEnBd.put(entity.getRol(), prendas);
            }
        }

        Map<String, List<String>> porRolOrdenado = new LinkedHashMap<>();
        for (String rol : ORDEN_ROLES) {
            if (rolesEnBd.containsKey(rol)) {
                porRolOrdenado.put(rol, rolesEnBd.get(rol));
            }
        }
        Set<String> extras = new TreeSet<>(rolesEnBd.keySet());
        extras.removeAll(porRolOrdenado.keySet());
        for (String extra : extras) {
            porRolOrdenado.put(extra, rolesEnBd.get(extra));
        }

        List<String> base = calcularBase(porRolOrdenado, sinRol);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("aviso", aviso);
        response.put("tipo", tipo);
        response.put("base", base);
        response.put("por_rol", porRolOrdenado);
        response.put("sin_rol", sinRol);
        return response;
    }

    public List<String> evaluarFaltantes(String rol, EventoObservacionRequest.EppPersonaDto epp) {
        if (epp == null) {
            return List.of();
        }
        sembrarSiVacio();

        String rolBuscado = (rol == null || rol.isBlank()) ? ROL_SIN_ROL : rol.trim();
        List<String> exigidas = repository.findById(rolBuscado)
                .or(() -> repository.findById(ROL_SIN_ROL))
                .map(entity -> parsePrendas(entity.getPrendasJson()))
                .orElse(DEFAULT_BASE);

        Set<String> exigidasOrdenadas = new LinkedHashSet<>(ordenarPrendas(exigidas));
        List<String> faltantes = new ArrayList<>();
        for (String prenda : exigidasOrdenadas) {
            if (estaFaltante(prenda, epp)) {
                faltantes.add(prenda);
            }
        }
        return List.copyOf(faltantes);
    }

    private boolean estaFaltante(String prenda, EventoObservacionRequest.EppPersonaDto epp) {
        return switch (prenda) {
            case "casco" -> Boolean.FALSE.equals(epp.casco());
            case "chaleco" -> Boolean.FALSE.equals(epp.chaleco());
            case "calzado" -> Boolean.FALSE.equals(epp.calzado());
            case "guantes" -> Boolean.FALSE.equals(epp.guantes());
            case "lentes" -> Boolean.FALSE.equals(epp.lentes());
            default -> false;
        };
    }

    private EppPorRolEntity crearEntidad(
            String rol,
            List<String> prendas,
            String tipo,
            String aviso,
            OffsetDateTime ahora
    ) {
        EppPorRolEntity entity = new EppPorRolEntity();
        entity.setRol(rol);
        entity.setPrendasJson(toJson(ordenarPrendas(prendas)));
        entity.setTipo(tipo);
        entity.setAviso(aviso);
        entity.setActualizadoEn(ahora);
        return entity;
    }

    private EppSeed cargarSeed() {
        EppSeed fallback = construirSeedFallback();
        Path archivo = planActivoStore.getEjemplosDir().resolve("epp_por_rol.json");
        if (!Files.exists(archivo)) {
            log.warn("No se encontro {} — usando configuracion EPP por defecto en codigo", archivo);
            return fallback;
        }
        try {
            Map<String, Object> raw = objectMapper.readValue(
                    archivo.toFile(),
                    new TypeReference<Map<String, Object>>() {}
            );
            if (raw == null || raw.isEmpty()) {
                return fallback;
            }
            String aviso = raw.get("aviso") instanceof String s && !s.isBlank() ? s : fallback.aviso();
            String tipo = raw.get("tipo") instanceof String s && !s.isBlank() ? s : fallback.tipo();
            List<String> base = extraerListaPrendas(raw.get("base"));
            if (base.isEmpty()) {
                base = fallback.base();
            }
            List<String> sinRol = extraerListaPrendas(raw.get("sin_rol"));
            if (sinRol.isEmpty()) {
                sinRol = base;
            }

            Map<String, List<String>> porRol = new LinkedHashMap<>();
            if (raw.get("por_rol") instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (entry.getKey() instanceof String rolKey && !rolKey.isBlank() && !ROL_SIN_ROL.equals(rolKey)) {
                        List<String> prendas = extraerListaPrendas(entry.getValue());
                        if (!prendas.isEmpty()) {
                            porRol.put(rolKey.trim(), prendas);
                        }
                    }
                }
            }
            if (porRol.isEmpty()) {
                porRol.putAll(fallback.porRol());
            }
            return new EppSeed(aviso, tipo, base, porRol, sinRol);
        } catch (Exception ex) {
            log.warn("Error leyendo {}: {} — usando configuracion EPP por defecto", archivo, ex.getMessage());
            return fallback;
        }
    }

    private EppSeed construirSeedFallback() {
        Map<String, List<String>> porRol = new LinkedHashMap<>();
        for (String rol : ORDEN_ROLES) {
            porRol.put(rol, "soldador".equals(rol) ? DEFAULT_SOLDADOR : DEFAULT_BASE);
        }
        return new EppSeed(DEFAULT_AVISO, DEFAULT_TIPO, DEFAULT_BASE, porRol, DEFAULT_BASE);
    }

    private List<String> extraerListaPrendas(Object obj) {
        if (!(obj instanceof List<?> list)) {
            return List.of();
        }
        List<String> resultado = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof String s) {
                String limpia = s.trim();
                if (ContratoConstantes.PRENDAS_EPP.contains(limpia)) {
                    resultado.add(limpia);
                }
            }
        }
        return ordenarPrendas(resultado);
    }

    private List<String> ordenarPrendas(List<String> prendas) {
        if (prendas == null || prendas.isEmpty()) {
            return List.of();
        }
        Set<String> conjunto = new LinkedHashSet<>();
        for (String p : prendas) {
            if (p != null && ContratoConstantes.PRENDAS_EPP.contains(p.trim())) {
                conjunto.add(p.trim());
            }
        }
        List<String> ordenadas = new ArrayList<>();
        for (String p : ORDEN_PRENDAS) {
            if (conjunto.contains(p)) {
                ordenadas.add(p);
            }
        }
        for (String p : conjunto) {
            if (!ordenadas.contains(p)) {
                ordenadas.add(p);
            }
        }
        return List.copyOf(ordenadas);
    }

    private List<String> calcularBase(Map<String, List<String>> porRol, List<String> sinRol) {
        if (porRol.isEmpty()) {
            return sinRol.isEmpty() ? DEFAULT_BASE : sinRol;
        }
        Set<String> interseccion = new LinkedHashSet<>(sinRol);
        for (List<String> prendas : porRol.values()) {
            if (interseccion.isEmpty()) {
                return DEFAULT_BASE;
            }
            interseccion.retainAll(prendas);
        }
        return interseccion.isEmpty() ? DEFAULT_BASE : ordenarPrendas(new ArrayList<>(interseccion));
    }

    private List<String> parsePrendas(String json) {
        if (json == null || json.isBlank()) {
            return DEFAULT_BASE;
        }
        try {
            List<String> parsed = objectMapper.readValue(json, new TypeReference<List<String>>() {});
            return (parsed == null || parsed.isEmpty()) ? DEFAULT_BASE : parsed;
        } catch (Exception ex) {
            log.warn("No se pudo deserializar prendas_json '{}': {}", json, ex.getMessage());
            return DEFAULT_BASE;
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            log.error("Error serializando prendas EPP a JSON", ex);
            return "[]";
        }
    }

    private record EppSeed(
            String aviso,
            String tipo,
            List<String> base,
            Map<String, List<String>> porRol,
            List<String> sinRol
    ) {
    }
}
