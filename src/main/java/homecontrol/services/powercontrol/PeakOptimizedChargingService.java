package homecontrol.services.powercontrol;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Charging level for MAX_OPT2: charge as fast as the quarter-hour peak allows, with as few changes as possible.
 * <ul>
 *   <li>At the end of each quarter hour a level is chosen that should hold during the whole next one,
 *       using the recent house load (everything except the EV) as prediction.</li>
 *   <li>During the quarter the level is lowered as soon as the projected average gets too close to the target.</li>
 *   <li>Charging is not stopped as long as it can continue at the minimum current for one more cycle and still be stopped
 *       in time. So a load that switches on and off, like an oven, does not stop and start the car all the time.</li>
 *   <li>It is raised only when clearly more has been possible for some minutes, or right away with enough solar.</li>
 * </ul>
 * Expects one call per control cycle (1 minute).
 */
@ApplicationScoped
public class PeakOptimizedChargingService {

    static final int PERIOD_SEC = 15 * 60;
    /** Room kept below the target peak, as the house load can only be predicted roughly. */
    static final int MARGIN_W = 250;
    /** With enough solar the level follows the budget every cycle, so less room is needed. */
    static final int SOLAR_MARGIN_W = 150;
    /** The level is lowered when the projected average gets closer than this to the target peak. */
    static final int REDUCE_MARGIN_W = 50;
    /** A new quarter does not change the level for a smaller difference than this. */
    static final int MIN_CHANGE_A = 2;
    static final int MIN_RAISE_A = 3;
    static final int RAISE_WAIT_CYCLES = 3;
    static final int MIN_SOLAR_RAISE_A = 2;
    /** Raising later than this in a quarter gains nothing: the next level is about to be chosen. */
    static final int NO_RAISE_LAST_SEC = 180;
    static final int LAST_CYCLE_SEC = 60;
    /** Reducing for the last seconds has no effect on the average anymore. */
    static final int NO_REDUCE_LAST_SEC = 20;
    static final int RECENT_SEC = 3 * 60;
    /** Time until the next decision, in which the house may keep using the most it did recently. */
    static final int CYCLE_SEC = 60;

    /** A car draws a bit less than requested; more than this is not compensated. */
    static final double MAX_SHORTFALL_A = 2;
    /** A larger gap means the charger (own power limit) or the car is limiting: not a normal shortfall. */
    static final double LIMITED_GAP_A = 3.5;

    /**
     * @param gridW          grid power, home battery power excluded (positive = import)
     * @param periodAverageW energy used so far in this quarter hour, as average over the full quarter
     * @param passedSec      seconds since the start of the quarter hour
     * @param requestedA     current last sent to the charger, 0 = unknown or stopped
     * @param minSolarYieldW solar yield from which extra room is used right away (0 = any solar)
     * @param minimumA       lowest charging current, below this charging has to stop
     */
    public record Input(long epochSec, int passedSec, int gridW, int periodAverageW, int chargingW, int solarW,
                        int targetPeakW, double voltage, int requestedA, int minSolarYieldW, int minimumA) {
    }

    /**
     * @param expectedHouseLoadW predicted house load the level is based on
     * @param projectedAverageW  quarter-hour average to expect if the current power stays the same
     */
    public record Result(int amps, String reason, int expectedHouseLoadW, int projectedAverageW) {
    }

    private record Sample(long epochSec, int houseLoadW) {
    }

    private final Deque<Sample> samples = new ArrayDeque<>();
    /** Quarter hour (epoch / 15 min) for which a level was already chosen. */
    private long plannedQuarter = -1;
    private int raiseCycles = 0;
    private int previousRequestedA = 0;
    private double shortfallA = 0;

    /** Forget everything, for when another strategy is active. */
    public synchronized void reset() {
        samples.clear();
        plannedQuarter = -1;
        raiseCycles = 0;
        previousRequestedA = 0;
        shortfallA = 0;
    }

    public synchronized Result tick(Input in) {
        int houseLoadW = in.gridW - in.chargingW;
        addSample(in.epochSec, houseLoadW);
        double measuredA = in.chargingW / in.voltage;
        boolean limited = updateShortfall(in.requestedA, measuredA);

        int remainingSec = PERIOD_SEC - in.passedSec;
        long quarter = Math.floorDiv(in.epochSec, (long) PERIOD_SEC);
        boolean enoughSolar = in.solarW > 0 && in.solarW >= in.minSolarYieldW;
        int marginW = enoughSolar ? SOLAR_MARGIN_W : MARGIN_W;

        double recentW = averageSince(in.epochSec - RECENT_SEC);
        double expectedW = Math.max(recentW, averageSince(in.epochSec - PERIOD_SEC));
        int projectedW = projectedAverage(in, remainingSec, in.gridW);
        //level that fits in what is left of this quarter
        int budgetA = toAmps(((double) (in.targetPeakW - marginW - in.periodAverageW) * PERIOD_SEC) / remainingSec - houseLoadW, in.voltage);

        int currentA = in.requestedA > 0 ? in.requestedA : (int) Math.round(measuredA);
        int plannedA = toAmps(in.targetPeakW - marginW - expectedW, in.voltage);
        String expected = " (expected house load " + Math.round(expectedW) + "W)";

        int newA;
        String reason;
        if (currentA == 0) {
            newA = Math.min(plannedA, budgetA);
            reason = "start at " + newA + "A" + expected;
            plannedQuarter = quarter;
        } else if (remainingSec > LAST_CYCLE_SEC && in.passedSec < 120 && plannedQuarter != quarter) {
            //the last cycle of the previous quarter was missed or could not raise the level yet
            newA = changeOrKeep(currentA, Math.min(plannedA, budgetA));
            reason = planReason(currentA, newA, expected);
            plannedQuarter = quarter;
        } else if (projectedW > in.targetPeakW - REDUCE_MARGIN_W && budgetA < currentA && remainingSec >= NO_REDUCE_LAST_SEC) {
            newA = budgetA;
            reason = "reduce to " + newA + "A: quarter heading for " + projectedW + "W";
        } else if (remainingSec <= LAST_CYCLE_SEC) {
            newA = changeOrKeep(currentA, plannedA);
            int gridAtNewLevelW = houseLoadW + Math.max(in.chargingW, (int) ((newA - shortfallA) * in.voltage));
            if (newA > currentA && projectedAverage(in, remainingSec, gridAtNewLevelW) > in.targetPeakW - REDUCE_MARGIN_W) {
                newA = currentA;
                reason = "hold " + currentA + "A: raise after the start of the next quarter";
            } else {
                reason = planReason(currentA, newA, expected);
                plannedQuarter = quarter + 1;
            }
        } else {
            int sustainableA = Math.min(budgetA, toAmps(in.targetPeakW - marginW - recentW, in.voltage));
            boolean canStillRaise = remainingSec >= NO_RAISE_LAST_SEC;
            newA = currentA;
            if (canStillRaise && enoughSolar && budgetA - currentA >= MIN_SOLAR_RAISE_A) {
                newA = budgetA;
                reason = "raise to " + newA + "A: solar " + in.solarW + "W";
            } else if (canStillRaise && sustainableA - currentA >= MIN_RAISE_A) {
                raiseCycles++;
                if (raiseCycles >= RAISE_WAIT_CYCLES) {
                    newA = sustainableA;
                    reason = "raise to " + newA + "A: possible for " + raiseCycles + " cycles";
                } else {
                    reason = "hold " + currentA + "A: " + sustainableA + "A possible, waiting (" + raiseCycles + "/" + RAISE_WAIT_CYCLES + ")";
                }
            } else {
                raiseCycles = 0;
                reason = "hold " + currentA + "A";
            }
        }
        if (newA < in.minimumA && in.requestedA > 0 && remainingSec > LAST_CYCLE_SEC
                && canStopLater(in, remainingSec, houseLoadW, recentW, marginW)) {
            newA = in.minimumA;
            reason = "hold minimum " + newA + "A: can still stop later (quarter heading for " + projectedW + "W)";
        }
        if (newA != currentA || remainingSec <= LAST_CYCLE_SEC) {
            raiseCycles = 0;
        }
        if (limited) {
            reason += "; car draws only " + Math.round(measuredA) + "A (limited by charger or car)";
        }
        previousRequestedA = in.requestedA;
        return new Result(newA, reason, (int) Math.round(expectedW), projectedW);
    }

    /** @return true if the quarter stays below the target when charging continues at the minimum and stops in the next cycle */
    private static boolean canStopLater(Input in, int remainingSec, int houseLoadW, double recentW, int marginW) {
        double nextCycleW = Math.max(houseLoadW, recentW) + in.minimumA * in.voltage;
        double usedWs = nextCycleW * CYCLE_SEC + recentW * (remainingSec - CYCLE_SEC);
        return in.periodAverageW + usedWs / PERIOD_SEC <= in.targetPeakW - marginW;
    }

    private static int changeOrKeep(int currentA, int plannedA) {
        return Math.abs(plannedA - currentA) >= MIN_CHANGE_A ? plannedA : currentA;
    }

    private static String planReason(int currentA, int newA, String expected) {
        return "new quarter: " + (newA == currentA ? "keep " : "") + newA + "A" + expected;
    }

    private static int projectedAverage(Input in, int remainingSec, int gridW) {
        return (int) Math.round(in.periodAverageW + (double) gridW * remainingSec / PERIOD_SEC);
    }

    /** @return the current to request so the car draws at most the given power, 0..32A */
    private int toAmps(double watts, double voltage) {
        return Math.max(0, Math.min(32, (int) (watts / voltage + shortfallA)));
    }

    /**
     * Learns how much less than requested the car draws.
     *
     * @return true if the gap is so large that something else is limiting the current
     */
    private boolean updateShortfall(int requestedA, double measuredA) {
        if (requestedA <= 0) {
            shortfallA = 0;
            return false;
        }
        if (requestedA != previousRequestedA) {
            //just changed: the car may still be adapting
            return false;
        }
        double gap = requestedA - measuredA;
        if (gap > LIMITED_GAP_A) {
            return true;
        }
        shortfallA = Math.max(0, Math.min(MAX_SHORTFALL_A, gap));
        return false;
    }

    private void addSample(long epochSec, int houseLoadW) {
        //also drops samples from the future, in case the clock was set back
        samples.removeIf(s -> s.epochSec <= epochSec - PERIOD_SEC || s.epochSec >= epochSec);
        samples.addLast(new Sample(epochSec, houseLoadW));
    }

    private double averageSince(long epochSec) {
        return samples.stream().filter(s -> s.epochSec > epochSec).mapToInt(Sample::houseLoadW).average().orElse(0);
    }
}
