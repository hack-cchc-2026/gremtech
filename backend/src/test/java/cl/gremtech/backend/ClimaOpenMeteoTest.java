package cl.gremtech.backend;

import cl.gremtech.backend.clima.ClimaActualizadoEvent;
import cl.gremtech.backend.clima.ClimaController;
import cl.gremtech.backend.clima.ClimaHoraDto;
import cl.gremtech.backend.clima.ClimaManualRequest;
import cl.gremtech.backend.clima.ClimaService;
import cl.gremtech.backend.clima.OpenMeteoClient;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.GlobalExceptionHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ClimaOpenMeteoTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    void openMeteoClient_parseaFechaExactaYAcotaHumedadYUsaLocalePunto() throws IOException {
        AtomicReference<String> queryCapturada = new AtomicReference<>();
        String body = crearPayloadDosDias("2026-05-10", 22.0, "2026-05-11", 25.0, true);
        String baseUrl = iniciarServidor(200, body, new AtomicInteger(), queryCapturada);

        Locale localeOriginal = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("es-CL"));
            OpenMeteoClient client = new OpenMeteoClient(
                    objectMapper, baseUrl, -33.4086, -70.5673, "America/Santiago", 2000, 2000, true
            );

            Optional<OpenMeteoClient.PronosticoResultado> resultado = client.obtenerPronostico("2026-05-11");

            assertThat(resultado).isPresent();
            assertThat(resultado.get().fechaPronostico()).isEqualTo("2026-05-11");
            List<ClimaHoraDto> horas = resultado.get().horas();
            assertThat(horas).hasSize(10);
            assertThat(horas.getFirst().hora()).isEqualTo(8);
            assertThat(horas.getFirst().temperaturaC()).isEqualTo(25.0);
            assertThat(horas.getFirst().humedad()).isEqualTo(100.0);
            assertThat(horas.getLast().hora()).isEqualTo(17);
            assertThat(horas.getLast().humedad()).isEqualTo(0.0);
            assertThat(queryCapturada.get())
                    .contains("latitude=-33.4086")
                    .contains("longitude=-70.5673")
                    .contains("forecast_days=2");
        } finally {
            Locale.setDefault(localeOriginal);
        }
    }

    @Test
    void openMeteoClient_cuandoFechaSolicitadaNoExisteUsaPrimerDiaRealDisponible() throws IOException {
        String body = crearPayloadDosDias("2026-05-10", 19.0, "2026-05-11", 27.0, false);
        String baseUrl = iniciarServidor(200, body, new AtomicInteger(), new AtomicReference<>());

        OpenMeteoClient client = new OpenMeteoClient(
                objectMapper, baseUrl, -33.4086, -70.5673, "America/Santiago", 2000, 2000, true
        );

        Optional<OpenMeteoClient.PronosticoResultado> resultado = client.obtenerPronostico("2026-12-19");

        assertThat(resultado).isPresent();
        assertThat(resultado.get().fechaPronostico()).isEqualTo("2026-05-10");
        assertThat(resultado.get().horas()).hasSize(10);
        assertThat(resultado.get().horas().getFirst().temperaturaC()).isEqualTo(19.0);
    }

    @Test
    void climaService_cacheTtlEvitaLlamadasRepetidasYRefrescarInvalidaCache() throws IOException {
        AtomicInteger hits = new AtomicInteger();
        AtomicReference<String> respuestaActual = new AtomicReference<>(
                crearPayloadDosDias("2026-05-10", 20.0, "2026-05-11", 21.0, false)
        );
        String baseUrl = iniciarServidorDinamico(hits, respuestaActual);

        OpenMeteoClient client = new OpenMeteoClient(
                objectMapper, baseUrl, -33.4086, -70.5673, "America/Santiago", 2000, 2000, true
        );
        ClimaService service = new ClimaService(client, event -> {}, 15);

        Map<String, Object> r1 = service.obtenerResumenClima("2026-05-10");
        List<Map<String, Object>> motor = service.obtenerClimaParaMotor("2026-05-10");
        assertThat(hits.get()).isEqualTo(1);
        assertThat(r1.get("fuente")).isEqualTo("open-meteo");
        assertThat(motor).hasSize(10);

        respuestaActual.set(crearPayloadDosDias("2026-05-10", 31.0, "2026-05-11", 32.0, false));
        Map<String, Object> r2 = service.refrescarPronostico("2026-05-10");
        assertThat(hits.get()).isEqualTo(2);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> clima = (List<Map<String, Object>>) r2.get("clima");
        assertThat(clima.getFirst().get("temperatura_c")).isEqualTo(31.0);
    }

    @Test
    void climaService_fallbackCuandoError500ODeshabilitado() throws IOException {
        AtomicInteger hits = new AtomicInteger();
        String baseUrl = iniciarServidor(500, "{\"error\":true}", hits, new AtomicReference<>());

        OpenMeteoClient clientError = new OpenMeteoClient(
                objectMapper, baseUrl, -33.4086, -70.5673, "America/Santiago", 2000, 2000, true
        );
        ClimaService serviceError = new ClimaService(clientError, event -> {}, 15);

        Map<String, Object> resumen500 = serviceError.obtenerResumenClima(null);
        serviceError.obtenerClimaParaMotor(null);
        assertThat(hits.get()).isEqualTo(1);
        assertThat(resumen500.get("fuente")).isEqualTo("fallback_verano");
        assertThat(resumen500.get("fuente_base")).isEqualTo("fallback_verano");
        assertThat(resumen500.get("fecha_pronostico")).isNull();

        OpenMeteoClient clientDisabled = new OpenMeteoClient(
                objectMapper, baseUrl, -33.4086, -70.5673, "America/Santiago", 2000, 2000, false
        );
        ClimaService serviceDisabled = new ClimaService(clientDisabled, event -> {}, 15);

        Map<String, Object> resumenDisabled = serviceDisabled.obtenerResumenClima("2026-05-10");
        assertThat(hits.get()).isEqualTo(1);
        assertThat(resumenDisabled.get("fuente")).isEqualTo("fallback_verano");
    }

    @Test
    @SuppressWarnings("unchecked")
    void climaService_overrideParcialGlobalYLimpiezaPublicanEvento() {
        List<Object> eventos = new ArrayList<>();
        ApplicationEventPublisher publisher = eventos::add;
        OpenMeteoClient clientDisabled = new OpenMeteoClient(
                objectMapper, "http://127.0.0.1:1", -33.4086, -70.5673, "America/Santiago", 1000, 1000, false
        );
        ClimaService service = new ClimaService(clientDisabled, publisher, 15);

        Map<String, Object> parcial = service.registrarOverrideManual(new ClimaManualRequest(36.0, 50.0, 14));
        assertThat(parcial.get("fuente")).isEqualTo("fallback_verano+manual");
        assertThat(parcial.get("override_manual_activo")).isEqualTo(true);
        assertThat((List<Integer>) parcial.get("horas_override")).containsExactly(14);
        assertThat(parcial.get("alerta_calor")).isEqualTo("calor_30");

        Map<String, Object> global = service.registrarOverrideManual(new ClimaManualRequest(31.0, 45.0, null));
        assertThat(global.get("fuente")).isEqualTo("manual");
        assertThat((List<Integer>) global.get("horas_override")).containsExactly(8, 9, 10, 11, 12, 13, 14, 15, 16, 17);
        assertThat(global.get("alerta_calor")).isEqualTo("calor_28");

        Map<String, Object> limpio = service.limpiarOverrideManual();
        assertThat(limpio.get("fuente")).isEqualTo("fallback_verano");
        assertThat(limpio.get("override_manual_activo")).isEqualTo(false);
        assertThat((List<Integer>) limpio.get("horas_override")).isEmpty();

        assertThat(eventos).hasSize(3);
        assertThat(eventos).allMatch(e -> e instanceof ClimaActualizadoEvent ev && "clima".equals(ev.motivo()) && ev.fecha() == null);
    }

    @Test
    void climaService_validaRangosOverrideManual() {
        OpenMeteoClient clientDisabled = new OpenMeteoClient(
                objectMapper, "http://127.0.0.1:1", -33.4086, -70.5673, "America/Santiago", 1000, 1000, false
        );
        ClimaService service = new ClimaService(clientDisabled, event -> {}, 15);

        assertThatThrownBy(() -> service.registrarOverrideManual(new ClimaManualRequest(-21.0, 40.0, 10)))
                .isInstanceOf(EventoValidacionException.class);
        assertThatThrownBy(() -> service.registrarOverrideManual(new ClimaManualRequest(61.0, 40.0, 10)))
                .isInstanceOf(EventoValidacionException.class);
        assertThatThrownBy(() -> service.registrarOverrideManual(new ClimaManualRequest(Double.NaN, 40.0, 10)))
                .isInstanceOf(EventoValidacionException.class);
        assertThatThrownBy(() -> service.registrarOverrideManual(new ClimaManualRequest(25.0, -1.0, 10)))
                .isInstanceOf(EventoValidacionException.class);
        assertThatThrownBy(() -> service.registrarOverrideManual(new ClimaManualRequest(25.0, 101.0, 10)))
                .isInstanceOf(EventoValidacionException.class);
        assertThatThrownBy(() -> service.registrarOverrideManual(new ClimaManualRequest(25.0, 50.0, 7)))
                .isInstanceOf(EventoValidacionException.class);
        assertThatThrownBy(() -> service.registrarOverrideManual(new ClimaManualRequest(25.0, 50.0, 18)))
                .isInstanceOf(EventoValidacionException.class);
        assertThatThrownBy(() -> service.registrarOverrideManual(new ClimaManualRequest(null, null, null)))
                .isInstanceOf(EventoValidacionException.class);
    }

    @Test
    void calcularTgbhYContratoMotor() {
        assertThat(ClimaService.calcularTgbh(30.0, 40.0)).isCloseTo(27.6, within(0.15));

        OpenMeteoClient clientDisabled = new OpenMeteoClient(
                objectMapper, "http://127.0.0.1:1", -33.4086, -70.5673, "America/Santiago", 1000, 1000, false
        );
        ClimaService service = new ClimaService(clientDisabled, event -> {}, 15);

        List<Map<String, Object>> climaMotor = service.obtenerClimaParaMotor(null);
        assertThat(climaMotor).hasSize(10);
        for (int i = 0; i < climaMotor.size(); i++) {
            Map<String, Object> item = climaMotor.get(i);
            assertThat(item.keySet()).isEqualTo(Set.of("hora", "temperatura_c", "humedad"));
            assertThat(item.get("hora")).isEqualTo(8 + i);
        }
    }

    @Test
    void climaController_endpointsRestYValidacion400() throws Exception {
        OpenMeteoClient clientDisabled = new OpenMeteoClient(
                objectMapper, "http://127.0.0.1:1", -33.4086, -70.5673, "America/Santiago", 1000, 1000, false
        );
        ClimaService service = new ClimaService(clientDisabled, event -> {}, 15);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new ClimaController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mockMvc.perform(get("/api/clima"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fuente", is("fallback_verano")))
                .andExpect(jsonPath("$.ubicacion.nombre", is("Las Condes (CChC)")))
                .andExpect(jsonPath("$.clima", hasSize(10)));

        mockMvc.perform(post("/api/clima/manual")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"temperatura_c\":35.0,\"humedad\":40.0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fuente", is("manual")))
                .andExpect(jsonPath("$.override_manual_activo", is(true)))
                .andExpect(jsonPath("$.alerta_calor", is("calor_30")));

        mockMvc.perform(post("/api/clima/manual")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"temperatura_c\":90.0,\"humedad\":120.0,\"hora\":22}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok", is(false)))
                .andExpect(jsonPath("$.codigo", is("ERROR_VALIDACION")))
                .andExpect(jsonPath("$.errores", hasSize(3)));

        mockMvc.perform(delete("/api/clima/manual"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.override_manual_activo", is(false)));

        mockMvc.perform(post("/api/clima/refrescar"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fuente", is("fallback_verano")))
                .andExpect(jsonPath("$.clima", hasSize(10)));
    }

    private String iniciarServidor(
            int statusCode,
            String responseBody,
            AtomicInteger hits,
            AtomicReference<String> queryCapturada
    ) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/forecast", exchange -> {
            hits.incrementAndGet();
            queryCapturada.set(exchange.getRequestURI().getRawQuery());
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(statusCode, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private String iniciarServidorDinamico(AtomicInteger hits, AtomicReference<String> responseBody) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/forecast", exchange -> {
            hits.incrementAndGet();
            byte[] bytes = responseBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private String crearPayloadDosDias(
            String fecha1,
            double tempBase1,
            String fecha2,
            double tempBase2,
            boolean incluirExtremosHumedad
    ) {
        List<String> times = new ArrayList<>();
        List<String> temps = new ArrayList<>();
        List<String> hums = new ArrayList<>();

        agregarDia(times, temps, hums, fecha1, tempBase1, false);
        agregarDia(times, temps, hums, fecha2, tempBase2, incluirExtremosHumedad);

        return """
                {
                  "hourly": {
                    "time": [%s],
                    "temperature_2m": [%s],
                    "relative_humidity_2m": [%s]
                  }
                }
                """.formatted(
                String.join(",", times),
                String.join(",", temps),
                String.join(",", hums)
        );
    }

    private void agregarDia(
            List<String> times,
            List<String> temps,
            List<String> hums,
            String fecha,
            double tempBase,
            boolean incluirExtremosHumedad
    ) {
        for (int hora = 0; hora <= 23; hora++) {
            times.add("\"" + fecha + String.format(Locale.US, "T%02d:00", hora) + "\"");
            temps.add(String.format(Locale.US, "%.1f", tempBase + (hora == 8 ? 0.0 : (hora - 8) * 0.5)));
            if (incluirExtremosHumedad && hora == 8) {
                hums.add("120.0");
            } else if (incluirExtremosHumedad && hora == 17) {
                hums.add("-5.0");
            } else {
                hums.add(String.format(Locale.US, "%.1f", 45.0));
            }
        }
    }
}
