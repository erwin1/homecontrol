package homecontrol.impl.peblar;

import homecontrol.services.ev.Charger;
import homecontrol.services.ev.ChargerState;
import homecontrol.services.ev.StateRefresh;
import homecontrol.services.notications.NotificationService;
import homecontrol.services.notications.NotificationType;
import io.quarkus.cache.CacheResult;
import io.smallrye.mutiny.Uni;
import io.vertx.core.json.JsonObject;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.faulttolerance.Asynchronous;
import org.eclipse.microprofile.faulttolerance.Retry;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * Peblar charger via its local REST API ({@code http://<ip>/api/wlac/v1/...}).
 *
 * <p>The API token is generated in the charger's web UI (Settings → Local REST API)
 * and must have write access to change the charge current.
 *
 * <ul>
 *     <li>{@code GET  /evinterface} – CP state (IEC 61851 State A..F) and current limit</li>
 *     <li>{@code PATCH /evinterface} – {@code ChargeCurrentLimit} in mA (0 = pause charging)</li>
 *     <li>{@code GET  /meter} – {@code PowerTotal} (W), {@code EnergyTotal}/{@code EnergySession} (Wh)</li>
 * </ul>
 *
 * <p>Peblar has no session start timestamp, while {@code EVControlService} uses
 * {@link ChargerState#getTimestamp()} to detect a new charging session (e.g. another vehicle
 * plugged in between two polls). The timestamp is therefore synthesized: it changes whenever
 * the connected/not-connected status flips, or when the session energy counter goes down.
 *
 * <p>When {@code EVCHARGING_CHARGER_WEBPASSWORD} is set, the session number and RFID tag are also read
 * from the web UI's API ({@link PeblarWebClient}). The timestamp then changes with the session number,
 * so a vehicle change between two polls is always noticed. Without it, or when it fails, the above applies.
 * The session only begins when the tag is scanned, until then {@link ChargerState#isWaitingForTag()} is set.
 */
@ApplicationScoped
@Typed(PeblarCharger.class)
public class PeblarCharger implements Charger {
    public static final Logger LOGGER = Logger.getLogger(PeblarCharger.class.getName());

    static final int MIN_CHARGING_A = 6;
    static final int MAX_CHARGING_A = 32;
    /** Number of consecutive failed session lookups before it is notified (once). */
    static final int FAILED_LOOKUPS_BEFORE_NOTIFICATION = 3;
    /** Charging needs a scanned tag, so its session should be listed within this number of polls. */
    static final int MAX_CHARGING_POLLS_WITHOUT_SESSION = 2;

    @ConfigProperty(name = "EVCHARGING_CHARGER_IP")
    String chargerIp;
    @ConfigProperty(name = "EVCHARGING_CHARGER_APITOKEN")
    Optional<String> apiToken;
    @ConfigProperty(name = "EVCHARGING_CHARGER_WEBPASSWORD")
    Optional<String> webPassword;
    @ConfigProperty(name = "EVCHARGING_CONSUMPTIONMETER_OFFSET", defaultValue = "0")
    long consumptionMeterOffset;

    @Inject
    Clock clock;
    @Inject
    NotificationService notificationService;

    private final HttpClient http;

    private ChargerState state;
    private ZonedDateTime sessionTimestamp;
    private long lastSessionEnergyWh = -1;
    private PeblarWebClient webClient;
    /** Session of the connected vehicle, null as long as it is unknown. */
    private PeblarWebClient.Session session;
    private int failedLookups;
    private int chargingPollsWithoutSession;

    private volatile int activePowerW;
    private volatile int currentChargingAmps;

    public PeblarCharger() {
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @Override
    @Retry(maxRetries = 1, delay = 2, delayUnit = ChronoUnit.SECONDS)
    public ChargerState getCurrentState(StateRefresh stateRefresh) {
        var newState = switch (stateRefresh) {
            case CACHED_OR_NULL -> this.state;
            case CACHED -> this.state == null ? readState() : this.state;
            case REFRESH_IF_ONLINE, REFRESH_ALWAYS -> readState();
        };
        if (newState != null) {
            this.state = newState;
        }
        return this.state;
    }

    @Override
    @Asynchronous
    @Retry(maxRetries = 1, delay = 2, delayUnit = ChronoUnit.SECONDS)
    @CacheResult(cacheName = "peblar-charger-power")
    public Uni<Integer> getActivePowerW() {
        int power = readMeter().getInteger("PowerTotal", 0);
        this.activePowerW = power;
        return Uni.createFrom().item(power);
    }

    @Override
    public int getCurrentChargingAmps() {
        return currentChargingAmps;
    }

    @Override
    public int getLastKnownActivePower() {
        return activePowerW;
    }

    @Override
    @Retry(maxRetries = 3, delay = 2, delayUnit = ChronoUnit.SECONDS)
    public int getChargingMeterReading() {
        return (int) (readMeter().getLong("EnergyTotal", 0L) + consumptionMeterOffset);
    }

    /**
     * Sets the per-phase charge current limit. The voltage is not needed: Peblar takes amps
     * directly. Values are clamped to the IEC 61851 range of 6..32 A; the charger further
     * caps this at its own installed maximum.
     */
    @Override
    @Retry(maxRetries = 1, delay = 2, delayUnit = ChronoUnit.SECONDS)
    public void changeChargingAmps(int amps, int voltage) {
        int clamped = Math.max(MIN_CHARGING_A, Math.min(MAX_CHARGING_A, amps));
        LOGGER.info("change amps to " + amps + "A (sent " + clamped + "A, voltage " + voltage + "V)");
        setChargeCurrentLimitMilliAmps(clamped * 1000);
        this.currentChargingAmps = amps;
    }

    @Override
    @Retry(maxRetries = 1, delay = 2, delayUnit = ChronoUnit.SECONDS)
    public void stopCharging() {
        LOGGER.info("stop charging (ChargeCurrentLimit=0)");
        setChargeCurrentLimitMilliAmps(0);
        this.currentChargingAmps = 0;
    }

    synchronized ChargerState readState() {
        String cpState = readJson("/evinterface").getString("CpState", "");
        ChargerState.State mapped = mapCpState(cpState);
        boolean connected = mapped != ChargerState.State.NotConnected;
        ZonedDateTime now = ZonedDateTime.now(clock);

        boolean previouslyConnected = state != null && state.getState() != ChargerState.State.NotConnected;
        if (sessionTimestamp == null || state == null || connected != previouslyConnected) {
            sessionTimestamp = now;
            lastSessionEnergyWh = -1;
            session = null;
            chargingPollsWithoutSession = 0;
        }
        boolean waitingForTag = false;
        if (connected) {
            long sessionEnergy = readMeter().getLong("EnergySession", 0L);
            boolean energyDropped = lastSessionEnergyWh >= 0 && sessionEnergy < lastSessionEnergyWh;
            if (energyDropped) {
                LOGGER.info("Peblar session energy dropped from " + lastSessionEnergyWh + " to " + sessionEnergy + " Wh");
            }
            lastSessionEnergyWh = sessionEnergy;
            if (updateSession(energyDropped)) {
                sessionTimestamp = now;
            }
            waitingForTag = isWaitingForTag(mapped);
        }
        return new ChargerState().setState(mapped).setTimestamp(sessionTimestamp)
                .setSessionNumber(session == null ? null : session.number())
                .setVehicleTag(session == null ? null : session.tag())
                .setWaitingForTag(waitingForTag);
    }

    /** False when no tag can be expected: the sessions cannot be read, or it charges without a session. */
    private boolean isWaitingForTag(ChargerState.State connectedState) {
        if (session != null || connectedState != ChargerState.State.InProgress) {
            chargingPollsWithoutSession = 0;
        } else {
            chargingPollsWithoutSession++;
        }
        return session == null
                && !webPassword.orElse("").isEmpty()
                && failedLookups < FAILED_LOOKUPS_BEFORE_NOTIFICATION
                && chargingPollsWithoutSession <= MAX_CHARGING_POLLS_WITHOUT_SESSION;
    }

    /**
     * Updates {@link #session} for the connected vehicle.
     *
     * @return true if another charging session began since the previous poll
     */
    private boolean updateSession(boolean energyDropped) {
        //an ended session belongs to the previous vehicle: its tag must not be used for this one
        PeblarWebClient.Session open = readLatestSession().filter(PeblarWebClient.Session::open).orElse(null);
        if (open == null) {
            if (energyDropped) {
                session = null;
            }
            return energyDropped;
        }
        //the first time the session is found it is the one that was already going on, unless the energy dropped
        boolean newSession = session == null ? energyDropped : session.number() != open.number();
        if (session == null || newSession) {
            LOGGER.info("Peblar session " + open.number() + " tag " + open.tag());
        }
        session = open;
        return newSession;
    }

    /** Never throws: charging control must keep working without the web API. */
    private Optional<PeblarWebClient.Session> readLatestSession() {
        String password = webPassword.orElse("");
        if (password.isEmpty()) {
            return Optional.empty();
        }
        try {
            if (webClient == null) {
                webClient = new PeblarWebClient(http, chargerIp, password, clock);
            }
            var latest = webClient.readLatestSession(session);
            failedLookups = 0;
            return latest;
        } catch (IOException | RuntimeException e) {
            failedLookups++;
            LOGGER.warning("Could not read Peblar session (" + failedLookups + "x): " + e);
            if (failedLookups == FAILED_LOOKUPS_BEFORE_NOTIFICATION) {
                notifyLookupFailure(e);
            }
            return Optional.empty();
        }
    }

    private void notifyLookupFailure(Exception cause) {
        try {
            notificationService.sendNotification(NotificationType.WARNING,
                    "Cannot read the RFID tag from the Peblar, using normal vehicle detection: " + cause.getMessage());
        } catch (RuntimeException e) {
            LOGGER.warning("Could not send notification: " + e);
        }
    }

    /**
     * Maps the IEC 61851 control pilot state reported by Peblar.
     * State E (no power) and F (fault) are treated as connected-but-not-charging and logged.
     */
    static ChargerState.State mapCpState(String cpState) {
        return switch (cpState) {
            case "State A" -> ChargerState.State.NotConnected;
            case "State B" -> ChargerState.State.Waiting;
            case "State C", "State D" -> ChargerState.State.InProgress;
            case "State E", "State F" -> {
                LOGGER.warning("Peblar charger reports error CpState " + cpState);
                yield ChargerState.State.Waiting;
            }
            default -> throw new IllegalStateException("Unknown Peblar CpState '" + cpState + "'");
        };
    }

    private JsonObject readMeter() {
        return readJson("/meter");
    }

    private void setChargeCurrentLimitMilliAmps(int milliAmps) {
        String body = new JsonObject().put("ChargeCurrentLimit", milliAmps).encode();
        send(request("/evinterface")
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(body))
                .build());
    }

    private JsonObject readJson(String path) {
        String body = send(request(path).GET().build());
        return new JsonObject(body);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://" + chargerIp + "/api/wlac/v1" + path))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json")
                .header("Authorization", apiToken.orElse(""));
    }

    private String send(HttpRequest request) {
        try {
            HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() / 100 != 2) {
                throw new IOException("HTTP " + resp.statusCode() + " from Peblar " + request.method() + " "
                        + request.uri().getPath() + ": " + resp.body());
            }
            return resp.body();
        } catch (IOException e) {
            throw new UncheckedIOException("Peblar request failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Peblar request interrupted", e);
        }
    }
}
