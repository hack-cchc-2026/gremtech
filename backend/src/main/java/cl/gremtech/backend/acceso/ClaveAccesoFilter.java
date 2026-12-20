package cl.gremtech.backend.acceso;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Clave de acceso para la versión publicada en internet ({@code GREMTECH_CLAVE_ACCESO}).
 *
 * <p>Sin clave configurada no hace nada (desarrollo local y pruebas). Con clave, toda petición
 * necesita una de estas dos cosas:</p>
 * <ul>
 *   <li>la cabecera {@code X-Gremtech-Clave} (la visión, los scripts);</li>
 *   <li>la cookie que deja {@code /acceso} al escribir la clave (los navegadores; sirve también
 *       para el WebSocket y el video, que van al mismo dominio).</li>
 * </ul>
 * La cookie no guarda la clave: guarda un HMAC de ella. {@code /acceso?clave=...} entra directo,
 * para compartir un link o un QR con los jueces.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ClaveAccesoFilter extends OncePerRequestFilter {

    public static final String CABECERA = "X-Gremtech-Clave";
    public static final String COOKIE = "gremtech_acceso";
    static final String RUTA_ACCESO = "/acceso";
    private static final int DURACION_COOKIE_S = 7 * 24 * 3600;

    private final String clave;
    private final String marca;

    public ClaveAccesoFilter(@Value("${gremtech.acceso.clave:}") String clave) {
        this.clave = clave == null ? "" : clave.trim();
        this.marca = this.clave.isEmpty() ? "" : hmac(this.clave);
    }

    public boolean activa() {
        return !clave.isEmpty();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!activa()) {
            chain.doFilter(request, response);
            return;
        }
        String ruta = request.getRequestURI().substring(request.getContextPath().length());
        if (ruta.equals("/actuator/health") || ruta.startsWith("/actuator/health/")) {
            chain.doFilter(request, response);
            return;
        }
        if (ruta.equals(RUTA_ACCESO)) {
            acceso(request, response);
            return;
        }
        if (autorizada(request)) {
            chain.doFilter(request, response);
            return;
        }
        String acepta = request.getHeader("Accept");
        if ("GET".equals(request.getMethod()) && acepta != null && acepta.contains("text/html")) {
            response.sendRedirect(request.getContextPath() + RUTA_ACCESO);
            return;
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"Falta la clave de acceso\"}");
    }

    boolean autorizada(HttpServletRequest request) {
        String cabecera = request.getHeader(CABECERA);
        if (cabecera != null && iguales(cabecera.trim(), clave)) {
            return true;
        }
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (COOKIE.equals(c.getName()) && iguales(c.getValue(), marca)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void acceso(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String escrita = request.getParameter("clave");
        boolean intento = escrita != null;
        if (intento && iguales(escrita.trim(), clave)) {
            Cookie cookie = new Cookie(COOKIE, marca);
            cookie.setHttpOnly(true);
            cookie.setPath("/");
            cookie.setMaxAge(DURACION_COOKIE_S);
            cookie.setSecure(segura(request));
            cookie.setAttribute("SameSite", "Lax");
            response.addCookie(cookie);
            response.sendRedirect(request.getContextPath() + "/");
            return;
        }
        if (intento) {
            try {
                Thread.sleep(400); // frena a quien prueba claves al azar
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        response.setStatus(intento ? HttpServletResponse.SC_UNAUTHORIZED : HttpServletResponse.SC_OK);
        response.setContentType("text/html;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write(pagina(intento));
    }

    private static boolean segura(HttpServletRequest request) {
        String proto = request.getHeader("X-Forwarded-Proto");
        return request.isSecure() || (proto != null && proto.toLowerCase(Locale.ROOT).startsWith("https"));
    }

    static boolean iguales(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    static String hmac(String clave) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(clave.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal("gremtech-acceso-v1".getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo preparar la clave de acceso", e);
        }
    }

    private static String pagina(boolean fallo) {
        return """
                <!DOCTYPE html>
                <html lang="es"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>Gremtech · Acceso</title>
                <style>
                  body{margin:0;min-height:100vh;display:grid;place-items:center;background:#0b2a3c;color:#fff;
                       font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
                  form{width:min(360px,88vw);display:grid;gap:14px}
                  h1{margin:0;font-size:1.6rem} p{margin:0;color:#b9d2dc}
                  input{font-size:1.1rem;padding:12px;border-radius:8px;border:0}
                  button{font-size:1.1rem;padding:12px;border-radius:8px;border:0;background:#f5c518;color:#0b2a3c;
                         font-weight:700;cursor:pointer}
                  .error{color:#ffb4a8}
                </style></head>
                <body><form method="post" action="/acceso">
                  <h1>Gremtech</h1>
                  <p>Prevención de riesgos en obra. Escribe la clave de acceso de la demostración.</p>
                  %s
                  <input name="clave" type="password" autocomplete="current-password" aria-label="Clave de acceso" required autofocus>
                  <button type="submit">Entrar</button>
                </form></body></html>
                """.formatted(fallo ? "<p class=\"error\" role=\"alert\">La clave no es correcta.</p>" : "");
    }
}
