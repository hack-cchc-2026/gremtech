package cl.gremtech.backend.normativa;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** El RAG del motor se usa si responde con evidencia; si no, vacío (y el backend busca por palabras). */
class NormativaRagMotorTest {

    private HttpServer motor;
    private String url;
    private final AtomicInteger estado = new AtomicInteger(200);
    private final AtomicReference<String> cuerpo = new AtomicReference<>("{}");
    private final AtomicReference<String> recibido = new AtomicReference<>();

    @BeforeEach
    void iniciar() throws Exception {
        motor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        com.sun.net.httpserver.HttpHandler responder = ex -> {
            recibido.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] b = cuerpo.get().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(estado.get(), b.length);
            ex.getResponseBody().write(b);
            ex.close();
        };
        motor.createContext("/buscar_normativa", responder);
        motor.createContext("/plan_accion", responder);
        motor.start();
        url = "http://127.0.0.1:" + motor.getAddress().getPort();
    }

    @AfterEach
    void detener() {
        motor.stop(0);
    }

    private NormativaRagMotor cliente(boolean habilitado) {
        return new NormativaRagMotor(JsonMapper.builder().build(), url, habilitado, 2000);
    }

    @Test
    void conEvidenciaDevuelveCitasConDocumentoYPagina() {
        cuerpo.set("""
                {"evidencia_suficiente": true, "consulta": "altura", "mensaje": "ok",
                 "fragmentos": [
                   {"documento": "Decreto 594.pdf", "texto": "Artículo 53. El empleador deberá proporcionar...", "pagina_desde": 12, "pagina_hasta": 12, "distancia": 0.21},
                   {"documento": "guia alturas.pdf", "texto": "Arnés de seguridad", "pagina_desde": 3, "pagina_hasta": 4, "distancia": 0.3}
                 ]}
                """);
        List<Map<String, Object>> citas = cliente(true).buscar("trabajo en altura", 3).orElseThrow();
        assertThat(citas).hasSize(2);
        assertThat(citas.get(0)).containsEntry("fuente", "Decreto 594").containsEntry("referencia", "pág. 12");
        assertThat(citas.get(0).get("fragmento").toString()).startsWith("Artículo 53");
        assertThat(citas.get(1)).containsEntry("referencia", "págs. 3-4");
        assertThat(recibido.get()).contains("\"consulta\":\"trabajo en altura\"").contains("\"limite\":3");
    }

    @Test
    void sinEvidenciaDevuelveVacio() {
        cuerpo.set("{\"evidencia_suficiente\": false, \"fragmentos\": []}");
        assertThat(cliente(true).buscar("nada", 3)).isEmpty();
    }

    @Test
    void ragApagadoOSinBase503DevuelveVacio() {
        estado.set(503);
        cuerpo.set("{\"detail\": \"RAG no disponible: RAG desactivado\"}");
        assertThat(cliente(true).buscar("altura", 3)).isEmpty();
    }

    @Test
    void motorCaidoDevuelveVacio() {
        motor.stop(0);
        assertThat(cliente(true).buscar("altura", 3)).isEmpty();
    }

    @Test
    void planAccionDevuelveLasMedidasTextualesConDocumentoYPagina() {
        cuerpo.set("""
                {"evidencia_suficiente": true, "consulta": "casco",
                 "medidas": [
                   {"medida": "Artículo 53. El empleador deberá proporcionar los elementos de protección personal.", "documento": "Decreto 594.pdf", "pagina_desde": 12, "pagina_hasta": 12}
                 ]}
                """);
        List<Map<String, Object>> medidas = cliente(true).planAccion("uso de casco", 3).orElseThrow();
        assertThat(medidas).hasSize(1);
        assertThat(medidas.get(0)).containsEntry("fuente", "Decreto 594").containsEntry("referencia", "pág. 12");
        assertThat(medidas.get(0).get("fragmento").toString()).contains("deberá proporcionar");
    }

    @Test
    void planAccionSinMedidasOMotorCaidoDevuelveVacio() {
        cuerpo.set("{\"evidencia_suficiente\": false, \"medidas\": []}");
        assertThat(cliente(true).planAccion("nada", 3)).isEmpty();
        motor.stop(0);
        assertThat(cliente(true).planAccion("altura", 3)).isEmpty();
    }

    @Test
    void deshabilitadoNiSiquieraLlamaAlMotor() {
        assertThat(cliente(false).buscar("altura", 3)).isEmpty();
        assertThat(recibido.get()).isNull();
    }
}
