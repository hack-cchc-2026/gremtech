package cl.gremtech.backend.multiempresa;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "gremtech.multiempresa")
public class MultiempresaProperties {

    private String empresaDefecto = "EMP-01";
    private boolean estricto = false;
    private String esquemaComun = "comun";
    private boolean recrearEsquemasEnArranque = false;
    private boolean camarasSoloRegistradas = false;
    private List<EmpresaDefinicion> empresas = defaultEmpresas();

    private static List<EmpresaDefinicion> defaultEmpresas() {
        EmpresaDefinicion emp1 = new EmpresaDefinicion();
        emp1.setId("EMP-01");
        emp1.setEsquema("emp_01");
        emp1.setNombre("Constructora Norte Demo");
        emp1.setCamaras(new ArrayList<>(List.of("cam-01", "cam-02", "cam-area")));

        EmpresaDefinicion emp2 = new EmpresaDefinicion();
        emp2.setId("EMP-02");
        emp2.setEsquema("emp_02");
        emp2.setNombre("Subcontrato Sur Demo");
        emp2.setCamaras(new ArrayList<>(List.of("cam-b-01", "cam-b-area")));

        return new ArrayList<>(List.of(emp1, emp2));
    }

    public String getEmpresaDefecto() {
        return empresaDefecto;
    }

    public void setEmpresaDefecto(String empresaDefecto) {
        this.empresaDefecto = empresaDefecto;
    }

    public boolean isEstricto() {
        return estricto;
    }

    public void setEstricto(boolean estricto) {
        this.estricto = estricto;
    }

    public String getEsquemaComun() {
        return esquemaComun;
    }

    public void setEsquemaComun(String esquemaComun) {
        this.esquemaComun = esquemaComun;
    }

    public boolean isRecrearEsquemasEnArranque() {
        return recrearEsquemasEnArranque;
    }

    public void setRecrearEsquemasEnArranque(boolean recrearEsquemasEnArranque) {
        this.recrearEsquemasEnArranque = recrearEsquemasEnArranque;
    }

    public boolean isCamarasSoloRegistradas() {
        return camarasSoloRegistradas;
    }

    public void setCamarasSoloRegistradas(boolean camarasSoloRegistradas) {
        this.camarasSoloRegistradas = camarasSoloRegistradas;
    }

    public List<EmpresaDefinicion> getEmpresas() {
        return empresas;
    }

    public void setEmpresas(List<EmpresaDefinicion> empresas) {
        this.empresas = empresas;
    }

    public static class EmpresaDefinicion {
        private String id;
        private String esquema;
        private String nombre;
        private List<String> camaras = new ArrayList<>();

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getEsquema() {
            return esquema;
        }

        public void setEsquema(String esquema) {
            this.esquema = esquema;
        }

        public String getNombre() {
            return nombre;
        }

        public void setNombre(String nombre) {
            this.nombre = nombre;
        }

        public List<String> getCamaras() {
            return camaras;
        }

        public void setCamaras(List<String> camaras) {
            this.camaras = camaras;
        }
    }
}
