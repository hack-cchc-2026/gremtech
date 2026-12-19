package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ContratoConstantes;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class TrabajadorController {

    private static final String HEADER_QR_CONTENT = "X-QR-Content";
    private static final String HEADER_CONSENTIMIENTO_VERSION = "X-Consentimiento-Version";
    private static final String SVG_UTF8_MEDIA_TYPE = "image/svg+xml;charset=UTF-8";
    private static final String CACHE_NO_STORE_VIGENTES = "no-store, no-cache, must-revalidate, max-age=0";

    private final TrabajadorService trabajadorService;
    private final QrCodeService qrCodeService;
    private final ConsentimientoVisionSyncService visionSyncService;
    private final QrConsultaService qrConsultaService;
    private final TrabajadorRepository trabajadorRepository;

    public TrabajadorController(
            TrabajadorService trabajadorService,
            QrCodeService qrCodeService,
            ConsentimientoVisionSyncService visionSyncService,
            QrConsultaService qrConsultaService,
            TrabajadorRepository trabajadorRepository
    ) {
        this.trabajadorService = trabajadorService;
        this.qrCodeService = qrCodeService;
        this.visionSyncService = visionSyncService;
        this.qrConsultaService = qrConsultaService;
        this.trabajadorRepository = trabajadorRepository;
    }

    @GetMapping("/trabajadores")
    public List<TrabajadorResponse> listarTrabajadores(
            @RequestParam(required = false) Boolean consentimiento,
            @RequestParam(required = false) String rol,
            @RequestParam(required = false) String cuadrilla,
            @RequestParam(required = false) String q
    ) {
        return trabajadorService.listar(consentimiento, rol, cuadrilla, q);
    }

    @GetMapping("/trabajadores/siguiente-id")
    public Map<String, Object> previsualizarSiguienteId() {
        return trabajadorService.previsualizarSiguienteId();
    }

    @GetMapping("/trabajadores/{id}")
    public TrabajadorResponse obtenerTrabajador(@PathVariable String id) {
        return trabajadorService.obtenerPorId(id);
    }

    @PostMapping("/trabajadores")
    public ResponseEntity<TrabajadorResponse> crearTrabajador(
            @RequestBody(required = false) CrearTrabajadorRequest request
    ) {
        TrabajadorResponse created = trabajadorService.crear(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/trabajadores/{id}")
    public TrabajadorResponse actualizarTrabajador(
            @PathVariable String id,
            @RequestBody(required = false) ActualizarTrabajadorRequest request
    ) {
        return trabajadorService.actualizar(id, request);
    }

    @PostMapping("/trabajadores/{id}/consentimiento")
    public TrabajadorResponse registrarConsentimiento(
            @PathVariable String id,
            @RequestBody(required = false) ConsentimientoRequest request
    ) {
        return trabajadorService.registrarConsentimiento(id, request);
    }

    @DeleteMapping("/trabajadores/{id}/consentimiento")
    public TrabajadorResponse revocarConsentimiento(
            @PathVariable String id,
            @RequestBody(required = false) RevocarConsentimientoRequest body,
            @RequestParam(required = false) String motivo,
            @RequestParam(required = false, name = "revocado_por") String revocadoPor
    ) {
        String motivoEfectivo = firstNonBlank(body == null ? null : body.motivo(), motivo);
        String revocadoPorEfectivo = firstNonBlank(body == null ? null : body.revocadoPor(), revocadoPor);
        return trabajadorService.revocarConsentimiento(
                id,
                new RevocarConsentimientoRequest(motivoEfectivo, revocadoPorEfectivo)
        );
    }

    @GetMapping("/trabajadores/{id}/consentimiento/historial")
    public List<ConsentimientoHistorialResponse> obtenerHistorialConsentimiento(@PathVariable String id) {
        return trabajadorService.obtenerHistorialConsentimiento(id);
    }

    @GetMapping(value = "/trabajadores/{id}/qr", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> obtenerQr(
            @PathVariable String id,
            @RequestParam(required = false) Integer size
    ) {
        TrabajadorEntity entity = trabajadorService.obtenerEntidadPorId(id);
        int validatedSize = qrCodeService.validarTamano(size);
        String contenido = ContratoConstantes.QR_PREFIJO_TRABAJADOR + entity.getId();
        byte[] pngBytes = qrCodeService.generarQrPng(contenido, validatedSize);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .header(HEADER_QR_CONTENT, contenido)
                .header(HttpHeaders.CACHE_CONTROL, "public, max-age=3600")
                .body(pngBytes);
    }

    @GetMapping(value = "/trabajadores/{id}/qr/etiqueta", produces = SVG_UTF8_MEDIA_TYPE)
    public ResponseEntity<String> obtenerEtiquetaQr(@PathVariable String id) {
        TrabajadorEntity entity = trabajadorService.obtenerEntidadPorId(id);
        String contenido = ContratoConstantes.QR_PREFIJO_TRABAJADOR + entity.getId();
        String svg = qrCodeService.generarEtiquetaCascoSvg(entity);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, SVG_UTF8_MEDIA_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"qr-" + entity.getId() + ".svg\"")
                .header(HEADER_QR_CONTENT, contenido)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(svg);
    }

    @GetMapping("/consentimientos/vigentes")
    public ResponseEntity<Object> obtenerConsentimientosVigentes(
            @RequestParam(name = "incluir_detalle", defaultValue = "false") boolean incluirDetalle,
            @RequestParam(required = false) String camara,
            @RequestHeader(value = "X-Camara", required = false) String camaraHeader
    ) {
        String camaraEfectiva = firstNonBlank(camara, camaraHeader);
        long version = visionSyncService.registrarPoll(camaraEfectiva);

        String ts = ContratoConstantes.nowIso();
        if (!incluirDetalle) {
            List<String> codigos = trabajadorService.obtenerCodigosVigentes();
            String etag = visionSyncService.generarEtag(version, codigos);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, CACHE_NO_STORE_VIGENTES)
                    .header(HttpHeaders.PRAGMA, "no-cache")
                    .header(HEADER_CONSENTIMIENTO_VERSION, Long.toString(version))
                    .header(HttpHeaders.ETAG, etag)
                    .body(new ConsentimientosVigentesResponse(ts, codigos));
        }

        List<TrabajadorEntity> entidades = trabajadorService.obtenerEntidadesVigentes();
        List<String> codigos = entidades.stream()
                .map(t -> ContratoConstantes.QR_PREFIJO_TRABAJADOR + t.getId())
                .toList();
        List<ConsentimientosVigentesDetalleResponse.TrabajadorVigenteDto> trabajadores = entidades.stream()
                .map(ConsentimientosVigentesDetalleResponse.TrabajadorVigenteDto::fromEntity)
                .toList();
        String etag = visionSyncService.generarEtag(version, codigos);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, CACHE_NO_STORE_VIGENTES)
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header(HEADER_CONSENTIMIENTO_VERSION, Long.toString(version))
                .header(HttpHeaders.ETAG, etag)
                .body(new ConsentimientosVigentesDetalleResponse(ts, version, codigos, trabajadores));
    }

    @GetMapping("/consentimientos/estado-vision")
    public Map<String, Object> obtenerEstadoVision() {
        long totalRegistrados = trabajadorRepository.count();
        long totalVigentes = trabajadorRepository.countByConsentimientoTrue();
        long totalRevocados = trabajadorRepository.countByConsentimientoFalseAndRevocadoEnIsNotNull();
        return visionSyncService.obtenerEstadoVision(totalRegistrados, totalVigentes, totalRevocados);
    }

    @GetMapping("/qr/consultar")
    public Map<String, Object> consultarQr(@RequestParam(required = false) String codigo) {
        return qrConsultaService.consultar(codigo);
    }

    @PostMapping("/qr/consultar-lote")
    public Map<String, Object> consultarQrLote(@RequestBody(required = false) QrConsultaLoteRequest request) {
        return qrConsultaService.consultarLote(request == null ? null : request.codigos());
    }

    private String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary.trim();
        }
        if (fallback != null && !fallback.isBlank()) {
            return fallback.trim();
        }
        return null;
    }
}
