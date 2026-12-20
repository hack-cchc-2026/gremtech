package cl.gremtech.backend.video;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.springframework.stereotype.Service;

/**
 * Reparte el video ya censurado que manda la visión (contrato: {@code POST /api/video/{camara}/cuadro}).
 *
 * <p>La visión sube cada cuadro una sola vez y aquí se guarda solo el último, por empresa y cámara:
 * todos los que abren la web reciben el mismo video sin que el equipo de la cámara mande una copia
 * por persona. Nada se guarda en disco ni en la base. El video sin censura nunca sale del equipo
 * de la visión.</p>
 */
@Service
public class VideoRelayService {

    /** Cámaras que la web conoce: la del casco (terreno) y la de altura (área). */
    public static final Set<String> CAMARAS = Set.of("casco", "altura");
    public static final int MAX_BYTES_CUADRO = 1_500_000;
    public static final int MAX_ESPECTADORES = 60;
    /** Un cuadro más viejo que esto no se muestra al entrar: la cámara está detenida. */
    public static final Duration VIGENCIA = Duration.ofSeconds(5);

    public record Cuadro(long numero, byte[] jpeg, String ts, Instant recibido) {
    }

    static final class Canal {
        private final ReentrantLock candado = new ReentrantLock();
        private final Condition nuevo = candado.newCondition();
        private Cuadro ultimo;
        private long numero;
        final AtomicInteger espectadores = new AtomicInteger();

        void publicar(byte[] jpeg, String ts, Instant ahora) {
            candado.lock();
            try {
                // La visión sube con varios hilos en paralelo: un cuadro que llega tarde no pisa a uno más nuevo.
                if (ultimo != null && ts != null && ultimo.ts() != null && ts.length() == ultimo.ts().length()
                        && ts.compareTo(ultimo.ts()) < 0) {
                    return;
                }
                numero++;
                ultimo = new Cuadro(numero, jpeg, ts, ahora);
                nuevo.signalAll();
            } finally {
                candado.unlock();
            }
        }

        Cuadro ultimo() {
            candado.lock();
            try {
                return ultimo;
            } finally {
                candado.unlock();
            }
        }

        Cuadro esperar(long visto, Duration espera) throws InterruptedException {
            long nanos = espera.toNanos();
            candado.lock();
            try {
                while (ultimo == null || ultimo.numero() <= visto) {
                    if (nanos <= 0) {
                        return null;
                    }
                    nanos = nuevo.awaitNanos(nanos);
                }
                return ultimo;
            } finally {
                candado.unlock();
            }
        }
    }

    private final Map<String, Canal> canales = new ConcurrentHashMap<>();

    private Canal canal(String empresaId, String camara) {
        return canales.computeIfAbsent(empresaId + ":" + camara, k -> new Canal());
    }

    public static boolean esJpeg(byte[] datos) {
        return datos != null && datos.length > 4
                && (datos[0] & 0xFF) == 0xFF && (datos[1] & 0xFF) == 0xD8;
    }

    public void publicar(String empresaId, String camara, byte[] jpeg, String ts) {
        canal(empresaId, camara).publicar(jpeg, ts, Instant.now());
    }

    /** El último cuadro si todavía está vigente, para mostrar algo apenas se entra. */
    public Cuadro vigente(String empresaId, String camara) {
        Cuadro ultimo = canal(empresaId, camara).ultimo();
        if (ultimo == null || ultimo.recibido().isBefore(Instant.now().minus(VIGENCIA))) {
            return null;
        }
        return ultimo;
    }

    /** El cuadro siguiente a {@code visto}, o null si no llegó ninguno en {@code espera}. */
    public Cuadro esperar(String empresaId, String camara, long visto, Duration espera) throws InterruptedException {
        return canal(empresaId, camara).esperar(visto, espera);
    }

    /** Ocupa un lugar de espectador; false si ya hay {@link #MAX_ESPECTADORES}. */
    public boolean entrar(String empresaId, String camara) {
        AtomicInteger n = canal(empresaId, camara).espectadores;
        if (n.incrementAndGet() > MAX_ESPECTADORES) {
            n.decrementAndGet();
            return false;
        }
        return true;
    }

    public void salir(String empresaId, String camara) {
        canal(empresaId, camara).espectadores.decrementAndGet();
    }

    public Map<String, Object> estado(String empresaId) {
        Map<String, Object> salida = new LinkedHashMap<>();
        for (String camara : CAMARAS.stream().sorted().toList()) {
            Canal c = canal(empresaId, camara);
            Cuadro ultimo = c.ultimo();
            Map<String, Object> datos = new LinkedHashMap<>();
            datos.put("en_vivo", ultimo != null && !ultimo.recibido().isBefore(Instant.now().minus(VIGENCIA)));
            datos.put("ultimo_ts", ultimo == null ? null : ultimo.ts());
            datos.put("segundos_desde_ultimo", ultimo == null ? null
                    : TimeUnit.MILLISECONDS.toSeconds(Duration.between(ultimo.recibido(), Instant.now()).toMillis()));
            datos.put("espectadores", c.espectadores.get());
            salida.put(camara, datos);
        }
        return salida;
    }
}
