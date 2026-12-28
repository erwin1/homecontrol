package homecontrol.services.powercontrol;

import homecontrol.impl.tesla.TeslaException;
import homecontrol.metrics.ChargingDecisionLogger;
import homecontrol.metrics.DetailedMetricsService;
import homecontrol.services.config.ConfigService;
import homecontrol.services.config.EVChargingStrategy;
import homecontrol.services.config.Mode;
import homecontrol.services.config.TimeType;
import homecontrol.services.ev.Charger;

import homecontrol.services.ev.ChargerState;
import homecontrol.services.ev.EVState;
import homecontrol.services.ev.StateRefresh;
import homecontrol.services.notications.NotificationType;
import homecontrol.services.notications.NotificationService;
import homecontrol.services.powermeter.*;
import homecontrol.services.solar.Inverter;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.util.logging.Level;
import java.util.logging.Logger;

import static io.quarkus.scheduler.Scheduled.ConcurrentExecution.SKIP;

@ApplicationScoped
public class PowerControlService {
    public static final Logger LOGGER = Logger.getLogger(PowerControlService.class.getName());

    @Inject
    private ElectricalPowerMeter electricalPowerMeter;
    @Inject
    private HomeBatteryPowerMeter homeBatteryPowerMeter;
    @Inject
    private Inverter inverter;
    @Inject
    private Charger charger;
    @Inject
    private ConfigService configService;
    @Inject
    private NotificationService notificationService;
    @Inject
    private Clock clock;
    @Inject
    private PowerCalculator powerCalculator;
    @Inject
    private PowerPeakService powerPeakService;
    @Inject
    private EVControlService evControlService;
    @Inject
    DetailedMetricsService detailedMetricsService;
    @Inject
    OptimalExportChargingService optimalExportChargingService;
    @Inject
    BatteryControlService batteryControlService;
    @Inject
    ChargingDecisionLogger chargingDecisionLogger;

    /** Number of consecutive failed cycles before charging is limited to the fail-safe current. */
    static final int FAILED_CYCLES_BEFORE_FAILSAFE = 2;

    /** Name of the vehicle that was reported as fully charged, null if none. */
    private String reportedFullyCharged;
    private int failedCycles = 0;

    public boolean refreshChargerState() {
        ChargerState state = charger.getCurrentState(StateRefresh.REFRESH_ALWAYS);
        return evControlService.handleChargerState(state);
    }

    @Scheduled(every = "1m", concurrentExecution = SKIP)
    public void controlEVCharging() {
        try {
            runControlCycle();
            failedCycles = 0;
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "error in homecontrol: "+e.getMessage(), e);
            failedCycles++;
            //limit charging first, so a problem with notifications can never prevent it
            applyFailSafeIfNeeded();
            notifyError(e);
        }
    }

    private void runControlCycle() throws Exception {
        if (configService.getCurrentMode().equals(Mode.OFF)) {
            LOGGER.log(Level.INFO, "mode is OFF");
            batteryControlService.onChargeEvent(BatteryControlService.ChargeEvent.NO_CHARGING);
            return;
        }
        //STAP 0
        ChargerState chargerState = charger.getCurrentState(StateRefresh.REFRESH_ALWAYS);
        LOGGER.fine("chargerState = "+chargerState.getState()+" timestamp = "+chargerState.getTimestamp());
        boolean changedChargerState = evControlService.handleChargerState(chargerState);
        if (chargerState.getState().equals(ChargerState.State.NotConnected)) {
            reportedFullyCharged = null;
            LOGGER.log(Level.INFO, "Charger Not Connected");
            batteryControlService.onChargeEvent(BatteryControlService.ChargeEvent.NO_CHARGING);
            return;
        }

        if (evControlService.isWaitingForTag()) {
            //the charger stays at 0A since the last unplug, which does not prevent scanning the tag
            LOGGER.log(Level.INFO, "Waiting for the tag of the connected vehicle");
            reportedFullyCharged = null;
            batteryControlService.onChargeEvent(BatteryControlService.ChargeEvent.NO_CHARGING);
            return;
        }

        EVState evState = evControlService.getCurrentState(StateRefresh.CACHED);

        //STAP 1
        if (evState != null && evState.getBattery_level() >= evState.getCharge_limit_soc()) {
            LOGGER.log(Level.INFO, "Already at charging limit.");
            String vehicleName = evControlService.getConnectedVehicle().getName();
            //by name, as another vehicle can be plugged in without the charger being seen as not connected
            if (!vehicleName.equals(reportedFullyCharged)) {
                reportedFullyCharged = vehicleName;
                notificationService.sendNotification(NotificationType.IMPORTANT, vehicleName + " fully charged");
            }
            batteryControlService.onChargeEvent(BatteryControlService.ChargeEvent.NO_CHARGING);
            return;
        }

        //STAP 2
        int currentBatteryLevel = 0;//default to 0% in case of unknown vehicle - so the charging strategy will be based on (off/)peak time only
        if (evState != null) {
            currentBatteryLevel = evState.getBattery_level();
        }
        LOGGER.log(Level.INFO, "Current EV battery level: "+currentBatteryLevel+"%");
        EVChargingStrategy evChargingStrategy = configService.getEVChargingConfigs().getEVChargingStrategy(
                currentBatteryLevel,
                TimeType.getTimeType(clock));


        //STAP 3
        Uni<ActivePower> activePowerUni = electricalPowerMeter.getActivePower();
        Uni<BatteryPower> batteryPowerUni = homeBatteryPowerMeter.getActivePower();
        Uni<BatteryMeterReading> batteryMeterUni = homeBatteryPowerMeter.getCurrentReading();
        Uni<Integer> solarYieldUni = inverter.getCurrentYield();
        Uni<Integer> chargingUni = charger.getActivePowerW();

        var tuple = Uni.combine().all().unis(
                activePowerUni.ifNoItem().after(Duration.ofSeconds(30)).failWith(new RuntimeException("read activePower timeout")),
                solarYieldUni.ifNoItem().after(Duration.ofSeconds(30)).failWith(new RuntimeException("read solarYield timeout")),
                chargingUni.ifNoItem().after(Duration.ofSeconds(30)).failWith(new RuntimeException("read charger timeout")),
                batteryPowerUni.ifNoItem().after(Duration.ofSeconds(30)).failWith(new RuntimeException("read batteries timeout")),
                batteryMeterUni.ifNoItem().after(Duration.ofSeconds(30)).failWith(new RuntimeException("read battery measurement timeout"))
        ).asTuple().await().atMost(Duration.ofSeconds(31));


        LOGGER.info("EV STRATEGY "+evChargingStrategy +" "+tuple.getItem4().getPermissions());
        batteryControlService.set(tuple.getItem4());

        int chargeAmps = powerCalculator.calculateOptimalChargingA(evChargingStrategy,
                tuple.getItem1(),
                tuple.getItem4().getActivePower(),
                tuple.getItem5().getState_of_charge_pct(),
                powerPeakService.getCurrentMonth15minPeak(),
                tuple.getItem2(),
                tuple.getItem3(),
                charger.getCurrentChargingAmps(),
                configService.getMinimumChargingA(),
                optimalExportChargingService);
        ChargingDecision decision = powerCalculator.getLastDecision();
        if (decision != null) {
            chargingDecisionLogger.log(decision);
        }

        if (evChargingStrategy.getType().isMax()) {
            if (chargeAmps == 0) {
                //max charging configured, but has to stop. allow home battery discharging
                batteryControlService.enableTemporaryBoost();
            }
            batteryControlService.onChargeEvent(BatteryControlService.ChargeEvent.FROM_GRID);
        } else {
            batteryControlService.onChargeEvent(BatteryControlService.ChargeEvent.FROM_PV);
        }


        //STAP 4
        evControlService.changeCharging(chargeAmps, tuple.getItem1().getActiveVoltage().setScale(0, RoundingMode.HALF_UP).intValue());
    }

    private void applyFailSafeIfNeeded() {
        if (failedCycles < FAILED_CYCLES_BEFORE_FAILSAFE || configService.getCurrentMode().equals(Mode.OFF)) {
            return;
        }
        try {
            if (evControlService.applyFailSafe()) {
                int failSafeA = configService.getFailSafeChargingA();
                String action = failSafeA > 0 ? "charging limited to " + failSafeA + "A" : "charging stopped";
                LOGGER.log(Level.WARNING, "fail-safe: " + action);
                notificationService.sendNotification(NotificationType.WARNING, "Fail-safe: " + action + " after " + failedCycles + " failed control cycles");
            }
        } catch (Exception e) {
            //retried in the next failed cycle
            LOGGER.log(Level.SEVERE, "could not apply fail-safe: "+e.getMessage(), e);
        }
    }

    private void notifyError(Exception e) {
        TeslaException te = findCause(e);
        LOGGER.info("exception = "+e+" tesla exception = "+te);
        if (te != null) {
            LOGGER.info("tesla exception = "+te+" code = "+te.getCode());
            if (te.getCode() == 409) {
                return;
            }
        }
        String location = e.getStackTrace().length > 0 ? " " + e.getStackTrace()[0] : "";
        notificationService.sendNotification(NotificationType.ERROR, "Error in homecontrol: " + e.getMessage() + " " + e + location);
    }

    private TeslaException findCause(Throwable e) {
        if (e instanceof TeslaException) {
            return (TeslaException) e;
        }
        if (e.getCause() != null) {
            return findCause(e.getCause());
        }
        return null;
    }


}
