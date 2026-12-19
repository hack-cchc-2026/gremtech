package cl.gremtech.backend.plan;

import cl.gremtech.backend.common.ContratoConstantes;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public class ExcelPlanParser {

    private static final List<String> HOJAS_REQUERIDAS = List.of(
            "Obra", "Zonas", "Cuadrillas", "Maquinas", "Tareas", "Trabajadores"
    );

    public record ParseResult(boolean ok, List<String> errores, Map<String, Object> plan) {
    }

    public ParseResult parse(InputStream inputStream) {
        List<String> errores = new ArrayList<>();
        DataFormatter formatter = new DataFormatter(Locale.ROOT);

        try (XSSFWorkbook workbook = new XSSFWorkbook(inputStream)) {
            for (String hojaNombre : HOJAS_REQUERIDAS) {
                if (workbook.getSheet(hojaNombre) == null) {
                    errores.add("Falta la hoja requerida: " + hojaNombre);
                }
            }
            if (!errores.isEmpty()) {
                return new ParseResult(false, errores, null);
            }

            Map<String, Object> obra = parseObra(workbook.getSheet("Obra"), formatter, errores);
            List<Map<String, Object>> zonas = parseZonas(workbook.getSheet("Zonas"), formatter, errores);
            List<Map<String, Object>> cuadrillas = parseCuadrillas(workbook.getSheet("Cuadrillas"), formatter, errores);
            List<Map<String, Object>> maquinas = parseMaquinas(workbook.getSheet("Maquinas"), formatter, errores);
            List<Map<String, Object>> tareas = parseTareas(workbook.getSheet("Tareas"), formatter, errores);
            List<Map<String, Object>> trabajadores = parseTrabajadores(workbook.getSheet("Trabajadores"), formatter, errores);

            validarReferencias(zonas, cuadrillas, maquinas, tareas, trabajadores, errores);

            if (!errores.isEmpty()) {
                return new ParseResult(false, errores, null);
            }

            Map<String, Object> plan = new LinkedHashMap<>();
            plan.put("obra", obra);
            plan.put("zonas", zonas);
            plan.put("cuadrillas", cuadrillas);
            plan.put("maquinas", maquinas);
            plan.put("tareas", tareas);
            plan.put("trabajadores", trabajadores);

            return new ParseResult(true, List.of(), plan);
        } catch (Exception ex) {
            return new ParseResult(false, List.of("Error al leer el archivo Excel: " + ex.getMessage()), null);
        }
    }

    private Map<String, Object> parseObra(Sheet sheet, DataFormatter formatter, List<String> errores) {
        Map<String, Integer> headers = readHeaders(sheet, formatter);
        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (isRowEmpty(row, formatter)) {
                continue;
            }
            String id = getString(row, headers, "id", formatter);
            String nombre = getString(row, headers, "nombre", formatter);
            String fecha = getString(row, headers, "fecha", formatter);
            String inicioJornada = getString(row, headers, "inicio_jornada", formatter);
            String finJornada = getString(row, headers, "fin_jornada", formatter);
            String colacionInicio = getString(row, headers, "colacion_inicio", formatter);
            String colacionFin = getString(row, headers, "colacion_fin", formatter);

            if (isBlank(id)) {
                errores.add("Hoja Obra fila " + (r + 1) + ": 'id' es obligatorio");
            }
            if (isBlank(nombre)) {
                errores.add("Hoja Obra fila " + (r + 1) + ": 'nombre' es obligatorio");
            }

            Map<String, Object> jornada = new LinkedHashMap<>();
            jornada.put("inicio", inicioJornada != null ? inicioJornada : "08:00");
            jornada.put("fin", finJornada != null ? finJornada : "18:00");
            List<String> colacion = new ArrayList<>();
            if (!isBlank(colacionInicio) && !isBlank(colacionFin)) {
                colacion.add(colacionInicio);
                colacion.add(colacionFin);
            } else {
                colacion.add("13:00");
                colacion.add("14:00");
            }
            jornada.put("colacion", colacion);

            Map<String, Object> obra = new LinkedHashMap<>();
            obra.put("id", id);
            obra.put("nombre", nombre);
            obra.put("fecha", fecha);
            obra.put("jornada", jornada);
            return obra;
        }
        errores.add("Hoja Obra: debe contener al menos una fila de datos");
        return Map.of();
    }

    private List<Map<String, Object>> parseZonas(Sheet sheet, DataFormatter formatter, List<String> errores) {
        Map<String, Integer> headers = readHeaders(sheet, formatter);
        List<Map<String, Object>> result = new ArrayList<>();
        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (isRowEmpty(row, formatter)) {
                continue;
            }
            String id = getString(row, headers, "id", formatter);
            String nombre = getString(row, headers, "nombre", formatter);
            Boolean exterior = getBoolean(row, headers, "exterior", formatter, "Zonas", r + 1, errores);
            Integer capacidad = getInteger(row, headers, "capacidad_personas", formatter, "Zonas", r + 1, errores);

            if (isBlank(id)) {
                errores.add("Hoja Zonas fila " + (r + 1) + ": 'id' es obligatorio");
                continue;
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("nombre", nombre);
            item.put("exterior", exterior != null && exterior);
            item.put("capacidad_personas", capacidad != null ? capacidad : 8);
            result.add(item);
        }
        if (result.isEmpty()) {
            errores.add("Hoja Zonas: debe contener al menos una zona");
        }
        return result;
    }

    private List<Map<String, Object>> parseCuadrillas(Sheet sheet, DataFormatter formatter, List<String> errores) {
        Map<String, Integer> headers = readHeaders(sheet, formatter);
        List<Map<String, Object>> result = new ArrayList<>();
        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (isRowEmpty(row, formatter)) {
                continue;
            }
            String id = getString(row, headers, "id", formatter);
            String nombre = getString(row, headers, "nombre", formatter);
            Integer personas = getInteger(row, headers, "personas", formatter, "Cuadrillas", r + 1, errores);
            String especialidad = getString(row, headers, "especialidad", formatter);
            String horaLlegada = getString(row, headers, "hora_llegada", formatter);

            if (isBlank(id)) {
                errores.add("Hoja Cuadrillas fila " + (r + 1) + ": 'id' es obligatorio");
                continue;
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("nombre", nombre);
            item.put("personas", personas != null ? personas : 0);
            item.put("especialidad", especialidad);
            item.put("hora_llegada", horaLlegada != null ? horaLlegada : "08:00");
            result.add(item);
        }
        return result;
    }

    private List<Map<String, Object>> parseMaquinas(Sheet sheet, DataFormatter formatter, List<String> errores) {
        Map<String, Integer> headers = readHeaders(sheet, formatter);
        List<Map<String, Object>> result = new ArrayList<>();
        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (isRowEmpty(row, formatter)) {
                continue;
            }
            String id = getString(row, headers, "id", formatter);
            String tipo = getString(row, headers, "tipo", formatter);
            String zonaBase = getString(row, headers, "zona_base", formatter);
            String desde = getString(row, headers, "desde", formatter);
            String hasta = getString(row, headers, "hasta", formatter);
            Boolean cargaSuspendida = getBoolean(row, headers, "carga_suspendida", formatter, "Maquinas", r + 1, errores);

            if (isBlank(id)) {
                errores.add("Hoja Maquinas fila " + (r + 1) + ": 'id' es obligatorio");
                continue;
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("tipo", tipo);
            item.put("zona_base", zonaBase);
            item.put("desde", desde);
            item.put("hasta", hasta);
            item.put("carga_suspendida", cargaSuspendida != null && cargaSuspendida);
            result.add(item);
        }
        return result;
    }

    private List<Map<String, Object>> parseTareas(Sheet sheet, DataFormatter formatter, List<String> errores) {
        Map<String, Integer> headers = readHeaders(sheet, formatter);
        List<Map<String, Object>> result = new ArrayList<>();
        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (isRowEmpty(row, formatter)) {
                continue;
            }
            String id = getString(row, headers, "id", formatter);
            String nombre = getString(row, headers, "nombre", formatter);
            String zona = getString(row, headers, "zona", formatter);
            String cuadrilla = getString(row, headers, "cuadrilla", formatter);
            String maquina = getString(row, headers, "maquina", formatter);
            String inicioPlan = getString(row, headers, "inicio_plan", formatter);
            Double durMin = getDouble(row, headers, "dur_min_h", formatter, "Tareas", r + 1, errores);
            Double durProb = getDouble(row, headers, "dur_probable_h", formatter, "Tareas", r + 1, errores);
            Double durMax = getDouble(row, headers, "dur_max_h", formatter, "Tareas", r + 1, errores);
            Boolean altura = getBoolean(row, headers, "altura", formatter, "Tareas", r + 1, errores);
            Boolean sol = getBoolean(row, headers, "sol", formatter, "Tareas", r + 1, errores);
            String material = getString(row, headers, "material", formatter);
            Double pesoKg = getDouble(row, headers, "peso_kg", formatter, "Tareas", r + 1, errores);
            String dependeRaw = getString(row, headers, "depende_de", formatter);
            Boolean fija = getBoolean(row, headers, "fija", formatter, "Tareas", r + 1, errores);

            if (isBlank(id)) {
                errores.add("Hoja Tareas fila " + (r + 1) + ": 'id' es obligatorio");
                continue;
            }

            if (durMin != null && durProb != null && durMax != null) {
                if (durMin > durProb || durProb > durMax) {
                    errores.add("Tarea " + id + ": debe cumplirse dur_min_h <= dur_probable_h <= dur_max_h ("
                            + durMin + ", " + durProb + ", " + durMax + ")");
                }
            } else {
                errores.add("Tarea " + id + ": dur_min_h, dur_probable_h y dur_max_h son obligatorios");
            }

            List<String> dependeDe = isBlank(dependeRaw)
                    ? List.of()
                    : Arrays.stream(dependeRaw.split(","))
                            .map(String::trim)
                            .filter(s -> !s.isEmpty())
                            .toList();

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("nombre", nombre);
            item.put("zona", zona);
            item.put("cuadrilla", cuadrilla);
            item.put("maquina", isBlank(maquina) ? null : maquina);
            item.put("inicio_plan", inicioPlan);
            item.put("dur_min_h", durMin);
            item.put("dur_probable_h", durProb);
            item.put("dur_max_h", durMax);
            item.put("altura", altura != null && altura);
            item.put("sol", sol != null && sol);
            item.put("material", material);
            item.put("peso_kg", pesoKg != null ? (pesoKg % 1 == 0 ? pesoKg.intValue() : pesoKg) : 0);
            item.put("depende_de", dependeDe);
            item.put("fija", fija != null && fija);
            result.add(item);
        }
        return result;
    }

    private List<Map<String, Object>> parseTrabajadores(Sheet sheet, DataFormatter formatter, List<String> errores) {
        Map<String, Integer> headers = readHeaders(sheet, formatter);
        List<Map<String, Object>> result = new ArrayList<>();
        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (isRowEmpty(row, formatter)) {
                continue;
            }
            String id = getString(row, headers, "id", formatter);
            String alias = getString(row, headers, "alias", formatter);
            String rol = getString(row, headers, "rol", formatter);
            String cuadrilla = getString(row, headers, "cuadrilla", formatter);
            Boolean consentimiento = getBoolean(row, headers, "consentimiento", formatter, "Trabajadores", r + 1, errores);
            String fechaConsentimiento = getString(row, headers, "fecha_consentimiento", formatter);

            if (isBlank(id)) {
                errores.add("Hoja Trabajadores fila " + (r + 1) + ": 'id' es obligatorio");
                continue;
            }
            if (isBlank(rol) || !ContratoConstantes.ROLES_VALIDOS.contains(rol)) {
                errores.add("Trabajador " + id + ": rol invalido '" + rol
                        + "'. Valores validos: " + ContratoConstantes.ROLES_VALIDOS);
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("alias", alias);
            item.put("rol", rol);
            item.put("cuadrilla", isBlank(cuadrilla) ? null : cuadrilla);
            item.put("consentimiento", consentimiento != null && consentimiento);
            item.put("fecha_consentimiento", isBlank(fechaConsentimiento) ? null : fechaConsentimiento);
            result.add(item);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private void validarReferencias(
            List<Map<String, Object>> zonas,
            List<Map<String, Object>> cuadrillas,
            List<Map<String, Object>> maquinas,
            List<Map<String, Object>> tareas,
            List<Map<String, Object>> trabajadores,
            List<String> errores
    ) {
        Set<String> zonaIds = extractIds(zonas);
        Set<String> cuadrillaIds = extractIds(cuadrillas);
        Set<String> maquinaIds = extractIds(maquinas);
        Set<String> tareaIds = extractIds(tareas);

        for (Map<String, Object> maq : maquinas) {
            String maqId = (String) maq.get("id");
            String zonaBase = (String) maq.get("zona_base");
            if (!isBlank(zonaBase) && !zonaIds.contains(zonaBase)) {
                errores.add("Maquina " + maqId + ": zona_base '" + zonaBase + "' no existe en hoja Zonas");
            }
        }

        for (Map<String, Object> tarea : tareas) {
            String tareaId = (String) tarea.get("id");
            String zona = (String) tarea.get("zona");
            String cuadrilla = (String) tarea.get("cuadrilla");
            String maquina = (String) tarea.get("maquina");

            if (isBlank(zona) || !zonaIds.contains(zona)) {
                errores.add("Tarea " + tareaId + ": zona '" + zona + "' no existe en hoja Zonas");
            }
            if (isBlank(cuadrilla) || !cuadrillaIds.contains(cuadrilla)) {
                errores.add("Tarea " + tareaId + ": cuadrilla '" + cuadrilla + "' no existe en hoja Cuadrillas");
            }
            if (!isBlank(maquina) && !maquinaIds.contains(maquina)) {
                errores.add("Tarea " + tareaId + ": maquina '" + maquina + "' no existe en hoja Maquinas");
            }
            Object depsObj = tarea.get("depende_de");
            if (depsObj instanceof List<?> deps) {
                for (Object dep : deps) {
                    String depId = dep == null ? null : dep.toString();
                    if (!isBlank(depId) && !tareaIds.contains(depId)) {
                        errores.add("Tarea " + tareaId + ": depende_de '" + depId + "' no existe en hoja Tareas");
                    }
                }
            }
        }

        for (Map<String, Object> trab : trabajadores) {
            String trabId = (String) trab.get("id");
            String cuadrilla = (String) trab.get("cuadrilla");
            if (!isBlank(cuadrilla) && !cuadrillaIds.contains(cuadrilla)) {
                errores.add("Trabajador " + trabId + ": cuadrilla '" + cuadrilla + "' no existe en hoja Cuadrillas");
            }
        }
    }

    private Set<String> extractIds(List<Map<String, Object>> items) {
        Set<String> ids = new LinkedHashSet<>();
        for (Map<String, Object> item : items) {
            Object id = item.get("id");
            if (id instanceof String s && !s.isBlank()) {
                ids.add(s);
            }
        }
        return ids;
    }

    private Map<String, Integer> readHeaders(Sheet sheet, DataFormatter formatter) {
        Map<String, Integer> headers = new LinkedHashMap<>();
        Row headerRow = sheet.getRow(0);
        if (headerRow == null) {
            return headers;
        }
        for (int c = 0; c < headerRow.getLastCellNum(); c++) {
            Cell cell = headerRow.getCell(c);
            if (cell != null) {
                String name = formatter.formatCellValue(cell).trim().toLowerCase(Locale.ROOT);
                if (!name.isEmpty()) {
                    headers.put(name, c);
                }
            }
        }
        return headers;
    }

    private boolean isRowEmpty(Row row, DataFormatter formatter) {
        if (row == null) {
            return true;
        }
        for (int c = 0; c < row.getLastCellNum(); c++) {
            Cell cell = row.getCell(c);
            if (cell != null && cell.getCellType() != CellType.BLANK) {
                String value = formatter.formatCellValue(cell);
                if (value != null && !value.trim().isEmpty()) {
                    return false;
                }
            }
        }
        return true;
    }

    private String getString(Row row, Map<String, Integer> headers, String column, DataFormatter formatter) {
        Integer idx = headers.get(column);
        if (idx == null) {
            return null;
        }
        Cell cell = row.getCell(idx);
        if (cell == null || cell.getCellType() == CellType.BLANK) {
            return null;
        }
        String value = formatter.formatCellValue(cell).trim();
        return value.isEmpty() ? null : value;
    }

    private Boolean getBoolean(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String sheetName,
            int rowNum,
            List<String> errores
    ) {
        Integer idx = headers.get(column);
        if (idx == null) {
            return null;
        }
        Cell cell = row.getCell(idx);
        if (cell == null || cell.getCellType() == CellType.BLANK) {
            return null;
        }
        if (cell.getCellType() == CellType.BOOLEAN) {
            return cell.getBooleanCellValue();
        }
        String raw = formatter.formatCellValue(cell).trim().toLowerCase(Locale.ROOT);
        if (raw.isEmpty()) {
            return null;
        }
        if (raw.equals("sí") || raw.equals("si") || raw.equals("true") || raw.equals("1") || raw.equals("yes")) {
            return true;
        }
        if (raw.equals("no") || raw.equals("false") || raw.equals("0")) {
            return false;
        }
        errores.add("Hoja " + sheetName + " fila " + rowNum + ": valor booleano invalido en '" + column + "': " + raw);
        return null;
    }

    private Integer getInteger(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String sheetName,
            int rowNum,
            List<String> errores
    ) {
        Double val = getDouble(row, headers, column, formatter, sheetName, rowNum, errores);
        return val == null ? null : val.intValue();
    }

    private Double getDouble(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String sheetName,
            int rowNum,
            List<String> errores
    ) {
        Integer idx = headers.get(column);
        if (idx == null) {
            return null;
        }
        Cell cell = row.getCell(idx);
        if (cell == null || cell.getCellType() == CellType.BLANK) {
            return null;
        }
        if (cell.getCellType() == CellType.NUMERIC) {
            return cell.getNumericCellValue();
        }
        String raw = formatter.formatCellValue(cell).trim();
        if (raw.isEmpty()) {
            return null;
        }
        try {
            return Double.parseDouble(raw.replace(',', '.'));
        } catch (NumberFormatException ex) {
            errores.add("Hoja " + sheetName + " fila " + rowNum + ": valor numerico invalido en '" + column + "': " + raw);
            return null;
        }
    }

    private boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
