package cl.gremtech.backend;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "gremtech.multiempresa.estricto=true")
class MultiempresaEstrictoTest {

    private static final String HEADER_EMPRESA = "X-Empresa";

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Test
    void sinHeaderEmpresa_retorna400EmpresaRequerida() throws Exception {
        String observacionJson = readEjemploObservacion();

        mockMvc.perform(get("/api/alertas"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("EMPRESA_REQUERIDA"));

        mockMvc.perform(get("/api/trabajadores"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("EMPRESA_REQUERIDA"));

        mockMvc.perform(post("/api/eventos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(observacionJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("EMPRESA_REQUERIDA"));
    }

    @Test
    void wsSinParametroEmpresa_rechazaHandshakeCon400() {
        URI uri = URI.create("ws://127.0.0.1:" + port + "/ws/obra");
        assertThatThrownBy(() -> httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(uri, new WebSocket.Listener() {})
                .get(5, TimeUnit.SECONDS))
                .satisfies(ex -> {
                    Throwable cause = unwrapCause(ex);
                    assertThat(cause)
                            .as("Esperaba WebSocketHandshakeException con status 400 sin ?empresa=")
                            .isInstanceOf(WebSocketHandshakeException.class);
                    assertThat(((WebSocketHandshakeException) cause).getResponse().statusCode()).isEqualTo(400);
                });
    }

    @Test
    void rutasExentasSinHeaderEmpresa_retornan200() throws Exception {
        mockMvc.perform(get("/api/empresas"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItems("EMP-01", "EMP-02")));

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void conHeaderEmpresaValida_retorna200() throws Exception {
        mockMvc.perform(get("/api/trabajadores").header(HEADER_EMPRESA, "EMP-01"))
                .andExpect(status().isOk());
    }

    @Test
    void conHeaderEmpresaDesconocida_retorna404() throws Exception {
        mockMvc.perform(get("/api/trabajadores").header(HEADER_EMPRESA, "EMP-99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("EMPRESA_NO_ENCONTRADA"));
    }

    private static Throwable unwrapCause(Throwable ex) {
        Throwable current = ex;
        while ((current instanceof ExecutionException || current instanceof CompletionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static String readEjemploObservacion() throws IOException {
        Path p1 = Path.of("../docs/ejemplos/observacion.json").toAbsolutePath().normalize();
        Path file = Files.exists(p1) ? p1 : Path.of("docs/ejemplos/observacion.json").toAbsolutePath().normalize();
        return Files.readString(file, StandardCharsets.UTF_8);
    }
}
