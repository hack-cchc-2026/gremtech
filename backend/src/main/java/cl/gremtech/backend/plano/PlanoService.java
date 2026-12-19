package cl.gremtech.backend.plano;

import cl.gremtech.backend.common.ConflictoRecursoException;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.RecursoNoEncontradoException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.plan.PlanActivoStore;
import cl.gremtech.backend.plan.PlanPersistenceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Planos como entrada (contrato v1.4, sección 4c). Claude propone zonas a partir del plano; la oficina
 * técnica las revisa y, al confirmar, se crea una nueva versión del plan. Nada entra al plan sin confirmación.
 */
@Service
public class PlanoService {

    private static final Logger log = LoggerFactory.getLogger(PlanoService.class);

    static final int MAX_BYTES = 10 * 1024 * 1024;
    /** Criterio: tope de páginas para no gastar de más en un PDF largo (la API admite más). */
    static final int MAX_PAGINAS = 20;
    /** Criterio: tope de personas por zona al confirmar; el Excel solo exige >= 1. */
    static final int MAX_CAPACIDAD = 500;
    private static final Pattern PAGINA_PDF = Pattern.compile("/Type\\s*/Page(?![a-zA-Z])");

    private final LectorPlano lector;
    private final PlanoRepository repositorio;
    private final PlanActivoStore planActivo;
    private final PlanPersistenceService planPersistencia;
    private final ObjectMapper objectMapper;
    private final AtomicInteger secuencia = new AtomicInteger();

    public PlanoService(
            LectorPlano lector,
            PlanoRepository repositorio,
            PlanActivoStore planActivo,
            PlanPersistenceService planPersistencia,
            ObjectMapper objectMapper
    ) {
        this.lector = lector;
        this.repositorio = repositorio;
        this.planActivo = planActivo;
        this.planPersistencia = planPersistencia;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> leer(byte[] bytes, String nombreArchivo) {
        if (bytes == null || bytes.length == 0) {
            throw error("archivo", null, "Falta el archivo del plano");
        }
        if (bytes.length > MAX_BYTES) {
            throw error("archivo", bytes.length, "El plano supera los 10 MB");
        }
        LectorPlano.Tipo tipo = detectarTipo(bytes);
        if (tipo == null) {
            throw error("archivo", nombreArchivo, "El plano debe ser PDF, PNG o JPG");
        }
        Integer paginas = tipo == LectorPlano.Tipo.PDF ? contarPaginasPdf(bytes) : Integer.valueOf(1);
        if (paginas != null && paginas > MAX_PAGINAS) {
            throw error("archivo", paginas, "El PDF tiene " + paginas + " páginas; el máximo es " + MAX_PAGINAS);
        }
        if (!lector.disponible()) {
            throw new LectorPlano.LecturaPlanoException(503, "LECTOR_PLANO_NO_DISPONIBLE",
                    "La lectura de planos necesita Claude y el backend no tiene ANTHROPIC_API_KEY", null);
        }
        String archivo = ValidadorPlano.limpiar(nombreArchivo, 120);
        if (archivo.isEmpty()) {
            archivo = "plano";
        }

        LectorPlano.Lectura lectura = lector.leer(new LectorPlano.Archivo(bytes, tipo, archivo));
        ValidadorPlano.Resultado validado = ValidadorPlano.validar(lectura);
        List<String> advertencias = new ArrayList<>(validado.advertencias());
        if (paginas == null) {
            advertencias.add("No se pudo contar las páginas del PDF");
        }

        PlanoEntity e = new PlanoEntity();
        e.setId(siguienteId());
        e.setEstado("borrador");
        e.setArchivo(archivo);
        e.setMediaType(tipo.mediaType());
        e.setPaginas(paginas);
        e.setChecksumSha256(sha256(bytes));
        e.setZonasJson(json(validado.zonas()));
        e.setAdvertenciasJson(json(advertencias));
        e.setModelo(lectura.modelo());
        e.setCostoUsd(lectura.costoUsd());
        e.setCreadoEn(OffsetDateTime.now(ContratoConstantes.ZONA_CHILE));
        repositorio.save(e);
        log.info("Plano {} leído: {} zonas propuestas, modelo {}, costo USD {}",
                e.getId(), validado.zonas().size(), e.getModelo(), e.getCostoUsd());
        return respuesta(e);
    }

    public Map<String, Object> obtener(String id) {
        return respuesta(buscar(id));
    }

    public List<Map<String, Object>> listar() {
        return repositorio.findAllByOrderByCreadoEnDesc().stream().map(this::respuesta).toList();
    }

    /**
     * Confirma las zonas revisadas. Se fusionan con el plan activo: una zona con el mismo id se reemplaza,
     * una nueva se agrega y las que ya estaban y no vienen se mantienen (pueden tener tareas asignadas).
     */
    @Transactional
    public Map<String, Object> confirmar(String id, PlanoConfirmarPeticion peticion) {
        PlanoEntity e = buscar(id);
        if (!"borrador".equals(e.getEstado())) {
            throw new ConflictoRecursoException("El plano " + id + " ya fue confirmado");
        }
        List<Map<String, Object>> confirmadas = validarConfirmacion(peticion);
        String confirmadoPor = ValidadorPlano.limpiar(peticion.confirmadoPor(), 60);
        if (confirmadoPor.isEmpty()) {
            confirmadoPor = "oficina_tecnica";
        }

        Map<String, Object> plan = new LinkedHashMap<>(planActivo.getPlan());
        Map<String, Map<String, Object>> porId = new LinkedHashMap<>();
        if (plan.get("zonas") instanceof List<?> previas) {
            for (Object o : previas) {
                if (o instanceof Map<?, ?> z && z.get("id") instanceof String zid) {
                    porId.put(zid, new LinkedHashMap<>(castMap(z)));
                }
            }
        }
        Set<String> mantenidas = new LinkedHashSet<>(porId.keySet());
        int nuevas = 0;
        for (Map<String, Object> z : confirmadas) {
            String zid = (String) z.get("id");
            mantenidas.remove(zid);
            if (porId.put(zid, z) == null) {
                nuevas++;
            }
        }
        plan.put("zonas", new ArrayList<>(porId.values()));

        Map<String, Object> almacenamiento = planPersistencia.guardarPlanDerivado(
                plan, "plano", e.getArchivo(), confirmadoPor);

        e.setEstado("confirmado");
        e.setConfirmadoPor(confirmadoPor);
        e.setConfirmadoEn(OffsetDateTime.now(ContratoConstantes.ZONA_CHILE));
        e.setZonasConfirmadasJson(json(confirmadas));
        e.setPlanId(almacenamiento.get("plan_id") instanceof Number n ? n.longValue() : null);
        e.setPlanVersion(almacenamiento.get("version") instanceof Number n ? n.intValue() : null);
        repositorio.save(e);

        List<String> advertencias = new ArrayList<>();
        if (!mantenidas.isEmpty()) {
            advertencias.add("Se mantienen zonas del plan anterior que no venían en el plano: "
                    + String.join(", ", mantenidas));
        }
        Map<String, Object> resp = respuesta(e);
        resp.put("zonas_confirmadas", confirmadas.size());
        resp.put("zonas_nuevas", nuevas);
        resp.put("advertencias_confirmacion", advertencias);
        resp.put("almacenamiento", almacenamiento);
        resp.put("plan", plan);
        return resp;
    }

    private List<Map<String, Object>> validarConfirmacion(PlanoConfirmarPeticion p) {
        List<ValidationFieldError> errores = new ArrayList<>();
        if (p == null || p.zonas() == null || p.zonas().isEmpty()) {
            throw error("zonas", null, "Debe confirmar al menos una zona");
        }
        if (p.zonas().size() > ValidadorPlano.MAX_ZONAS) {
            throw error("zonas", p.zonas().size(), "Máximo " + ValidadorPlano.MAX_ZONAS + " zonas por plano");
        }
        if (ContratoConstantes.contieneRutChileno(p.confirmadoPor())) {
            errores.add(new ValidationFieldError("confirmado_por", null, "No use un RUT: use el rol (por ejemplo, oficina_tecnica)"));
        }
        List<Map<String, Object>> zonas = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        for (int i = 0; i < p.zonas().size(); i++) {
            PlanoConfirmarPeticion.Zona z = p.zonas().get(i);
            String campo = "zonas[" + i + "]";
            if (z == null) {
                errores.add(new ValidationFieldError(campo, null, "Zona vacía"));
                continue;
            }
            String zid = z.id() == null ? "" : z.id().trim();
            if (!ValidadorPlano.ID_ZONA.matcher(zid).matches()) {
                errores.add(new ValidationFieldError(campo + ".id", z.id(), "El id debe ser Z- y hasta 6 letras o números en mayúscula"));
            } else if (!ids.add(zid)) {
                errores.add(new ValidationFieldError(campo + ".id", zid, "Zona repetida"));
            }
            String nombre = ValidadorPlano.limpiar(z.nombre(), ValidadorPlano.MAX_NOMBRE);
            if (nombre.isEmpty()) {
                errores.add(new ValidationFieldError(campo + ".nombre", z.nombre(), "Falta el nombre"));
            } else if (ContratoConstantes.contieneRutChileno(nombre)) {
                errores.add(new ValidationFieldError(campo + ".nombre", null, "El nombre no puede llevar un RUT"));
            }
            if (z.exterior() == null) {
                errores.add(new ValidationFieldError(campo + ".exterior", null, "Indique si la zona es exterior"));
            }
            Integer cap = z.capacidadPersonas();
            if (cap == null || cap < 1 || cap > MAX_CAPACIDAD) {
                errores.add(new ValidationFieldError(campo + ".capacidad_personas", cap,
                        "La capacidad la define la oficina técnica: entero entre 1 y " + MAX_CAPACIDAD));
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", zid);
            m.put("nombre", nombre);
            m.put("exterior", z.exterior());
            m.put("capacidad_personas", cap);
            zonas.add(m);
        }
        if (!errores.isEmpty()) {
            throw new EventoValidacionException("La confirmación del plano tiene errores", errores);
        }
        return zonas;
    }

    private Map<String, Object> respuesta(PlanoEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("estado", e.getEstado());
        m.put("archivo", e.getArchivo());
        m.put("paginas", e.getPaginas());
        m.put("zonas_propuestas", leerLista(e.getZonasJson(), new TypeReference<List<Map<String, Object>>>() {}));
        m.put("advertencias", leerLista(e.getAdvertenciasJson(), new TypeReference<List<String>>() {}));
        m.put("modelo", e.getModelo());
        m.put("costo_usd", e.getCostoUsd());
        m.put("creado_en", e.getCreadoEn() != null ? e.getCreadoEn().toString() : null);
        if ("confirmado".equals(e.getEstado())) {
            m.put("confirmado_por", e.getConfirmadoPor());
            m.put("confirmado_en", e.getConfirmadoEn() != null ? e.getConfirmadoEn().toString() : null);
            m.put("plan_id", e.getPlanId());
            m.put("plan_version", e.getPlanVersion());
        }
        m.put("es_ejemplo", false);
        return m;
    }

    private PlanoEntity buscar(String id) {
        return repositorio.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Plano no encontrado: " + id));
    }

    static LectorPlano.Tipo detectarTipo(byte[] b) {
        if (b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-') {
            return LectorPlano.Tipo.PDF;
        }
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return LectorPlano.Tipo.PNG;
        }
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return LectorPlano.Tipo.JPEG;
        }
        return null;
    }

    /** Cuenta los objetos de página visibles en el PDF; null si no hay ninguno a la vista (streams comprimidos). */
    static Integer contarPaginasPdf(byte[] bytes) {
        Matcher m = PAGINA_PDF.matcher(new String(bytes, StandardCharsets.ISO_8859_1));
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n == 0 ? null : n;
    }

    private String siguienteId() {
        String id;
        do {
            id = String.format("PL-%04d", secuencia.incrementAndGet());
        } while (repositorio.existsById(id));
        return id;
    }

    private String json(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception ex) {
            throw new IllegalStateException("No se pudo serializar el plano", ex);
        }
    }

    private <T> List<T> leerLista(String json, TypeReference<List<T>> tipo) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<T> l = objectMapper.readValue(json, tipo);
            return l != null ? l : List.of();
        } catch (Exception ex) {
            log.warn("No se pudo leer JSON guardado del plano: {}", ex.getMessage());
            return List.of();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static EventoValidacionException error(String campo, Object valor, String mensaje) {
        return new EventoValidacionException(mensaje, List.of(new ValidationFieldError(campo, valor, mensaje)));
    }
}
