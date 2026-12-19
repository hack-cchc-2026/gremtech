package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.RecursoNoEncontradoException;
import cl.gremtech.backend.common.ValidationFieldError;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api")
public class TrabajadorController {

    private static final int QR_SIZE = 320;
    private static final String ALCANCE_DEFAULT = "Demo Hack CChC 2026, sin grabación de video";

    private final TrabajadorRepository trabajadorRepository;

    public TrabajadorController(TrabajadorRepository trabajadorRepository) {
        this.trabajadorRepository = trabajadorRepository;
    }

    @GetMapping("/trabajadores")
    public List<TrabajadorResponse> listarTrabajadores() {
        return trabajadorRepository.findAll(Sort.by(Sort.Direction.ASC, "id")).stream()
                .map(TrabajadorResponse::fromEntity)
                .toList();
    }

    @PostMapping("/trabajadores")
    public ResponseEntity<TrabajadorResponse> crearTrabajador(@RequestBody CrearTrabajadorRequest request) {
        List<ValidationFieldError> errores = new ArrayList<>();
        if (request == null) {
            errores.add(new ValidationFieldError("body", null, "El cuerpo de la solicitud es obligatorio"));
            throw new EventoValidacionException(errores);
        }
        String id = request.id() == null ? null : request.id().trim();
        String alias = request.alias() == null ? null : request.alias().trim();
        String rol = request.rol() == null ? null : request.rol().trim();
        String cuadrilla = (request.cuadrilla() == null || request.cuadrilla().isBlank())
                ? null : request.cuadrilla().trim();

        if (id == null || id.isBlank()) {
            errores.add(new ValidationFieldError("id", request.id(), "El campo 'id' es obligatorio"));
        }
        if (alias == null || alias.isBlank()) {
            errores.add(new ValidationFieldError("alias", request.alias(), "El campo 'alias' es obligatorio"));
        }
        if (rol == null || rol.isBlank() || !ContratoConstantes.ROLES_VALIDOS.contains(rol)) {
            errores.add(new ValidationFieldError(
                    "rol",
                    request.rol(),
                    "Rol invalido. Valores permitidos: " + ContratoConstantes.ROLES_VALIDOS
            ));
        }
        if (!errores.isEmpty()) {
            throw new EventoValidacionException("Error de validacion en trabajador", errores);
        }

        TrabajadorEntity entity = trabajadorRepository.findById(id).orElseGet(TrabajadorEntity::new);
        entity.setId(id);
        entity.setAlias(alias);
        entity.setRol(rol);
        entity.setCuadrilla(cuadrilla);

        TrabajadorEntity saved = trabajadorRepository.save(entity);
        return ResponseEntity.status(HttpStatus.CREATED).body(TrabajadorResponse.fromEntity(saved));
    }

    @PostMapping("/trabajadores/{id}/consentimiento")
    public TrabajadorResponse registrarConsentimiento(
            @PathVariable String id,
            @RequestBody(required = false) ConsentimientoRequest request
    ) {
        TrabajadorEntity entity = trabajadorRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Trabajador no encontrado: " + id));

        String firmadoPor = (request != null && request.firmadoPor() != null && !request.firmadoPor().isBlank())
                ? request.firmadoPor().trim()
                : (entity.getAlias() != null && !entity.getAlias().isBlank() ? entity.getAlias() : id);

        String alcance = (request != null && request.alcance() != null && !request.alcance().isBlank())
                ? request.alcance().trim()
                : ALCANCE_DEFAULT;

        LocalDate fecha;
        if (request != null && request.fecha() != null && !request.fecha().isBlank()) {
            try {
                fecha = LocalDate.parse(request.fecha().trim());
            } catch (DateTimeParseException ex) {
                throw new EventoValidacionException(
                        "Fecha de consentimiento invalida",
                        List.of(new ValidationFieldError("fecha", request.fecha(), "Debe tener formato YYYY-MM-DD"))
                );
            }
        } else {
            fecha = LocalDate.now(ContratoConstantes.ZONA_CHILE);
        }

        entity.setConsentimiento(true);
        entity.setFirmadoPor(firmadoPor);
        entity.setAlcanceConsentimiento(alcance);
        entity.setFechaConsentimiento(fecha);
        entity.setRevocadoEn(null);

        TrabajadorEntity saved = trabajadorRepository.save(entity);
        return TrabajadorResponse.fromEntity(saved);
    }

    @DeleteMapping("/trabajadores/{id}/consentimiento")
    public TrabajadorResponse revocarConsentimiento(@PathVariable String id) {
        TrabajadorEntity entity = trabajadorRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Trabajador no encontrado: " + id));

        entity.setConsentimiento(false);
        entity.setRevocadoEn(OffsetDateTime.now(ContratoConstantes.ZONA_CHILE));

        TrabajadorEntity saved = trabajadorRepository.save(entity);
        return TrabajadorResponse.fromEntity(saved);
    }

    @GetMapping(value = "/trabajadores/{id}/qr", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> obtenerQr(@PathVariable String id) {
        if (!trabajadorRepository.existsById(id)) {
            throw new RecursoNoEncontradoException("Trabajador no encontrado: " + id);
        }
        String contenido = "TRAB:" + id;
        try {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix matrix = writer.encode(contenido, BarcodeFormat.QR_CODE, QR_SIZE, QR_SIZE);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            MatrixToImageWriter.writeToStream(matrix, "PNG", output);
            return ResponseEntity.ok()
                    .contentType(MediaType.IMAGE_PNG)
                    .body(output.toByteArray());
        } catch (WriterException | IOException ex) {
            throw new IllegalStateException("No se pudo generar el codigo QR para " + id, ex);
        }
    }

    @GetMapping("/consentimientos/vigentes")
    public ConsentimientosVigentesResponse obtenerConsentimientosVigentes() {
        List<String> codigos = trabajadorRepository.findByConsentimientoTrueOrderByIdAsc().stream()
                .map(t -> "TRAB:" + t.getId())
                .toList();
        return new ConsentimientosVigentesResponse(ContratoConstantes.nowIso(), codigos);
    }
}
