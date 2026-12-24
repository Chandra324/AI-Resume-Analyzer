package AI_Driven.Resume.Analyzer;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AccessFilterTest {

    private static int status(String password, String from, String method, String... headers) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest(method, "/");
        req.setRemoteAddr(from);
        for (int i = 0; i < headers.length; i += 2) req.addHeader(headers[i], headers[i + 1]);
        MockHttpServletResponse res = new MockHttpServletResponse();
        new AccessFilter(password).doFilter(req, res, new MockFilterChain());
        return res.getStatus();
    }

    private static String basic(String password) {
        return "Basic " + Base64.getEncoder().encodeToString(("me:" + password).getBytes());
    }

    @Test
    void onlyThisComputerGetsInWithoutThePassword() throws Exception {
        assertEquals(200, status("", "127.0.0.1", "GET"));
        assertEquals(403, status("", "192.168.1.20", "GET"));
        assertEquals(401, status("test-pass", "192.168.1.20", "GET"));
        assertEquals(401, status("test-pass", "192.168.1.20", "GET", "Authorization", basic("wrong")));
        assertEquals(200, status("test-pass", "192.168.1.20", "GET", "Authorization", basic("test-pass")));
        assertEquals(401, status("test-pass", "127.0.0.1", "GET", "X-Forwarded-For", "203.0.113.5"));
    }

    @Test
    void anotherWebsiteCannotPost() throws Exception {
        assertEquals(403, status("", "127.0.0.1", "POST", "Origin", "http://evil.example", "Host", "localhost:8080"));
        assertEquals(200, status("", "127.0.0.1", "POST", "Origin", "http://localhost:8080", "Host", "localhost:8080"));
    }
}
