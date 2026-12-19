package cl.gremtech.backend.agente;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.evento.EventoObservacionRequest;
import cl.gremtech.backend.evento.EventoValidado;
import cl.gremtech.backend.recomendacion.RecomendacionService;
import cl.gremtech.backend.restriccion.InstruccionEntity;
import cl.gremtech.backend.restriccion.InstruccionRepository;
import cl.gremtech.backend.ws.ObraWebSocketHandler;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class AgenteAreaService {
    private final AgenteMensajeRepository mensajeRepository;
    private final InstruccionRepository instruccionRepository;
    private final RecomendacionService recomendacionService;
    private final ObraWebSocketHandler webSocketHandler;
    private final ObjectMapper objectMapper;
    private final AtomicLong mensajeSecuencia = new AtomicLong(0);
    private final ConcurrentHashMap<String, OffsetDateTime> ultimaInspeccion = new ConcurrentHashMap<>();

    public AgenteAreaService(
            AgenteMensajeRepository mensajeRepository,
            InstruccionRepository instruccionRepository,
            RecomendacionService recomendacionService,
            ObraWebSocketHandler webSocketHandler,
            ObjectMapper objectMapper
    ) {
        this.mensajeRepository = mensajeRepository;
        this.instruccionRepository = instruccionRepository;
        this.recomendacionService = recomendacionService;
        this.webSocketHandler = webSocketHandler;
        this.objectMapper = objectMapper;
    }

    public void evaluar(EventoObservacionRequest request, EventoValidado validado) {
        for (EventoObservacionRequest.ZonaVistaDto zona : request.zonas()) {
            boolean detalleInsuficiente = Boolean.FALSE.equals(zona.detalleSuficiente());
            boolean aglomeracion = zona.personas() != null && zona.personas() >= 5;
            boolean maquinariaCercana = zona.personas() != null && zona.personas() > 0
                    && zona.maquinaria() != null && !zona.maquinaria().isEmpty();
            if (!detalleInsuficiente && !aglomeracion && !maquinariaCercana) {
                continue;
            }

            OffsetDateTime anterior = ultimaInspeccion.get(zona.zona());
            if (anterior != null && anterior.plusMinutes(2).isAfter(validado.ts())) {
                continue;
            }
            ultimaInspeccion.put(zona.zona(), validado.ts());

            String motivo = construirMotivo(zona);
            InstruccionEntity instruccion = crearInspeccion(zona.zona(), motivo);
            publicarInstruccion(instruccion);
            publicarMensaje(
                    "pide_inspeccion",
                    "area",
                    "terreno",
                    zona.zona(),
                    "Desde arriba no se alcanza a verificar el riesgo con detalle. Pido inspeccion en terreno.",
                    instruccion.getId(),
                    null,
                    null
            );
        }
    }

    public void procesarAcuse(InstruccionEntity instruccion, String estado, OffsetDateTime ts) {
        if (!"inspeccionar".equals(instruccion.getAccion()) || !"cumplida".equals(estado)) {
            publicarMensaje(
                    "acusa",
                    "terreno",
                    "area",
                    instruccion.getZona(),
                    "Inspeccion recibida en zona " + instruccion.getZona() + ".",
                    instruccion.getId(),
                    null,
                    null
            );
            return;
        }

        List<String> hallazgos = parseHallazgos(instruccion.getHallazgosJson());
        publicarMensaje(
                "acusa",
                "terreno",
                "area",
                instruccion.getZona(),
                "Inspeccion cumplida. Se registraron " + hallazgos.size() + " hallazgo(s).",
                instruccion.getId(),
                firstHallazgo(hallazgos),
                null
        );

        Map<String, Object> recomendacion = recomendacionService.crearRecomendacion(
                "agente_area",
                firstHallazgo(hallazgos)
        );
        String recomendacionId = recomendacion.get("id") instanceof String s ? s : null;
        publicarMensaje(
                "recomienda",
                "area",
                "persona",
                instruccion.getZona(),
                "El hallazgo se incorporo a un borrador de recomendacion para revision del prevencionista.",
                instruccion.getId(),
                firstHallazgo(hallazgos),
                recomendacionId
        );
    }

    private InstruccionEntity crearInspeccion(String zona, String motivo) {
        int numero = siguienteNumero();
        InstruccionEntity entidad = new InstruccionEntity();
        entidad.setId(String.format("I-%04d", numero));
        entidad.setAccion("inspeccionar");
        entidad.setZona(zona);
        entidad.setMotivo(motivo);
        entidad.setOrigen("agente_area");
        entidad.setDestinatariosJson(toJson(List.of("portador")));
        entidad.setMensajeVoz("Inspeccion en zona " + zona + ": revisar el equipo de proteccion.");
        entidad.setEstado("enviada");
        entidad.setEnviadaTs(OffsetDateTime.now(ContratoConstantes.ZONA_CHILE));
        return instruccionRepository.save(entidad);
    }

    private void publicarInstruccion(InstruccionEntity instruccion) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tipo", "instruccion");
        payload.put("id", instruccion.getId());
        payload.put("recomendacion_id", null);
        payload.put("accion", "inspeccionar");
        payload.put("zona", instruccion.getZona());
        payload.put("motivo", instruccion.getMotivo());
        payload.put("prioridad", "alta");
        payload.put("origen", "agente_area");
        payload.put("destinatarios", List.of("portador"));
        payload.put("mensaje_voz", instruccion.getMensajeVoz());
        payload.put("estado", "enviada");
        payload.put("ts", ContratoConstantes.formatIso(instruccion.getEnviadaTs()));
        webSocketHandler.broadcast(payload);
    }

    private void publicarMensaje(
            String accion,
            String de,
            String para,
            String zona,
            String texto,
            String instruccionId,
            String alertaId,
            String recomendacionId
    ) {
        OffsetDateTime ts = OffsetDateTime.now(ContratoConstantes.ZONA_CHILE);
        String id = "M-" + String.format("%04d", mensajeSecuencia.incrementAndGet());
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("instruccion_id", instruccionId);
        refs.put("alerta_id", alertaId);
        refs.put("recomendacion_id", recomendacionId);

        AgenteMensajeEntity entity = new AgenteMensajeEntity();
        entity.setId(id);
        entity.setTs(ts);
        entity.setDe(de);
        entity.setPara(para);
        entity.setAccion(accion);
        entity.setZona(zona);
        entity.setTexto(texto);
        entity.setRefsJson(toJson(refs));
        entity.setModelo("plantilla");
        entity.setEsEjemplo(true);
        mensajeRepository.save(entity);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tipo", "agente");
        payload.put("id", id);
        payload.put("ts", ContratoConstantes.formatIso(ts));
        payload.put("de", de);
        payload.put("para", para);
        payload.put("accion", accion);
        payload.put("zona", zona);
        payload.put("texto", texto);
        payload.put("refs", refs);
        payload.put("modelo", "plantilla");
        payload.put("es_ejemplo", true);
        webSocketHandler.broadcast(payload);
    }

    private String construirMotivo(EventoObservacionRequest.ZonaVistaDto zona) {
        if (Boolean.FALSE.equals(zona.detalleSuficiente())) {
            return zona.personas() + " personas en " + zona.zona()
                    + "; desde arriba no se distingue el detalle ni el EPP";
        }
        if (zona.personas() != null && zona.personas() >= 5) {
            return "Aglomeracion detectada en " + zona.zona() + ": " + zona.personas() + " personas";
        }
        return "Maquinaria cerca de personas en " + zona.zona();
    }

    private int siguienteNumero() {
        int max = 0;
        for (InstruccionEntity item : instruccionRepository.findAll()) {
            if (item.getId() != null && item.getId().startsWith("I-")) {
                try {
                    max = Math.max(max, Integer.parseInt(item.getId().substring(2)));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return max + 1;
    }

    private List<String> parseHallazgos(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }

    private String firstHallazgo(List<String> hallazgos) {
        return hallazgos.isEmpty() ? null : hallazgos.getFirst();
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("No se pudo serializar el dato del agente", ex);
        }
    }
}
