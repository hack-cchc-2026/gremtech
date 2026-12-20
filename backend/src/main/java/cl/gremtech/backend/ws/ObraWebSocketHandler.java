package cl.gremtech.backend.ws;

import cl.gremtech.backend.common.ContratoConstantes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.SessionLimitExceededException;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

@Component
public class ObraWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(ObraWebSocketHandler.class);
    private static final int SEND_TIME_LIMIT_MS = 5000;
    private static final int BUFFER_SIZE_LIMIT_BYTES = 512 * 1024;

    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, SessionContext> sessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> mensajesPorTipo = new ConcurrentHashMap<>();
    private final AtomicLong totalBroadcasts = new AtomicLong(0);

    private volatile String ultimoRiesgoTs;
    private volatile Consumer<String> syncCallback;
    private final CopyOnWriteArrayList<Consumer<String>> syncListeners = new CopyOnWriteArrayList<>();
    private volatile Consumer<String> syncAlertasCallback;
    private volatile BiConsumer<String, JsonNode> alertaAcuseCallback;

    public ObraWebSocketHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        ConcurrentWebSocketSessionDecorator decorator = new ConcurrentWebSocketSessionDecorator(
                session,
                SEND_TIME_LIMIT_MS,
                BUFFER_SIZE_LIMIT_BYTES
        );
        Map<String, String> params = parseQueryParams(session.getUri());
        String cliente = normalizarCliente(params.get("cliente"));
        String rol = normalizarTextoOpcional(params.get("rol"));
        String zona = normalizarTextoOpcional(params.get("zona"));
        boolean soloDestinatario = parseBoolean(params.get("solo_destinatario"), false);

        SessionContext context = new SessionContext(
                session.getId(),
                decorator,
                OffsetDateTime.now(ContratoConstantes.ZONA_CHILE),
                cliente,
                rol,
                zona,
                soloDestinatario
        );
        sessions.put(session.getId(), context);
        log.debug(
                "WebSocket conectado: {} (cliente={}, rol={}, zona={}, solo_destinatario={})",
                session.getId(),
                cliente,
                rol,
                zona,
                soloDestinatario
        );
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session.getId());
        log.debug("WebSocket desconectado: {} ({})", session.getId(), status);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        SessionContext removed = sessions.remove(session.getId());
        log.warn("Error de transporte WebSocket {}: {}", session.getId(), exception.getMessage());
        cerrarSilenciosamente(removed != null ? removed.decorator : session);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        JsonNode root;
        try {
            root = objectMapper.readTree(message.getPayload());
        } catch (Exception e) {
            log.debug("Mensaje WS ignorado por JSON invalido desde {}: {}", session.getId(), e.getMessage());
            return;
        }
        if (root == null || !root.isObject()) {
            return;
        }

        JsonNode tipoNode = root.get("tipo");
        if (tipoNode == null || !tipoNode.isString()) {
            return;
        }
        String tipo = tipoNode.asString();
        switch (tipo) {
            case "ping" -> {
                Map<String, Object> pong = new LinkedHashMap<>();
                pong.put("tipo", "pong");
                pong.put("ts", ContratoConstantes.nowIso());
                sendToSession(session.getId(), pong);
            }
            case "suscribir" -> actualizarSuscripcion(session.getId(), root);
            case "sync" -> invocarSyncCallback(session.getId());
            case "sync_alertas" -> invocarSyncAlertasCallback(session.getId());
            case "acuse_alerta" -> invocarAlertaAcuseCallback(session.getId(), root);
            default -> log.debug("Tipo de mensaje WS no manejado '{}' desde {}", tipo, session.getId());
        }
    }

    public void setSyncCallback(Consumer<String> callback) {
        this.syncCallback = callback;
    }

    public void addSyncListener(Consumer<String> listener) {
        if (listener != null) {
            this.syncListeners.add(listener);
        }
    }

    public void setSyncAlertasCallback(Consumer<String> callback) {
        this.syncAlertasCallback = callback;
    }

    public void setAlertaAcuseCallback(BiConsumer<String, JsonNode> callback) {
        this.alertaAcuseCallback = callback;
    }

    public Optional<SesionFiltro> obtenerFiltroSesion(String sessionId) {
        SessionContext ctx = sessions.get(sessionId);
        if (ctx == null) {
            return Optional.empty();
        }
        return Optional.of(new SesionFiltro(ctx.cliente, ctx.rol, ctx.zona, ctx.soloDestinatario));
    }

    public void marcarUltimoRiesgoTs(String ts) {
        this.ultimoRiesgoTs = ts;
    }

    public boolean sendToSession(String sessionId, Object payload) {
        SessionContext ctx = sessions.get(sessionId);
        if (ctx == null) {
            return false;
        }
        if (!ctx.decorator.isOpen()) {
            sessions.remove(sessionId, ctx);
            return false;
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            log.error("Error serializando payload WebSocket para sesion {}", sessionId, e);
            return false;
        }
        try {
            ctx.decorator.sendMessage(new TextMessage(json));
            return true;
        } catch (IOException | IllegalStateException | SessionLimitExceededException e) {
            log.warn("Error enviando mensaje WS a {}: {}", sessionId, e.getMessage());
            sessions.remove(sessionId, ctx);
            cerrarSilenciosamente(ctx.decorator);
            return false;
        }
    }

    public void broadcast(Object payload) {
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            log.error("Error serializando payload WebSocket", e);
            return;
        }

        PayloadMeta meta = extraerMetadata(payload, json);
        totalBroadcasts.incrementAndGet();
        if (meta.tipo() != null && !meta.tipo().isBlank()) {
            mensajesPorTipo.computeIfAbsent(meta.tipo(), k -> new AtomicLong(0)).incrementAndGet();
        }

        if (sessions.isEmpty()) {
            return;
        }

        TextMessage message = new TextMessage(json);
        Set<String> destinatarios = meta.destinatarios();
        for (SessionContext ctx : sessions.values()) {
            if (!ctx.decorator.isOpen()) {
                sessions.remove(ctx.id, ctx);
                continue;
            }
            if (ctx.soloDestinatario
                    && ctx.rol != null
                    && !ctx.rol.isBlank()
                    && !destinatarios.isEmpty()
                    && !destinatarios.contains(ctx.rol)) {
                continue;
            }
            try {
                ctx.decorator.sendMessage(message);
            } catch (IOException | IllegalStateException | SessionLimitExceededException e) {
                log.warn("Error enviando broadcast WS a {}: {}", ctx.id, e.getMessage());
                sessions.remove(ctx.id, ctx);
                cerrarSilenciosamente(ctx.decorator);
            }
        }
    }

    @Scheduled(fixedDelayString = "${gremtech.ws.ping-interval-ms:25000}")
    public void enviarPingPeriodico() {
        for (SessionContext ctx : sessions.values()) {
            if (!ctx.decorator.isOpen()) {
                sessions.remove(ctx.id, ctx);
                continue;
            }
            try {
                ctx.decorator.sendMessage(new PingMessage());
            } catch (IOException | IllegalStateException | SessionLimitExceededException e) {
                log.debug("Error enviando Ping WS a {}: {}", ctx.id, e.getMessage());
                sessions.remove(ctx.id, ctx);
                cerrarSilenciosamente(ctx.decorator);
            }
        }
    }

    public int getActiveSessionCount() {
        limpiarSesionesCerradas();
        return sessions.size();
    }

    public Map<String, Object> getEstado() {
        limpiarSesionesCerradas();

        long clientesWeb = 0;
        long clientesMovil = 0;
        long otrosClientes = 0;
        List<Map<String, Object>> sesionesResumen = new ArrayList<>();

        for (SessionContext ctx : sessions.values()) {
            String cliente = ctx.cliente;
            if ("web".equals(cliente)) {
                clientesWeb++;
            } else if ("movil".equals(cliente)) {
                clientesMovil++;
            } else {
                otrosClientes++;
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", ctx.id);
            item.put("cliente", cliente);
            item.put("rol", ctx.rol);
            item.put("zona", ctx.zona);
            item.put("solo_destinatario", ctx.soloDestinatario);
            item.put("conectado_en", ContratoConstantes.formatIso(ctx.conectadoEn));
            sesionesResumen.add(item);
        }

        Map<String, Long> contadoresOrdenados = new TreeMap<>();
        for (Map.Entry<String, AtomicLong> entry : mensajesPorTipo.entrySet()) {
            contadoresOrdenados.put(entry.getKey(), entry.getValue().get());
        }

        Map<String, Object> estado = new LinkedHashMap<>();
        estado.put("ts", ContratoConstantes.nowIso());
        estado.put("sesiones_activas", sesionesResumen.size());
        estado.put("clientes_web", clientesWeb);
        estado.put("clientes_movil", clientesMovil);
        estado.put("otros_clientes", otrosClientes);
        estado.put("total_broadcasts", totalBroadcasts.get());
        estado.put("mensajes_por_tipo", contadoresOrdenados);
        estado.put("ultimo_riesgo_ts", ultimoRiesgoTs);
        estado.put("sesiones", sesionesResumen);
        return estado;
    }

    private void actualizarSuscripcion(String sessionId, JsonNode root) {
        SessionContext ctx = sessions.get(sessionId);
        if (ctx == null) {
            return;
        }
        if (root.hasNonNull("cliente") && root.get("cliente").isString()) {
            ctx.cliente = normalizarCliente(root.get("cliente").asString());
        }
        if (root.has("rol")) {
            JsonNode rolNode = root.get("rol");
            ctx.rol = (rolNode != null && rolNode.isString())
                    ? normalizarTextoOpcional(rolNode.asString())
                    : null;
        }
        if (root.has("zona")) {
            JsonNode zonaNode = root.get("zona");
            ctx.zona = (zonaNode != null && zonaNode.isString())
                    ? normalizarTextoOpcional(zonaNode.asString())
                    : null;
        }
        if (root.hasNonNull("solo_destinatario")) {
            JsonNode soloNode = root.get("solo_destinatario");
            if (soloNode.isBoolean()) {
                ctx.soloDestinatario = soloNode.asBoolean();
            } else if (soloNode.isString()) {
                ctx.soloDestinatario = parseBoolean(soloNode.asString(), ctx.soloDestinatario);
            }
        }
        log.debug(
                "Suscripcion WS actualizada {}: cliente={}, rol={}, zona={}, solo_destinatario={}",
                sessionId,
                ctx.cliente,
                ctx.rol,
                ctx.zona,
                ctx.soloDestinatario
        );
    }

    private void invocarSyncCallback(String sessionId) {
        Consumer<String> cb = this.syncCallback;
        if (cb != null) {
            try {
                cb.accept(sessionId);
            } catch (Exception e) {
                log.warn("Error ejecutando callback sync WS para {}: {}", sessionId, e.getMessage());
            }
        }
        for (Consumer<String> listener : syncListeners) {
            try {
                listener.accept(sessionId);
            } catch (Exception e) {
                log.warn("Error ejecutando listener sync WS para {}: {}", sessionId, e.getMessage());
            }
        }
    }

    private void invocarSyncAlertasCallback(String sessionId) {
        Consumer<String> cb = this.syncAlertasCallback;
        if (cb == null) {
            return;
        }
        try {
            cb.accept(sessionId);
        } catch (Exception e) {
            log.warn("Error ejecutando callback sync_alertas WS para {}: {}", sessionId, e.getMessage());
        }
    }

    private void invocarAlertaAcuseCallback(String sessionId, JsonNode payload) {
        BiConsumer<String, JsonNode> cb = this.alertaAcuseCallback;
        if (cb == null) {
            return;
        }
        try {
            cb.accept(sessionId, payload);
        } catch (Exception e) {
            log.warn("Error ejecutando callback acuse_alerta WS para {}: {}", sessionId, e.getMessage());
        }
    }

    private void limpiarSesionesCerradas() {
        sessions.entrySet().removeIf(entry -> !entry.getValue().decorator.isOpen());
    }

    private void cerrarSilenciosamente(WebSocketSession session) {
        if (session == null) {
            return;
        }
        try {
            if (session.isOpen()) {
                session.close(CloseStatus.SESSION_NOT_RELIABLE);
            }
        } catch (Exception ignored) {
            // Sesion ya cerrada o irrecuperable
        }
    }

    private PayloadMeta extraerMetadata(Object payload, String json) {
        if (payload instanceof Map<?, ?> map) {
            String tipo = map.get("tipo") instanceof String s ? s : null;
            Set<String> destinatarios = new LinkedHashSet<>();
            Object destObj = map.get("destinatarios");
            if (destObj instanceof Collection<?> col) {
                for (Object item : col) {
                    if (item instanceof String d && !d.isBlank()) {
                        destinatarios.add(d.trim());
                    }
                }
            }
            return new PayloadMeta(tipo, destinatarios);
        }

        try {
            JsonNode root = objectMapper.readTree(json);
            if (root == null || !root.isObject()) {
                return new PayloadMeta(null, Set.of());
            }
            JsonNode tipoNode = root.get("tipo");
            String tipo = (tipoNode != null && tipoNode.isString()) ? tipoNode.asString() : null;
            Set<String> destinatarios = new LinkedHashSet<>();
            JsonNode destNode = root.get("destinatarios");
            if (destNode != null && destNode.isArray()) {
                for (JsonNode item : destNode) {
                    if (item != null && item.isString()) {
                        String val = item.asString();
                        if (!val.isBlank()) {
                            destinatarios.add(val.trim());
                        }
                    }
                }
            }
            return new PayloadMeta(tipo, destinatarios);
        } catch (Exception e) {
            log.debug("No se pudo extraer metadata de payload WS: {}", e.getMessage());
            return new PayloadMeta(null, Set.of());
        }
    }

    private Map<String, String> parseQueryParams(URI uri) {
        if (uri == null) {
            return Map.of();
        }
        String rawQuery = uri.getRawQuery();
        if (rawQuery == null || rawQuery.isBlank()) {
            return Map.of();
        }
        Map<String, String> params = new LinkedHashMap<>();
        for (String pair : rawQuery.split("&")) {
            if (pair.isBlank()) {
                continue;
            }
            int idx = pair.indexOf('=');
            String rawKey = idx >= 0 ? pair.substring(0, idx) : pair;
            String rawValue = idx >= 0 ? pair.substring(idx + 1) : "";
            String key = URLDecoder.decode(rawKey, StandardCharsets.UTF_8);
            String value = URLDecoder.decode(rawValue, StandardCharsets.UTF_8);
            params.put(key, value);
        }
        return params;
    }

    private String normalizarCliente(String raw) {
        if (raw == null || raw.isBlank()) {
            return "otro";
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if ("web".equals(lower)) {
            return "web";
        }
        if ("movil".equals(lower) || "mobile".equals(lower)) {
            return "movil";
        }
        return "otro";
    }

    private String normalizarTextoOpcional(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim();
    }

    private boolean parseBoolean(String raw, boolean defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if ("true".equals(lower) || "1".equals(lower)) {
            return true;
        }
        if ("false".equals(lower) || "0".equals(lower)) {
            return false;
        }
        return defaultValue;
    }

    public record SesionFiltro(String cliente, String rol, String zona, boolean soloDestinatario) {
    }

    private record PayloadMeta(String tipo, Set<String> destinatarios) {
    }

    private static final class SessionContext {
        private final String id;
        private final ConcurrentWebSocketSessionDecorator decorator;
        private final OffsetDateTime conectadoEn;
        private volatile String cliente;
        private volatile String rol;
        private volatile String zona;
        private volatile boolean soloDestinatario;

        private SessionContext(
                String id,
                ConcurrentWebSocketSessionDecorator decorator,
                OffsetDateTime conectadoEn,
                String cliente,
                String rol,
                String zona,
                boolean soloDestinatario
        ) {
            this.id = id;
            this.decorator = decorator;
            this.conectadoEn = conectadoEn;
            this.cliente = cliente;
            this.rol = rol;
            this.zona = zona;
            this.soloDestinatario = soloDestinatario;
        }
    }
}
