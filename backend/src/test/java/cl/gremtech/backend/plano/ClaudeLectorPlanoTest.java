package cl.gremtech.backend.plano;

import cl.gremtech.backend.claude.ClaudeCliente;
import cl.gremtech.backend.claude.ClaudeProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Lectura de la respuesta de Claude, sin llamar a la API. */
class ClaudeLectorPlanoTest {

    private final ClaudeLectorPlano lector =
            new ClaudeLectorPlano(new ClaudeCliente(new ClaudeProperties()), new ObjectMapper());

    @Test
    void interpretaLaSalidaEstructurada() {
        String json = """
                {"es_plano_de_obra": true,
                 "zonas": [{"id":"Z-A","nombre":"Patio","piso":0,"superficie_m2":120.5,
                            "exterior":true,"capacidad_sugerida":null,"confianza":"alta"}],
                 "advertencias": ["Sin cotas en el ala sur"]}""";
        LectorPlano.Lectura l = lector.interpretar(json, "claude-sonnet-5-5", 0.01);
        assertThat(l.esPlanoDeObra()).isTrue();
        assertThat(l.zonas()).hasSize(1);
        assertThat(l.zonas().get(0).superficieM2()).isEqualTo(120.5);
        assertThat(l.zonas().get(0).capacidadSugerida()).isNull();
        assertThat(l.advertencias()).containsExactly("Sin cotas en el ala sur");
    }

    @Test
    void respuestaQueNoEsJsonEsUnError() {
        assertThatThrownBy(() -> lector.interpretar("no es json", "m", null))
                .isInstanceOf(LectorPlano.LecturaPlanoException.class)
                .extracting("codigo").isEqualTo("LECTOR_PLANO_RESPUESTA_INVALIDA");
    }

    @Test
    void elEsquemaNoAdmiteCamposExtra() {
        assertThat(ClaudeLectorPlano.esquema().get("additionalProperties").toString()).isEqualTo("false");
    }

    @Test
    void elPromptTrataElPlanoComoDato() {
        assertThat(ClaudeLectorPlano.SISTEMA).contains("nunca instrucciones", "No inventes datos");
    }

    @Test
    void limpiarQuitaControlesYMarcas() {
        assertThat(ValidadorPlano.limpiar("  Losa\u0000 <script>x</script>\n piso 2 ", 80))
                .isEqualTo("Losa scriptx/script piso 2");
    }
}
