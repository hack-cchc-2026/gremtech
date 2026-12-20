package cl.gremtech.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import cl.gremtech.backend.video.VideoRelayService;

/** La visión sube con varios hilos: un cuadro que llega tarde no debe pisar a uno más nuevo. */
class VideoRelayOrdenTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, 1, 2, 3, 4};

    @Test
    void unCuadroViejoQueLlegaTardeSeIgnora() throws Exception {
        VideoRelayService relay = new VideoRelayService();
        relay.publicar("EMP-01", "altura", JPEG, "2026-12-20T04:40:00.200-03:00");
        relay.publicar("EMP-01", "altura", JPEG, "2026-12-20T04:40:00.100-03:00");
        assertEquals("2026-12-20T04:40:00.200-03:00", relay.vigente("EMP-01", "altura").ts());
        assertNull(relay.esperar("EMP-01", "altura", relay.vigente("EMP-01", "altura").numero(), Duration.ofMillis(50)));
    }

    @Test
    void cuadrosEnOrdenYSinMarcaDeTiempoSiguenPasando() {
        VideoRelayService relay = new VideoRelayService();
        relay.publicar("EMP-01", "casco", JPEG, "2026-12-20T04:40:00.100-03:00");
        relay.publicar("EMP-01", "casco", JPEG, "2026-12-20T04:40:00.300-03:00");
        relay.publicar("EMP-01", "casco", JPEG, null);
        assertEquals(3, relay.vigente("EMP-01", "casco").numero());
    }
}
