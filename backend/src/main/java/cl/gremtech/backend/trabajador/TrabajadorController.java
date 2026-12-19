package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.ValidationFieldError;
import cl.gremtech.backend.multiempresa.EmpresaRegistryService;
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
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class TrabajadorController {

    private static final String HEADER_QR_CONTENT = "X-QR-Content";
    private static final String HEADER_CONSENTIMIENTO_VERSION = "X-Consentimiento-Version";
    private static final String SVG_UTF8_MEDIA_TYPE = "image/svg+xml;charset=UTF-8";
    private static final String CSV_UTF8_MEDIA_TYPE = "text/csv;charset=UTF-8";
    private static final String CACHE_NO_STORE_VIGENTES = "no-store, no-cache, must-revalidate, max-age=0";

    private final TrabajadorService trabajadorService;
    private final QrCodeService qrCodeService;
    private final ConsentimientoVisionSyncService visionSyncService;
    private final QrConsultaService qrConsultaService;
    private final TrabajadorRepository trabajadorRepository;
    private final EmpresaRegistryService empresaRegistryService;

    public TrabajadorController(
            TrabajadorService trabajadorService,
            QrCodeService qrCodeService,
            ConsentimientoVisionSyncService visionSyncService,
            QrConsultaService qrConsultaService,
            TrabajadorRepository trabajadorRepository,
            EmpresaRegistryService empresaRegistryService
    ) {
        this.trabajadorService = trabajadorService;
        this.qrCodeService = qrCodeService;
        this.visionSyncService = visionSyncService;
        this.qrConsultaService = qrConsultaService;
        this.trabajadorRepository = trabajadorRepository;
        this.empresaRegistryService = empresaRegistryService;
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

    @PostMapping("/trabajadores/lote")
    public ResponseEntity<Map<String, Object>> crearTrabajadoresLote(
            @RequestBody(required = false) CrearTrabajadoresLoteRequest request
    ) {
        Map<String, Object> created = trabajadorService.crearLote(request);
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
        return ejecutarRevocacion(id, body, motivo, revocadoPor);
    }

    @PostMapping("/trabajadores/{id}/consentimiento/revocar")
    public TrabajadorResponse revocarConsentimientoPost(
            @PathVariable String id,
            @RequestBody(required = false) RevocarConsentimientoRequest body,
            @RequestParam(required = false) String motivo,
            @RequestParam(required = false, name = "revocado_por") String revocadoPor
    ) {
        return ejecutarRevocacion(id, body, motivo, revocadoPor);
    }

    @GetMapping("/trabajadores/{id}/consentimiento/historial")
    public List<ConsentimientoHistorialResponse> obtenerHistorialConsentimiento(@PathVariable String id) {
        return trabajadorService.obtenerHistorialConsentimiento(id);
    }

    @GetMapping("/consentimientos/historial")
    public List<ConsentimientoHistorialResponse> obtenerHistorialGlobal(
            @RequestParam(required = false, name = "trabajador_id") String trabajadorId,
            @RequestParam(required = false) String accion,
            @RequestParam(required = false) String desde,
            @RequestParam(required = false) String hasta,
            @RequestParam(required = false, defaultValue = "200") int limit
    ) {
        return trabajadorService.obtenerHistorialGlobal(trabajadorId, accion, desde, hasta, limit);
    }

    @GetMapping(value = "/consentimientos/historial/export", produces = CSV_UTF8_MEDIA_TYPE)
    public ResponseEntity<byte[]> exportarHistorialGlobalCsv(
            @RequestParam(required = false, name = "trabajador_id") String trabajadorId,
            @RequestParam(required = false) String accion,
            @RequestParam(required = false) String desde,
            @RequestParam(required = false) String hasta,
            @RequestParam(required = false, defaultValue = "500") int limit
    ) {
        String csv = trabajadorService.exportarHistorialCsv(trabajadorId, accion, desde, hasta, limit);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, CSV_UTF8_MEDIA_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"consentimientos-historial.csv\"")
                .header(HttpHeaders.CACHE_CONTROL, CACHE_NO_STORE_VIGENTES)
                .body(csv.getBytes(StandardCharsets.UTF_8));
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

    @GetMapping(value = "/qr/generar", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> generarQrGenerico(
            @RequestParam(required = false) String codigo,
            @RequestParam(required = false) Integer size
    ) {
        String contenido = qrCodeService.validarCodigoQrGenerable(codigo);
        int validatedSize = qrCodeService.validarTamano(size);
        byte[] pngBytes = qrCodeService.generarQrGenericoPng(contenido, validatedSize);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .header(HEADER_QR_CONTENT, contenido)
                .header(HttpHeaders.CACHE_CONTROL, "public, max-age=3600")
                .body(pngBytes);
    }

    @PostMapping(value = "/qr/verificar-imagen", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> verificarImagenQrMultipart(
            @RequestParam(value = "archivo", required = false) MultipartFile archivo,
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(required = false) String camara,
            @RequestHeader(value = "X-Camara", required = false) String camaraHeader
    ) {
        String camaraEfectiva = firstNonBlank(camara, camaraHeader);
        validarCamara(camaraEfectiva);
        MultipartFile efectivo = (archivo != null && !archivo.isEmpty()) ? archivo : file;
        if (efectivo == null || efectivo.isEmpty()) {
            throw new EventoValidacionException(
                    "Imagen QR obligatoria",
                    List.of(new ValidationFieldError("archivo", null, "Debe adjuntar una imagen PNG en el campo 'archivo'"))
            );
        }
        try {
            return decodificarYConsultarQr(efectivo.getBytes(), camaraEfectiva);
        } catch (IOException ex) {
            throw new EventoValidacionException(
                    "No se pudo leer la imagen QR",
                    List.of(new ValidationFieldError("archivo", efectivo.getOriginalFilename(), "Error de lectura: " + ex.getMessage()))
            );
        }
    }

    @PostMapping(value = "/qr/verificar-imagen", consumes = MediaType.IMAGE_PNG_VALUE)
    public Map<String, Object> verificarImagenQrBytes(
            @RequestBody(required = false) byte[] pngBytes,
            @RequestParam(required = false) String camara,
            @RequestHeader(value = "X-Camara", required = false) String camaraHeader
    ) {
        String camaraEfectiva = firstNonBlank(camara, camaraHeader);
        validarCamara(camaraEfectiva);
        return decodificarYConsultarQr(pngBytes, camaraEfectiva);
    }

    @GetMapping("/consentimientos/vigentes")
    public ResponseEntity<Object> obtenerConsentimientosVigentes(
            @RequestParam(name = "incluir_detalle", defaultValue = "false") boolean incluirDetalle,
            @RequestParam(required = false) String camara,
            @RequestHeader(value = "X-Camara", required = false) String camaraHeader,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
    ) {
        String camaraEfectiva = firstNonBlank(camara, camaraHeader);
        validarCamara(camaraEfectiva);
        long version = visionSyncService.getVersionActual();
        String ts = ContratoConstantes.nowIso();

        if (!incluirDetalle) {
            List<String> codigos = trabajadorService.obtenerCodigosVigentes();
            String etag = visionSyncService.generarEtag(version, codigos, false);
            if (visionSyncService.coincideIfNoneMatch(ifNoneMatch, etag)) {
                visionSyncService.registrarNotModified(camaraEfectiva);
                return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                        .header(HttpHeaders.CACHE_CONTROL, CACHE_NO_STORE_VIGENTES)
                        .header(HttpHeaders.PRAGMA, "no-cache")
                        .header(HEADER_CONSENTIMIENTO_VERSION, Long.toString(version))
                        .header(HttpHeaders.ETAG, etag)
                        .build();
            }
            visionSyncService.registrarPoll(camaraEfectiva);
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
        String etag = visionSyncService.generarEtag(version, codigos, true);
        if (visionSyncService.coincideIfNoneMatch(ifNoneMatch, etag)) {
            visionSyncService.registrarNotModified(camaraEfectiva);
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .header(HttpHeaders.CACHE_CONTROL, CACHE_NO_STORE_VIGENTES)
                    .header(HttpHeaders.PRAGMA, "no-cache")
                    .header(HEADER_CONSENTIMIENTO_VERSION, Long.toString(version))
                    .header(HttpHeaders.ETAG, etag)
                    .build();
        }
        visionSyncService.registrarPoll(camaraEfectiva);
        List<ConsentimientosVigentesDetalleResponse.TrabajadorVigenteDto> trabajadores = entidades.stream()
                .map(ConsentimientosVigentesDetalleResponse.TrabajadorVigenteDto::fromEntity)
                .toList();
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
        long totalVigentes = trabajadorService.contarVigentesEfectivos();
        long totalExpirados = trabajadorService.contarExpirados();
        long totalRevocados = trabajadorRepository.countByConsentimientoFalseAndRevocadoEnIsNotNull();
        return visionSyncService.obtenerEstadoVision(
                totalRegistrados,
                totalVigentes,
                totalRevocados,
                totalExpirados
        );
    }

    @GetMapping("/qr/consultar")
    public Map<String, Object> consultarQr(
            @RequestParam(required = false) String codigo,
            @RequestParam(required = false) String camara,
            @RequestHeader(value = "X-Camara", required = false) String camaraHeader
    ) {
        String camaraEfectiva = firstNonBlank(camara, camaraHeader);
        validarCamara(camaraEfectiva);
        return qrConsultaService.consultar(codigo, camaraEfectiva);
    }

    @PostMapping("/qr/consultar-lote")
    public Map<String, Object> consultarQrLote(
            @RequestBody(required = false) QrConsultaLoteRequest request,
            @RequestParam(required = false) String camara,
            @RequestHeader(value = "X-Camara", required = false) String camaraHeader
    ) {
        String camaraEfectiva = firstNonBlank(camara, camaraHeader);
        validarCamara(camaraEfectiva);
        return qrConsultaService.consultarLote(
                request == null ? null : request.codigos(),
                camaraEfectiva
        );
    }

    private TrabajadorResponse ejecutarRevocacion(
            String id,
            RevocarConsentimientoRequest body,
            String motivo,
            String revocadoPor
    ) {
        String motivoEfectivo = firstNonBlank(body == null ? null : body.motivo(), motivo);
        String revocadoPorEfectivo = firstNonBlank(body == null ? null : body.revocadoPor(), revocadoPor);
        return trabajadorService.revocarConsentimiento(
                id,
                new RevocarConsentimientoRequest(motivoEfectivo, revocadoPorEfectivo)
        );
    }

    private Map<String, Object> decodificarYConsultarQr(byte[] pngBytes, String camara) {
        try {
            String contenido = qrCodeService.decodificarQrPng(pngBytes);
            Map<String, Object> resultado = qrConsultaService.consultar(contenido, camara);
            resultado.put("decodificado", true);
            resultado.put("qr_decodificado", contenido);
            return resultado;
        } catch (IllegalStateException ex) {
            throw new EventoValidacionException(
                    ex.getMessage(),
                    List.of(new ValidationFieldError("archivo", null, ex.getMessage()))
            );
        }
    }

    private void validarCamara(String camaraEfectiva) {
        if (camaraEfectiva != null) {
            empresaRegistryService.validarORegistrarCamara(
                    camaraEfectiva,
                    empresaRegistryService.obtenerTenantActual().empresaId()
            );
        }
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
