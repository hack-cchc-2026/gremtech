package cl.gremtech.backend.trabajador;

import cl.gremtech.backend.common.ContratoConstantes;
import cl.gremtech.backend.common.EventoValidacionException;
import cl.gremtech.backend.common.ValidationFieldError;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.ChecksumException;
import com.google.zxing.DecodeHintType;
import com.google.zxing.EncodeHintType;
import com.google.zxing.FormatException;
import com.google.zxing.LuminanceSource;
import com.google.zxing.NotFoundException;
import com.google.zxing.Result;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class QrCodeService {

    public static final int QR_SIZE_DEFAULT = 320;
    public static final int QR_SIZE_MIN = 128;
    public static final int QR_SIZE_MAX = 1024;

    private static final int QR_MARGIN_MODULES = 2;
    private static final double SVG_QR_ORIGIN_X = 50.0;
    private static final double SVG_QR_ORIGIN_Y = 52.0;
    private static final double SVG_QR_BOX_SIZE = 300.0;

    public int validarTamano(Integer size) {
        if (size == null) {
            return QR_SIZE_DEFAULT;
        }
        if (size < QR_SIZE_MIN || size > QR_SIZE_MAX) {
            throw new EventoValidacionException(
                    "Tamano de QR invalido",
                    List.of(new ValidationFieldError(
                            "size",
                            size,
                            "El parametro 'size' debe estar entre " + QR_SIZE_MIN + " y " + QR_SIZE_MAX + " pixeles"
                    ))
            );
        }
        return size;
    }

    public String validarCodigoQrGenerable(String rawCodigo) {
        String normalizado = rawCodigo == null ? "" : rawCodigo.trim().toUpperCase(Locale.ROOT);
        if (ContratoConstantes.QR_TRABAJADOR_PATTERN.matcher(normalizado).matches()) {
            return normalizado;
        }
        if (ContratoConstantes.TRABAJADOR_ID_PATTERN.matcher(normalizado).matches()) {
            return ContratoConstantes.QR_PREFIJO_TRABAJADOR + normalizado;
        }
        if (ContratoConstantes.QR_ZONA_PATTERN.matcher(normalizado).matches()
                || ContratoConstantes.QR_PELIGRO_PATTERN.matcher(normalizado).matches()) {
            return normalizado;
        }
        throw new EventoValidacionException(
                "Codigo QR invalido para generacion",
                List.of(new ValidationFieldError(
                        "codigo",
                        rawCodigo,
                        "El codigo debe tener formato TRAB:W-XXX, W-XXX, ZONA:Z-XXX, PELIGRO:XXX o MAQ:XXX"
                ))
        );
    }

    @Cacheable(value = "qrPng", key = "#contenido + ':' + #size")
    public byte[] generarQrPng(String contenido, int size) {
        return encodePngBytes(contenido, size);
    }

    @Cacheable(value = "qrGenericoPng", key = "#contenido + ':' + #size")
    public byte[] generarQrGenericoPng(String contenido, int size) {
        return encodePngBytes(contenido, size);
    }

    private byte[] encodePngBytes(String contenido, int size) {
        try {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix matrix = writer.encode(contenido, BarcodeFormat.QR_CODE, size, size, crearEncodeHints());
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            MatrixToImageWriter.writeToStream(matrix, "PNG", output);
            return output.toByteArray();
        } catch (WriterException | IOException ex) {
            throw new IllegalStateException("No se pudo generar el codigo QR PNG para " + contenido, ex);
        }
    }

    public String generarEtiquetaCascoSvg(TrabajadorEntity trabajador) {
        if (trabajador == null || trabajador.getId() == null) {
            throw new IllegalArgumentException("El trabajador es obligatorio para generar la etiqueta SVG");
        }

        String id = trabajador.getId();
        String qrContenido = ContratoConstantes.QR_PREFIJO_TRABAJADOR + id;
        String alias = trabajador.getAlias() == null || trabajador.getAlias().isBlank() ? id : trabajador.getAlias().trim();
        String rol = trabajador.getRol() == null ? "" : trabajador.getRol().trim();
        String cuadrilla = trabajador.getCuadrilla() == null ? "" : trabajador.getCuadrilla().trim();
        String rolLinea = cuadrilla.isEmpty() ? rol : rol + " · " + cuadrilla;

        String estado = ContratoConstantes.estadoConsentimiento(
                trabajador.isConsentimiento(),
                trabajador.getRevocadoEn(),
                trabajador.getValidoHasta(),
                LocalDate.now(ContratoConstantes.ZONA_CHILE)
        );
        BadgeColors badge = resolverBadge(estado);

        BitMatrix matrix;
        try {
            QRCodeWriter writer = new QRCodeWriter();
            matrix = writer.encode(qrContenido, BarcodeFormat.QR_CODE, 1, 1, crearEncodeHints());
        } catch (WriterException ex) {
            throw new IllegalStateException("No se pudo generar la matriz QR SVG para " + qrContenido, ex);
        }

        String qrRects = renderQrModulesAsRects(matrix);
        int aliasFontSize = alias.length() > 36 ? 11 : (alias.length() > 26 ? 12 : 14);
        int idFontSize = qrContenido.length() > 14 ? 22 : 26;

        StringBuilder svg = new StringBuilder(4096);
        svg.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10cm\" height=\"12cm\" viewBox=\"0 0 400 480\">\n");
        svg.append("  <title>").append(escapeXml("Etiqueta Casco " + qrContenido)).append("</title>\n");
        svg.append("  <rect x=\"0\" y=\"0\" width=\"400\" height=\"480\" fill=\"#ffffff\"/>\n");
        svg.append("  <rect x=\"6\" y=\"6\" width=\"388\" height=\"468\" rx=\"14\" ry=\"14\" fill=\"#ffffff\" stroke=\"#0f172a\" stroke-width=\"2.5\"/>\n");
        svg.append("  <rect x=\"16\" y=\"12\" width=\"368\" height=\"32\" rx=\"6\" ry=\"6\" fill=\"#0f172a\"/>\n");
        svg.append("  <text x=\"200\" y=\"33\" text-anchor=\"middle\" font-family=\"DejaVu Sans, Liberation Sans, Arial, sans-serif\" font-size=\"13\" font-weight=\"700\" letter-spacing=\"1.5\" fill=\"#ffffff\">GREMTECH · QR CASCO</text>\n");
        svg.append("  <rect x=\"48\" y=\"50\" width=\"304\" height=\"304\" rx=\"4\" ry=\"4\" fill=\"#ffffff\" stroke=\"#cbd5e1\" stroke-width=\"1.2\"/>\n");
        svg.append("  <g fill=\"#000000\" shape-rendering=\"crispEdges\">\n");
        svg.append(qrRects);
        svg.append("  </g>\n");
        svg.append("  <line x1=\"28\" y1=\"362\" x2=\"372\" y2=\"362\" stroke=\"#cbd5e1\" stroke-width=\"1.2\"/>\n");
        svg.append("  <text x=\"200\" y=\"391\" text-anchor=\"middle\" font-family=\"DejaVu Sans, Liberation Sans, Arial, sans-serif\" font-size=\"")
                .append(idFontSize)
                .append("\" font-weight=\"700\" fill=\"#0f172a\">")
                .append(escapeXml(qrContenido))
                .append("</text>\n");
        svg.append("  <text x=\"200\" y=\"414\" text-anchor=\"middle\" font-family=\"DejaVu Sans, Liberation Sans, Arial, sans-serif\" font-size=\"")
                .append(aliasFontSize)
                .append("\" font-weight=\"600\" fill=\"#1e293b\">")
                .append(escapeXml(alias))
                .append("</text>\n");
        svg.append("  <text x=\"200\" y=\"433\" text-anchor=\"middle\" font-family=\"DejaVu Sans, Liberation Sans, Arial, sans-serif\" font-size=\"12\" font-weight=\"400\" fill=\"#475569\">")
                .append(escapeXml(rolLinea))
                .append("</text>\n");
        svg.append("  <rect x=\"122\" y=\"443\" width=\"156\" height=\"23\" rx=\"11.5\" ry=\"11.5\" fill=\"")
                .append(badge.fill())
                .append("\" stroke=\"")
                .append(badge.stroke())
                .append("\" stroke-width=\"1.2\"/>\n");
        svg.append("  <text x=\"200\" y=\"459\" text-anchor=\"middle\" font-family=\"DejaVu Sans, Liberation Sans, Arial, sans-serif\" font-size=\"11\" font-weight=\"700\" letter-spacing=\"1\" fill=\"")
                .append(badge.text())
                .append("\">")
                .append(escapeXml(badge.label()))
                .append("</text>\n");
        svg.append("</svg>\n");
        return svg.toString();
    }

    public String decodificarQrPng(byte[] pngBytes) {
        if (pngBytes == null || pngBytes.length == 0) {
            throw new IllegalStateException("No se recibieron bytes PNG para decodificar el codigo QR");
        }
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(pngBytes));
            if (image == null) {
                throw new IllegalStateException("Los bytes proporcionados no corresponden a una imagen PNG valida");
            }
            LuminanceSource source = new BufferedImageLuminanceSource(image);
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
            Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
            hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
            hints.put(DecodeHintType.CHARACTER_SET, "UTF-8");
            Result result = new QRCodeReader().decode(bitmap, hints);
            return result.getText();
        } catch (IOException | NotFoundException | ChecksumException | FormatException ex) {
            throw new IllegalStateException("No se pudo decodificar el codigo QR desde la imagen PNG", ex);
        }
    }

    private Map<EncodeHintType, Object> crearEncodeHints() {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.MARGIN, QR_MARGIN_MODULES);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        return hints;
    }

    private String renderQrModulesAsRects(BitMatrix matrix) {
        int matrixWidth = matrix.getWidth();
        int matrixHeight = matrix.getHeight();
        double moduleWidth = SVG_QR_BOX_SIZE / matrixWidth;
        double moduleHeight = SVG_QR_BOX_SIZE / matrixHeight;
        String hFormatted = formatCoord(moduleHeight);

        StringBuilder rects = new StringBuilder();
        for (int row = 0; row < matrixHeight; row++) {
            double y = SVG_QR_ORIGIN_Y + (row * moduleHeight);
            String yFormatted = formatCoord(y);
            int col = 0;
            while (col < matrixWidth) {
                if (!matrix.get(col, row)) {
                    col++;
                    continue;
                }
                int runStart = col;
                while (col < matrixWidth && matrix.get(col, row)) {
                    col++;
                }
                int runLength = col - runStart;
                double x = SVG_QR_ORIGIN_X + (runStart * moduleWidth);
                double w = runLength * moduleWidth;
                rects.append("    <rect x=\"")
                        .append(formatCoord(x))
                        .append("\" y=\"")
                        .append(yFormatted)
                        .append("\" width=\"")
                        .append(formatCoord(w))
                        .append("\" height=\"")
                        .append(hFormatted)
                        .append("\"/>\n");
            }
        }
        return rects.toString();
    }

    private String formatCoord(double value) {
        return String.format(Locale.US, "%.4f", value);
    }

    private BadgeColors resolverBadge(String estado) {
        return switch (estado) {
            case "vigente" -> new BadgeColors("VIGENTE", "#dcfce7", "#16a34a", "#166534");
            case "revocado" -> new BadgeColors("REVOCADO", "#fee2e2", "#dc2626", "#991b1b");
            case "expirado" -> new BadgeColors("EXPIRADO", "#ffedd5", "#ea580c", "#9a3412");
            default -> new BadgeColors("PENDIENTE", "#fef3c7", "#d97706", "#92400e");
        };
    }

    private String escapeXml(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(input.length() + 16);
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&apos;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    private record BadgeColors(String label, String fill, String stroke, String text) {
    }
}
