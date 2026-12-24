package AI_Driven.Resume.Analyzer;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * This computer uses the app freely. Every other device (phone, second computer, or anything arriving through a
 * proxy or tunnel) must give the password in APP_PASSWORD; with no password set they are refused.
 */
@Component
public class AccessFilter extends OncePerRequestFilter {

    private final String password;

    public AccessFilter(@Value("${app.password:}") String password) { this.password = password; }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        if (!isThisComputer(req)) {
            if (password.isBlank()) {
                res.sendError(403, "Set APP_PASSWORD on the computer running the app to use it from other devices");
                return;
            }
            if (!passwordMatches(req.getHeader("Authorization"))) {
                res.setHeader("WWW-Authenticate", "Basic realm=\"Resume Analyzer\", charset=\"UTF-8\"");
                res.sendError(401);
                return;
            }
        }
        // A browser resends the password on its own, so another website must not be able to post through it
        if (!"GET".equals(req.getMethod()) && !sameSite(req)) {
            res.sendError(403, "Request from another website refused");
            return;
        }
        chain.doFilter(req, res);
    }

    private static boolean isThisComputer(HttpServletRequest req) throws IOException {
        return InetAddress.getByName(req.getRemoteAddr()).isLoopbackAddress()
            && req.getHeader("X-Forwarded-For") == null && req.getHeader("Forwarded") == null;
    }

    private boolean passwordMatches(String header) {
        if (header == null || !header.startsWith("Basic ")) return false;
        try {
            String pair = new String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8);
            String given = pair.substring(pair.indexOf(':') + 1);      // any user name
            return MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), password.getBytes(StandardCharsets.UTF_8));
        } catch (IllegalArgumentException notBase64) {
            return false;
        }
    }

    private static boolean sameSite(HttpServletRequest req) {
        String origin = req.getHeader("Origin");
        if (origin == null) return true;                              // not a cross-site browser request
        try {
            String from = URI.create(origin).getAuthority();
            return from != null && (from.equalsIgnoreCase(req.getHeader("Host"))
                || from.equalsIgnoreCase(req.getHeader("X-Forwarded-Host")));
        } catch (IllegalArgumentException bad) {
            return false;
        }
    }
}
