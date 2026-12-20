package cl.gremtech.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.video.VideoRelayService;

/** La visión sube el video censurado una vez y todos los que abren la web lo reciben, por empresa. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class VideoRelayIntegrationTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, (byte) 0xFF, (byte) 0xD9};

    @Autowired
    private MockMvc mvc;

    @Autowired
    private VideoRelayService relay;

    @Test
    void cuadroDeLaVisionQuedaParaLaEmpresaQueLoMando() throws Exception {
        mvc.perform(post("/api/video/casco/cuadro")
                        .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01")
                        .header("X-Ts", "2026-12-20T11:00:00.000-03:00")
                        .contentType(MediaType.IMAGE_JPEG)
                        .content(JPEG))
                .andExpect(status().isNoContent());

        VideoRelayService.Cuadro cuadro = relay.esperar("EMP-01", "casco", 0, Duration.ofSeconds(1));
        assertThat(cuadro).isNotNull();
        assertThat(cuadro.jpeg()).isEqualTo(JPEG);
        assertThat(cuadro.ts()).isEqualTo("2026-12-20T11:00:00.000-03:00");
        assertThat(relay.esperar("EMP-02", "casco", 0, Duration.ofMillis(50))).isNull();

        mvc.perform(get("/api/video/estado").header(ContratoConstantes.HEADER_EMPRESA, "EMP-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.casco.en_vivo", is(true)))
                .andExpect(jsonPath("$.casco.espectadores", is(0)));
        mvc.perform(get("/api/video/estado").header(ContratoConstantes.HEADER_EMPRESA, "EMP-02"))
                .andExpect(jsonPath("$.casco.en_vivo", is(false)));
    }

    @Test
    void rechazaLoQueNoEsJpegYCamarasDesconocidas() throws Exception {
        mvc.perform(post("/api/video/casco/cuadro")
                        .contentType(MediaType.IMAGE_JPEG)
                        .content(new byte[] {1, 2, 3, 4, 5}))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/video/dron/cuadro")
                        .contentType(MediaType.IMAGE_JPEG)
                        .content(JPEG))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/video/dron")).andExpect(status().isNotFound());
    }

    @Test
    void laTransmisionEsMjpegConElMismoSeparadorQueLaVision() throws Exception {
        mvc.perform(post("/api/video/altura/cuadro")
                        .header(ContratoConstantes.HEADER_EMPRESA, "EMP-01")
                        .contentType(MediaType.IMAGE_JPEG)
                        .content(JPEG))
                .andExpect(status().isNoContent());
        mvc.perform(get("/area-camera-stream").header(ContratoConstantes.HEADER_EMPRESA, "EMP-01"))
                .andExpect(status().isOk())
                .andExpect(result -> assertThat(result.getResponse().getHeader("Content-Type"))
                        .startsWith("multipart/x-mixed-replace; boundary=gremtechcuadro"));
    }
}
