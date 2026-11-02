package homecontrol.services.powercontrol;

import homecontrol.services.config.BatteryMode;
import homecontrol.services.config.ConfigService;
import homecontrol.services.powermeter.BatteryPower;
import homecontrol.services.powermeter.HomeBatteryPowerMeter;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.logging.Level;
import java.util.logging.Logger;

import static io.quarkus.scheduler.Scheduled.ConcurrentExecution.SKIP;

@ApplicationScoped
public class BatteryControlService {
    public static final Logger LOGGER = Logger.getLogger(BatteryControlService.class.getName());

    @Inject
    private ConfigService configService;

    enum ChargeEvent {
        FROM_PV,
        FROM_GRID,
        NO_CHARGING
    }

    @Inject
    HomeBatteryPowerMeter homeBatteryPowerMeter;
    @Inject
    Clock clock;

    BatteryPower latestBatteryPower;

    private volatile LocalDateTime temporaryBoost;

    public void onChargeEvent(ChargeEvent event) {
        if (event.equals(ChargeEvent.FROM_GRID)) {
            if (configService.getBatteryMode().equals(BatteryMode.HOLD_ON_GRID_CHARGING) && !isTemporaryBoostActive()) {
                disableDischarging();
            } else {
                enableDischarging();
            }
        } else {
            enableDischarging();
        }
    }

    public void enableTemporaryBoost() {
        if (configService.getBatteryMode().equals(BatteryMode.HOLD_ON_GRID_CHARGING)) {
            LOGGER.log(Level.INFO, "Temporary battery boost enabled until the start of the next 15 min interval");
            temporaryBoost = LocalDateTime.now(clock);
            enableDischarging();
        }
    }

    public boolean isTemporaryBoostActive() {
        return temporaryBoost != null;
    }

    /**
     * Ends a temporary boost at the start of every fixed 15 min interval, so a boost never leaks
     * into the next billing window.
     */
    @Scheduled(cron = "0 0,15,30,45 * * * ?", concurrentExecution = SKIP)
    void endTemporaryBoost() {
        if (!isTemporaryBoostActive()) {
            return;
        }
        temporaryBoost = null;
        if (configService.getBatteryMode().equals(BatteryMode.HOLD_ON_GRID_CHARGING)) {
            LOGGER.log(Level.INFO, "Temporary battery boost ended");
            disableDischarging();
        }
    }

    public void set(BatteryPower batteryPower) {
        latestBatteryPower = batteryPower;
    }

    private void checkSet() {
        if (latestBatteryPower == null) {
            latestBatteryPower = homeBatteryPowerMeter.getActivePower().await().atMost(Duration.ofSeconds(10));
        }
    }

    private void disableDischarging() {
        checkSet();
        if (latestBatteryPower.getPermissions().contains("discharge_allowed")) {
            homeBatteryPowerMeter.changePermissions(false, true);
            //the cached reading no longer reflects the permissions, force a re-read on the next check
            latestBatteryPower = null;
        }
    }

    private void enableDischarging() {
        checkSet();
        if (!latestBatteryPower.getPermissions().contains("discharge_allowed")) {
            homeBatteryPowerMeter.changePermissions(true, true);
            //the cached reading no longer reflects the permissions, force a re-read on the next check
            latestBatteryPower = null;
        }
    }

}
