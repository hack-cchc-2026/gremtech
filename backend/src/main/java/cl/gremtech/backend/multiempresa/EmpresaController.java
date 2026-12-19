package cl.gremtech.backend.multiempresa;

import cl.gremtech.backend.common.RecursoNoEncontradoException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/empresas")
public class EmpresaController {

    private final EmpresaRegistryService empresaRegistryService;

    public EmpresaController(EmpresaRegistryService empresaRegistryService) {
        this.empresaRegistryService = empresaRegistryService;
    }

    @GetMapping
    public List<Map<String, String>> listarEmpresas() {
        return empresaRegistryService.listarEmpresas().stream()
                .map(info -> {
                    Map<String, String> item = new LinkedHashMap<>();
                    item.put("id", info.empresaId());
                    item.put("nombre", info.nombre());
                    return item;
                })
                .toList();
    }

    @GetMapping("/{id}/camaras")
    public List<Map<String, Object>> listarCamaras(@PathVariable String id) {
        validarMismaEmpresaDeSesion(id);
        return empresaRegistryService.listarCamarasDeEmpresa(id);
    }

    @PostMapping("/{id}/camaras")
    public ResponseEntity<Map<String, Object>> registrarCamara(
            @PathVariable String id,
            @RequestBody RegistrarCamaraRequest request
    ) {
        validarMismaEmpresaDeSesion(id);
        Map<String, Object> result = empresaRegistryService.registrarCamaraParaEmpresa(
                id,
                request == null ? null : request.camara(),
                request == null ? null : request.tipo()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    private void validarMismaEmpresaDeSesion(String pathEmpresaId) {
        TenantInfo actual = empresaRegistryService.obtenerTenantActual();
        if (pathEmpresaId == null || !actual.empresaId().equalsIgnoreCase(pathEmpresaId.trim())) {
            throw new RecursoNoEncontradoException("Empresa no encontrada: " + pathEmpresaId);
        }
    }

    public record RegistrarCamaraRequest(String camara, String tipo) {
    }
}
