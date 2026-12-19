package cl.gremtech.backend.plan;

import cl.gremtech.backend.common.ContratoConstantes;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class ExcelPlanParser {

    private static final String HOJA_ARCHIVO = "Archivo";
    private static final String HOJA_OBRA = "Obra";
    private static final String HOJA_ZONAS = "Zonas";
    private static final String HOJA_CUADRILLAS = "Cuadrillas";
    private static final String HOJA_MAQUINAS = "Maquinas";
    private static final String HOJA_TAREAS = "Tareas";
    private static final String HOJA_TRABAJADORES = "Trabajadores";
    private static final String HOJA_INSTRUCCIONES_KEY = "instrucciones";

    private static final List<String> HOJAS_REQUERIDAS = List.of(
            HOJA_OBRA, HOJA_ZONAS, HOJA_CUADRILLAS, HOJA_MAQUINAS, HOJA_TAREAS, HOJA_TRABAJADORES
    );

    private static final List<String> HEADERS_OBRA = List.of("id", "nombre", "fecha");
    private static final List<String> HEADERS_ZONAS = List.of("id", "nombre", "exterior", "capacidad_personas");
    private static final List<String> HEADERS_CUADRILLAS = List.of(
            "id", "nombre", "personas", "especialidad", "hora_llegada"
    );
    private static final List<String> HEADERS_MAQUINAS = List.of(
            "id", "tipo", "zona_base", "desde", "hasta", "carga_suspendida"
    );
    private static final List<String> HEADERS_TAREAS = List.of(
            "id", "nombre", "zona", "cuadrilla", "inicio_plan",
            "dur_min_h", "dur_probable_h", "dur_max_h", "altura", "sol"
    );
    private static final List<String> HEADERS_TRABAJADORES = List.of(
            "id", "alias", "rol", "cuadrilla", "consentimiento", "fecha_consentimiento"
    );

    private static final String DEFAULT_INICIO_JORNADA = "08:00";
    private static final String DEFAULT_FIN_JORNADA = "18:00";
    private static final String DEFAULT_COLACION_INICIO = "13:00";
    private static final String DEFAULT_COLACION_FIN = "14:00";

    private static final int MIN_ALIAS_LEN = 2;
    private static final int MAX_ALIAS_LEN = 80;
    private static final int MAX_ALIAS_ALTERNATIVOS = 5;
    private static final double EPSILON = 1e-6;

    private static final Set<String> ROLES_TERRENO = Set.of(
            "constructor", "soldador", "operador_maquinaria"
    );

    private static final Pattern DIACRITICOS_PATTERN = Pattern.compile("\\p{M}+");
    private static final Pattern DATE_ISO_PATTERN = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final Pattern TIME_PATTERN = Pattern.compile("^(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$");
    private static final Pattern ZONA_QR_ID_PATTERN = Pattern.compile("^Z-[A-Z0-9]+$");
    private static final Pattern NUMBER_SUFFIX_PATTERN = Pattern.compile("[dDfF]$");

    private final PlanProperties properties;

    public ExcelPlanParser() {
        this(new PlanProperties());
    }

    @Autowired
    public ExcelPlanParser(PlanProperties properties) {
        this.properties = properties != null ? properties : new PlanProperties();
    }

    public record ParseResult(
            boolean ok,
            List<String> errores,
            Map<String, Object> plan,
            List<PlanValidationIssue> erroresDetalle,
            Map<String, List<PlanValidationIssue>> erroresPorHoja,
            List<String> advertencias,
            List<PlanValidationIssue> advertenciasDetalle,
            Map<String, Object> resumen
    ) {
    }

    public ParseResult parse(InputStream inputStream) {
        if (inputStream == null) {
            return parse(null, null, false);
        }
        try {
            long maxBytes = properties.getMaxArchivoBytes();
            byte[] bytes;
            if (maxBytes > 0 && maxBytes < Integer.MAX_VALUE) {
                bytes = inputStream.readNBytes((int) maxBytes + 1);
            } else {
                bytes = inputStream.readAllBytes();
            }
            return parse(bytes, null, false);
        } catch (IOException ex) {
            List<PlanValidationIssue> errores = List.of(
                    PlanValidationIssue.error(
                            HOJA_ARCHIVO,
                            null,
                            null,
                            "ARCHIVO_INVALIDO",
                            null,
                            "Error al leer el archivo Excel: " + safeMessage(ex)
                    )
            );
            return buildResult(null, false, errores, List.of(), null, 0, 0, 0, 0, 0, List.of());
        }
    }

    public ParseResult parse(byte[] contenido, String nombreArchivo, boolean estricto) {
        List<PlanValidationIssue> errores = new ArrayList<>();
        List<PlanValidationIssue> advertencias = new ArrayList<>();

        if (contenido == null || contenido.length == 0) {
            errores.add(PlanValidationIssue.error(
                    HOJA_ARCHIVO, null, null, "ARCHIVO_VACIO", nombreArchivo,
                    "El archivo Excel esta vacio"
            ));
            return buildResult(nombreArchivo, estricto, errores, advertencias, null, 0, 0, 0, 0, 0, List.of());
        }

        long maxBytes = properties.getMaxArchivoBytes();
        if (maxBytes > 0 && contenido.length > maxBytes) {
            errores.add(PlanValidationIssue.error(
                    HOJA_ARCHIVO, null, null, "ARCHIVO_DEMASIADO_GRANDE", contenido.length,
                    "El archivo supera el tamano maximo permitido de " + maxBytes + " bytes"
            ));
            return buildResult(nombreArchivo, estricto, errores, advertencias, null, 0, 0, 0, 0, 0, List.of());
        }

        if (!tieneFirmaOoxmlZip(contenido)) {
            errores.add(PlanValidationIssue.error(
                    HOJA_ARCHIVO, null, null, "ARCHIVO_INVALIDO", nombreArchivo,
                    "El archivo no es un Excel .xlsx valido (OOXML)"
            ));
            return buildResult(nombreArchivo, estricto, errores, advertencias, null, 0, 0, 0, 0, 0, List.of());
        }

        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        int maxFilas = properties.getMaxFilasPorHoja();

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(contenido))) {
            Map<String, Sheet> hojasPorClave = new LinkedHashMap<>();
            for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
                Sheet sheet = workbook.getSheetAt(i);
                String clave = normalizarClave(sheet.getSheetName());
                if (HOJA_INSTRUCCIONES_KEY.equals(clave)) {
                    continue;
                }
                hojasPorClave.putIfAbsent(clave, sheet);
            }

            List<String> hojasProcesadas = new ArrayList<>();
            for (String hojaNombre : HOJAS_REQUERIDAS) {
                String clave = normalizarClave(hojaNombre);
                if (hojasPorClave.containsKey(clave)) {
                    hojasProcesadas.add(hojaNombre);
                } else {
                    errores.add(PlanValidationIssue.error(
                            hojaNombre, null, null, "HOJA_FALTANTE", hojaNombre,
                            "Falta la hoja requerida: " + hojaNombre
                    ));
                }
            }
            if (!errores.isEmpty()) {
                return buildResult(
                        nombreArchivo, estricto, errores, advertencias, null,
                        0, 0, 0, 0, 0, hojasProcesadas
                );
            }

            ObraParsed obra = parseObra(
                    hojasPorClave.get(normalizarClave(HOJA_OBRA)), formatter, maxFilas, errores, advertencias
            );
            List<ZonaParsed> zonas = parseZonas(
                    hojasPorClave.get(normalizarClave(HOJA_ZONAS)), formatter, maxFilas, errores, advertencias
            );
            List<CuadrillaParsed> cuadrillas = parseCuadrillas(
                    hojasPorClave.get(normalizarClave(HOJA_CUADRILLAS)), formatter, maxFilas, errores
            );
            List<MaquinaParsed> maquinas = parseMaquinas(
                    hojasPorClave.get(normalizarClave(HOJA_MAQUINAS)), formatter, maxFilas, errores
            );
            List<TareaParsed> tareas = parseTareas(
                    hojasPorClave.get(normalizarClave(HOJA_TAREAS)), formatter, maxFilas, obra, errores
            );
            List<TrabajadorParsed> trabajadores = parseTrabajadores(
                    hojasPorClave.get(normalizarClave(HOJA_TRABAJADORES)), formatter, maxFilas, errores, advertencias
            );

            validarReferenciasYReglasCruzadas(obra, zonas, cuadrillas, maquinas, tareas, trabajadores, errores, advertencias);
            detectarCiclosTareas(tareas, errores);

            if (estricto && !advertencias.isEmpty()) {
                for (PlanValidationIssue adv : advertencias) {
                    errores.add(adv.comoError());
                }
            }

            int zonasCount = zonas.size();
            int cuadrillasCount = cuadrillas.size();
            int maquinasCount = maquinas.size();
            int tareasCount = tareas.size();
            int trabajadoresCount = trabajadores.size();

            if (!errores.isEmpty()) {
                return buildResult(
                        nombreArchivo, estricto, errores, advertencias, null,
                        zonasCount, cuadrillasCount, maquinasCount, tareasCount, trabajadoresCount, hojasProcesadas
                );
            }

            Map<String, Object> plan = new LinkedHashMap<>();
            plan.put("obra", obra.data());
            plan.put("zonas", zonas.stream().map(ZonaParsed::data).toList());
            plan.put("cuadrillas", cuadrillas.stream().map(CuadrillaParsed::data).toList());
            plan.put("maquinas", maquinas.stream().map(MaquinaParsed::data).toList());
            plan.put("tareas", tareas.stream().map(TareaParsed::data).toList());
            plan.put("trabajadores", trabajadores.stream().map(TrabajadorParsed::data).toList());

            return buildResult(
                    nombreArchivo, estricto, errores, advertencias, plan,
                    zonasCount, cuadrillasCount, maquinasCount, tareasCount, trabajadoresCount, hojasProcesadas
            );
        } catch (Exception ex) {
            errores.add(PlanValidationIssue.error(
                    HOJA_ARCHIVO, null, null, "ARCHIVO_INVALIDO", nombreArchivo,
                    "No se pudo abrir el archivo Excel (.xlsx): " + safeMessage(ex)
            ));
            return buildResult(nombreArchivo, estricto, errores, advertencias, null, 0, 0, 0, 0, 0, List.of());
        }
    }

    private ObraParsed parseObra(
            Sheet sheet,
            DataFormatter formatter,
            int maxFilas,
            List<PlanValidationIssue> errores,
            List<PlanValidationIssue> advertencias
    ) {
        Map<String, Integer> headers = readHeaders(sheet, formatter);
        validarHeaders(HOJA_OBRA, headers, HEADERS_OBRA, errores);

        ObraParsed primera = null;
        int filasDatos = 0;

        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (isRowEmpty(row, formatter)) {
                continue;
            }
            filasDatos++;
            if (excedeLimiteFilas(HOJA_OBRA, r + 1, filasDatos, maxFilas, errores)) {
                break;
            }
            if (primera != null) {
                if (filasDatos == 2) {
                    advertencias.add(PlanValidationIssue.advertencia(
                            HOJA_OBRA, r + 1, null, "MULTIPLES_OBRAS",
                            readString(row, headers, "id", formatter),
                            "La hoja Obra contiene mas de una fila de datos; se utiliza la primera"
                    ));
                }
                continue;
            }

            int rowNum = r + 1;
            String id = readRequiredString(row, headers, "id", formatter, HOJA_OBRA, rowNum, errores);
            String nombre = readRequiredString(row, headers, "nombre", formatter, HOJA_OBRA, rowNum, errores);
            String fecha = readRequiredDate(row, headers, "fecha", formatter, HOJA_OBRA, rowNum, errores);

            String inicioJornada = readOptionalTime(
                    row, headers, "inicio_jornada", DEFAULT_INICIO_JORNADA, formatter, HOJA_OBRA, rowNum, errores
            );
            String finJornada = readOptionalTime(
                    row, headers, "fin_jornada", DEFAULT_FIN_JORNADA, formatter, HOJA_OBRA, rowNum, errores
            );

            boolean colIniPresent = isCellPresent(row, headers, "colacion_inicio", formatter);
            boolean colFinPresent = isCellPresent(row, headers, "colacion_fin", formatter);
            String colacionInicio;
            String colacionFin;
            if (!colIniPresent && !colFinPresent) {
                colacionInicio = DEFAULT_COLACION_INICIO;
                colacionFin = DEFAULT_COLACION_FIN;
            } else if (colIniPresent && !colFinPresent) {
                colacionInicio = readTime(row, headers, "colacion_inicio", formatter, HOJA_OBRA, rowNum, errores);
                colacionFin = null;
                errores.add(PlanValidationIssue.error(
                        HOJA_OBRA, rowNum, "colacion_fin", "JORNADA_INVALIDA", null,
                        "Debe indicar tanto 'colacion_inicio' como 'colacion_fin'"
                ));
            } else if (!colIniPresent) {
                colacionInicio = null;
                colacionFin = readTime(row, headers, "colacion_fin", formatter, HOJA_OBRA, rowNum, errores);
                errores.add(PlanValidationIssue.error(
                        HOJA_OBRA, rowNum, "colacion_inicio", "JORNADA_INVALIDA", null,
                        "Debe indicar tanto 'colacion_inicio' como 'colacion_fin'"
                ));
            } else {
                colacionInicio = readTime(row, headers, "colacion_inicio", formatter, HOJA_OBRA, rowNum, errores);
                colacionFin = readTime(row, headers, "colacion_fin", formatter, HOJA_OBRA, rowNum, errores);
            }

            Integer inicioMin = parseHoraMinutos(inicioJornada);
            Integer finMin = parseHoraMinutos(finJornada);
            Integer colIniMin = parseHoraMinutos(colacionInicio);
            Integer colFinMin = parseHoraMinutos(colacionFin);

            boolean jornadaValida = inicioMin != null && finMin != null && colIniMin != null && colFinMin != null;
            if (inicioMin != null && finMin != null && inicioMin >= finMin) {
                errores.add(PlanValidationIssue.error(
                        HOJA_OBRA, rowNum, "fin_jornada", "JORNADA_INVALIDA",
                        inicioJornada + "-" + finJornada,
                        "La hora de inicio de jornada debe ser menor que la hora de fin"
                ));
                jornadaValida = false;
            }
            if (colIniMin != null && colFinMin != null && colIniMin >= colFinMin) {
                errores.add(PlanValidationIssue.error(
                        HOJA_OBRA, rowNum, "colacion_fin", "JORNADA_INVALIDA",
                        colacionInicio + "-" + colacionFin,
                        "La hora de inicio de colacion debe ser menor que la hora de fin de colacion"
                ));
                jornadaValida = false;
            }
            if (inicioMin != null && finMin != null && colIniMin != null && colFinMin != null
                    && colIniMin < colFinMin && (colIniMin < inicioMin || colFinMin > finMin)) {
                errores.add(PlanValidationIssue.error(
                        HOJA_OBRA, rowNum, "colacion_inicio", "JORNADA_INVALIDA",
                        colacionInicio + "-" + colacionFin,
                        "La colacion debe estar dentro del rango de la jornada ["
                                + inicioJornada + ", " + finJornada + "]"
                ));
                jornadaValida = false;
            }

            Map<String, Object> jornada = new LinkedHashMap<>();
            jornada.put("inicio", inicioJornada);
            jornada.put("fin", finJornada);
            jornada.put("colacion", List.of(
                    colacionInicio != null ? colacionInicio : "",
                    colacionFin != null ? colacionFin : ""
            ));

            Map<String, Object> obraMap = new LinkedHashMap<>();
            obraMap.put("id", id);
            obraMap.put("nombre", nombre);
            obraMap.put("fecha", fecha);
            obraMap.put("jornada", jornada);

            primera = new ObraParsed(
                    obraMap,
                    jornadaValida ? inicioMin : null,
                    jornadaValida ? finMin : null,
                    jornadaValida ? colIniMin : null,
                    jornadaValida ? colFinMin : null,
                    inicioJornada,
                    finJornada
            );
        }

        if (primera == null) {
            errores.add(PlanValidationIssue.error(
                    HOJA_OBRA, null, null, "HOJA_VACIA", null,
                    "La hoja Obra debe contener al menos una fila de datos"
            ));
            return new ObraParsed(Map.of(), null, null, null, null, null, null);
        }
        return primera;
    }

    private List<ZonaParsed> parseZonas(
            Sheet sheet,
            DataFormatter formatter,
            int maxFilas,
            List<PlanValidationIssue> errores,
            List<PlanValidationIssue> advertencias
    ) {
        Map<String, Integer> headers = readHeaders(sheet, formatter);
        validarHeaders(HOJA_ZONAS, headers, HEADERS_ZONAS, errores);

        List<ZonaParsed> result = new ArrayList<>();
        Set<String> idsVistos = new LinkedHashSet<>();
        int filasDatos = 0;

        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (isRowEmpty(row, formatter)) {
                continue;
            }
            filasDatos++;
            int rowNum = r + 1;
            if (excedeLimiteFilas(HOJA_ZONAS, rowNum, filasDatos, maxFilas, errores)) {
                break;
            }

            String id = readRequiredString(row, headers, "id", formatter, HOJA_ZONAS, rowNum, errores);
            String nombre = readRequiredString(row, headers, "nombre", formatter, HOJA_ZONAS, rowNum, errores);
            Boolean exterior = readRequiredBoolean(row, headers, "exterior", formatter, HOJA_ZONAS, rowNum, errores);
            Integer capacidad = readRequiredInteger(
                    row, headers, "capacidad_personas", formatter, HOJA_ZONAS, rowNum, errores
            );

            if (capacidad != null && capacidad < 1) {
                errores.add(PlanValidationIssue.error(
                        HOJA_ZONAS, rowNum, "capacidad_personas", "VALOR_FUERA_DE_RANGO", capacidad,
                        "capacidad_personas debe ser un entero mayor o igual a 1"
                ));
            }

            boolean esUnico = true;
            if (id != null) {
                if (!idsVistos.add(id)) {
                    esUnico = false;
                    errores.add(PlanValidationIssue.error(
                            HOJA_ZONAS, rowNum, "id", "ID_DUPLICADO", id,
                            "ID de zona duplicado: " + id
                    ));
                }
                if (!ZONA_QR_ID_PATTERN.matcher(id).matches()) {
                    advertencias.add(PlanValidationIssue.advertencia(
                            HOJA_ZONAS, rowNum, "id", "ZONA_ID_FORMATO_NO_QR", id,
                            "El ID de zona '" + id + "' no cumple el formato QR recomendado (^Z-[A-Z0-9]+$)"
                    ));
                }
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("nombre", nombre);
            item.put("exterior", exterior != null && exterior);
            item.put("capacidad_personas", capacidad);

            result.add(new ZonaParsed(item, rowNum, id, esUnico));
        }

        if (filasDatos == 0) {
            errores.add(PlanValidationIssue.error(
                    HOJA_ZONAS, null, null, "HOJA_VACIA", null,
                    "La hoja Zonas debe contener al menos una zona"
            ));
        }
        return result;
    }

    private List<CuadrillaParsed> parseCuadrillas(
            Sheet sheet,
            DataFormatter formatter,
            int maxFilas,
            List<PlanValidationIssue> errores
    ) {
        Map<String, Integer> headers = readHeaders(sheet, formatter);
        validarHeaders(HOJA_CUADRILLAS, headers, HEADERS_CUADRILLAS, errores);

        List<CuadrillaParsed> result = new ArrayList<>();
        Set<String> idsVistos = new LinkedHashSet<>();
        int filasDatos = 0;

        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (isRowEmpty(row, formatter)) {
                continue;
            }
            filasDatos++;
            int rowNum = r + 1;
            if (excedeLimiteFilas(HOJA_CUADRILLAS, rowNum, filasDatos, maxFilas, errores)) {
                break;
            }

            String id = readRequiredString(row, headers, "id", formatter, HOJA_CUADRILLAS, rowNum, errores);
            String nombre = readRequiredString(row, headers, "nombre", formatter, HOJA_CUADRILLAS, rowNum, errores);
            Integer personas = readRequiredInteger(
                    row, headers, "personas", formatter, HOJA_CUADRILLAS, rowNum, errores
            );
            String especialidad = readRequiredString(
                    row, headers, "especialidad", formatter, HOJA_CUADRILLAS, rowNum, errores
            );
            String horaLlegada = readRequiredTime(
                    row, headers, "hora_llegada", formatter, HOJA_CUADRILLAS, rowNum, errores
            );

            if (personas != null && personas < 1) {
                errores.add(PlanValidationIssue.error(
                        HOJA_CUADRILLAS, rowNum, "personas", "VALOR_FUERA_DE_RANGO", personas,
                        "personas debe ser un entero mayor o igual a 1"
                ));
            }

            boolean esUnico = true;
            if (id != null && !idsVistos.add(id)) {
                esUnico = false;
                errores.add(PlanValidationIssue.error(
                        HOJA_CUADRILLAS, rowNum, "id", "ID_DUPLICADO", id,
                        "ID de cuadrilla duplicado: " + id
                ));
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("nombre", nombre);
            item.put("personas", personas);
            item.put("especialidad", especialidad);
            item.put("hora_llegada", horaLlegada);

            result.add(new CuadrillaParsed(item, rowNum, id, horaLlegada, parseHoraMinutos(horaLlegada), esUnico));
        }

        if (filasDatos == 0) {
            errores.add(PlanValidationIssue.error(
                    HOJA_CUADRILLAS, null, null, "HOJA_VACIA", null,
                    "La hoja Cuadrillas debe contener al menos una cuadrilla"
            ));
        }
        return result;
    }

    private List<MaquinaParsed> parseMaquinas(
            Sheet sheet,
            DataFormatter formatter,
            int maxFilas,
            List<PlanValidationIssue> errores
    ) {
        Map<String, Integer> headers = readHeaders(sheet, formatter);
        validarHeaders(HOJA_MAQUINAS, headers, HEADERS_MAQUINAS, errores);

        List<MaquinaParsed> result = new ArrayList<>();
        Set<String> idsVistos = new LinkedHashSet<>();
        int filasDatos = 0;

        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (isRowEmpty(row, formatter)) {
                continue;
            }
            filasDatos++;
            int rowNum = r + 1;
            if (excedeLimiteFilas(HOJA_MAQUINAS, rowNum, filasDatos, maxFilas, errores)) {
                break;
            }

            String id = readRequiredString(row, headers, "id", formatter, HOJA_MAQUINAS, rowNum, errores);
            String tipo = readRequiredString(row, headers, "tipo", formatter, HOJA_MAQUINAS, rowNum, errores);
            String zonaBase = readRequiredString(row, headers, "zona_base", formatter, HOJA_MAQUINAS, rowNum, errores);
            String desde = readRequiredTime(row, headers, "desde", formatter, HOJA_MAQUINAS, rowNum, errores);
            String hasta = readRequiredTime(row, headers, "hasta", formatter, HOJA_MAQUINAS, rowNum, errores);
            Boolean cargaSuspendida = readRequiredBoolean(
                    row, headers, "carga_suspendida", formatter, HOJA_MAQUINAS, rowNum, errores
            );

            Integer desdeMin = parseHoraMinutos(desde);
            Integer hastaMin = parseHoraMinutos(hasta);
            if (desdeMin != null && hastaMin != null && desdeMin >= hastaMin) {
                errores.add(PlanValidationIssue.error(
                        HOJA_MAQUINAS, rowNum, "hasta", "VENTANA_HORARIA_INVALIDA",
                        desde + "-" + hasta,
                        "La hora 'desde' debe ser menor que 'hasta'"
                ));
            }

            boolean esUnico = true;
            if (id != null && !idsVistos.add(id)) {
                esUnico = false;
                errores.add(PlanValidationIssue.error(
                        HOJA_MAQUINAS, rowNum, "id", "ID_DUPLICADO", id,
                        "ID de maquina duplicado: " + id
                ));
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("tipo", tipo);
            item.put("zona_base", zonaBase);
            item.put("desde", desde);
            item.put("hasta", hasta);
            item.put("carga_suspendida", cargaSuspendida != null && cargaSuspendida);

            result.add(new MaquinaParsed(
                    item, rowNum, id, zonaBase, desde, hasta, desdeMin, hastaMin, esUnico
            ));
        }

        return result;
    }

    private List<TareaParsed> parseTareas(
            Sheet sheet,
            DataFormatter formatter,
            int maxFilas,
            ObraParsed obra,
            List<PlanValidationIssue> errores
    ) {
        Map<String, Integer> headers = readHeaders(sheet, formatter);
        validarHeaders(HOJA_TAREAS, headers, HEADERS_TAREAS, errores);

        boolean tieneColZona = headers.containsKey("zona");
        boolean tieneColCuadrilla = headers.containsKey("cuadrilla");
        boolean tieneColMaquina = headers.containsKey("maquina");
        boolean tieneColDepende = headers.containsKey("depende_de");

        List<TareaParsed> result = new ArrayList<>();
        Set<String> idsVistos = new LinkedHashSet<>();
        int filasDatos = 0;

        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (isRowEmpty(row, formatter)) {
                continue;
            }
            filasDatos++;
            int rowNum = r + 1;
            if (excedeLimiteFilas(HOJA_TAREAS, rowNum, filasDatos, maxFilas, errores)) {
                break;
            }

            String id = readRequiredString(row, headers, "id", formatter, HOJA_TAREAS, rowNum, errores);
            String nombre = readRequiredString(row, headers, "nombre", formatter, HOJA_TAREAS, rowNum, errores);
            String zona = readRequiredString(row, headers, "zona", formatter, HOJA_TAREAS, rowNum, errores);
            String cuadrilla = readRequiredString(row, headers, "cuadrilla", formatter, HOJA_TAREAS, rowNum, errores);
            String maquina = tieneColMaquina ? readString(row, headers, "maquina", formatter) : null;
            String inicioPlan = readRequiredTime(row, headers, "inicio_plan", formatter, HOJA_TAREAS, rowNum, errores);
            Double durMin = readRequiredDouble(row, headers, "dur_min_h", formatter, HOJA_TAREAS, rowNum, errores);
            Double durProb = readRequiredDouble(row, headers, "dur_probable_h", formatter, HOJA_TAREAS, rowNum, errores);
            Double durMax = readRequiredDouble(row, headers, "dur_max_h", formatter, HOJA_TAREAS, rowNum, errores);
            Boolean altura = readRequiredBoolean(row, headers, "altura", formatter, HOJA_TAREAS, rowNum, errores);
            Boolean sol = readRequiredBoolean(row, headers, "sol", formatter, HOJA_TAREAS, rowNum, errores);
            String materialRaw = readString(row, headers, "material", formatter);
            String material = materialRaw == null ? "" : materialRaw;
            Double pesoKg = readDouble(row, headers, "peso_kg", formatter, HOJA_TAREAS, rowNum, errores);
            String dependeRaw = tieneColDepende ? readString(row, headers, "depende_de", formatter) : null;
            Boolean fija = readBoolean(row, headers, "fija", formatter, HOJA_TAREAS, rowNum, errores);

            Integer inicioPlanMin = parseHoraMinutos(inicioPlan);
            if (inicioPlanMin != null && obra.inicioMin() != null && obra.finMin() != null) {
                if (inicioPlanMin < obra.inicioMin() || inicioPlanMin >= obra.finMin()) {
                    errores.add(PlanValidationIssue.error(
                            HOJA_TAREAS, rowNum, "inicio_plan", "HORA_FUERA_DE_JORNADA", inicioPlan,
                            "inicio_plan debe estar dentro de la jornada ["
                                    + obra.inicioTexto() + ", " + obra.finTexto() + ")"
                    ));
                }
            }

            boolean durPositivas = true;
            if (durMin != null && durMin <= 0) {
                errores.add(PlanValidationIssue.error(
                        HOJA_TAREAS, rowNum, "dur_min_h", "VALOR_FUERA_DE_RANGO", durMin,
                        "dur_min_h debe ser mayor que 0"
                ));
                durPositivas = false;
            }
            if (durProb != null && durProb <= 0) {
                errores.add(PlanValidationIssue.error(
                        HOJA_TAREAS, rowNum, "dur_probable_h", "VALOR_FUERA_DE_RANGO", durProb,
                        "dur_probable_h debe ser mayor que 0"
                ));
                durPositivas = false;
            }
            if (durMax != null && durMax <= 0) {
                errores.add(PlanValidationIssue.error(
                        HOJA_TAREAS, rowNum, "dur_max_h", "VALOR_FUERA_DE_RANGO", durMax,
                        "dur_max_h debe ser mayor que 0"
                ));
                durPositivas = false;
            }
            if (durPositivas && durMin != null && durProb != null && durMax != null
                    && (durMin > durProb || durProb > durMax)) {
                errores.add(PlanValidationIssue.error(
                        HOJA_TAREAS, rowNum, "dur_probable_h", "DURACION_INVALIDA",
                        durMin + " / " + durProb + " / " + durMax,
                        "Debe cumplirse dur_min_h <= dur_probable_h <= dur_max_h"
                ));
            }

            if (pesoKg != null && pesoKg < 0) {
                errores.add(PlanValidationIssue.error(
                        HOJA_TAREAS, rowNum, "peso_kg", "VALOR_FUERA_DE_RANGO", pesoKg,
                        "peso_kg no puede ser negativo"
                ));
            }

            List<String> dependeDe = parseDependencias(dependeRaw);

            boolean esUnico = true;
            if (id != null && !idsVistos.add(id)) {
                esUnico = false;
                errores.add(PlanValidationIssue.error(
                        HOJA_TAREAS, rowNum, "id", "ID_DUPLICADO", id,
                        "ID de tarea duplicado: " + id
                ));
            }

            Object pesoSerializado = 0;
            if (pesoKg != null) {
                if (pesoKg % 1 == 0 && pesoKg >= Integer.MIN_VALUE && pesoKg <= Integer.MAX_VALUE) {
                    pesoSerializado = pesoKg.intValue();
                } else {
                    pesoSerializado = pesoKg;
                }
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("nombre", nombre);
            item.put("zona", zona);
            item.put("cuadrilla", cuadrilla);
            item.put("maquina", maquina);
            item.put("inicio_plan", inicioPlan);
            item.put("dur_min_h", durMin);
            item.put("dur_probable_h", durProb);
            item.put("dur_max_h", durMax);
            item.put("altura", altura != null && altura);
            item.put("sol", sol != null && sol);
            item.put("material", material);
            item.put("peso_kg", pesoSerializado);
            item.put("depende_de", dependeDe);
            item.put("fija", fija != null && fija);

            result.add(new TareaParsed(
                    item, rowNum, id, zona, cuadrilla, maquina, inicioPlan, inicioPlanMin,
                    durProb != null && durProb > 0 ? durProb : null,
                    dependeDe, tieneColZona, tieneColCuadrilla, tieneColMaquina, esUnico
            ));
        }

        if (filasDatos == 0) {
            errores.add(PlanValidationIssue.error(
                    HOJA_TAREAS, null, null, "HOJA_VACIA", null,
                    "La hoja Tareas debe contener al menos una tarea"
            ));
        }
        return result;
    }

    private List<TrabajadorParsed> parseTrabajadores(
            Sheet sheet,
            DataFormatter formatter,
            int maxFilas,
            List<PlanValidationIssue> errores,
            List<PlanValidationIssue> advertencias
    ) {
        Map<String, Integer> headers = readHeaders(sheet, formatter);
        validarHeaders(HOJA_TRABAJADORES, headers, HEADERS_TRABAJADORES, errores);

        boolean tieneColAliasAlt = headers.containsKey("alias_alternativos");
        boolean tieneColCuadrilla = headers.containsKey("cuadrilla");

        List<TrabajadorParsed> result = new ArrayList<>();
        Set<String> idsVistos = new LinkedHashSet<>();
        Map<String, String> aliasPrincipalPropietario = new LinkedHashMap<>();
        int filasDatos = 0;

        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (isRowEmpty(row, formatter)) {
                continue;
            }
            filasDatos++;
            int rowNum = r + 1;
            if (excedeLimiteFilas(HOJA_TRABAJADORES, rowNum, filasDatos, maxFilas, errores)) {
                break;
            }

            String idRaw = readRequiredString(row, headers, "id", formatter, HOJA_TRABAJADORES, rowNum, errores);
            String id = idRaw == null ? null : ContratoConstantes.normalizarTrabajadorId(idRaw);
            boolean esUnico = true;
            if (idRaw != null) {
                if (id == null || !ContratoConstantes.TRABAJADOR_ID_PATTERN.matcher(id).matches()) {
                    errores.add(PlanValidationIssue.error(
                            HOJA_TRABAJADORES, rowNum, "id", "ID_TRABAJADOR_INVALIDO", idRaw,
                            "ID de trabajador invalido '" + idRaw + "' (se espera formato W-001)"
                    ));
                } else if (!idsVistos.add(id)) {
                    esUnico = false;
                    errores.add(PlanValidationIssue.error(
                            HOJA_TRABAJADORES, rowNum, "id", "ID_DUPLICADO", id,
                            "ID de trabajador duplicado: " + id
                    ));
                }
            }

            String aliasRaw = readRequiredString(row, headers, "alias", formatter, HOJA_TRABAJADORES, rowNum, errores);
            String alias = aliasRaw == null ? null : ContratoConstantes.normalizarEspacios(aliasRaw);
            String ownerLabel = id != null ? id : ("fila " + rowNum);
            if (alias != null) {
                if (ContratoConstantes.contieneRutChileno(alias)) {
                    errores.add(PlanValidationIssue.error(
                            HOJA_TRABAJADORES, rowNum, "alias", "RUT_NO_PERMITIDO", alias,
                            "No se permite ingresar un RUT en 'alias' (cumplimiento Ley 19.628)"
                    ));
                } else if (alias.length() < MIN_ALIAS_LEN || alias.length() > MAX_ALIAS_LEN) {
                    errores.add(PlanValidationIssue.error(
                            HOJA_TRABAJADORES, rowNum, "alias", "LARGO_INVALIDO", alias,
                            "El alias debe tener entre " + MIN_ALIAS_LEN + " y " + MAX_ALIAS_LEN + " caracteres"
                    ));
                }
                String aliasKey = alias.toLowerCase(Locale.ROOT);
                String previo = aliasPrincipalPropietario.putIfAbsent(aliasKey, ownerLabel);
                if (previo != null) {
                    errores.add(PlanValidationIssue.error(
                            HOJA_TRABAJADORES, rowNum, "alias", "ALIAS_DUPLICADO", alias,
                            "El alias '" + alias + "' ya esta asignado a " + previo
                    ));
                }
            }

            String rol = readRequiredString(row, headers, "rol", formatter, HOJA_TRABAJADORES, rowNum, errores);
            if (rol != null && !ContratoConstantes.ROLES_VALIDOS.contains(rol)) {
                errores.add(PlanValidationIssue.error(
                        HOJA_TRABAJADORES, rowNum, "rol", "ROL_INVALIDO", rol,
                        "Rol invalido '" + rol + "'. Valores validos: " + ContratoConstantes.ROLES_VALIDOS
                ));
            }

            String cuadrilla = tieneColCuadrilla ? readString(row, headers, "cuadrilla", formatter) : null;
            Boolean consentimientoParsed = readBoolean(
                    row, headers, "consentimiento", formatter, HOJA_TRABAJADORES, rowNum, errores
            );
            boolean consentimiento = consentimientoParsed != null && consentimientoParsed;
            String fechaConsentimiento = readDate(
                    row, headers, "fecha_consentimiento", formatter, HOJA_TRABAJADORES, rowNum, errores
            );

            if (consentimiento && fechaConsentimiento == null
                    && !isCellPresent(row, headers, "fecha_consentimiento", formatter)) {
                advertencias.add(PlanValidationIssue.advertencia(
                        HOJA_TRABAJADORES, rowNum, "fecha_consentimiento", "CONSENTIMIENTO_SIN_FECHA", ownerLabel,
                        "El trabajador " + ownerLabel + " tiene consentimiento=true sin fecha_consentimiento"
                ));
            }

            if (rol != null && ROLES_TERRENO.contains(rol) && cuadrilla == null && tieneColCuadrilla) {
                advertencias.add(PlanValidationIssue.advertencia(
                        HOJA_TRABAJADORES, rowNum, "cuadrilla", "TRABAJADOR_TERRENO_SIN_CUADRILLA", rol,
                        "El trabajador " + ownerLabel + " con rol '" + rol + "' no tiene cuadrilla asignada"
                ));
            }

            List<String> aliasAlternativos = List.of();
            if (tieneColAliasAlt) {
                String altRaw = readString(row, headers, "alias_alternativos", formatter);
                aliasAlternativos = parseAliasAlternativos(altRaw, rowNum, errores);
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("alias", alias);
            item.put("rol", rol);
            item.put("cuadrilla", cuadrilla);
            item.put("consentimiento", consentimiento);
            item.put("fecha_consentimiento", fechaConsentimiento);
            if (tieneColAliasAlt) {
                item.put("alias_alternativos", aliasAlternativos);
            }

            result.add(new TrabajadorParsed(
                    item, rowNum, id, ownerLabel, alias, aliasAlternativos, cuadrilla, tieneColCuadrilla, esUnico
            ));
        }

        // Segunda pasada para detectar colisiones de alias_alternativos sin depender del orden de filas.
        Map<String, String> aliasAlternativoPropietario = new LinkedHashMap<>();
        for (TrabajadorParsed trab : result) {
            if (trab.aliasAlternativos().isEmpty()) {
                continue;
            }
            String propioAliasKey = trab.alias() == null ? null : trab.alias().toLowerCase(Locale.ROOT);
            for (String alt : trab.aliasAlternativos()) {
                String altKey = alt.toLowerCase(Locale.ROOT);
                if (propioAliasKey != null && propioAliasKey.equals(altKey)) {
                    errores.add(PlanValidationIssue.error(
                            HOJA_TRABAJADORES, trab.fila(), "alias_alternativos", "ALIAS_DUPLICADO", alt,
                            "El alias alternativo '" + alt + "' coincide con el alias principal de " + trab.ownerLabel()
                    ));
                    continue;
                }
                String duenoPrincipal = aliasPrincipalPropietario.get(altKey);
                if (duenoPrincipal != null) {
                    errores.add(PlanValidationIssue.error(
                            HOJA_TRABAJADORES, trab.fila(), "alias_alternativos", "ALIAS_DUPLICADO", alt,
                            "El alias alternativo '" + alt + "' colisiona con el alias principal de " + duenoPrincipal
                    ));
                    continue;
                }
                String duenoAlt = aliasAlternativoPropietario.putIfAbsent(altKey, trab.ownerLabel());
                if (duenoAlt != null) {
                    errores.add(PlanValidationIssue.error(
                            HOJA_TRABAJADORES, trab.fila(), "alias_alternativos", "ALIAS_DUPLICADO", alt,
                            "El alias alternativo '" + alt + "' ya esta asignado a " + duenoAlt
                    ));
                }
            }
        }

        return result;
    }

    private List<String> parseAliasAlternativos(String raw, int rowNum, List<PlanValidationIssue> errores) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        Map<String, String> deduplicados = new LinkedHashMap<>();
        for (String parte : raw.split(";")) {
            String normalizado = ContratoConstantes.normalizarEspacios(parte);
            if (normalizado == null) {
                continue;
            }
            deduplicados.putIfAbsent(normalizado.toLowerCase(Locale.ROOT), normalizado);
        }
        if (deduplicados.size() > MAX_ALIAS_ALTERNATIVOS) {
            errores.add(PlanValidationIssue.error(
                    HOJA_TRABAJADORES, rowNum, "alias_alternativos", "VALOR_FUERA_DE_RANGO",
                    deduplicados.size(),
                    "Se permiten maximo " + MAX_ALIAS_ALTERNATIVOS + " alias alternativos por trabajador"
            ));
        }
        List<String> lista = new ArrayList<>();
        for (String alt : deduplicados.values()) {
            if (ContratoConstantes.contieneRutChileno(alt)) {
                errores.add(PlanValidationIssue.error(
                        HOJA_TRABAJADORES, rowNum, "alias_alternativos", "RUT_NO_PERMITIDO", alt,
                        "No se permite ingresar un RUT en 'alias_alternativos' (cumplimiento Ley 19.628)"
                ));
            } else if (alt.length() < MIN_ALIAS_LEN || alt.length() > MAX_ALIAS_LEN) {
                errores.add(PlanValidationIssue.error(
                        HOJA_TRABAJADORES, rowNum, "alias_alternativos", "LARGO_INVALIDO", alt,
                        "Cada alias alternativo debe tener entre " + MIN_ALIAS_LEN + " y " + MAX_ALIAS_LEN
                                + " caracteres"
                ));
            }
            lista.add(alt);
        }
        return List.copyOf(lista);
    }

    private void validarReferenciasYReglasCruzadas(
            ObraParsed obra,
            List<ZonaParsed> zonas,
            List<CuadrillaParsed> cuadrillas,
            List<MaquinaParsed> maquinas,
            List<TareaParsed> tareas,
            List<TrabajadorParsed> trabajadores,
            List<PlanValidationIssue> errores,
            List<PlanValidationIssue> advertencias
    ) {
        Map<String, ZonaParsed> zonaPorId = new LinkedHashMap<>();
        for (ZonaParsed z : zonas) {
            if (z.id() != null && z.esUnico()) {
                zonaPorId.put(z.id(), z);
            }
        }
        Map<String, CuadrillaParsed> cuadrillaPorId = new LinkedHashMap<>();
        for (CuadrillaParsed c : cuadrillas) {
            if (c.id() != null && c.esUnico()) {
                cuadrillaPorId.put(c.id(), c);
            }
        }
        Map<String, MaquinaParsed> maquinaPorId = new LinkedHashMap<>();
        for (MaquinaParsed m : maquinas) {
            if (m.id() != null && m.esUnico()) {
                maquinaPorId.put(m.id(), m);
            }
        }
        Set<String> tareaIds = new LinkedHashSet<>();
        for (TareaParsed t : tareas) {
            if (t.id() != null && t.esUnico()) {
                tareaIds.add(t.id());
            }
        }

        for (MaquinaParsed maq : maquinas) {
            if (maq.zonaBase() != null && !zonaPorId.containsKey(maq.zonaBase())) {
                errores.add(PlanValidationIssue.error(
                        HOJA_MAQUINAS, maq.fila(), "zona_base", "REFERENCIA_INVALIDA", maq.zonaBase(),
                        "zona_base '" + maq.zonaBase() + "' no existe en hoja Zonas"
                ));
            }
        }

        for (TareaParsed tarea : tareas) {
            if (tarea.tieneColZona() && tarea.zona() != null && !zonaPorId.containsKey(tarea.zona())) {
                errores.add(PlanValidationIssue.error(
                        HOJA_TAREAS, tarea.fila(), "zona", "REFERENCIA_INVALIDA", tarea.zona(),
                        "zona '" + tarea.zona() + "' no existe en hoja Zonas"
                ));
            }

            CuadrillaParsed cuad = null;
            if (tarea.tieneColCuadrilla() && tarea.cuadrilla() != null) {
                cuad = cuadrillaPorId.get(tarea.cuadrilla());
                if (cuad == null) {
                    errores.add(PlanValidationIssue.error(
                            HOJA_TAREAS, tarea.fila(), "cuadrilla", "REFERENCIA_INVALIDA", tarea.cuadrilla(),
                            "cuadrilla '" + tarea.cuadrilla() + "' no existe en hoja Cuadrillas"
                    ));
                }
            }

            MaquinaParsed maq = null;
            if (tarea.tieneColMaquina() && tarea.maquina() != null) {
                maq = maquinaPorId.get(tarea.maquina());
                if (maq == null) {
                    errores.add(PlanValidationIssue.error(
                            HOJA_TAREAS, tarea.fila(), "maquina", "REFERENCIA_INVALIDA", tarea.maquina(),
                            "maquina '" + tarea.maquina() + "' no existe en hoja Maquinas"
                    ));
                }
            }

            for (String depId : tarea.dependeDe()) {
                if (!tareaIds.contains(depId)) {
                    errores.add(PlanValidationIssue.error(
                            HOJA_TAREAS, tarea.fila(), "depende_de", "REFERENCIA_INVALIDA", depId,
                            "depende_de '" + depId + "' no existe en hoja Tareas"
                    ));
                }
            }

            Integer iniMin = tarea.inicioPlanMin();
            if (iniMin == null) {
                continue;
            }
            if (obra.colacionInicioMin() != null && obra.colacionFinMin() != null
                    && iniMin >= obra.colacionInicioMin() && iniMin < obra.colacionFinMin()) {
                advertencias.add(PlanValidationIssue.advertencia(
                        HOJA_TAREAS, tarea.fila(), "inicio_plan", "TAREA_EN_COLACION", tarea.inicioPlan(),
                        "La tarea " + labelTarea(tarea) + " inicia durante la colacion (" + tarea.inicioPlan() + ")"
                ));
            }
            if (cuad != null && cuad.horaLlegadaMin() != null && iniMin < cuad.horaLlegadaMin()) {
                advertencias.add(PlanValidationIssue.advertencia(
                        HOJA_TAREAS, tarea.fila(), "inicio_plan", "TAREA_ANTES_LLEGADA_CUADRILLA",
                        tarea.inicioPlan(),
                        "La tarea " + labelTarea(tarea) + " inicia antes de la llegada de la cuadrilla "
                                + cuad.id() + " (" + cuad.horaLlegada() + ")"
                ));
            }
            if (maq != null && maq.desdeMin() != null && maq.hastaMin() != null && maq.desdeMin() < maq.hastaMin()) {
                Double finProbMin = tarea.durProb() == null ? null : iniMin + tarea.durProb() * 60.0;
                boolean antesVentana = iniMin < maq.desdeMin();
                boolean despuesVentana = finProbMin != null && finProbMin > maq.hastaMin() + EPSILON;
                if (antesVentana || despuesVentana) {
                    advertencias.add(PlanValidationIssue.advertencia(
                            HOJA_TAREAS, tarea.fila(), "maquina", "TAREA_FUERA_VENTANA_MAQUINA", maq.id(),
                            "La tarea " + labelTarea(tarea) + " excede la ventana disponible de la maquina "
                                    + maq.id() + " (" + maq.desde() + "-" + maq.hasta() + ")"
                    ));
                }
            }
            if (obra.finMin() != null && tarea.durProb() != null) {
                double finProbMin = iniMin + tarea.durProb() * 60.0;
                if (finProbMin > obra.finMin() + EPSILON) {
                    advertencias.add(PlanValidationIssue.advertencia(
                            HOJA_TAREAS, tarea.fila(), "dur_probable_h", "TAREA_EXCEDE_JORNADA",
                            tarea.durProb(),
                            "La tarea " + labelTarea(tarea)
                                    + " con dur_probable_h excede el fin de jornada (" + obra.finTexto() + ")"
                    ));
                }
            }
        }

        for (TrabajadorParsed trab : trabajadores) {
            if (trab.tieneColCuadrilla() && trab.cuadrilla() != null
                    && !cuadrillaPorId.containsKey(trab.cuadrilla())) {
                errores.add(PlanValidationIssue.error(
                        HOJA_TRABAJADORES, trab.fila(), "cuadrilla", "REFERENCIA_INVALIDA", trab.cuadrilla(),
                        "cuadrilla '" + trab.cuadrilla() + "' no existe en hoja Cuadrillas"
                ));
            }
        }
    }

    private void detectarCiclosTareas(List<TareaParsed> tareas, List<PlanValidationIssue> errores) {
        Map<String, TareaParsed> tareaPorId = new LinkedHashMap<>();
        for (TareaParsed t : tareas) {
            if (t.id() != null && t.esUnico()) {
                tareaPorId.put(t.id(), t);
            }
        }

        Map<String, Integer> estado = new LinkedHashMap<>();
        List<String> camino = new ArrayList<>();
        Set<String> ciclosReportados = new LinkedHashSet<>();

        for (String id : tareaPorId.keySet()) {
            if (estado.getOrDefault(id, 0) == 0) {
                dfsCiclos(id, tareaPorId, estado, camino, ciclosReportados, errores);
            }
        }
    }

    private void dfsCiclos(
            String actual,
            Map<String, TareaParsed> tareaPorId,
            Map<String, Integer> estado,
            List<String> camino,
            Set<String> ciclosReportados,
            List<PlanValidationIssue> errores
    ) {
        estado.put(actual, 1);
        camino.add(actual);

        TareaParsed tareaActual = tareaPorId.get(actual);
        if (tareaActual != null) {
            for (String dep : tareaActual.dependeDe()) {
                if (!tareaPorId.containsKey(dep)) {
                    continue;
                }
                int depEstado = estado.getOrDefault(dep, 0);
                if (depEstado == 1) {
                    int idx = camino.indexOf(dep);
                    List<String> ciclo = new ArrayList<>(camino.subList(idx, camino.size()));
                    ciclo.add(dep);
                    String ruta = String.join(" -> ", ciclo);
                    if (ciclosReportados.add(ruta)) {
                        errores.add(PlanValidationIssue.error(
                                HOJA_TAREAS, tareaActual.fila(), "depende_de", "DEPENDENCIA_CIRCULAR", ruta,
                                "Dependencia circular detectada: " + ruta
                        ));
                    }
                } else if (depEstado == 0) {
                    dfsCiclos(dep, tareaPorId, estado, camino, ciclosReportados, errores);
                }
            }
        }

        camino.remove(camino.size() - 1);
        estado.put(actual, 2);
    }

    private String labelTarea(TareaParsed tarea) {
        return tarea.id() != null ? tarea.id() : ("fila " + tarea.fila());
    }

    private List<String> parseDependencias(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        Set<String> deps = new LinkedHashSet<>();
        for (String token : raw.split("[,;]")) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty()) {
                deps.add(trimmed);
            }
        }
        return List.copyOf(deps);
    }

    private void validarHeaders(
            String hoja,
            Map<String, Integer> headers,
            List<String> requeridos,
            List<PlanValidationIssue> errores
    ) {
        for (String col : requeridos) {
            if (!headers.containsKey(col)) {
                errores.add(PlanValidationIssue.error(
                        hoja, 1, col, "COLUMNA_FALTANTE", col,
                        "Falta la columna obligatoria '" + col + "'"
                ));
            }
        }
    }

    private boolean excedeLimiteFilas(
            String hoja,
            int rowNum,
            int filasDatos,
            int maxFilas,
            List<PlanValidationIssue> errores
    ) {
        if (maxFilas > 0 && filasDatos > maxFilas) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, null, "LIMITE_FILAS_EXCEDIDO", filasDatos,
                    "La hoja " + hoja + " supera el maximo permitido de " + maxFilas + " filas"
            ));
            return true;
        }
        return false;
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
                String raw = readCellAsText(cell, formatter);
                String name = normalizarClave(raw);
                if (!name.isEmpty()) {
                    headers.putIfAbsent(name, c);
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
            CellType type = effectiveCellType(cell);
            if (type == CellType.BLANK) {
                continue;
            }
            if (type == CellType.ERROR) {
                return false;
            }
            String value = readCellAsText(cell, formatter);
            if (value != null && !value.trim().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private boolean isCellPresent(Row row, Map<String, Integer> headers, String column, DataFormatter formatter) {
        Integer idx = headers.get(column);
        if (idx == null || row == null) {
            return false;
        }
        Cell cell = row.getCell(idx);
        CellType type = effectiveCellType(cell);
        if (type == CellType.BLANK) {
            return false;
        }
        if (type == CellType.ERROR) {
            return true;
        }
        if (type == CellType.NUMERIC || type == CellType.BOOLEAN) {
            return true;
        }
        String text = readCellAsText(cell, formatter);
        return text != null && !text.trim().isEmpty();
    }

    private CellType effectiveCellType(Cell cell) {
        if (cell == null) {
            return CellType.BLANK;
        }
        CellType type = cell.getCellType();
        if (type == CellType.FORMULA) {
            return cell.getCachedFormulaResultType();
        }
        return type;
    }

    private String readCellAsText(Cell cell, DataFormatter formatter) {
        if (cell == null) {
            return null;
        }
        if (cell.getCellType() == CellType.FORMULA) {
            return switch (cell.getCachedFormulaResultType()) {
                case STRING -> cell.getStringCellValue();
                case NUMERIC -> {
                    double num = cell.getNumericCellValue();
                    if (!Double.isFinite(num)) {
                        yield String.valueOf(num);
                    }
                    if (DateUtil.isCellDateFormatted(cell)) {
                        yield cell.getLocalDateTimeCellValue().toLocalDate().toString();
                    }
                    yield BigDecimal.valueOf(num).stripTrailingZeros().toPlainString();
                }
                case BOOLEAN -> cell.getBooleanCellValue() ? "true" : "false";
                case BLANK -> "";
                default -> null;
            };
        }
        return formatter.formatCellValue(cell);
    }

    private String readString(Row row, Map<String, Integer> headers, String column, DataFormatter formatter) {
        Integer idx = headers.get(column);
        if (idx == null || row == null) {
            return null;
        }
        Cell cell = row.getCell(idx);
        CellType type = effectiveCellType(cell);
        if (type == CellType.BLANK || type == CellType.ERROR) {
            return null;
        }
        String value = readCellAsText(cell, formatter);
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String readRequiredString(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String hoja,
            int rowNum,
            List<PlanValidationIssue> errores
    ) {
        if (!headers.containsKey(column)) {
            return null;
        }
        String value = readString(row, headers, column, formatter);
        if (value == null) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "CAMPO_OBLIGATORIO", null,
                    "El campo '" + column + "' es obligatorio"
            ));
        }
        return value;
    }

    private String readDate(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String hoja,
            int rowNum,
            List<PlanValidationIssue> errores
    ) {
        Integer idx = headers.get(column);
        if (idx == null || row == null) {
            return null;
        }
        Cell cell = row.getCell(idx);
        CellType type = effectiveCellType(cell);
        if (type == CellType.BLANK) {
            return null;
        }
        if (type == CellType.ERROR) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "FECHA_INVALIDA", null,
                    "Celda con error en fecha '" + column + "' (se espera YYYY-MM-DD)"
            ));
            return null;
        }
        if (type == CellType.NUMERIC) {
            if (DateUtil.isCellDateFormatted(cell)) {
                return cell.getLocalDateTimeCellValue().toLocalDate().toString();
            }
            double rawNum = cell.getNumericCellValue();
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "FECHA_INVALIDA", rawNum,
                    "Fecha invalida en '" + column + "' (se espera formato YYYY-MM-DD)"
            ));
            return null;
        }
        if (type == CellType.BOOLEAN) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "FECHA_INVALIDA", cell.getBooleanCellValue(),
                    "Fecha invalida en '" + column + "' (se espera formato YYYY-MM-DD)"
            ));
            return null;
        }
        String raw = readCellAsText(cell, formatter);
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String trimmed = raw.trim();
        if (!DATE_ISO_PATTERN.matcher(trimmed).matches()) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "FECHA_INVALIDA", trimmed,
                    "Fecha invalida '" + trimmed + "' en '" + column + "' (se espera YYYY-MM-DD)"
            ));
            return null;
        }
        try {
            LocalDate parsed = LocalDate.parse(trimmed);
            if (!parsed.toString().equals(trimmed)) {
                errores.add(PlanValidationIssue.error(
                        hoja, rowNum, column, "FECHA_INVALIDA", trimmed,
                        "Fecha invalida '" + trimmed + "' en '" + column + "' (se espera YYYY-MM-DD)"
                ));
                return null;
            }
            return parsed.toString();
        } catch (DateTimeParseException ex) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "FECHA_INVALIDA", trimmed,
                    "Fecha invalida '" + trimmed + "' en '" + column + "' (se espera YYYY-MM-DD)"
            ));
            return null;
        }
    }

    private String readRequiredDate(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String hoja,
            int rowNum,
            List<PlanValidationIssue> errores
    ) {
        if (!headers.containsKey(column)) {
            return null;
        }
        if (!isCellPresent(row, headers, column, formatter)) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "CAMPO_OBLIGATORIO", null,
                    "El campo '" + column + "' es obligatorio"
            ));
            return null;
        }
        return readDate(row, headers, column, formatter, hoja, rowNum, errores);
    }

    private String readOptionalTime(
            Row row,
            Map<String, Integer> headers,
            String column,
            String defaultValue,
            DataFormatter formatter,
            String hoja,
            int rowNum,
            List<PlanValidationIssue> errores
    ) {
        if (!isCellPresent(row, headers, column, formatter)) {
            return defaultValue;
        }
        return readTime(row, headers, column, formatter, hoja, rowNum, errores);
    }

    private String readRequiredTime(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String hoja,
            int rowNum,
            List<PlanValidationIssue> errores
    ) {
        if (!headers.containsKey(column)) {
            return null;
        }
        if (!isCellPresent(row, headers, column, formatter)) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "CAMPO_OBLIGATORIO", null,
                    "El campo '" + column + "' es obligatorio"
            ));
            return null;
        }
        return readTime(row, headers, column, formatter, hoja, rowNum, errores);
    }

    private String readTime(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String hoja,
            int rowNum,
            List<PlanValidationIssue> errores
    ) {
        Integer idx = headers.get(column);
        if (idx == null || row == null) {
            return null;
        }
        Cell cell = row.getCell(idx);
        CellType type = effectiveCellType(cell);
        if (type == CellType.BLANK) {
            return null;
        }
        if (type == CellType.ERROR) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "HORA_INVALIDA", null,
                    "Celda con error en hora '" + column + "' (se espera HH:MM)"
            ));
            return null;
        }
        if (type == CellType.NUMERIC) {
            double val = cell.getNumericCellValue();
            if (!Double.isFinite(val) || val < 0.0 || val == 1.0
                    || (val >= 1.0 && !DateUtil.isCellDateFormatted(cell))) {
                errores.add(PlanValidationIssue.error(
                        hoja, rowNum, column, "HORA_INVALIDA", val,
                        "Hora numerica invalida en '" + column + "': " + val + " (se espera HH:MM entre 00:00 y 23:59)"
                ));
                return null;
            }
            long minutos = Math.round((val - Math.floor(val)) * 1440.0);
            if (minutos < 0 || minutos >= 1440) {
                errores.add(PlanValidationIssue.error(
                        hoja, rowNum, column, "HORA_INVALIDA", val,
                        "Hora fuera de rango en '" + column + "' (se espera HH:MM entre 00:00 y 23:59)"
                ));
                return null;
            }
            return String.format(Locale.ROOT, "%02d:%02d", minutos / 60, minutos % 60);
        }
        if (type == CellType.BOOLEAN) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "HORA_INVALIDA", cell.getBooleanCellValue(),
                    "Hora invalida en '" + column + "' (se espera HH:MM)"
            ));
            return null;
        }
        String raw = readCellAsText(cell, formatter);
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String trimmed = raw.trim();
        Matcher matcher = TIME_PATTERN.matcher(trimmed);
        if (!matcher.matches()) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "HORA_INVALIDA", trimmed,
                    "Hora invalida '" + trimmed + "' en '" + column + "' (se espera HH:MM entre 00:00 y 23:59)"
            ));
            return null;
        }
        int hh = Integer.parseInt(matcher.group(1));
        int mm = Integer.parseInt(matcher.group(2));
        String segStr = matcher.group(3);
        int ss = segStr == null ? 0 : Integer.parseInt(segStr);
        if (hh < 0 || hh > 23 || mm < 0 || mm > 59 || ss < 0 || ss > 59) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "HORA_INVALIDA", trimmed,
                    "Hora fuera de rango '" + trimmed + "' en '" + column + "' (se espera 00:00 a 23:59)"
            ));
            return null;
        }
        return String.format(Locale.ROOT, "%02d:%02d", hh, mm);
    }

    private Boolean readRequiredBoolean(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String hoja,
            int rowNum,
            List<PlanValidationIssue> errores
    ) {
        if (!headers.containsKey(column)) {
            return null;
        }
        if (!isCellPresent(row, headers, column, formatter)) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "CAMPO_OBLIGATORIO", null,
                    "El campo '" + column + "' es obligatorio"
            ));
            return null;
        }
        return readBoolean(row, headers, column, formatter, hoja, rowNum, errores);
    }

    private Boolean readBoolean(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String hoja,
            int rowNum,
            List<PlanValidationIssue> errores
    ) {
        Integer idx = headers.get(column);
        if (idx == null || row == null) {
            return null;
        }
        Cell cell = row.getCell(idx);
        CellType type = effectiveCellType(cell);
        if (type == CellType.BLANK) {
            return null;
        }
        if (type == CellType.ERROR) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "BOOLEANO_INVALIDO", null,
                    "Celda con error booleano en '" + column + "'"
            ));
            return null;
        }
        if (type == CellType.BOOLEAN) {
            return cell.getBooleanCellValue();
        }
        if (type == CellType.NUMERIC) {
            double val = cell.getNumericCellValue();
            if (val == 1.0) {
                return true;
            }
            if (val == 0.0) {
                return false;
            }
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "BOOLEANO_INVALIDO", val,
                    "Valor booleano invalido en '" + column + "': " + val
            ));
            return null;
        }
        String raw = readCellAsText(cell, formatter);
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String norm = normalizarClave(raw);
        if (norm.equals("si") || norm.equals("true") || norm.equals("1") || norm.equals("yes")) {
            return true;
        }
        if (norm.equals("no") || norm.equals("false") || norm.equals("0")) {
            return false;
        }
        errores.add(PlanValidationIssue.error(
                hoja, rowNum, column, "BOOLEANO_INVALIDO", raw.trim(),
                "Valor booleano invalido en '" + column + "': " + raw.trim()
        ));
        return null;
    }

    private Integer readRequiredInteger(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String hoja,
            int rowNum,
            List<PlanValidationIssue> errores
    ) {
        if (!headers.containsKey(column)) {
            return null;
        }
        if (!isCellPresent(row, headers, column, formatter)) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "CAMPO_OBLIGATORIO", null,
                    "El campo '" + column + "' es obligatorio"
            ));
            return null;
        }
        return readInteger(row, headers, column, formatter, hoja, rowNum, errores);
    }

    private Integer readInteger(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String hoja,
            int rowNum,
            List<PlanValidationIssue> errores
    ) {
        Double val = readDouble(row, headers, column, formatter, hoja, rowNum, errores);
        if (val == null) {
            return null;
        }
        if (val != Math.rint(val) || val < Integer.MIN_VALUE || val > Integer.MAX_VALUE) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "NUMERO_INVALIDO", val,
                    "El campo '" + column + "' debe ser un numero entero exacto"
            ));
            return null;
        }
        return val.intValue();
    }

    private Double readRequiredDouble(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String hoja,
            int rowNum,
            List<PlanValidationIssue> errores
    ) {
        if (!headers.containsKey(column)) {
            return null;
        }
        if (!isCellPresent(row, headers, column, formatter)) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "CAMPO_OBLIGATORIO", null,
                    "El campo '" + column + "' es obligatorio"
            ));
            return null;
        }
        return readDouble(row, headers, column, formatter, hoja, rowNum, errores);
    }

    private Double readDouble(
            Row row,
            Map<String, Integer> headers,
            String column,
            DataFormatter formatter,
            String hoja,
            int rowNum,
            List<PlanValidationIssue> errores
    ) {
        Integer idx = headers.get(column);
        if (idx == null || row == null) {
            return null;
        }
        Cell cell = row.getCell(idx);
        CellType type = effectiveCellType(cell);
        if (type == CellType.BLANK) {
            return null;
        }
        if (type == CellType.ERROR) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "NUMERO_INVALIDO", null,
                    "Celda con error numerico en '" + column + "'"
            ));
            return null;
        }
        if (type == CellType.NUMERIC) {
            if (DateUtil.isCellDateFormatted(cell)) {
                errores.add(PlanValidationIssue.error(
                        hoja, rowNum, column, "NUMERO_INVALIDO", readCellAsText(cell, formatter),
                        "Valor numerico invalido en '" + column + "' (celda de fecha)"
                ));
                return null;
            }
            double val = cell.getNumericCellValue();
            if (!Double.isFinite(val)) {
                errores.add(PlanValidationIssue.error(
                        hoja, rowNum, column, "NUMERO_INVALIDO", val,
                        "Valor numerico invalido en '" + column + "': " + val
                ));
                return null;
            }
            return val;
        }
        if (type == CellType.BOOLEAN) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "NUMERO_INVALIDO", cell.getBooleanCellValue(),
                    "Valor numerico invalido en '" + column + "'"
            ));
            return null;
        }
        String raw = readCellAsText(cell, formatter);
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String trimmed = raw.trim();
        if (NUMBER_SUFFIX_PATTERN.matcher(trimmed).find()) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "NUMERO_INVALIDO", trimmed,
                    "Valor numerico invalido en '" + column + "': " + trimmed
            ));
            return null;
        }
        try {
            double val = Double.parseDouble(trimmed.replace(',', '.'));
            if (!Double.isFinite(val)) {
                errores.add(PlanValidationIssue.error(
                        hoja, rowNum, column, "NUMERO_INVALIDO", trimmed,
                        "Valor numerico invalido en '" + column + "': " + trimmed
                ));
                return null;
            }
            return val;
        } catch (NumberFormatException ex) {
            errores.add(PlanValidationIssue.error(
                    hoja, rowNum, column, "NUMERO_INVALIDO", trimmed,
                    "Valor numerico invalido en '" + column + "': " + trimmed
            ));
            return null;
        }
    }

    private Integer parseHoraMinutos(String hhmm) {
        if (hhmm == null) {
            return null;
        }
        Matcher matcher = TIME_PATTERN.matcher(hhmm);
        if (!matcher.matches()) {
            return null;
        }
        int hh = Integer.parseInt(matcher.group(1));
        int mm = Integer.parseInt(matcher.group(2));
        if (hh < 0 || hh > 23 || mm < 0 || mm > 59) {
            return null;
        }
        return hh * 60 + mm;
    }

    private boolean tieneFirmaOoxmlZip(byte[] bytes) {
        return bytes.length >= 4
                && bytes[0] == 0x50
                && bytes[1] == 0x4B
                && bytes[2] == 0x03
                && bytes[3] == 0x04;
    }

    private static String normalizarClave(String raw) {
        if (raw == null) {
            return "";
        }
        String decomposed = Normalizer.normalize(raw.trim(), Normalizer.Form.NFD);
        return DIACRITICOS_PATTERN.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private String safeMessage(Exception ex) {
        return ex.getMessage() == null || ex.getMessage().isBlank()
                ? ex.getClass().getSimpleName()
                : ex.getMessage();
    }

    private ParseResult buildResult(
            String nombreArchivo,
            boolean estricto,
            List<PlanValidationIssue> erroresDetalle,
            List<PlanValidationIssue> advertenciasDetalle,
            Map<String, Object> plan,
            int zonas,
            int cuadrillas,
            int maquinas,
            int tareas,
            int trabajadores,
            List<String> hojasProcesadas
    ) {
        List<PlanValidationIssue> erroresCopy = List.copyOf(erroresDetalle);
        List<PlanValidationIssue> advertenciasCopy = List.copyOf(advertenciasDetalle);
        List<String> erroresTexto = erroresCopy.stream().map(PlanValidationIssue::toHumanString).toList();
        List<String> advertenciasTexto = advertenciasCopy.stream().map(PlanValidationIssue::toHumanString).toList();

        Map<String, List<PlanValidationIssue>> agrupadoMutable = new LinkedHashMap<>();
        for (PlanValidationIssue issue : erroresCopy) {
            String key = (issue.hoja() == null || issue.hoja().isBlank()) ? "General" : issue.hoja();
            agrupadoMutable.computeIfAbsent(key, ignored -> new ArrayList<>()).add(issue);
        }
        Map<String, List<PlanValidationIssue>> erroresPorHoja = new LinkedHashMap<>();
        for (Map.Entry<String, List<PlanValidationIssue>> entry : agrupadoMutable.entrySet()) {
            erroresPorHoja.put(entry.getKey(), List.copyOf(entry.getValue()));
        }

        Map<String, Object> resumen = new LinkedHashMap<>();
        resumen.put("nombre_archivo", nombreArchivo);
        resumen.put("estricto", estricto);
        resumen.put("zonas", zonas);
        resumen.put("cuadrillas", cuadrillas);
        resumen.put("maquinas", maquinas);
        resumen.put("tareas", tareas);
        resumen.put("trabajadores", trabajadores);
        resumen.put("errores_count", erroresCopy.size());
        resumen.put("advertencias_count", advertenciasCopy.size());
        resumen.put("hojas_procesadas", List.copyOf(hojasProcesadas));

        boolean ok = erroresCopy.isEmpty();
        return new ParseResult(
                ok,
                erroresTexto,
                ok ? plan : null,
                erroresCopy,
                Collections.unmodifiableMap(erroresPorHoja),
                advertenciasTexto,
                advertenciasCopy,
                Collections.unmodifiableMap(resumen)
        );
    }

    private record ObraParsed(
            Map<String, Object> data,
            Integer inicioMin,
            Integer finMin,
            Integer colacionInicioMin,
            Integer colacionFinMin,
            String inicioTexto,
            String finTexto
    ) {
    }

    private record ZonaParsed(
            Map<String, Object> data,
            int fila,
            String id,
            boolean esUnico
    ) {
    }

    private record CuadrillaParsed(
            Map<String, Object> data,
            int fila,
            String id,
            String horaLlegada,
            Integer horaLlegadaMin,
            boolean esUnico
    ) {
    }

    private record MaquinaParsed(
            Map<String, Object> data,
            int fila,
            String id,
            String zonaBase,
            String desde,
            String hasta,
            Integer desdeMin,
            Integer hastaMin,
            boolean esUnico
    ) {
    }

    private record TareaParsed(
            Map<String, Object> data,
            int fila,
            String id,
            String zona,
            String cuadrilla,
            String maquina,
            String inicioPlan,
            Integer inicioPlanMin,
            Double durProb,
            List<String> dependeDe,
            boolean tieneColZona,
            boolean tieneColCuadrilla,
            boolean tieneColMaquina,
            boolean esUnico
    ) {
    }

    private record TrabajadorParsed(
            Map<String, Object> data,
            int fila,
            String id,
            String ownerLabel,
            String alias,
            List<String> aliasAlternativos,
            String cuadrilla,
            boolean tieneColCuadrilla,
            boolean esUnico
    ) {
    }
}
