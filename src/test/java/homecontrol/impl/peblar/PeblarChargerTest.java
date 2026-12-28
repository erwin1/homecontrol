package homecontrol.impl.peblar;

import com.sun.net.httpserver.HttpServer;
import homecontrol.services.ev.ChargerState;
import homecontrol.services.ev.StateRefresh;
import homecontrol.services.notications.NotificationService;
import homecontrol.services.notications.NotificationType;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PeblarChargerTest {

    private HttpServer server;
    private PeblarCharger charger;
    private MutableClock clock;

    private volatile String cpState = "State A";
    private volatile long energySession = 0;
    private volatile long energyTotal = 0;
    private volatile int powerTotal = 0;
    private volatile int statusCode = 200;
    private final List<String> patches = new ArrayList<>();
    private final List<String> authHeaders = new ArrayList<>();

    private static final String VOLVO_TAG = "6C3DC05F";
    private static final String TESLA_TAG = "1D03C73D010003";
    private static final long START = 1798311430L;
    private final NotificationService notificationService = mock(NotificationService.class);
    private volatile JsonArray sessions = new JsonArray();
    private volatile String acceptedPassword = "web-password";
    private volatile String validCookie;
    private volatile int historyStatus = 200;
    private final List<String> logins = new ArrayList<>();
    private final List<String> historyQueries = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/wlac/v1/evinterface", ex -> {
            authHeaders.add(ex.getRequestHeaders().getFirst("Authorization"));
            String body;
            if ("PATCH".equals(ex.getRequestMethod())) {
                patches.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                body = "";
            } else {
                body = new JsonObject().put("CpState", cpState).put("ChargeCurrentLimit", 16000).encode();
            }
            respond(ex, body);
        });
        server.createContext("/api/wlac/v1/meter", ex -> respond(ex, new JsonObject()
                .put("PowerTotal", powerTotal)
                .put("EnergyTotal", energyTotal)
                .put("EnergySession", energySession)
                .encode()));
        server.createContext("/api/v1/auth/login", ex -> {
            JsonObject body = new JsonObject(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            logins.add(body.getString("Password"));
            if (acceptedPassword.equals(body.getString("Password"))) {
                validCookie = "sessionid=s" + logins.size();
                ex.getResponseHeaders().add("Set-Cookie", validCookie + "; path=/; SameSite=Strict");
                ex.sendResponseHeaders(204, -1);
            } else {
                ex.sendResponseHeaders(401, -1);
            }
            ex.close();
        });
        server.createContext("/api/v1/statistics/meterhistory", ex -> {
            String query = ex.getRequestURI().getQuery();
            historyQueries.add(String.valueOf(query));
            if (validCookie == null || !validCookie.equals(ex.getRequestHeaders().getFirst("Cookie"))) {
                ex.sendResponseHeaders(401, -1);
                ex.close();
                return;
            }
            long from = query == null ? 0 : Instant.parse(query.substring("StartTime=".length())).getEpochSecond();
            JsonArray selected = new JsonArray();
            sessions.stream().map(JsonObject.class::cast)
                    .filter(s -> s.getLong("SessionStartTime") >= from).forEach(selected::add);
            byte[] bytes = (selected.isEmpty() ? new JsonObject().put("NoSessions", true)
                    : new JsonObject().put("Session", selected)).encode().getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(historyStatus, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        server.start();

        clock = new MutableClock(Instant.parse("2026-12-04T10:00:00Z"));
        charger = new PeblarCharger();
        charger.chargerIp = "127.0.0.1:" + server.getAddress().getPort();
        charger.apiToken = Optional.of("secret-token");
        charger.consumptionMeterOffset = 0;
        charger.clock = clock;
        charger.notificationService = notificationService;
        charger.webPassword = Optional.empty();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private void respond(com.sun.net.httpserver.HttpExchange ex, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(statusCode, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            ex.getResponseBody().write(bytes);
        }
        ex.close();
    }

    @Test
    void mapsCpStates() {
        assertEquals(ChargerState.State.NotConnected, PeblarCharger.mapCpState("State A"));
        assertEquals(ChargerState.State.Waiting, PeblarCharger.mapCpState("State B"));
        assertEquals(ChargerState.State.InProgress, PeblarCharger.mapCpState("State C"));
        assertEquals(ChargerState.State.InProgress, PeblarCharger.mapCpState("State D"));
        assertEquals(ChargerState.State.Waiting, PeblarCharger.mapCpState("State E"));
        assertEquals(ChargerState.State.Waiting, PeblarCharger.mapCpState("State F"));
        assertThrows(IllegalStateException.class, () -> PeblarCharger.mapCpState("Invalid"));
    }

    @Test
    void readsStateAndSendsToken() {
        cpState = "State C";
        ChargerState state = charger.getCurrentState(StateRefresh.REFRESH_ALWAYS);
        assertEquals(ChargerState.State.InProgress, state.getState());
        assertNotNull(state.getTimestamp());
        assertEquals("secret-token", authHeaders.get(0));
    }

    @Test
    void cachedOrNullDoesNotCallCharger() {
        assertNull(charger.getCurrentState(StateRefresh.CACHED_OR_NULL));
        assertTrue(authHeaders.isEmpty());
        charger.getCurrentState(StateRefresh.CACHED);
        assertEquals(1, authHeaders.size());
        charger.getCurrentState(StateRefresh.CACHED);
        assertEquals(1, authHeaders.size());
    }

    @Test
    void timestampStableWithinSessionAndChangesOnPlugEvents() {
        cpState = "State A";
        var t0 = charger.getCurrentState(StateRefresh.REFRESH_ALWAYS).getTimestamp();

        clock.advanceMinutes(1);
        cpState = "State B";
        var t1 = charger.getCurrentState(StateRefresh.REFRESH_ALWAYS).getTimestamp();
        assertNotEquals(t0, t1, "plug-in starts a new session");

        clock.advanceMinutes(1);
        cpState = "State C";
        energySession = 500;
        assertEquals(t1, charger.getCurrentState(StateRefresh.REFRESH_ALWAYS).getTimestamp(), "B -> C is same session");

        clock.advanceMinutes(1);
        energySession = 1200;
        assertEquals(t1, charger.getCurrentState(StateRefresh.REFRESH_ALWAYS).getTimestamp());

        clock.advanceMinutes(1);
        cpState = "State A";
        var t4 = charger.getCurrentState(StateRefresh.REFRESH_ALWAYS).getTimestamp();
        assertNotEquals(t1, t4, "unplug changes timestamp");
    }

    @Test
    void sessionEnergyDropMeansNewSessionBetweenPolls() {
        cpState = "State C";
        energySession = 3000;
        var t0 = charger.getCurrentState(StateRefresh.REFRESH_ALWAYS).getTimestamp();

        // other vehicle plugged in between two polls: still connected, but session counter reset
        clock.advanceMinutes(1);
        energySession = 20;
        var t1 = charger.getCurrentState(StateRefresh.REFRESH_ALWAYS).getTimestamp();
        assertNotEquals(t0, t1);
    }

    @Test
    void changeChargingAmpsSendsMilliAmpsClamped() {
        charger.changeChargingAmps(10, 230);
        assertEquals(10, charger.getCurrentChargingAmps());
        charger.changeChargingAmps(5, 230);
        charger.changeChargingAmps(40, 230);
        charger.stopCharging();
        assertEquals(0, charger.getCurrentChargingAmps());

        assertEquals(List.of(
                "{\"ChargeCurrentLimit\":10000}",
                "{\"ChargeCurrentLimit\":6000}",
                "{\"ChargeCurrentLimit\":32000}",
                "{\"ChargeCurrentLimit\":0}"), patches);
    }

    @Test
    void readsPowerAndMeterWithOffset() {
        powerTotal = 7350;
        energyTotal = 123456;
        charger.consumptionMeterOffset = 1000;
        assertEquals(7350, charger.getActivePowerW().await().indefinitely());
        assertEquals(7350, charger.getLastKnownActivePower());
        assertEquals(124456, charger.getChargingMeterReading());
    }

    @Test
    void httpErrorIsReported() {
        statusCode = 401;
        var e = assertThrows(UncheckedIOException.class, () -> charger.getCurrentState(StateRefresh.REFRESH_ALWAYS));
        assertTrue(e.getCause().getMessage().contains("HTTP 401"));
    }

    @Test
    void withoutWebPassword_webApiIsNotUsed() {
        cpState = "State C";
        ChargerState state = poll();
        assertNull(state.getVehicleTag());
        assertNull(state.getSessionNumber());
        assertTrue(logins.isEmpty());
        assertTrue(historyQueries.isEmpty());
    }

    @Test
    void notConnected_doesNotReadSessions() {
        useWebApi(session(8, START, true, VOLVO_TAG));
        assertNull(poll().getVehicleTag());
        assertTrue(logins.isEmpty());
    }

    @Test
    void openSession_givesTagWithOneLoginAndFilteredReads() {
        useWebApi(session(8, START - 5000, false, VOLVO_TAG), session(9, START, true, TESLA_TAG));
        cpState = "State C";
        ChargerState first = poll();
        ChargerState second = poll();

        assertEquals(TESLA_TAG, first.getVehicleTag());
        assertEquals(9L, first.getSessionNumber());
        assertEquals(TESLA_TAG, second.getVehicleTag());
        assertEquals(first.getTimestamp(), second.getTimestamp());
        assertEquals(1, logins.size());
        assertEquals(List.of("null", "StartTime=" + Instant.ofEpochSecond(START - 60)), historyQueries);
    }

    @Test
    void swapBetweenPolls_isDetectedWithoutEnergyDrop() {
        useWebApi(session(8, START, true, VOLVO_TAG));
        cpState = "State B";
        var t0 = poll().getTimestamp();

        sessions = new JsonArray().add(session(8, START, false, VOLVO_TAG)).add(session(9, START + 100, true, TESLA_TAG));
        ChargerState state = poll();

        assertNotEquals(t0, state.getTimestamp());
        assertEquals(TESLA_TAG, state.getVehicleTag());
        assertEquals(9L, state.getSessionNumber());
    }

    @Test
    void endedSession_isNeverUsedForANewlyConnectedVehicle() {
        useWebApi(session(8, START, false, VOLVO_TAG));
        poll();
        cpState = "State B";
        ChargerState connected = poll();
        assertNull(connected.getVehicleTag());

        //listed later: same plug-in, so not a new session
        sessions.add(session(9, START + 100, true, TESLA_TAG));
        ChargerState listed = poll();
        assertEquals(TESLA_TAG, listed.getVehicleTag());
        assertEquals(connected.getTimestamp(), listed.getTimestamp());
    }

    @Test
    void pluggedInWithoutOpenSession_isWaitingForTagUntilScanned() {
        useWebApi(session(8, START, false, VOLVO_TAG));
        assertFalse(poll().isWaitingForTag(), "not connected");
        cpState = "State B";
        for (int i = 0; i < 10; i++) {
            assertTrue(poll().isWaitingForTag());
        }
        sessions.add(session(9, START + 100, true, TESLA_TAG));
        ChargerState scanned = poll();
        assertFalse(scanned.isWaitingForTag());
        assertEquals(TESLA_TAG, scanned.getVehicleTag());
    }

    /** As seen on 2026-12-28: the energy of the previous session is only reset when the tag is scanned. */
    @Test
    void scanResetsTheSessionEnergy_givesTheTagWithANewTimestamp() {
        useWebApi(session(11, START, false, TESLA_TAG));
        poll();
        cpState = "State B";
        energySession = 51963;
        ChargerState pluggedIn = poll();
        assertTrue(pluggedIn.isWaitingForTag());
        assertNull(pluggedIn.getSessionNumber());

        sessions.add(session(12, START + 100, true, VOLVO_TAG));
        energySession = 0;
        ChargerState scanned = poll();
        assertFalse(scanned.isWaitingForTag());
        assertEquals(VOLVO_TAG, scanned.getVehicleTag());
        assertNotEquals(pluggedIn.getTimestamp(), scanned.getTimestamp());
    }

    @Test
    void openSessionWithoutTag_isNotWaitingForTag() {
        useWebApi(session(9, START, true, null));
        cpState = "State B";
        assertFalse(poll().isWaitingForTag());
    }

    @Test
    void withoutWebPassword_isNeverWaitingForTag() {
        cpState = "State B";
        assertFalse(poll().isWaitingForTag());
    }

    @Test
    void failingLookups_stopWaitingForTagAfterThreeTimes() {
        useWebApi();
        historyStatus = 500;
        cpState = "State B";
        assertTrue(poll().isWaitingForTag());
        assertTrue(poll().isWaitingForTag());
        assertFalse(poll().isWaitingForTag());
    }

    @Test
    void chargingWithoutSession_stopsWaitingForTag() {
        useWebApi();
        cpState = "State C";
        assertTrue(poll().isWaitingForTag());
        assertTrue(poll().isWaitingForTag());
        assertFalse(poll().isWaitingForTag());
    }

    @Test
    void unplugForgetsTheSession() {
        useWebApi(session(8, START, true, VOLVO_TAG));
        cpState = "State C";
        poll();
        cpState = "State A";
        ChargerState state = poll();
        assertNull(state.getVehicleTag());
        assertNull(state.getSessionNumber());
    }

    @Test
    void failedLookups_keepTheSessionAndNotifyOnce() {
        useWebApi(session(8, START, true, VOLVO_TAG));
        cpState = "State C";
        ChargerState before = poll();

        historyStatus = 500;
        for (int i = 0; i < 5; i++) {
            ChargerState state = poll();
            assertEquals(before.getTimestamp(), state.getTimestamp());
            assertEquals(VOLVO_TAG, state.getVehicleTag());
        }
        verify(notificationService, times(1)).sendNotification(eq(NotificationType.WARNING), anyString());

        historyStatus = 200;
        assertEquals(before.getTimestamp(), poll().getTimestamp());
    }

    @Test
    void failedLookupWithEnergyDrop_isANewSessionWithoutTag() {
        useWebApi(session(8, START, true, VOLVO_TAG));
        cpState = "State C";
        energySession = 3000;
        var t0 = poll().getTimestamp();

        historyStatus = 500;
        energySession = 20;
        ChargerState state = poll();
        assertNotEquals(t0, state.getTimestamp());
        assertNull(state.getVehicleTag());
    }

    @Test
    void failingNotification_doesNotBreakTheState() {
        useWebApi();
        historyStatus = 500;
        doThrow(new RuntimeException("slack")).when(notificationService).sendNotification(any(), any());
        cpState = "State C";
        for (int i = 0; i < 4; i++) {
            assertEquals(ChargerState.State.InProgress, poll().getState());
        }
    }

    @Test
    void expiredLogin_isRenewedInTheSamePoll() {
        useWebApi(session(8, START, true, VOLVO_TAG));
        cpState = "State C";
        poll();
        validCookie = "sessionid=other";
        assertEquals(VOLVO_TAG, poll().getVehicleTag());
        assertEquals(2, logins.size());
    }

    @Test
    void rejectedLogin_isRetriedLessAndLess() {
        useWebApi(session(8, START, true, VOLVO_TAG));
        acceptedPassword = "changed";
        cpState = "State C";
        for (int i = 0; i < 15; i++) {
            assertNull(poll().getVehicleTag());
        }
        assertEquals(4, logins.size(), "at 0, 2, 6 and 14 minutes");

        acceptedPassword = "web-password";
        clock.advanceMinutes(60);
        assertEquals(VOLVO_TAG, poll().getVehicleTag());
    }

    private void useWebApi(JsonObject... initial) {
        charger.webPassword = Optional.of("web-password");
        sessions = new JsonArray();
        for (JsonObject s : initial) {
            sessions.add(s);
        }
    }

    /** Refreshes like the control loop does, one minute after the previous poll. */
    private ChargerState poll() {
        clock.advanceMinutes(1);
        return charger.getCurrentState(StateRefresh.REFRESH_ALWAYS);
    }

    private static JsonObject session(long number, long start, boolean open, String tag) {
        JsonObject s = new JsonObject().put("SessionNumber", number).put("SessionStartTime", start).put("AuthToken", tag);
        return open ? s : s.put("SessionEndTime", start + 50);
    }

    static class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advanceMinutes(long m) {
            now = now.plusSeconds(m * 60);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Europe/Brussels");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
