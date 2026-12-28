package homecontrol.impl.peblar;

import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * Reads the charging sessions from the API behind the Peblar web UI ({@code http://<ip>/api/v1/...}).
 *
 * <p>Unlike the local REST API, this tells which RFID tag started a session. It is not documented
 * by Peblar and can change with a firmware update, so callers must be able to do without it.
 *
 * <p>One login is reused until the charger rejects it. After a rejected login, new attempts are
 * delayed for longer and longer.
 */
class PeblarWebClient {
    static final Duration FIRST_LOGIN_DELAY = Duration.ofMinutes(2);
    static final Duration MAX_LOGIN_DELAY = Duration.ofHours(1);
    private static final Duration TIMEOUT = Duration.ofSeconds(4);
    /** The charger leaves out sessions that began before StartTime, even when they are still open. */
    private static final int FILTER_MARGIN_SECONDS = 60;

    /** @param tag UID of the RFID tag, null when the session was started without one */
    record Session(long number, long startEpochSecond, boolean open, String tag) {
    }

    private static class UnauthorizedException extends IOException {
        UnauthorizedException(String message) {
            super(message);
        }
    }

    private final HttpClient http;
    private final String baseUrl;
    private final String password;
    private final Clock clock;

    private String cookie;
    private Duration loginDelay = FIRST_LOGIN_DELAY;
    private Instant nextLoginAttempt = Instant.MIN;

    PeblarWebClient(HttpClient http, String chargerIp, String password, Clock clock) {
        this.http = http;
        this.baseUrl = "http://" + chargerIp + "/api/v1";
        this.password = password;
        this.clock = clock;
    }

    /**
     * Returns the most recent session, which may already have ended.
     *
     * @param known the last session seen by the caller, or null. Limits the response to that session and newer ones.
     */
    synchronized Optional<Session> readLatestSession(Session known) throws IOException {
        if (known != null) {
            Optional<Session> latest = readLatest("?StartTime="
                    + Instant.ofEpochSecond(known.startEpochSecond() - FILTER_MARGIN_SECONDS));
            if (latest.isPresent()) {
                return latest;
            }
        }
        return readLatest("");
    }

    private Optional<Session> readLatest(String query) throws IOException {
        JsonArray sessions = new JsonObject(getAuthenticated("/statistics/meterhistory" + query)).getJsonArray("Session");
        Session latest = null;
        for (int i = 0; sessions != null && i < sessions.size(); i++) {
            JsonObject json = sessions.getJsonObject(i);
            Long number = json.getLong("SessionNumber");
            Long start = json.getLong("SessionStartTime");
            if (number == null || start == null) {
                throw new IOException("Peblar session without number or start time");
            }
            if (latest == null || number > latest.number()) {
                latest = new Session(number, start, json.getLong("SessionEndTime") == null, json.getString("AuthToken"));
            }
        }
        return Optional.ofNullable(latest);
    }

    private String getAuthenticated(String path) throws IOException {
        if (cookie != null) {
            try {
                return get(path);
            } catch (UnauthorizedException e) {
                cookie = null; //login expired
            }
        }
        login();
        try {
            return get(path);
        } catch (UnauthorizedException e) {
            cookie = null;
            delayNextLogin();
            throw e;
        }
    }

    private String get(String path) throws IOException {
        return send(request(path).header("Cookie", cookie).GET().build()).body();
    }

    private void login() throws IOException {
        if (clock.instant().isBefore(nextLoginAttempt)) {
            throw new IOException("Peblar web login failed before, next attempt after " + nextLoginAttempt);
        }
        String body = new JsonObject().put("Password", password).put("PersistentSession", false).encode();
        HttpResponse<String> response;
        try {
            response = send(request("/auth/login").header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build());
        } catch (IOException e) {
            delayNextLogin();
            throw e;
        }
        String cookies = response.headers().allValues("Set-Cookie").stream()
                .map(c -> c.split(";", 2)[0].trim())
                .collect(Collectors.joining("; "));
        if (cookies.isEmpty()) {
            delayNextLogin();
            throw new IOException("Peblar web login returned no session cookie");
        }
        cookie = cookies;
        loginDelay = FIRST_LOGIN_DELAY;
        nextLoginAttempt = Instant.MIN;
    }

    private void delayNextLogin() {
        nextLoginAttempt = clock.instant().plus(loginDelay);
        Duration doubled = loginDelay.multipliedBy(2);
        loginDelay = doubled.compareTo(MAX_LOGIN_DELAY) > 0 ? MAX_LOGIN_DELAY : doubled;
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(TIMEOUT)
                .header("Accept", "application/json");
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException {
        String description = request.method() + " " + request.uri().getPath();
        //the request timeout stops at the response headers, this one includes the body
        var future = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        try {
            HttpResponse<String> response = future.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() == 401) {
                throw new UnauthorizedException("HTTP 401 from Peblar web " + description);
            }
            if (response.statusCode() / 100 != 2) {
                throw new IOException("HTTP " + response.statusCode() + " from Peblar web " + description);
            }
            return response;
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new IOException("Timeout for Peblar web " + description, e);
        } catch (ExecutionException e) {
            throw new IOException("Peblar web " + description + " failed: " + e.getCause(), e.getCause());
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IOException("Peblar web request interrupted", e);
        }
    }
}
