package homecontrol.services.powercontrol;

import homecontrol.metrics.MetricsLogger;
import homecontrol.services.config.ConfigService;
import homecontrol.services.ev.*;
import homecontrol.services.notications.NotificationType;
import homecontrol.services.notications.NotificationService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

@ApplicationScoped
public class EVControlService {
    public static final Logger LOGGER = Logger.getLogger(EVControlService.class.getName());

    @Inject
    @Any
    Instance<ElectricVehicle> allVehicles;
    @Inject
    private NotificationService notificationService;

    @Inject
    private MetricsLogger metricsLogger;
    @Inject
    private ConfigService configService;

    @Inject
    private Charger charger;

    private ChargerState storedChargerState;
    private ElectricVehicle connectedVehicle;
    //identified by its tag, but it could not be contacted: control charging as for an unknown vehicle
    private boolean vehicleUnreachable;

    private static final int DEFAULT_VOLTAGE = 230;

    private Integer currentPowerA;
    //the charger may or may not have applied the last change, so currentPowerA cannot be trusted
    private boolean lastChangeFailed;

    public ElectricVehicle getConnectedVehicle() {
        return connectedVehicle;
    }

    public EVState getCurrentState(StateRefresh refresh) throws EVException {
        if (connectedVehicle == null || vehicleUnreachable) {
            return null;
        }
        return connectedVehicle.getCurrentState(refresh);
    }

    private void detectConnectedVehicle(String tag) {
        Optional<ElectricVehicle> tagged = findVehicleByTag(tag);
        if (tagged.isPresent()) {
            connectTaggedVehicle(tagged.get());
            return;
        }
        ElectricVehicle selected = null;
        for(ElectricVehicle ev : allVehicles) {
            if (ev.isConfigured()) {
                try {
                    EVState evState = ev.getCurrentState(StateRefresh.REFRESH_ALWAYS);
                    if (!evState.getCharging_state().equalsIgnoreCase("Disconnected")) {
                        if (selected != null) {
                            notificationService.sendNotification(NotificationType.ERROR, "Detect Vehicle Conflict: More than 1 vehicle connected. Selected "+selected.getName());
                        } else {
                            selected = ev;
                        }
                    }
                } catch (EVException e) {
                    notificationService.sendNotification(NotificationType.ERROR, "Detect Vehicle: error contacting "+ev.getName()+" "+e);
                }
            }
        }

        connectVehicle(selected != null ? selected : new OtherElectricVehicle(), false);
    }

    private Optional<ElectricVehicle> findVehicleByTag(String tag) {
        if (tag == null) {
            return Optional.empty();
        }
        for (ElectricVehicle ev : allVehicles) {
            if (ev.isConfigured() && ev.getTags().stream().anyMatch(t -> t.trim().equalsIgnoreCase(tag))) {
                return Optional.of(ev);
            }
        }
        LOGGER.warning("no vehicle configured for tag "+tag);
        return Optional.empty();
    }

    private void connectTaggedVehicle(ElectricVehicle vehicle) {
        boolean unreachable = false;
        try {
            //the cached state can be from before the last drive
            unreachable = vehicle.getCurrentState(StateRefresh.REFRESH_ALWAYS) == null;
        } catch (EVException e) {
            unreachable = true;
            notificationService.sendNotification(NotificationType.ERROR, "Detect Vehicle: error contacting "+vehicle.getName()+" "+e);
        }
        connectVehicle(vehicle, unreachable);
    }

    /** The tag can become known after the vehicle was already detected in another way. */
    private void applyLateTag(ChargerState newChargerState) {
        String tag = newChargerState.getVehicleTag();
        if (connectedVehicle == null || tag == null || tag.equals(storedChargerState.getVehicleTag())) {
            return;
        }
        findVehicleByTag(tag)
                .filter(ev -> !ev.getName().equals(connectedVehicle.getName()))
                .ifPresent(this::connectTaggedVehicle);
    }

    /** Only true when the charger reports session numbers: a changed timestamp alone is no proof. */
    private static boolean isOtherSession(ChargerState previous, ChargerState current) {
        return previous.getSessionNumber() != null && current.getSessionNumber() != null
                && !previous.getSessionNumber().equals(current.getSessionNumber());
    }

    private void connectVehicle(ElectricVehicle vehicle, boolean unreachable) {
        LOGGER.info("detected vehicle: "+vehicle.getName());
        connectedVehicle = vehicle;
        vehicleUnreachable = unreachable;
        metricsLogger.logEVCharging("VEHICLE_DETECTED_"+connectedVehicle.getName().toUpperCase(), 0);
        metricsLogger.logChargerDataPoint(connectedVehicle.getName());
        notificationService.sendNotification(NotificationType.IMPORTANT, "Vehicle connected : "+connectedVehicle.getName());

    }

    public boolean handleChargerState(ChargerState newChargerState) {
        if (storedChargerState != null && !storedChargerState.getTimestamp().equals(newChargerState.getTimestamp()) && !newChargerState.getState().equals(ChargerState.State.NotConnected)) {
            LOGGER.info("Charger state timestamp differs from previous. "+newChargerState.getTimestamp()+" previous timestamp = "+storedChargerState.getTimestamp()+". Detect if connected vehicle changed.");
            //special case: connected vehicle may have changed since the last check
            if (isOtherSession(storedChargerState, newChargerState)) {
                LOGGER.info("new charging session: do not continue with the current of the previous one");
                stopCharging();
            }
            detectConnectedVehicle(newChargerState.getVehicleTag());
            this.storedChargerState = newChargerState;
            return true;
        }

        if (this.storedChargerState != null && !this.storedChargerState.getState().equals(newChargerState.getState())) {
            LOGGER.info("charger state changed to "+ newChargerState.getState());
            if (newChargerState.getState().equals(ChargerState.State.NotConnected)) {
                //not connected anymore
                LOGGER.info("disable charging so it does not start automatically on next plug-in");
                stopCharging();
                connectedVehicle = null;
                notificationService.sendNotification(NotificationType.IMPORTANT, "Vehicle disconnected");
            } else if (storedChargerState.getState().equals(ChargerState.State.NotConnected)) {
                //previously not connected, so have to detect vehicle
                detectConnectedVehicle(newChargerState.getVehicleTag());
            } else {
                applyLateTag(newChargerState);
            }
            this.storedChargerState = newChargerState;
            return true;
        } else if (storedChargerState == null) {
            if (!newChargerState.getState().equals(ChargerState.State.NotConnected)) {
                detectConnectedVehicle(newChargerState.getVehicleTag());
            }
        } else {
            applyLateTag(newChargerState);
        }
        this.storedChargerState = newChargerState;
        return false;
    }

    public void changeCharging(int powerA, int voltage) {
        boolean haveToCharge = powerA >= configService.getMinimumChargingA();
        LOGGER.log(Level.INFO,"haveToCharge=" + haveToCharge+ " currentPowerA="+currentPowerA+" powerA="+powerA+" chargerState="+ storedChargerState);
        if (haveToCharge) {
            if (currentPowerA == null || lastChangeFailed || powerA != currentPowerA.intValue()) {
                sendChargingAmps(powerA, voltage);
            }
        } else {
            if (mayBeCharging()) {
                stopCharging();
            }
        }
    }

    /**
     * Limits charging to the configured fail-safe current, for when the control loop has no reliable input.
     * Only ever lowers the current: it never starts charging or raises a lower current.
     *
     * @return true if the charger was changed
     */
    public boolean applyFailSafe() {
        int failSafeA = configService.getFailSafeChargingA();
        if (!mayBeCharging()) {
            return false;
        }
        if (failSafeA <= 0) {
            stopCharging();
            return true;
        }
        if (currentPowerA != null && !lastChangeFailed && currentPowerA <= failSafeA) {
            return false;
        }
        sendChargingAmps(failSafeA, DEFAULT_VOLTAGE);
        return true;
    }

    /**
     * Puts the charger back to its default maximum current, for when homecontrol no longer controls it.
     */
    public void releaseCharger() {
        sendChargingAmps(32, DEFAULT_VOLTAGE);
    }

    private boolean mayBeCharging() {
        return currentPowerA != null || lastChangeFailed
                || (storedChargerState != null && storedChargerState.getState().equals(ChargerState.State.InProgress));
    }

    private void sendChargingAmps(int powerA, int voltage) {
        metricsLogger.logEVCharging("CHANGEAMPS", powerA);
        lastChangeFailed = true;
        charger.changeChargingAmps(powerA, voltage);
        lastChangeFailed = false;
        currentPowerA = powerA;
    }

    private void stopCharging() {
        charger.stopCharging();
        currentPowerA = null;
        lastChangeFailed = false;
        metricsLogger.logEVCharging("STOP", 0);
    }

}
