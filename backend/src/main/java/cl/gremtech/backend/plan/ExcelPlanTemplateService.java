package cl.gremtech.backend.plan;

import cl.gremtech.backend.common.ContratoConstantes;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.DefaultIndexedColorMap;
import org.apache.poi.xssf.usermodel.IndexedColorMap;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFDataValidation;
import org.apache.poi.xssf.usermodel.XSSFDataValidationHelper;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ExcelPlanTemplateService {

    // Paleta oficial GremTech (0% azul: en todos los colores se cumple B <= R && B <= G)
    private static final String COLOR_HEADER_OBLIGATORIO = "#262626";
    private static final String COLOR_HEADER_OPCIONAL = "#57534E";
    private static final String COLOR_TEXTO_BLANCO = "#FFFFFF";
    private static final String COLOR_BANNER_AMBAR = "#D97706";
    private static final String COLOR_SUB_BANNER_FONDO = "#FEF3C7";
    private static final String COLOR_SUB_BANNER_TEXTO = "#78350F";
    private static final String COLOR_ZEBRA = "#F5F5F4";
    private static final String COLOR_BLANCO = "#FFFFFF";
    private static final String COLOR_BORDE = "#D6D3D1";
    private static final String COLOR_TEXTO_DATOS = "#1C1917";
    private static final String COLOR_NOTA_VALIDA_FONDO = "#ECFCCB";
    private static final String COLOR_NOTA_VALIDA_TEXTO = "#365314";
    private static final String COLOR_NOTA_VALIDA_BORDE = "#3F6212";
    private static final String COLOR_NOTA_LEY_FONDO = "#FEE2E2";
    private static final String COLOR_NOTA_LEY_TEXTO = "#991B1B";

    private static final String TAB_OBRA = "#D97706";
    private static final String TAB_ZONAS = "#EA580C";
    private static final String TAB_CUADRILLAS = "#3F6212";
    private static final String TAB_MAQUINAS = "#A16207";
    private static final String TAB_TAREAS = "#44403C";
    private static final String TAB_TRABAJADORES = "#4D7C0F";
    private static final String TAB_INSTRUCCIONES = "#78716C";

    private static final int VALIDATION_FIRST_ROW = 1;
    private static final int VALIDATION_LAST_ROW = 200;
    private static final String FUENTE_LIBRO = "Calibri";

    private static final List<String> SI_NO = List.of("sí", "no");
    private static final List<String> ROLES_PLANTILLA = List.of(
            "constructor",
            "soldador",
            "operador_maquinaria",
            "ingeniero",
            "prevencionista",
            "supervisor"
    );

    private static final String FORMULA_ZONAS = "=Zonas!$A$2:$A$200";
    private static final String FORMULA_CUADRILLAS = "=Cuadrillas!$A$2:$A$200";
    private static final String FORMULA_MAQUINAS = "=Maquinas!$A$2:$A$200";

    private record ColumnaSpec(
            String nombre,
            boolean obligatoria,
            String tipo,
            String formato,
            String descripcion,
            String ejemplo,
            List<String> valoresPermitidos,
            String formulaLista
    ) {
    }

    private record HojaSpec(
            String nombre,
            boolean obligatoria,
            int minFilas,
            String tabColor,
            List<ColumnaSpec> columnas
    ) {
    }

    private static final List<HojaSpec> HOJAS_ESQUEMA = List.of(
            new HojaSpec("Obra", true, 1, TAB_OBRA, List.of(
                    new ColumnaSpec("id", true, "texto", "Identificador único", "Código único de la obra", "OBRA-NUEVA", List.of(), null),
                    new ColumnaSpec("nombre", true, "texto", "Texto libre", "Nombre descriptivo de la obra", "Edificio 8 pisos, obra gruesa", List.of(), null),
                    new ColumnaSpec("fecha", true, "fecha", "yyyy-mm-dd", "Fecha de la jornada en formato ISO", "2026-12-19", List.of(), null),
                    new ColumnaSpec("inicio_jornada", true, "hora", "HH:MM", "Hora de inicio de la jornada (24h)", "08:00", List.of(), null),
                    new ColumnaSpec("fin_jornada", true, "hora", "HH:MM", "Hora de término de la jornada (24h)", "18:00", List.of(), null),
                    new ColumnaSpec("colacion_inicio", true, "hora", "HH:MM", "Hora de inicio de colación (24h)", "13:00", List.of(), null),
                    new ColumnaSpec("colacion_fin", true, "hora", "HH:MM", "Hora de término de colación (24h)", "14:00", List.of(), null)
            )),
            new HojaSpec("Zonas", true, 1, TAB_ZONAS, List.of(
                    new ColumnaSpec("id", true, "texto", "Identificador único (ej. Z-A)", "Código único de la zona", "Z-A", List.of(), null),
                    new ColumnaSpec("nombre", true, "texto", "Texto libre", "Nombre descriptivo de la zona", "Excavación y fundaciones", List.of(), null),
                    new ColumnaSpec("exterior", true, "booleano", "sí / no", "Indica si la zona está expuesta al exterior", "sí", SI_NO, null),
                    new ColumnaSpec("capacidad_personas", true, "entero", "#,##0", "Aforo máximo simultáneo de personas", "8", List.of(), null)
            )),
            new HojaSpec("Cuadrillas", true, 0, TAB_CUADRILLAS, List.of(
                    new ColumnaSpec("id", true, "texto", "Identificador único (ej. C-MOL)", "Código único de la cuadrilla", "C-MOL", List.of(), null),
                    new ColumnaSpec("nombre", true, "texto", "Texto libre", "Nombre de la cuadrilla", "Moldaje", List.of(), null),
                    new ColumnaSpec("personas", true, "entero", "#,##0", "Cantidad de integrantes de la cuadrilla", "5", List.of(), null),
                    new ColumnaSpec("especialidad", true, "texto", "Texto libre", "Especialidad principal de la cuadrilla", "moldaje", List.of(), null),
                    new ColumnaSpec("hora_llegada", true, "hora", "HH:MM", "Hora de llegada a obra (24h)", "08:00", List.of(), null)
            )),
            new HojaSpec("Maquinas", true, 0, TAB_MAQUINAS, List.of(
                    new ColumnaSpec("id", true, "texto", "Identificador único (ej. M-GT)", "Código único de la máquina", "M-GT", List.of(), null),
                    new ColumnaSpec("tipo", true, "texto", "Texto libre", "Tipo de maquinaria", "grua_torre", List.of(), null),
                    new ColumnaSpec("zona_base", true, "referencia", "ID en hoja Zonas", "Zona base donde opera la máquina", "Z-B", List.of(), FORMULA_ZONAS),
                    new ColumnaSpec("desde", true, "hora", "HH:MM", "Inicio de disponibilidad (24h)", "08:00", List.of(), null),
                    new ColumnaSpec("hasta", true, "hora", "HH:MM", "Término de disponibilidad (24h)", "18:00", List.of(), null),
                    new ColumnaSpec("carga_suspendida", true, "booleano", "sí / no", "Indica si realiza izaje con carga suspendida", "sí", SI_NO, null)
            )),
            new HojaSpec("Tareas", true, 0, TAB_TAREAS, List.of(
                    new ColumnaSpec("id", true, "texto", "Identificador único (ej. T-EXC)", "Código único de la tarea", "T-EXC", List.of(), null),
                    new ColumnaSpec("nombre", true, "texto", "Texto libre", "Descripción breve de la tarea", "Moldaje de muros piso 3", List.of(), null),
                    new ColumnaSpec("zona", true, "referencia", "ID en hoja Zonas", "Zona donde se ejecuta la tarea", "Z-B", List.of(), FORMULA_ZONAS),
                    new ColumnaSpec("cuadrilla", true, "referencia", "ID en hoja Cuadrillas", "Cuadrilla asignada a la tarea", "C-MOL", List.of(), FORMULA_CUADRILLAS),
                    new ColumnaSpec("maquina", false, "referencia", "ID en hoja Maquinas (opcional)", "Máquina utilizada; dejar vacío si no aplica", "M-GT", List.of(), FORMULA_MAQUINAS),
                    new ColumnaSpec("inicio_plan", true, "hora", "HH:MM", "Hora planificada de inicio (24h)", "09:00", List.of(), null),
                    new ColumnaSpec("dur_min_h", true, "decimal", "0.00", "Duración mínima en horas (<= probable)", "3.50", List.of(), null),
                    new ColumnaSpec("dur_probable_h", true, "decimal", "0.00", "Duración probable en horas", "4.00", List.of(), null),
                    new ColumnaSpec("dur_max_h", true, "decimal", "0.00", "Duración máxima en horas (>= probable)", "5.00", List.of(), null),
                    new ColumnaSpec("altura", true, "booleano", "sí / no", "Indica si involucra trabajo en altura", "sí", SI_NO, null),
                    new ColumnaSpec("sol", true, "booleano", "sí / no", "Indica exposición directa al sol", "no", SI_NO, null),
                    new ColumnaSpec("material", false, "texto", "Texto libre (opcional)", "Material principal manipulado", "moldaje", List.of(), null),
                    new ColumnaSpec("peso_kg", false, "numero", "#,##0", "Peso aproximado de carga en kg (0 si no aplica)", "800", List.of(), null),
                    new ColumnaSpec("depende_de", false, "lista", "IDs separados por coma", "Tareas predecesoras en hoja Tareas", "T-MOLD-P3, T-DESC-FIERRO", List.of(), null),
                    new ColumnaSpec("fija", false, "booleano", "sí / no", "Indica si la hora de inicio no debe moverse", "no", SI_NO, null)
            )),
            new HojaSpec("Trabajadores", true, 0, TAB_TRABAJADORES, List.of(
                    new ColumnaSpec("id", true, "texto", "Patrón W-001", "Código interno asociado al QR (TRAB:W-001)", "W-001", List.of(), null),
                    new ColumnaSpec("alias", true, "texto", "Alias no identificatorio", "Nombre interno sin RUT (Ley 19.628)", "Trabajador A", List.of(), null),
                    new ColumnaSpec("rol", true, "enum", "Lista desplegable", "Rol operativo del trabajador", "constructor", ROLES_PLANTILLA, null),
                    new ColumnaSpec("cuadrilla", false, "referencia", "ID en hoja Cuadrillas (opcional)", "Cuadrilla asignada; vacío para roles transversales", "C-MOL", List.of(), FORMULA_CUADRILLAS),
                    new ColumnaSpec("consentimiento", true, "booleano", "sí / no", "Indica si firmó consentimiento vigente", "sí", SI_NO, null),
                    new ColumnaSpec("fecha_consentimiento", false, "fecha", "yyyy-mm-dd", "Fecha de firma en formato ISO (opcional)", "2026-12-18", List.of(), null),
                    new ColumnaSpec("alias_alternativos", false, "lista", "Separados por '; ' (opcional)", "Alias adicionales sin RUT (Ley 19.628)", "T-A; Operario 1", List.of(), null)
            ))
    );

    @Cacheable("planPlantillaVacia")
    public byte[] generarPlantillaVacia() {
        String hoyIso = LocalDate.now(ContratoConstantes.ZONA_CHILE).toString();
        Map<String, Object> obraGuia = new LinkedHashMap<>();
        obraGuia.put("id", "OBRA-NUEVA");
        obraGuia.put("nombre", "Nombre de la obra");
        obraGuia.put("fecha", hoyIso);
        obraGuia.put("inicio_jornada", "08:00");
        obraGuia.put("fin_jornada", "18:00");
        obraGuia.put("colacion_inicio", "13:00");
        obraGuia.put("colacion_fin", "14:00");

        Map<String, List<Map<String, Object>>> datos = new LinkedHashMap<>();
        datos.put("Obra", List.of(obraGuia));
        datos.put("Zonas", List.of());
        datos.put("Cuadrillas", List.of());
        datos.put("Maquinas", List.of());
        datos.put("Tareas", List.of());
        datos.put("Trabajadores", List.of());
        return construirWorkbook(datos);
    }

    public byte[] generarDesdePlan(Map<String, Object> plan) {
        Map<String, List<Map<String, Object>>> datos = new LinkedHashMap<>();
        Map<String, Object> safePlan = plan != null ? plan : Map.of();

        datos.put("Obra", normalizarObra(asMap(safePlan.get("obra"))));
        datos.put("Zonas", normalizarZonas(asListOfMaps(safePlan.get("zonas"))));
        datos.put("Cuadrillas", normalizarCuadrillas(asListOfMaps(safePlan.get("cuadrillas"))));
        datos.put("Maquinas", normalizarMaquinas(asListOfMaps(safePlan.get("maquinas"))));
        datos.put("Tareas", normalizarTareas(asListOfMaps(safePlan.get("tareas"))));
        datos.put("Trabajadores", normalizarTrabajadores(asListOfMaps(safePlan.get("trabajadores"))));

        return construirWorkbook(datos);
    }

    public Map<String, Object> obtenerEsquemaPlantilla() {
        Map<String, Object> pestanas = new LinkedHashMap<>();
        for (HojaSpec hoja : HOJAS_ESQUEMA) {
            pestanas.put(hoja.nombre(), hoja.tabColor());
        }
        pestanas.put("Instrucciones", TAB_INSTRUCCIONES);

        Map<String, Object> colores = new LinkedHashMap<>();
        colores.put("encabezado_obligatorio", COLOR_HEADER_OBLIGATORIO);
        colores.put("encabezado_opcional", COLOR_HEADER_OPCIONAL);
        colores.put("texto_encabezado", COLOR_TEXTO_BLANCO);
        colores.put("banner", COLOR_BANNER_AMBAR);
        colores.put("sub_banner_fondo", COLOR_SUB_BANNER_FONDO);
        colores.put("sub_banner_texto", COLOR_SUB_BANNER_TEXTO);
        colores.put("zebra", COLOR_ZEBRA);
        colores.put("borde", COLOR_BORDE);
        colores.put("texto_datos", COLOR_TEXTO_DATOS);
        colores.put("nota_valida_fondo", COLOR_NOTA_VALIDA_FONDO);
        colores.put("nota_valida_texto", COLOR_NOTA_VALIDA_TEXTO);
        colores.put("nota_ley_fondo", COLOR_NOTA_LEY_FONDO);
        colores.put("nota_ley_texto", COLOR_NOTA_LEY_TEXTO);
        colores.put("pestanas", pestanas);

        List<Map<String, Object>> hojas = new ArrayList<>();
        for (HojaSpec hoja : HOJAS_ESQUEMA) {
            List<Map<String, Object>> columnas = new ArrayList<>();
            for (ColumnaSpec col : hoja.columnas()) {
                Map<String, Object> colMap = new LinkedHashMap<>();
                colMap.put("nombre", col.nombre());
                colMap.put("obligatoria", col.obligatoria());
                colMap.put("tipo", col.tipo());
                colMap.put("formato", col.formato());
                colMap.put("descripcion", col.descripcion());
                colMap.put("ejemplo", col.ejemplo());
                colMap.put("valores_permitidos", col.valoresPermitidos());
                columnas.add(colMap);
            }
            Map<String, Object> hojaMap = new LinkedHashMap<>();
            hojaMap.put("nombre", hoja.nombre());
            hojaMap.put("obligatoria", hoja.obligatoria());
            hojaMap.put("min_filas", hoja.minFilas());
            hojaMap.put("columnas", columnas);
            hojas.add(hojaMap);
        }

        Map<String, Object> esquema = new LinkedHashMap<>();
        esquema.put("paleta_sin_azul", true);
        esquema.put("colores", colores);
        esquema.put("hojas", hojas);
        return esquema;
    }

    private byte[] construirWorkbook(Map<String, List<Map<String, Object>>> datos) {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            IndexedColorMap colorMap = new DefaultIndexedColorMap();
            StylePalette palette = crearEstilos(workbook, colorMap);

            for (HojaSpec spec : HOJAS_ESQUEMA) {
                List<Map<String, Object>> filas = datos.getOrDefault(spec.nombre(), List.of());
                construirHojaDatos(workbook, spec, filas, palette, colorMap);
            }

            construirHojaInstrucciones(workbook, palette, colorMap);

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException("No se pudo generar el libro Excel de planificación", ex);
        }
    }

    private void construirHojaDatos(
            XSSFWorkbook workbook,
            HojaSpec spec,
            List<Map<String, Object>> filas,
            StylePalette palette,
            IndexedColorMap colorMap
    ) {
        XSSFSheet sheet = workbook.createSheet(spec.nombre());
        sheet.setTabColor(rgb(spec.tabColor(), colorMap));
        sheet.setDisplayGridlines(true);

        List<ColumnaSpec> cols = spec.columnas();
        int[] maxLens = new int[cols.size()];

        // Fila 0 (fila 1 de Excel): SIEMPRE exactamente los nombres de columna
        Row headerRow = sheet.createRow(0);
        headerRow.setHeightInPoints(26f);
        for (int c = 0; c < cols.size(); c++) {
            ColumnaSpec col = cols.get(c);
            Cell cell = headerRow.createCell(c);
            cell.setCellValue(col.nombre());
            cell.setCellStyle(col.obligatoria() ? palette.headerObligatorio : palette.headerOpcional);
            maxLens[c] = col.nombre().length();
        }

        // Filas de datos
        for (int r = 0; r < filas.size(); r++) {
            Map<String, Object> fila = filas.get(r);
            boolean zebra = (r % 2) == 1;
            Row row = sheet.createRow(r + 1);
            row.setHeightInPoints(20f);
            for (int c = 0; c < cols.size(); c++) {
                ColumnaSpec col = cols.get(c);
                Cell cell = row.createCell(c);
                Object val = fila.get(col.nombre());
                int len = escribirValorCelda(cell, col, val, zebra, palette);
                if (len > maxLens[c]) {
                    maxLens[c] = len;
                }
            }
        }

        // Congelar fila de encabezado y activar autofiltro
        sheet.createFreezePane(0, 1);
        sheet.setAutoFilter(new CellRangeAddress(0, filas.size(), 0, cols.size() - 1));

        // Anchos de columna legibles (espacio extra para flecha de filtro/desplegable)
        for (int c = 0; c < cols.size(); c++) {
            int widthChars = Math.min(48, Math.max(13, maxLens[c] + 5));
            sheet.setColumnWidth(c, widthChars * 256);
        }

        // Validaciones desplegables nativas en filas 1..200 sin crear celdas vacías
        aplicarValidaciones(sheet, cols);
    }

    private int escribirValorCelda(
            Cell cell,
            ColumnaSpec col,
            Object val,
            boolean zebra,
            StylePalette palette
    ) {
        String tipo = col.tipo();
        if ("booleano".equals(tipo)) {
            String txt = formatearBooleano(val);
            cell.setCellValue(txt);
            cell.setCellStyle(zebra ? palette.dataTextZebra : palette.dataTextWhite);
            return txt.length();
        }
        if ("entero".equals(tipo)) {
            Integer n = toInteger(val);
            if (n != null) {
                cell.setCellValue(n);
                cell.setCellStyle(zebra ? palette.dataIntZebra : palette.dataIntWhite);
                return String.valueOf(n).length();
            }
            cell.setCellValue("");
            cell.setCellStyle(zebra ? palette.dataIntZebra : palette.dataIntWhite);
            return 0;
        }
        if ("decimal".equals(tipo)) {
            Double d = toDouble(val);
            if (d != null) {
                cell.setCellValue(d);
                cell.setCellStyle(zebra ? palette.dataDecZebra : palette.dataDecWhite);
                return String.format(java.util.Locale.ROOT, "%.2f", d).length();
            }
            cell.setCellValue("");
            cell.setCellStyle(zebra ? palette.dataDecZebra : palette.dataDecWhite);
            return 0;
        }
        if ("numero".equals(tipo)) {
            Double d = toDouble(val);
            double numero = d != null ? d : 0d;
            boolean entero = Math.abs(numero - Math.rint(numero)) < 1e-9;
            cell.setCellValue(numero);
            if (entero) {
                cell.setCellStyle(zebra ? palette.dataIntZebra : palette.dataIntWhite);
                return String.valueOf((long) Math.rint(numero)).length();
            }
            cell.setCellStyle(zebra ? palette.dataDecZebra : palette.dataDecWhite);
            return String.format(java.util.Locale.ROOT, "%.2f", numero).length();
        }
        if ("fecha".equals(tipo)) {
            String txt = val == null ? "" : val.toString().trim();
            cell.setCellValue(txt);
            cell.setCellStyle(zebra ? palette.dataDateZebra : palette.dataDateWhite);
            return txt.length();
        }
        if ("hora".equals(tipo)) {
            String txt = val == null ? "" : val.toString().trim();
            cell.setCellValue(txt);
            cell.setCellStyle(zebra ? palette.dataTimeZebra : palette.dataTimeWhite);
            return txt.length();
        }

        String txt = val == null ? "" : val.toString();
        cell.setCellValue(txt);
        cell.setCellStyle(zebra ? palette.dataTextZebra : palette.dataTextWhite);
        return txt.length();
    }

    private void aplicarValidaciones(XSSFSheet sheet, List<ColumnaSpec> cols) {
        XSSFDataValidationHelper helper = new XSSFDataValidationHelper(sheet);
        for (int c = 0; c < cols.size(); c++) {
            ColumnaSpec col = cols.get(c);
            DataValidationConstraint constraint = null;
            String mensaje = null;
            if (col.formulaLista() != null && !col.formulaLista().isBlank()) {
                constraint = helper.createFormulaListConstraint(col.formulaLista());
                mensaje = "Seleccione un ID válido de la lista desplegable.";
            } else if (!col.valoresPermitidos().isEmpty()) {
                constraint = helper.createExplicitListConstraint(col.valoresPermitidos().toArray(String[]::new));
                mensaje = "Seleccione uno de los valores permitidos: " + String.join(", ", col.valoresPermitidos());
            }
            if (constraint == null) {
                continue;
            }
            CellRangeAddressList range = new CellRangeAddressList(VALIDATION_FIRST_ROW, VALIDATION_LAST_ROW, c, c);
            DataValidation validation = helper.createValidation(constraint, range);
            validation.setEmptyCellAllowed(true);
            validation.setShowErrorBox(true);
            validation.createErrorBox("Valor no permitido", mensaje);
            if (validation instanceof XSSFDataValidation xssfValidation) {
                // En Apache POI XSSF la bandera está invertida respecto a OOXML: true muestra la flecha.
                xssfValidation.setSuppressDropDownArrow(true);
            }
            sheet.addValidationData(validation);
        }
    }

    private void construirHojaInstrucciones(
            XSSFWorkbook workbook,
            StylePalette palette,
            IndexedColorMap colorMap
    ) {
        XSSFSheet sheet = workbook.createSheet("Instrucciones");
        sheet.setTabColor(rgb(TAB_INSTRUCCIONES, colorMap));
        sheet.setDisplayGridlines(false);

        int[] widths = {16, 23, 14, 28, 25, 50};
        for (int c = 0; c < widths.length; c++) {
            sheet.setColumnWidth(c, widths[c] * 256);
        }

        int r = 0;

        // Banner principal ámbar
        Row bannerRow = sheet.createRow(r);
        bannerRow.setHeightInPoints(34f);
        crearRangoEstilizado(sheet, r, 0, 5, palette.banner);
        bannerRow.getCell(0).setCellValue("GREMTECH · PLANTILLA DE PLANIFICACION DE OBRA");
        sheet.addMergedRegion(new CellRangeAddress(r, r, 0, 5));
        r++;

        // Sub-banner crema
        Row subBannerRow = sheet.createRow(r);
        subBannerRow.setHeightInPoints(30f);
        crearRangoEstilizado(sheet, r, 0, 5, palette.subBanner);
        subBannerRow.getCell(0).setCellValue(
                "Guía oficial de carga. En las 6 hojas de datos, la fila 1 contiene exactamente los nombres de columna: no la mueva ni inserte banners encima."
        );
        sheet.addMergedRegion(new CellRangeAddress(r, r, 0, 5));
        r++;

        // Leyenda visual de colores de encabezados
        Row leyendaRow = sheet.createRow(r);
        leyendaRow.setHeightInPoints(24f);
        crearRangoEstilizado(sheet, r, 0, 2, palette.legendObligatorio);
        leyendaRow.getCell(0).setCellValue("Encabezado carbón (#262626) = columna obligatoria");
        sheet.addMergedRegion(new CellRangeAddress(r, r, 0, 2));
        crearRangoEstilizado(sheet, r, 3, 5, palette.legendOpcional);
        leyendaRow.getCell(3).setCellValue("Encabezado piedra (#57534E) = columna opcional");
        sheet.addMergedRegion(new CellRangeAddress(r, r, 3, 5));
        r++;

        // Espaciador
        sheet.createRow(r++).setHeightInPoints(10f);

        // Encabezado de tabla guía
        String[] guiaHeaders = {"Hoja", "Columna", "Requerida", "Formato", "Ejemplo", "Notas"};
        Row guiaHeaderRow = sheet.createRow(r);
        guiaHeaderRow.setHeightInPoints(24f);
        for (int c = 0; c < guiaHeaders.length; c++) {
            Cell cell = guiaHeaderRow.createCell(c);
            cell.setCellValue(guiaHeaders[c]);
            cell.setCellStyle(palette.headerObligatorio);
        }
        r++;

        int dataIdx = 0;
        for (HojaSpec hoja : HOJAS_ESQUEMA) {
            for (ColumnaSpec col : hoja.columnas()) {
                boolean zebra = (dataIdx % 2) == 1;
                CellStyle rowStyle = zebra ? palette.guideWrapZebra : palette.guideWrapWhite;
                CellStyle boldStyle = zebra ? palette.guideBoldZebra : palette.guideBoldWhite;

                String notaGuia = construirNotaGuia(col);
                int lineasNota = Math.max(1, (int) Math.ceil(notaGuia.length() / 46.0));
                int lineasFmt = Math.max(1, (int) Math.ceil(col.formato().length() / 24.0));
                int lineasEje = Math.max(1, (int) Math.ceil(col.ejemplo().length() / 22.0));
                int maxLineas = Math.max(lineasNota, Math.max(lineasFmt, lineasEje));

                Row row = sheet.createRow(r);
                row.setHeightInPoints(maxLineas == 1 ? 20f : 15f * maxLineas + 6f);

                Cell cHoja = row.createCell(0);
                cHoja.setCellValue(hoja.nombre());
                cHoja.setCellStyle(boldStyle);

                Cell cCol = row.createCell(1);
                cCol.setCellValue(col.nombre());
                cCol.setCellStyle(boldStyle);

                Cell cReq = row.createCell(2);
                cReq.setCellValue(col.obligatoria() ? "Obligatoria" : "Opcional");
                cReq.setCellStyle(col.obligatoria() ? palette.badgeObligatoria : palette.badgeOpcional);

                Cell cFmt = row.createCell(3);
                cFmt.setCellValue(col.formato());
                cFmt.setCellStyle(rowStyle);

                Cell cEje = row.createCell(4);
                cEje.setCellValue(col.ejemplo());
                cEje.setCellStyle(rowStyle);

                Cell cNota = row.createCell(5);
                cNota.setCellValue(notaGuia);
                cNota.setCellStyle(rowStyle);

                r++;
                dataIdx++;
            }
        }

        // Espaciador
        sheet.createRow(r++).setHeightInPoints(10f);

        // Recuadro oliva: roles válidos y valores sí/no
        r = agregarRecuadro(
                sheet,
                r,
                "VALORES VÁLIDOS Y DESPLEGABLES",
                "• Roles válidos (Trabajadores.rol): " + String.join(", ", ROLES_PLANTILLA) + ".\n"
                        + "• Valores lógicos (exterior, carga_suspendida, altura, sol, fija, consentimiento): sí / no "
                        + "(también se aceptan si, true, 1, false, 0).\n"
                        + "• Duraciones en Tareas: debe cumplirse dur_min_h <= dur_probable_h <= dur_max_h.\n"
                        + "• Referencias cruzadas: zona/zona_base en Zonas; cuadrilla en Cuadrillas; maquina en Maquinas; "
                        + "depende_de en Tareas (IDs separados por coma).",
                palette.boxValidTitle,
                palette.boxValidBody,
                58f
        );

        // Espaciador
        sheet.createRow(r++).setHeightInPoints(8f);

        // Recuadro rojo ladrillo: Ley 19.628
        r = agregarRecuadro(
                sheet,
                r,
                "LEY 19.628 — PROHIBIDO INGRESAR RUT PERSONAL",
                "PROHIBIDO ingresar RUT personal (ej. 12.345.678-9) u otros datos personales identificatorios en "
                        + "'alias' o 'alias_alternativos' de la hoja Trabajadores. Use códigos internos (W-001) y alias genéricos (Trabajador A).",
                palette.boxLawTitle,
                palette.boxLawBody,
                40f
        );

        // Espaciador
        sheet.createRow(r++).setHeightInPoints(8f);

        // Nota sobre conflictos de horario
        agregarRecuadro(
                sheet,
                r,
                "CONFLICTOS DE HORARIO (ADVERTENCIAS VS ?estricto=true)",
                "Al subir el Excel, las advertencias operacionales (tareas en colación, antes de llegada de cuadrilla, fuera de ventana de máquina, exceso de jornada o consentimiento sin fecha) "
                        + "se reportan en 'advertencias[]' sin bloquear la carga. Si se envía el parámetro ?estricto=true, la carga se rechaza "
                        + "con HTTP 400 cuando existan advertencias o errores.",
                palette.boxWarnTitle,
                palette.boxWarnBody,
                42f
        );
    }

    private int agregarRecuadro(
            XSSFSheet sheet,
            int startRow,
            String titulo,
            String cuerpo,
            CellStyle titleStyle,
            CellStyle bodyStyle,
            float bodyHeight
    ) {
        Row titleRow = sheet.createRow(startRow);
        titleRow.setHeightInPoints(22f);
        crearRangoEstilizado(sheet, startRow, 0, 5, titleStyle);
        titleRow.getCell(0).setCellValue(titulo);
        sheet.addMergedRegion(new CellRangeAddress(startRow, startRow, 0, 5));

        Row bodyRow = sheet.createRow(startRow + 1);
        bodyRow.setHeightInPoints(bodyHeight);
        crearRangoEstilizado(sheet, startRow + 1, 0, 5, bodyStyle);
        bodyRow.getCell(0).setCellValue(cuerpo);
        sheet.addMergedRegion(new CellRangeAddress(startRow + 1, startRow + 1, 0, 5));
        return startRow + 2;
    }

    private void crearRangoEstilizado(XSSFSheet sheet, int rowIdx, int colStart, int colEnd, CellStyle style) {
        Row row = sheet.getRow(rowIdx);
        if (row == null) {
            row = sheet.createRow(rowIdx);
        }
        for (int c = colStart; c <= colEnd; c++) {
            Cell cell = row.getCell(c);
            if (cell == null) {
                cell = row.createCell(c);
            }
            cell.setCellStyle(style);
        }
    }

    private String construirNotaGuia(ColumnaSpec col) {
        if (!col.valoresPermitidos().isEmpty()) {
            return col.descripcion() + " | Valores: " + String.join(", ", col.valoresPermitidos());
        }
        if (col.formulaLista() != null && !col.formulaLista().isBlank()) {
            return col.descripcion() + " | Desplegable vinculado a " + col.formulaLista();
        }
        return col.descripcion();
    }

    private List<Map<String, Object>> normalizarObra(Map<String, Object> obra) {
        if (obra == null || obra.isEmpty()) {
            return List.of();
        }
        Map<String, Object> jornada = asMap(obra.get("jornada"));
        List<Object> colacion = asList(jornada.get("colacion"));
        String colInicio = colacion.size() >= 1 && colacion.get(0) != null ? colacion.get(0).toString() : "13:00";
        String colFin = colacion.size() >= 2 && colacion.get(1) != null ? colacion.get(1).toString() : "14:00";

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", strOrEmpty(obra.get("id")));
        row.put("nombre", strOrEmpty(obra.get("nombre")));
        row.put("fecha", strOrEmpty(obra.get("fecha")));
        row.put("inicio_jornada", strOrDefault(jornada.get("inicio"), "08:00"));
        row.put("fin_jornada", strOrDefault(jornada.get("fin"), "18:00"));
        row.put("colacion_inicio", colInicio);
        row.put("colacion_fin", colFin);
        return List.of(row);
    }

    private List<Map<String, Object>> normalizarZonas(List<Map<String, Object>> zonas) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> z : zonas) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", strOrEmpty(z.get("id")));
            row.put("nombre", strOrEmpty(z.get("nombre")));
            row.put("exterior", z.get("exterior"));
            row.put("capacidad_personas", z.get("capacidad_personas"));
            out.add(row);
        }
        return out;
    }

    private List<Map<String, Object>> normalizarCuadrillas(List<Map<String, Object>> cuadrillas) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> c : cuadrillas) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", strOrEmpty(c.get("id")));
            row.put("nombre", strOrEmpty(c.get("nombre")));
            row.put("personas", c.get("personas"));
            row.put("especialidad", strOrEmpty(c.get("especialidad")));
            row.put("hora_llegada", strOrDefault(c.get("hora_llegada"), "08:00"));
            out.add(row);
        }
        return out;
    }

    private List<Map<String, Object>> normalizarMaquinas(List<Map<String, Object>> maquinas) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> m : maquinas) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", strOrEmpty(m.get("id")));
            row.put("tipo", strOrEmpty(m.get("tipo")));
            row.put("zona_base", strOrEmpty(m.get("zona_base")));
            row.put("desde", strOrEmpty(m.get("desde")));
            row.put("hasta", strOrEmpty(m.get("hasta")));
            row.put("carga_suspendida", m.get("carga_suspendida"));
            out.add(row);
        }
        return out;
    }

    private List<Map<String, Object>> normalizarTareas(List<Map<String, Object>> tareas) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> t : tareas) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", strOrEmpty(t.get("id")));
            row.put("nombre", strOrEmpty(t.get("nombre")));
            row.put("zona", strOrEmpty(t.get("zona")));
            row.put("cuadrilla", strOrEmpty(t.get("cuadrilla")));
            row.put("maquina", strOrEmpty(t.get("maquina")));
            row.put("inicio_plan", strOrEmpty(t.get("inicio_plan")));
            row.put("dur_min_h", t.get("dur_min_h"));
            row.put("dur_probable_h", t.get("dur_probable_h"));
            row.put("dur_max_h", t.get("dur_max_h"));
            row.put("altura", t.get("altura"));
            row.put("sol", t.get("sol"));
            row.put("material", strOrEmpty(t.get("material")));
            row.put("peso_kg", t.get("peso_kg") != null ? t.get("peso_kg") : 0);
            row.put("depende_de", joinLista(t.get("depende_de"), ", "));
            row.put("fija", t.get("fija"));
            out.add(row);
        }
        return out;
    }

    private List<Map<String, Object>> normalizarTrabajadores(List<Map<String, Object>> trabajadores) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> w : trabajadores) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", strOrEmpty(w.get("id")));
            row.put("alias", strOrEmpty(w.get("alias")));
            row.put("rol", strOrEmpty(w.get("rol")));
            row.put("cuadrilla", strOrEmpty(w.get("cuadrilla")));
            row.put("consentimiento", w.get("consentimiento"));
            row.put("fecha_consentimiento", strOrEmpty(w.get("fecha_consentimiento")));
            row.put("alias_alternativos", joinLista(w.get("alias_alternativos"), "; "));
            out.add(row);
        }
        return out;
    }

    private String joinLista(Object raw, String separador) {
        if (raw == null) {
            return "";
        }
        if (raw instanceof List<?> list) {
            List<String> items = new ArrayList<>();
            for (Object item : list) {
                if (item != null) {
                    String s = item.toString().trim();
                    if (!s.isEmpty()) {
                        items.add(s);
                    }
                }
            }
            return String.join(separador, items);
        }
        return raw.toString().trim();
    }

    private String formatearBooleano(Object val) {
        if (val == null) {
            return "no";
        }
        if (val instanceof Boolean b) {
            return b ? "sí" : "no";
        }
        String s = val.toString().trim().toLowerCase(java.util.Locale.ROOT);
        return ("true".equals(s) || "sí".equals(s) || "si".equals(s) || "1".equals(s) || "yes".equals(s)) ? "sí" : "no";
    }

    private Integer toInteger(Object val) {
        Double d = toDouble(val);
        return d == null ? null : (int) Math.rint(d);
    }

    private Double toDouble(Object val) {
        if (val == null) {
            return null;
        }
        if (val instanceof Number n) {
            return n.doubleValue();
        }
        String s = val.toString().trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return Double.parseDouble(s.replace(',', '.'));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String strOrEmpty(Object val) {
        return val == null ? "" : val.toString();
    }

    private String strOrDefault(Object val, String def) {
        if (val == null) {
            return def;
        }
        String s = val.toString().trim();
        return s.isEmpty() ? def : s;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object obj) {
        if (obj instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return Map.of();
    }

    @SuppressWarnings("unchecked")
    private List<Object> asList(Object obj) {
        if (obj instanceof List<?> list) {
            return (List<Object>) list;
        }
        return List.of();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> asListOfMaps(Object obj) {
        if (!(obj instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                out.add((Map<String, Object>) map);
            }
        }
        return out;
    }

    private StylePalette crearEstilos(XSSFWorkbook workbook, IndexedColorMap colorMap) {
        DataFormat dataFormat = workbook.createDataFormat();
        short fmtInt = dataFormat.getFormat("#,##0");
        short fmtDec = dataFormat.getFormat("0.00");
        short fmtDate = dataFormat.getFormat("yyyy-mm-dd");
        short fmtTime = dataFormat.getFormat("hh:mm");

        XSSFColor cHeaderReq = rgb(COLOR_HEADER_OBLIGATORIO, colorMap);
        XSSFColor cHeaderOpt = rgb(COLOR_HEADER_OPCIONAL, colorMap);
        XSSFColor cWhiteText = rgb(COLOR_TEXTO_BLANCO, colorMap);
        XSSFColor cBanner = rgb(COLOR_BANNER_AMBAR, colorMap);
        XSSFColor cSubBannerBg = rgb(COLOR_SUB_BANNER_FONDO, colorMap);
        XSSFColor cSubBannerText = rgb(COLOR_SUB_BANNER_TEXTO, colorMap);
        XSSFColor cZebra = rgb(COLOR_ZEBRA, colorMap);
        XSSFColor cWhite = rgb(COLOR_BLANCO, colorMap);
        XSSFColor cBorder = rgb(COLOR_BORDE, colorMap);
        XSSFColor cDataText = rgb(COLOR_TEXTO_DATOS, colorMap);
        XSSFColor cValidBg = rgb(COLOR_NOTA_VALIDA_FONDO, colorMap);
        XSSFColor cValidText = rgb(COLOR_NOTA_VALIDA_TEXTO, colorMap);
        XSSFColor cValidBorder = rgb(COLOR_NOTA_VALIDA_BORDE, colorMap);
        XSSFColor cLawBg = rgb(COLOR_NOTA_LEY_FONDO, colorMap);
        XSSFColor cLawText = rgb(COLOR_NOTA_LEY_TEXTO, colorMap);

        // Asegurar que la fuente por defecto (índice 0) también use texto carbón sin tema azul
        XSSFFont defaultFont = workbook.getFontAt(0);
        defaultFont.setFontName(FUENTE_LIBRO);
        defaultFont.setFontHeightInPoints((short) 10);
        defaultFont.setColor(cDataText);

        XSSFFont fHeader = crearFuente(workbook, 10, true, cWhiteText);
        XSSFFont fBanner = crearFuente(workbook, 14, true, cWhiteText);
        XSSFFont fSubBanner = crearFuente(workbook, 10, false, cSubBannerText);
        XSSFFont fData = crearFuente(workbook, 10, false, cDataText);
        XSSFFont fDataBold = crearFuente(workbook, 10, true, cDataText);
        XSSFFont fBadge = crearFuente(workbook, 9, true, cWhiteText);
        XSSFFont fValidTitle = crearFuente(workbook, 10, true, cValidText);
        XSSFFont fValidBody = crearFuente(workbook, 10, false, cValidText);
        XSSFFont fLawTitle = crearFuente(workbook, 10, true, cLawText);
        XSSFFont fLawBody = crearFuente(workbook, 10, false, cLawText);
        XSSFFont fWarnTitle = crearFuente(workbook, 10, true, cSubBannerText);

        StylePalette p = new StylePalette();
        p.headerObligatorio = estiloHeader(workbook, fHeader, cHeaderReq, cBanner, cBorder);
        p.headerOpcional = estiloHeader(workbook, fHeader, cHeaderOpt, cBanner, cBorder);

        p.dataTextWhite = estiloDatos(workbook, fData, cWhite, cBorder, HorizontalAlignment.LEFT, false, (short) 0);
        p.dataTextZebra = estiloDatos(workbook, fData, cZebra, cBorder, HorizontalAlignment.LEFT, false, (short) 0);
        p.dataIntWhite = estiloDatos(workbook, fData, cWhite, cBorder, HorizontalAlignment.RIGHT, false, fmtInt);
        p.dataIntZebra = estiloDatos(workbook, fData, cZebra, cBorder, HorizontalAlignment.RIGHT, false, fmtInt);
        p.dataDecWhite = estiloDatos(workbook, fData, cWhite, cBorder, HorizontalAlignment.RIGHT, false, fmtDec);
        p.dataDecZebra = estiloDatos(workbook, fData, cZebra, cBorder, HorizontalAlignment.RIGHT, false, fmtDec);
        p.dataDateWhite = estiloDatos(workbook, fData, cWhite, cBorder, HorizontalAlignment.CENTER, false, fmtDate);
        p.dataDateZebra = estiloDatos(workbook, fData, cZebra, cBorder, HorizontalAlignment.CENTER, false, fmtDate);
        p.dataTimeWhite = estiloDatos(workbook, fData, cWhite, cBorder, HorizontalAlignment.CENTER, false, fmtTime);
        p.dataTimeZebra = estiloDatos(workbook, fData, cZebra, cBorder, HorizontalAlignment.CENTER, false, fmtTime);

        p.banner = estiloCaja(workbook, fBanner, cBanner, cBanner, HorizontalAlignment.LEFT, false);
        p.subBanner = estiloCaja(workbook, fSubBanner, cSubBannerBg, cBanner, HorizontalAlignment.LEFT, true);
        p.legendObligatorio = estiloCaja(workbook, fHeader, cHeaderReq, cBorder, HorizontalAlignment.CENTER, false);
        p.legendOpcional = estiloCaja(workbook, fHeader, cHeaderOpt, cBorder, HorizontalAlignment.CENTER, false);

        p.guideWrapWhite = estiloDatos(workbook, fData, cWhite, cBorder, HorizontalAlignment.LEFT, true, (short) 0);
        p.guideWrapZebra = estiloDatos(workbook, fData, cZebra, cBorder, HorizontalAlignment.LEFT, true, (short) 0);
        p.guideBoldWhite = estiloDatos(workbook, fDataBold, cWhite, cBorder, HorizontalAlignment.LEFT, false, (short) 0);
        p.guideBoldZebra = estiloDatos(workbook, fDataBold, cZebra, cBorder, HorizontalAlignment.LEFT, false, (short) 0);
        p.badgeObligatoria = estiloCaja(workbook, fBadge, cHeaderReq, cBorder, HorizontalAlignment.CENTER, false);
        p.badgeOpcional = estiloCaja(workbook, fBadge, cHeaderOpt, cBorder, HorizontalAlignment.CENTER, false);

        p.boxValidTitle = estiloCaja(workbook, fValidTitle, cValidBg, cValidBorder, HorizontalAlignment.LEFT, false);
        p.boxValidBody = estiloCaja(workbook, fValidBody, cValidBg, cValidBorder, HorizontalAlignment.LEFT, true);
        p.boxLawTitle = estiloCaja(workbook, fLawTitle, cLawBg, cLawText, HorizontalAlignment.LEFT, false);
        p.boxLawBody = estiloCaja(workbook, fLawBody, cLawBg, cLawText, HorizontalAlignment.LEFT, true);
        p.boxWarnTitle = estiloCaja(workbook, fWarnTitle, cSubBannerBg, cBanner, HorizontalAlignment.LEFT, false);
        p.boxWarnBody = estiloCaja(workbook, fSubBanner, cSubBannerBg, cBanner, HorizontalAlignment.LEFT, true);
        return p;
    }

    private XSSFFont crearFuente(XSSFWorkbook workbook, int sizePt, boolean bold, XSSFColor color) {
        XSSFFont font = workbook.createFont();
        font.setFontName(FUENTE_LIBRO);
        font.setFontHeightInPoints((short) sizePt);
        font.setBold(bold);
        font.setColor(color);
        return font;
    }

    private XSSFCellStyle estiloHeader(
            XSSFWorkbook workbook,
            XSSFFont font,
            XSSFColor bg,
            XSSFColor bottomBorder,
            XSSFColor sideBorder
    ) {
        XSSFCellStyle style = workbook.createCellStyle();
        style.setFont(font);
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        style.setFillForegroundColor(bg);
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        style.setBorderTop(BorderStyle.THIN);
        style.setTopBorderColor(sideBorder);
        style.setBorderLeft(BorderStyle.THIN);
        style.setLeftBorderColor(sideBorder);
        style.setBorderRight(BorderStyle.THIN);
        style.setRightBorderColor(sideBorder);
        style.setBorderBottom(BorderStyle.MEDIUM);
        style.setBottomBorderColor(bottomBorder);
        return style;
    }

    private XSSFCellStyle estiloDatos(
            XSSFWorkbook workbook,
            XSSFFont font,
            XSSFColor bg,
            XSSFColor borderColor,
            HorizontalAlignment align,
            boolean wrap,
            short dataFormat
    ) {
        XSSFCellStyle style = workbook.createCellStyle();
        style.setFont(font);
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        style.setFillForegroundColor(bg);
        style.setAlignment(align);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        style.setWrapText(wrap);
        if (dataFormat > 0) {
            style.setDataFormat(dataFormat);
        }
        style.setBorderTop(BorderStyle.THIN);
        style.setTopBorderColor(borderColor);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBottomBorderColor(borderColor);
        style.setBorderLeft(BorderStyle.THIN);
        style.setLeftBorderColor(borderColor);
        style.setBorderRight(BorderStyle.THIN);
        style.setRightBorderColor(borderColor);
        return style;
    }

    private XSSFCellStyle estiloCaja(
            XSSFWorkbook workbook,
            XSSFFont font,
            XSSFColor bg,
            XSSFColor borderColor,
            HorizontalAlignment align,
            boolean wrap
    ) {
        return estiloDatos(workbook, font, bg, borderColor, align, wrap, (short) 0);
    }

    private XSSFColor rgb(String hex, IndexedColorMap colorMap) {
        String clean = hex.startsWith("#") ? hex.substring(1) : hex;
        if (clean.length() != 6) {
            throw new IllegalArgumentException("Color HEX inválido: " + hex);
        }
        int r = Integer.parseInt(clean.substring(0, 2), 16);
        int g = Integer.parseInt(clean.substring(2, 4), 16);
        int b = Integer.parseInt(clean.substring(4, 6), 16);
        if (b > r || b > g) {
            throw new IllegalArgumentException("Color no permitido (contiene componente azul): " + hex);
        }
        return new XSSFColor(new byte[]{(byte) r, (byte) g, (byte) b}, colorMap);
    }

    private static final class StylePalette {
        XSSFCellStyle headerObligatorio;
        XSSFCellStyle headerOpcional;
        XSSFCellStyle dataTextWhite;
        XSSFCellStyle dataTextZebra;
        XSSFCellStyle dataIntWhite;
        XSSFCellStyle dataIntZebra;
        XSSFCellStyle dataDecWhite;
        XSSFCellStyle dataDecZebra;
        XSSFCellStyle dataDateWhite;
        XSSFCellStyle dataDateZebra;
        XSSFCellStyle dataTimeWhite;
        XSSFCellStyle dataTimeZebra;
        XSSFCellStyle banner;
        XSSFCellStyle subBanner;
        XSSFCellStyle legendObligatorio;
        XSSFCellStyle legendOpcional;
        XSSFCellStyle guideWrapWhite;
        XSSFCellStyle guideWrapZebra;
        XSSFCellStyle guideBoldWhite;
        XSSFCellStyle guideBoldZebra;
        XSSFCellStyle badgeObligatoria;
        XSSFCellStyle badgeOpcional;
        XSSFCellStyle boxValidTitle;
        XSSFCellStyle boxValidBody;
        XSSFCellStyle boxLawTitle;
        XSSFCellStyle boxLawBody;
        XSSFCellStyle boxWarnTitle;
        XSSFCellStyle boxWarnBody;
    }
}
