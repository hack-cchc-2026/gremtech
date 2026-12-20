package cl.gremtech.backend.herramienta;

import cl.gremtech.backend.alerta.AlertaEntity;
import cl.gremtech.backend.alerta.AlertaRepository;
import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.evento.ObservacionEntity;
import cl.gremtech.backend.evento.ObservacionRepository;
import cl.gremtech.backend.recomendacion.RecomendacionService;
import cl.gremtech.backend.restriccion.RestriccionEntity;
import cl.gremtech.backend.restriccion.RestriccionRepository;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class HerramientasBackendService {

    private final ObservacionRepository observacionRepository;
    private final AlertaRepository alertaRepository;
    private final RestriccionRepository restriccionRepository;
    private final RecomendacionService recomendacionService;
    private final ObjectMapper objectMapper;

    public HerramientasBackendService(
            ObservacionRepository observacionRepository,
            AlertaRepository alertaRepository,
            RestriccionRepository restriccionRepository,
            RecomendacionService recomendacionService,
            ObjectMapper objectMapper
    ) {
        this.observacionRepository = observacionRepository;
        this.alertaRepository = alertaRepository;
        this.restriccionRepository = restriccionRepository;
        this.recomendacionService = recomendacionService;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> consultarEstadoObra(String zona) {
        boolean filtrarZona = zona != null && !zona.isBlank();
        String zonaFiltro = filtrarZona ? zona.trim() : null;

        List<ObservacionEntity> observaciones = filtrarZona
                ? observacionRepository.findTop50ByZonaOrderByTsDesc(zonaFiltro)
                : observacionRepository.findTop50ByOrderByTsDesc();

        List<AlertaEntity> alertas = (filtrarZona
                ? alertaRepository.findTop50ByZonaOrderByTsDesc(zonaFiltro)
                : alertaRepository.findTop50ByOrderByTsDesc())
                .stream()
                .filter(a -> !a.isFalsoPositivo())
                .toList();

        List<RestriccionEntity> restricciones = filtrarZona
                ? restriccionRepository.findByActivaTrueAndZona(zonaFiltro)
                : restriccionRepository.findByActivaTrueOrderByIdAsc();

        Map<String, Object> estado = new LinkedHashMap<>();
        estado.put("ts", ContratoConstantes.nowIso());
        estado.put("zona", zonaFiltro);
        estado.put("observaciones", observaciones.stream().map(this::toObservacionResumen).toList());
        estado.put("alertas", alertas.stream().map(this::toAlertaResumen).toList());
        estado.put("restricciones_activas", restricciones.stream().map(this::toRestriccionResumen).toList());
        return estado;
    }

    public Map<String, Object> proponerPlan(String origen, String alertaId) {
        return recomendacionService.crearRecomendacion(origen, alertaId);
    }

    private Map<String, Object> toObservacionResumen(ObservacionEntity obs) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", obs.getId());
        map.put("ts", ContratoConstantes.formatIso(obs.getTs()));
        map.put("zona", obs.getZona());
        map.put("hora", obs.getHora());
        map.put("camara", obs.getCamara());
        map.put("personas", obs.getPersonasCount());
        map.put("no_identificadas", obs.getNoIdentificadas());
        map.put("sin_casco", obs.getSinCasco());
        map.put("sin_chaleco", obs.getSinChaleco());
        map.put("cerca_de_peligro", obs.getCercaDePeligro());
        map.put("temperatura_c", obs.getTemperaturaC());
        map.put("humedad", obs.getHumedad());
        return map;
    }

    private Map<String, Object> toAlertaResumen(AlertaEntity a) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", a.getId());
        map.put("codigo", a.getCodigo());
        map.put("zona", a.getZona());
        map.put("severidad", a.getSeveridad());
        map.put("track", a.getTrack());
        map.put("trabajador", a.getTrabajador());
        map.put("rol", a.getRol());
        map.put("mensaje", a.getMensaje());
        map.put("estado_atencion", a.getEstadoAtencionEfectivo());
        map.put("severidad_efectiva", a.getSeveridadEfectivaOrBase());
        map.put("nivel_escalamiento", a.getNivelEscalamientoEfectivo());
        map.put("bloqueante", a.isBloqueanteEfectivo());
        map.put("detecciones_recurrentes", a.getDeteccionesRecurrentesEfectivas());
        map.put("ts", ContratoConstantes.formatIso(a.getTs()));
        return map;
    }

    private Map<String, Object> toRestriccionResumen(RestriccionEntity r) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", r.getId());
        map.put("zona", r.getZona());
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
