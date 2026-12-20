package cl.gremtech.backend.video;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import cl.gremtech.backend.multiempresa.EmpresaRegistryService;

/**
 * Video censurado en vivo para todos los que abren la web.
 *
 * <ul>
 *   <li>{@code POST /api/video/{camara}/cuadro}: la visión sube un JPEG ya censurado ({@code image/jpeg}).</li>
 *   <li>{@code GET /api/video/{camara}} (y los alias {@code /camera-stream} y {@code /area-camera-stream}
 *       que usa la web): MJPEG {@code multipart/x-mixed-replace}, el mismo formato del servidor local de
 *       la visión.</li>
 *   <li>{@code GET /api/video/estado}: si cada cámara está en vivo y cuántos la miran.</li>
 * </ul>
 * La empresa sale de {@code X-Empresa}, como en el resto de la API: cada empresa ve solo su video.
 */
@RestController
public class VideoRelayController {

    static final String LIMITE = "gremtechcuadro";
    /** Sin cuadros nuevos en este tiempo la transmisión se corta y la web lo muestra como desconectada. */
    static final Duration SIN_CUADROS = Duration.ofSeconds(8);

    private final VideoRelayService relay;
    private final EmpresaRegistryService empresas;

    public VideoRelayController(VideoRelayService relay, EmpresaRegistryService empresas) {
        this.relay = relay;
        this.empresas = empresas;
    }

    @PostMapping(value = "/api/video/{camara}/cuadro", consumes = MediaType.IMAGE_JPEG_VALUE)
    public ResponseEntity<Map<String, Object>> recibirCuadro(
            @PathVariable String camara,
            @RequestHeader(value = "X-Ts", required = false) String ts,
            @RequestBody byte[] jpeg
    ) {
        if (!VideoRelayService.CAMARAS.contains(camara)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Cámara desconocida: usa casco o altura"));
        }
        if (jpeg == null || jpeg.length > VideoRelayService.MAX_BYTES_CUADRO || !VideoRelayService.esJpeg(jpeg)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Se espera un JPEG de hasta 1,5 MB"));
        }
        String limpio = ts == null ? "" : ts.replaceAll("[^0-9T:.+\\-Z]", "");
        relay.publicar(empresas.obtenerTenantActual().empresaId(), camara, jpeg, limpio);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/video/estado")
    public Map<String, Object> estado() {
        return relay.estado(empresas.obtenerTenantActual().empresaId());
    }

    @GetMapping("/api/video/{camara}")
    public ResponseEntity<StreamingResponseBody> transmitir(@PathVariable String camara) {
        if (!VideoRelayService.CAMARAS.contains(camara)) {
            return ResponseEntity.notFound().build();
        }
        return transmision(camara);
    }

    @GetMapping("/camera-stream")
    public ResponseEntity<StreamingResponseBody> transmitirCasco() {
        return transmision("casco");
    }

    @GetMapping("/area-camera-stream")
    public ResponseEntity<StreamingResponseBody> transmitirAltura() {
        return transmision("altura");
    }

    private ResponseEntity<StreamingResponseBody> transmision(String camara) {
        // La empresa se fija aquí: la transmisión corre en otro hilo, sin el contexto de la petición.
        String empresaId = empresas.obtenerTenantActual().empresaId();
        if (!relay.entrar(empresaId, camara)) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .header(HttpHeaders.RETRY_AFTER, "5").build();
        }
        StreamingResponseBody cuerpo = salida -> {
            try {
                long visto = 0;
                VideoRelayService.Cuadro primero = relay.vigente(empresaId, camara);
                if (primero != null) {
                    escribir(salida, primero);
                    visto = primero.numero();
                }
                while (!Thread.currentThread().isInterrupted()) {
                    VideoRelayService.Cuadro cuadro = relay.esperar(empresaId, camara, visto, SIN_CUADROS);
                    if (cuadro == null) {
                        break; // la cámara se detuvo: la web reintenta sola
                    }
                    escribir(salida, cuadro);
                    visto = cuadro.numero();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                // el espectador cerró la página
            } finally {
                relay.salir(empresaId, camara);
            }
        };
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, "multipart/x-mixed-replace; boundary=" + LIMITE)
                .header(HttpHeaders.CACHE_CONTROL, "no-store, no-cache, must-revalidate")
                .header("X-Accel-Buffering", "no")
                .header("X-Content-Type-Options", "nosniff")
                .body(cuerpo);
    }

    static byte[] cabeceraParte(VideoRelayService.Cuadro cuadro) {
        return ("--" + LIMITE + "\r\nContent-Type: image/jpeg\r\nContent-Length: " + cuadro.jpeg().length
                + "\r\nX-Ts: " + cuadro.ts() + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
    }

    private static void escribir(OutputStream salida, VideoRelayService.Cuadro cuadro) throws IOException {
        salida.write(cabeceraParte(cuadro));
        salida.write(cuadro.jpeg());
        salida.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        salida.flush();
    }
}
