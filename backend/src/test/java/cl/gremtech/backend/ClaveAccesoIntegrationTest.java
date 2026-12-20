package cl.gremtech.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import cl.gremtech.backend.acceso.ClaveAccesoFilter;
import jakarta.servlet.http.Cookie;

/** Versión publicada: sin la clave no se ve ni se cambia nada; con ella, navegador y visión entran. */
@SpringBootTest(properties = "gremtech.acceso.clave=clave-de-prueba")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ClaveAccesoIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void sinClaveNoHayApiYElNavegadorVaALaPaginaDeAcceso() throws Exception {
        mvc.perform(get("/api/alertas")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/video/casco/cuadro").contentType(MediaType.IMAGE_JPEG).content(new byte[] {1}))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/").accept(MediaType.TEXT_HTML)).andExpect(redirectedUrl("/acceso"));
        mvc.perform(get("/acceso")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health"))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isNotEqualTo(401));
    }

    @Test
    void laVisionEntraConLaCabecera() throws Exception {
        mvc.perform(get("/api/alertas").header(ClaveAccesoFilter.CABECERA, "clave-de-prueba"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/alertas").header(ClaveAccesoFilter.CABECERA, "otra"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void elNavegadorEntraConLaCookieQueDejaLaClaveYLaCookieNoEsLaClave() throws Exception {
        mvc.perform(post("/acceso").param("clave", "equivocada")).andExpect(status().isUnauthorized());

        MvcResult entrada = mvc.perform(get("/acceso").param("clave", "clave-de-prueba")
                        .header("X-Forwarded-Proto", "https"))
                .andExpect(redirectedUrl("/"))
                .andExpect(cookie().httpOnly(ClaveAccesoFilter.COOKIE, true))
                .andExpect(cookie().secure(ClaveAccesoFilter.COOKIE, true))
                .andExpect(header().exists("Set-Cookie"))
                .andReturn();
        Cookie galleta = entrada.getResponse().getCookie(ClaveAccesoFilter.COOKIE);
        assertThat(galleta).isNotNull();
        assertThat(galleta.getValue()).doesNotContain("clave-de-prueba");

        mvc.perform(get("/api/alertas").cookie(galleta)).andExpect(status().isOk());
        mvc.perform(get("/api/alertas").cookie(new Cookie(ClaveAccesoFilter.COOKIE, "falsa")))
                .andExpect(status().isUnauthorized());
    }
}
