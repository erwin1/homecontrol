package homecontrol.impl.peblar;

import com.sun.net.httpserver.HttpServer;
import homecontrol.services.ev.ChargerState;
import homecontrol.services.ev.StateRefresh;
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
        server.start();

        clock = new MutableClock(Instant.parse("2026-12-04T10:00:00Z"));
        charger = new PeblarCharger();
        charger.chargerIp = "127.0.0.1:" + server.getAddress().getPort();
        charger.apiToken = Optional.of("secret-token");
        charger.consumptionMeterOffset = 0;
        charger.clock = clock;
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
