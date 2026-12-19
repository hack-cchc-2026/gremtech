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
        AmbienteDto ambiente,
        @JsonProperty("zonas") List<ZonaVistaDto> zonas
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

    public record ZonaVistaDto(
            String zona,
            Integer personas,
            java.util.Map<String, Integer> maquinaria,
            List<String> peligros,
            @JsonProperty("altura_persona_px") Integer alturaPersonaPx,
            @JsonProperty("detalle_suficiente") Boolean detalleSuficiente
    ) {
    }
}
