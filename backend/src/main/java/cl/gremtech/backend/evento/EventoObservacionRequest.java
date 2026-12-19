package cl.gremtech.backend.evento;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

public record EventoObservacionRequest(
        String tipo,
        String ts,
        String camara,
        String fuente,
        String zona,
        Double fps,
        List<PersonaObservadaDto> personas,
        List<PeligroObservadoDto> peligros,
        AmbienteDto ambiente,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<ZonaAreaDto> zonas
) {

    public EventoObservacionRequest(
            String tipo,
            String ts,
            String camara,
            String fuente,
            String zona,
            Double fps,
            List<PersonaObservadaDto> personas,
            List<PeligroObservadoDto> peligros,
            AmbienteDto ambiente
    ) {
        this(tipo, ts, camara, fuente, zona, fps, personas, peligros, ambiente, null);
    }

    public record PersonaObservadaDto(
            Integer track,
            String trabajador,
            String rol,
            Boolean consentimiento,
            Boolean casco,
            @JsonProperty("color_casco") String colorCasco,
            Boolean chaleco,
            @JsonProperty("cerca_de") List<String> cercaDe,
            @JsonInclude(JsonInclude.Include.NON_NULL) EppPersonaDto epp
    ) {
        public PersonaObservadaDto(
                Integer track,
                String trabajador,
                String rol,
                Boolean consentimiento,
                Boolean casco,
                String colorCasco,
                Boolean chaleco,
                List<String> cercaDe
        ) {
            this(track, trabajador, rol, consentimiento, casco, colorCasco, chaleco, cercaDe, null);
        }
    }

    public record EppPersonaDto(
            Boolean casco,
            Boolean chaleco,
            Boolean guantes,
            Boolean lentes,
            Boolean calzado
    ) {
    }

    public record ZonaAreaDto(
            String zona,
            Integer personas,
            Map<String, Integer> maquinaria,
            List<String> peligros,
            @JsonProperty("altura_persona_px") Double alturaPersonaPx,
            @JsonProperty("detalle_suficiente") Boolean detalleSuficiente
    ) {
    }

    public record PeligroObservadoDto(
            String codigo,
            String fuente
    ) {
    }

    public record AmbienteDto(
            @JsonProperty("temperatura_c") Double temperaturaC,
            Double humedad,
            String fuente
    ) {
    }
}
