package cl.gremtech.backend.evento;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record EventoObservacionRequest(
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

    public record PersonaObservadaDto(
            Integer track,
            String trabajador,
            String rol,
            Boolean consentimiento,
            Boolean casco,
            @JsonProperty("color_casco") String colorCasco,
            Boolean chaleco,
            @JsonProperty("cerca_de") List<String> cercaDe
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
