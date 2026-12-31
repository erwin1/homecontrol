package homecontrol.services.powercontrol;

import homecontrol.services.config.EVChargingStrategy;
import homecontrol.services.powermeter.ActivePower;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

@RequestScoped
public class PowerCalculator {
    public static final Logger LOGGER = Logger.getLogger(PowerCalculator.class.getName());

    @Inject
    PeakOptimizedChargingService peakOptimizedChargingService;

    private ChargingDecision lastDecision;

    /**
     * @return the inputs and outcome of the last calculation in this request, or null if none was made
     */
    public ChargingDecision getLastDecision() {
        return lastDecision;
    }

    public int calculateOptimalChargingA(EVChargingStrategy chargingStrategy, ActivePower activePower, int homeBatteryPowerW, int homeBatterySoCPct, int currentMonth15minPeak, int solarYieldW, int chargingW, int minimumChargingA, OptimalExportChargingService optimalExportChargingService) {
        return calculateOptimalChargingA(chargingStrategy, activePower, homeBatteryPowerW, homeBatterySoCPct, currentMonth15minPeak, solarYieldW, chargingW, 0, minimumChargingA, optimalExportChargingService);
    }

    /**
     * @param requestedChargingA the current last sent to the charger, or 0 if unknown. MAX_OPT and MAX_OPT2 continue from
     *                           this level instead of the current derived from the measured charging power: a car
     *                           typically draws slightly less than the requested current limit, so deriving the
     *                           level from the measurement would ratchet the current down every cycle.
     */
    public int calculateOptimalChargingA(EVChargingStrategy chargingStrategy, ActivePower activePower, int homeBatteryPowerW, int homeBatterySoCPct, int currentMonth15minPeak, int solarYieldW, int chargingW, int requestedChargingA, int minimumChargingA, OptimalExportChargingService optimalExportChargingService) {
        ZonedDateTime startOfPeriod = activePower.getTimestamp().minusMinutes(activePower.getTimestamp().getMinute() % 15).withSecond(0).withNano(0);
        long startOfPeriodEpoch = startOfPeriod.toEpochSecond();

        long nowEpoch = activePower.getTimestamp().toEpochSecond();
        double usageInPeriodWh = activePower.getActivePowerAverage() / 4.;

        int passedTimeInSec = (int) (nowEpoch - startOfPeriodEpoch);
        int remainingTimeInSec = (15 * 60) - passedTimeInSec;

        double maxUsageInPeriodnWh = currentMonth15minPeak / 4.;

        int currentPowerFromGridW = activePower.getActivePower() > 0 ? activePower.getActivePower() : 0;
        int currentPowerToGridW = activePower.getActivePower() < 0 ? -activePower.getActivePower() : 0;
        if (homeBatteryPowerW < 0) {
            currentPowerFromGridW += Math.abs(homeBatteryPowerW);
        } else {
            currentPowerToGridW += homeBatteryPowerW;
        }

        double estimateRemainingUsageInPeriodWh = (currentPowerFromGridW / 3600. * remainingTimeInSec);
        double estimateRemainingInjectionInPeriodWh = (currentPowerToGridW / 3600. * remainingTimeInSec);
        double remainingUsageInPeriodWh = maxUsageInPeriodnWh - usageInPeriodWh - estimateRemainingUsageInPeriodWh;

        int powerDifferenceW = (int) (((remainingUsageInPeriodWh * 900. + estimateRemainingInjectionInPeriodWh * 900.) / remainingTimeInSec) * 4);

        float voltage = activePower.getActiveVoltage().floatValue();
        int minimumChargingW = (int) (minimumChargingA * voltage);

        int exportWhenChargingIsExcluded = Math.max(0, chargingW - activePower.getActivePower() + Math.min(0, homeBatteryPowerW));

        int currentChargeAmps = Math.round(chargingW/voltage);//TODO this could be lower than the minimum when charging is just being started!!
        int heldChargeAmps = (requestedChargingA > 0 && chargingW > 0) ? requestedChargingA : currentChargeAmps;

        if (!(chargingStrategy.getType().equals(EVChargingStrategy.Type.EXP_OPT1) || chargingStrategy.getType().equals(EVChargingStrategy.Type.EXP_OPT2))) {
            optimalExportChargingService.reset();
        }
        if (!chargingStrategy.getType().equals(EVChargingStrategy.Type.MAX_OPT2)) {
            peakOptimizedChargingService.reset();
        }

        String reason;
        int chargeAtAmps;
        Integer expectedHouseLoadW = null;
        Integer projectedAverageW = null;
        switch (chargingStrategy.getType()) {
            case EXP -> {
                chargeAtAmps = Math.round(exportWhenChargingIsExcluded / voltage);
                reason = "charge from export";
            }
            case EXP_OPT1, EXP_OPT2 -> {
                chargeAtAmps = optimalExportChargingService.tick(activePower.getActivePower(), homeBatteryPowerW, homeBatterySoCPct, chargingW, powerDifferenceW, voltage, minimumChargingA, 32, solarYieldW, chargingStrategy.getMinPowerExportW(), chargingStrategy.getMinSolarYieldW(), chargingStrategy.getMaxHoldAtMinCharging());
                reason = optimalExportChargingService.getLastReason();
            }
            case MAX -> {
                chargeAtAmps = (int)((chargingW + powerDifferenceW)/voltage);
                reason = "follow peak budget";
            }
            case MAX_OPT -> {
                int newChargingAmps = (int)((chargingW + powerDifferenceW)/voltage);

                if (passedTimeInSec < 60 && chargingW > 0) {
                    chargeAtAmps = heldChargeAmps;
                    reason = "first minute: hold";
                } else if (passedTimeInSec < 120 && newChargingAmps > minimumChargingA) {
                    chargeAtAmps = newChargingAmps - 1;
                    reason = "choose level (budget - 1A)";
                } else if (solarYieldW == 0 && chargingW > 0) {
                    if (newChargingAmps > heldChargeAmps) {
                        chargeAtAmps = heldChargeAmps;
                        reason = "hold: no raise without solar";
                    } else if (newChargingAmps < heldChargeAmps) {
                        chargeAtAmps = newChargingAmps;
                        reason = "reduce for peak";
                    } else {
                        chargeAtAmps = newChargingAmps;
                        reason = "hold";
                    }
                } else {
                    chargeAtAmps = newChargingAmps;
                    reason = "follow peak budget";
                }
            }
            default -> { // MAX_OPT2
                PeakOptimizedChargingService.Result result = peakOptimizedChargingService.tick(new PeakOptimizedChargingService.Input(
                        nowEpoch, passedTimeInSec, currentPowerFromGridW - currentPowerToGridW, activePower.getActivePowerAverage(),
                        chargingW, solarYieldW, currentMonth15minPeak, voltage, requestedChargingA,
                        chargingStrategy.getMinSolarYieldW(), minimumChargingA));
                chargeAtAmps = result.amps();
                reason = result.reason();
                expectedHouseLoadW = result.expectedHouseLoadW();
                projectedAverageW = result.projectedAverageW();
            }
        }
        int calculatedAmps = chargeAtAmps;
        chargeAtAmps = Math.max(chargeAtAmps, 0);
        if (chargeAtAmps < minimumChargingA) {
            chargeAtAmps = 0;
            if (calculatedAmps > 0 || chargingStrategy.getType().equals(EVChargingStrategy.Type.MAX_OPT2)) {
                reason += "; below minimum: stop";
            }
        }
        if (chargeAtAmps > 32) {
            chargeAtAmps = 32;
            reason += "; capped at 32A";
        }

        lastDecision = new ChargingDecision(
                activePower.getTimestamp().withZoneSameInstant(ZoneId.of("Europe/Brussels")).truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                chargingStrategy.getType().name(),
                activePower.getActivePower(),
                activePower.getActivePowerAverage(),
                chargingW,
                solarYieldW,
                homeBatteryPowerW,
                homeBatterySoCPct,
                currentMonth15minPeak,
                powerDifferenceW,
                Math.round(voltage),
                requestedChargingA,
                currentChargeAmps,
                chargeAtAmps,
                reason,
                expectedHouseLoadW,
                projectedAverageW);

        LOGGER.log(Level.INFO, "\n-=-=-= Current values =-=-=-=-\n" +
                        "\tActive power from grid: {0}W\n" +
                        "\tActive power to grid: {1}W\n" +
                        "\tActive power average: {2}W\n" +
                        "\tActive solar yield: {3}W\n" +
                        "\tActive EV charging: {4}W\n" +
                        "\tActive home battery power: {16}W\n" +
                        "\tHome battery SoC: {17}%\n" +
                        "\tExport without charging: {5}W\n" +
                        "\tCurrent monthly peak: {6}W\n"+
                        "\tElapsed time in period: {7}s\n"+
                        "\tRemaining time in period: {8}s\n"+
                        " -=-=-=-=-=-=-=-=-=-=-=-=-=- \n" +
                        "\tEstimated remaining usage in period: {9}Wh\n"+
                        "\tEstimated remaining injection in period: {10}Wh\n"+
                        "\tTotal remaining allowed usage in period: {11}Wh\n"+
                        "\tPower difference: {12}W\n" +
                        "\tCharging strategy: {13}\n" +
                        "\tNew charging amps: {14}A ({15}W)\n" +
                        "\tReason: {18}\n" +
                        " -=-=-=-=-=-=-=-=-=-=-=-=-=- \n",
                new Object[]{currentPowerFromGridW,
                        currentPowerToGridW,
                        activePower.getActivePowerAverage(),
                        solarYieldW,
                        chargingW,
                        chargingW - activePower.getActivePower(),
                        currentMonth15minPeak,
                        passedTimeInSec,
                        remainingTimeInSec,
                        estimateRemainingUsageInPeriodWh,
                        estimateRemainingInjectionInPeriodWh,
                        remainingUsageInPeriodWh,
                        powerDifferenceW,
                        chargingStrategy,
                        chargeAtAmps,
                        chargeAtAmps*voltage,
                        homeBatteryPowerW,
                        homeBatterySoCPct,
                        reason
                });


        return chargeAtAmps;
    }


}
