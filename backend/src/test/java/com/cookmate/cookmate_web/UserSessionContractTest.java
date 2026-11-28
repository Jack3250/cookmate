package com.cookmate.cookmate_web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "server.servlet.session.cookie.secure=false",
                "spring.sql.init.mode=never"})
@Import(UserSessionContractTest.ExpiryProbe.class)
@EnabledIfEnvironmentVariable(named = "COOKMATE_TEST_DB_URL",
        matches = "jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/cookmate_p001_[a-z0-9]+[?]currentSchema=cookmate")
class UserSessionContractTest {

    @DynamicPropertySource
    static void isolatedDatabase(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> System.getenv("COOKMATE_TEST_DB_URL"));
        properties.add("spring.datasource.username", () -> "cookmate");
        properties.add("spring.datasource.password", () -> "");
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private PasswordEncoder passwords;

    @Test
    void adminLoginRotatesSessionAndCsrfAndLogoutClearsIt() throws Exception {
        Account admin = account("02", "01", "N");
        Long adminSn = jdbc.queryForObject("SELECT user_sn FROM us_users WHERE lgn_id = ?", Long.class, admin.login());
        String messageCode = "p001." + admin.login();
        jdbc.update("""
                INSERT INTO cm_cmmn_msg (msg_cd, msg_cn, msg_domain, msg_ty, rgtr_sn, mdfr_sn)
                VALUES (?, 'fixture', 'TEST', '01', ?, ?)
                """, messageCode, adminSn, adminSn);

        Browser browser = new Browser();
        JsonNode beforeLogin = browser.csrf();
        String anonymousSession = browser.sessionId();
        var login = browser.send("POST", "/users/login", loginBody(admin, true), beforeLogin);

        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(browser.sessionId().equals(anonymousSession)).as("session ID rotated").isFalse();
        assertThat(login.headers().allValues("Set-Cookie").stream()
                .anyMatch(cookie -> cookie.startsWith("JSESSIONID=")
                        && cookie.contains("HttpOnly") && cookie.contains("SameSite=Lax")
                        && cookie.contains("Path=/") && !cookie.contains("Max-Age")))
                .as("administrator session cookie has the required attributes").isTrue();

        JsonNode loggedIn = json.readTree(login.body());
        assertThat(loggedIn.path("userRoleCd").asText()).isEqualTo("02");
        assertThat(loggedIn.path("loginId").asText()).isEqualTo(admin.login());
        assertThat(loggedIn.has("pswd")).isFalse();
        assertThat(loggedIn.has("userSn")).isFalse();

        var me = browser.send("GET", "/users/me", null, null);
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(json.readTree(me.body()).path("userRoleCd").asText()).isEqualTo("02");
        assertThat(json.readTree(me.body()).has("userSn")).isFalse();
        assertThat(browser.send("GET", "/admin/dashboard", null, null).statusCode()).isEqualTo(403);
        assertThat(browser.send("POST", "/users/logout", null, beforeLogin).statusCode()).isEqualTo(403);

        String loggedInSession = browser.sessionId();
        var logout = browser.send("POST", "/users/logout", null, browser.csrf());
        assertThat(logout.statusCode()).isEqualTo(200);
        assertThat(logout.body()).isEmpty();
        assertThat(logout.headers().allValues("Set-Cookie").stream()
                .anyMatch(cookie -> cookie.startsWith("JSESSIONID=") && cookie.contains("Max-Age=0")))
                .as("logout expires the session cookie").isTrue();
        assertThat(browser.send("GET", "/users/me", null, null).statusCode()).isEqualTo(401);
        assertThat(HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri("/users/me"))
                .header("Cookie", "JSESSIONID=" + loggedInSession).build(),
                HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);

        assertThat(jdbc.queryForList("""
                SELECT rgtr_sn, mdfr_sn FROM cm_cmmn_msg WHERE msg_cd = ?
                """, messageCode)).containsExactly(Map.of("rgtr_sn", adminSn, "mdfr_sn", adminSn));
    }

    @Test
    void expiredSessionCannotBeRestored() throws Exception {
        Account admin = account("02", "01", "N");
        Browser browser = new Browser();
        assertThat(browser.send("POST", "/users/login", loginBody(admin, false), browser.csrf()).statusCode())
                .isEqualTo(200);
        assertThat(browser.send("GET", "/users/me?fixture-expire=true", null, null).statusCode()).isEqualTo(200);

        TimeUnit.SECONDS.sleep(2);
        assertThat(browser.send("GET", "/users/me", null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void memberCanStillRequestPersistentLogin() throws Exception {
        Account member = account("01", "01", "N");
        Browser browser = new Browser();
        var response = browser.send("POST", "/users/login", loginBody(member, true), browser.csrf());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().allValues("Set-Cookie").stream().anyMatch(cookie ->
                cookie.startsWith("JSESSIONID=") && cookie.contains("Max-Age=2592000")
                        && cookie.contains("HttpOnly") && cookie.contains("SameSite=Lax")))
                .as("normal member can retain a persistent session").isTrue();
        assertThat(browser.send("GET", "/users/me", null, null).statusCode()).isEqualTo(200);
        assertThat(browser.send("GET", "/admin/dashboard", null, null).statusCode()).isEqualTo(403);
    }

    @Test
    void rejectedCredentialsHaveTheSameResponse() throws Exception {
        Account normal = account("01", "01", "N");
        Account suspended = account("02", "02", "N");
        Account withdrawn = account("02", "01", "Y");
        var attempts = List.of(new Account(normal.login(), UUID.randomUUID().toString()),
                new Account("missing", normal.password()), suspended, withdrawn);

        Browser browser = new Browser();
        String failure = null;
        for (Account attempt : attempts) {
            var response = browser.send("POST", "/users/login", loginBody(attempt, false), browser.csrf());
            assertThat(response.statusCode()).isEqualTo(401);
            if (failure == null) failure = response.body();
            assertThat(response.body()).isEqualTo(failure);
        }
        assertThat(browser.send("GET", "/users/me", null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void roleAndAccountStatusAreRecheckedAfterLogin() throws Exception {
        Account admin = account("02", "01", "N");
        Browser browser = new Browser();
        assertThat(browser.send("POST", "/users/login", loginBody(admin, false), browser.csrf()).statusCode())
                .isEqualTo(200);

        jdbc.update("UPDATE us_users SET user_role_cd = '01' WHERE lgn_id = ?", admin.login());
        var me = browser.send("GET", "/users/me", null, null);
        assertThat(json.readTree(me.body()).path("userRoleCd").asText()).isEqualTo("01");
        assertThat(browser.send("GET", "/admin/dashboard", null, null).statusCode()).isEqualTo(403);

        jdbc.update("UPDATE us_users SET user_status_cd = '02' WHERE lgn_id = ?", admin.login());
        assertThat(browser.send("GET", "/users/me", null, null).statusCode()).isEqualTo(401);
        jdbc.update("UPDATE us_users SET user_status_cd = '01' WHERE lgn_id = ?", admin.login());
        assertThat(browser.send("GET", "/users/me", null, null).statusCode()).isEqualTo(401);
        assertThat(browser.send("POST", "/users/login", loginBody(admin, false), browser.csrf()).statusCode())
                .isEqualTo(200);
        jdbc.update("UPDATE us_users SET del_yn = 'Y', del_dt = CURRENT_TIMESTAMP WHERE lgn_id = ?", admin.login());
        assertThat(browser.send("GET", "/users/me", null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void csrfAndUnreleasedRoutesAreEnforced() throws Exception {
        Account admin = account("02", "01", "N");
        Browser browser = new Browser();
        assertThat(browser.send("GET", "/users/me", null, null).statusCode()).isEqualTo(401);
        assertThat(browser.send("POST", "/recipe/insert", null, null).statusCode()).isEqualTo(401);
        assertThat(browser.send("POST", "/users/login", loginBody(admin, false), null).statusCode()).isEqualTo(403);
        assertThat(browser.send("POST", "/users/login", "{}", browser.csrf()).statusCode()).isEqualTo(400);
        assertThat(browser.send("POST", "/users/login", loginBody(admin, false), browser.csrf()).statusCode())
                .isEqualTo(200);
        JsonNode csrf = browser.csrf();
        assertThat(browser.send("POST", "/users/regist", null, csrf).statusCode()).isEqualTo(403);
        assertThat(browser.send("POST", "/users/find-pw", null, csrf).statusCode()).isEqualTo(403);
        assertThat(browser.send("GET", "/users/check-id?loginId=missing", null, null).statusCode()).isEqualTo(403);
        for (String route : List.of("/boards", "/admin/dashboard", "/mypage", "/recipe/reviews")) {
            assertThat(browser.send("GET", route, null, null).statusCode()).isEqualTo(403);
        }
        for (String route : List.of("/users/find-id", "/boards/comments", "/recipe/reviews", "/admin/messages")) {
            assertThat(browser.send("POST", route, null, csrf).statusCode()).isEqualTo(403);
        }
        assertThat(browser.send("POST", "/recipe/insert", null, null).statusCode()).isEqualTo(403);
    }

    private Account account(String role, String status, String deleted) {
        String login = "p0" + UUID.randomUUID().toString().substring(0, 8);
        String password = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO us_users (lgn_id, user_key, user_nm, user_brth, telno, gndr_cd, pswd,
                                      nickname, user_role_cd, user_status_cd, del_yn)
                VALUES (?, ?, 'fixture', '2000-01-01', '0000000000', '03', ?, ?, ?, ?, ?)
                """, login, login, passwords.encode(password), login, role, status, deleted);
        return new Account(login, password);
    }

    private String loginBody(Account account, boolean keepLoggedIn) throws Exception {
        return json.writeValueAsString(Map.of(
                "loginId", account.login(), "pswd", account.password(), "keepLoggedIn", keepLoggedIn));
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private record Account(String login, String password) {}

    private class Browser {
        private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies)
                .connectTimeout(Duration.ofSeconds(5)).build();

        JsonNode csrf() throws Exception {
            var response = send("GET", "/users/csrf", null, null);
            assertThat(response.statusCode()).isEqualTo(200);
            return json.readTree(response.body());
        }

        String sessionId() {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(cookie -> "JSESSIONID".equals(cookie.getName()))
                    .findFirst().orElseThrow().getValue();
        }

        HttpResponse<String> send(String method, String path, String body, JsonNode csrf) throws Exception {
            HttpRequest.Builder request = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(10));
            if (csrf != null) request.header(csrf.path("headerName").asText(), csrf.path("token").asText());
            if (body != null) request.header("Content-Type", "application/json");
            request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @TestComponent
    static class ExpiryProbe extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            chain.doFilter(request, response);
            if ("/users/me".equals(request.getRequestURI()) && "true".equals(request.getParameter("fixture-expire"))
                    && response.getStatus() == 200 && request.getSession(false) != null) {
                request.getSession(false).setMaxInactiveInterval(1);
            }
        }
    }
}
