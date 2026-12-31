package homecontrol.services.powercontrol;

import homecontrol.services.powercontrol.PeakOptimizedChargingService.Input;
import homecontrol.services.powercontrol.PeakOptimizedChargingService.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/** Runs the service cycle by cycle against a simple model of the house, the car and the quarter-hour average. */
public class PeakOptimizedChargingServiceTest {

    private static final int VOLTAGE = 234;
    private static final long QUARTER_START = 1_800_000_000L / 900 * 900;

    private final PeakOptimizedChargingService service = new PeakOptimizedChargingService();

    private int targetW = 7124;
    private int requestedA = 27;
    /** What the car draws less than requested. */
    private double shortfallA = 0;
    /** Maximum the charger allows because of its own limit. */
    private double chargerLimitA = 32;
    private int minute = 0;
    private double usedWs = 0;
    private Result last;

    /** One control cycle at second 57 of the next minute. */
    private String cycle(int houseLoadW, int solarW) {
        int second = minute * 60 + 57;
        if (minute % 15 == 0) {
            usedWs = 0;
        }
        int chargingW = (int) (Math.max(0, Math.min(chargerLimitA, requestedA - shortfallA)) * VOLTAGE);
        int gridW = houseLoadW + chargingW;
        usedWs += gridW * 60.;
        last = service.tick(new Input(QUARTER_START + second, second % 900, gridW, (int) (usedWs / 900), chargingW, solarW,
                targetW, VOLTAGE, requestedA, 500, 6));
        //below the minimum means stop, see PowerCalculator
        requestedA = last.amps() < 6 ? 0 : last.amps();
        minute++;
        return last.reason();
    }

    private void cycles(int count, int houseLoadW, int solarW) {
        for (int i = 0; i < count; i++) {
            cycle(houseLoadW, solarW);
        }
    }

    @Test
    void constantHouseLoad_neverChangesAfterTheFirstChoice() {
        cycle(400, 0);
        int chosen = requestedA;
        assertEquals(27, chosen); // (7124 - 250 - 400) / 234
        for (int i = 0; i < 60; i++) {
            cycle(400, 0);
            assertEquals(chosen, requestedA, last.reason());
        }
    }

    @Test
    void nextQuarterIsChosenInTheLastCycleFromRecentHouseLoad() {
        cycles(14, 400, 0);
        requestedA = 20;
        assertEquals("new quarter: 27A (expected house load 400W)", cycle(400, 0));
        assertEquals("hold 27A", cycle(400, 0));
    }

    @Test
    void newQuarterKeepsTheLevelForASmallDifference() {
        requestedA = 26;
        assertEquals("new quarter: keep 26A (expected house load 400W)", cycle(400, 0));
    }

    @Test
    void lowersAsSoonAsTheQuarterIsHeadingOverTheTarget() {
        cycles(5, 400, 0);
        cycle(3000, 0);
        assertTrue(last.reason().startsWith("reduce to "), last.reason());
        assertTrue(requestedA < 27);
        cycles(9, 3000, 0);
        assertTrue(usedWs / 900 <= targetW, "average " + usedWs / 900);
    }

    /** An oven of 2.5kW that is on in one of every three minutes: on average there is room for the minimum current. */
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void loadThatSwitchesOnAndOffDoesNotStopCharging(int firstOn) {
        targetW = 4000;
        requestedA = 8;
        cycles(3, 1200, 0);
        for (int i = 0; i < 57; i++) {
            cycle(i % 3 == firstOn ? 3700 : 1200, 0);
            assertTrue(requestedA >= 6, "minute " + minute + ": " + last.reason());
            assertTrue(usedWs / 900 <= targetW, "minute " + minute + ": " + usedWs / 900 + "W");
        }
    }

    /** The house almost needs the whole budget itself, so at some point there is no room for the minimum current either. */
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14})
    void loadThatStaysOnStopsChargingInTime(int startMinute) {
        targetW = 4000;
        requestedA = 8;
        int start = 15 + startMinute;
        boolean stopped = false;
        for (int i = 0; i < 75; i++) {
            cycle(i >= start ? 3500 : 1500, 0);
            stopped |= requestedA == 0;
            assertTrue(usedWs / 900 <= targetW, "minute " + minute + ": " + usedWs / 900 + "W");
        }
        assertTrue(stopped);
        assertEquals(0, requestedA, last.reason());
    }

    @Test
    void holdingTheMinimumIsShownInTheReason() {
        // 3 minutes into the quarter, the oven just switched on
        service.tick(new Input(QUARTER_START + 60, 60, 2900, 190, 1400, 0, 4000, VOLTAGE, 6, 500, 6));
        service.tick(new Input(QUARTER_START + 120, 120, 2900, 390, 1400, 0, 4000, VOLTAGE, 6, 500, 6));
        Result r = service.tick(new Input(QUARTER_START + 180, 180, 5400, 600, 1400, 0, 4000, VOLTAGE, 6, 500, 6));
        assertEquals("hold minimum 6A: can still stop later (quarter heading for 4920W)", r.reason());
        assertEquals(6, r.amps());
    }

    @Test
    void minimumIsNotHeldWithoutRoomForAnotherCycle() {
        service.tick(new Input(QUARTER_START + 540, 540, 5400, 2340, 1400, 0, 4000, VOLTAGE, 6, 500, 6));
        Result r = service.tick(new Input(QUARTER_START + 600, 600, 5400, 2700, 1400, 0, 4000, VOLTAGE, 6, 500, 6));
        assertEquals(0, r.amps(), r.reason());
    }

    @Test
    void holdingTheMinimumDoesNotStartCharging() {
        Result r = service.tick(new Input(QUARTER_START + 180, 180, 3500, 600, 0, 0, 4000, VOLTAGE, 0, 500, 6));
        assertEquals("start at 1A (expected house load 3500W)", r.reason());
    }

    @Test
    void withoutSolar_raisesOnlyAfterThreeCycles() {
        cycles(5, 2400, 0);
        assertEquals(18, requestedA); // the first minute at 27A already used part of the budget
        cycle(400, 0);
        cycle(400, 0);
        assertEquals(18, requestedA);
        cycle(400, 0);
        assertEquals(27, requestedA, last.reason());
    }

    @Test
    void waitingIsShownInTheReason() {
        cycles(5, 400, 0);
        requestedA = 20;
        assertEquals("hold 20A: 27A possible, waiting (1/3)", cycle(400, 0));
        assertEquals("hold 20A: 27A possible, waiting (2/3)", cycle(400, 0));
        assertEquals("raise to 27A: possible for 3 cycles", cycle(400, 0));
    }

    @Test
    void littleSolarIsTreatedLikeNoSolar() {
        cycles(5, 400, 300);
        requestedA = 20;
        assertEquals("hold 20A: 27A possible, waiting (1/3)", cycle(400, 300));
    }

    @Test
    void enoughSolar_raisesImmediately() {
        cycles(5, 400, 500);
        requestedA = 20;
        String reason = cycle(400, 500);
        assertTrue(reason.endsWith("A: solar 500W"), reason);
        assertTrue(requestedA >= 27);
    }

    @Test
    void noRaiseInTheLastMinutes() {
        cycles(13, 400, 1000);
        requestedA = 20;
        assertEquals("hold 20A", cycle(400, 1000));
    }

    @Test
    void normalShortfallIsCompensated() {
        shortfallA = 1.8;
        cycles(15, 400, 0);
        assertEquals(29, requestedA); // 27.7 + 1.8
        cycles(30, 400, 0);
        assertEquals(29, requestedA);
        assertTrue(usedWs / 900 <= targetW);
    }

    @Test
    void largeGapBecauseOfAChargerLimitIsNotCompensated() {
        cycles(5, 400, 0);
        chargerLimitA = 18;
        String reason = cycle(2400, 0);
        assertEquals("hold 27A; car draws only 18A (limited by charger or car)", reason);
        cycles(9, 2400, 0);
        assertEquals(19, requestedA, last.reason()); // (7124 - 250 - 2400) / 234, without the 9A gap
    }

    @Test
    void raiseThatWouldExceedTheCurrentQuarterWaitsForTheNext() {
        // 50s left in a quarter that is already close to the target
        Result r = service.tick(new Input(QUARTER_START + 850, 850, 5080, 6770, 4680, 0, targetW, VOLTAGE, 20, 500, 6));
        assertEquals(20, r.amps());
        assertEquals("hold 20A: raise after the start of the next quarter", r.reason());
        r = service.tick(new Input(QUARTER_START + 910, 10, 5080, 56, 4680, 0, targetW, VOLTAGE, 20, 500, 6));
        assertEquals("new quarter: 27A (expected house load 400W)", r.reason());
    }

    @Test
    void notStoppedInTheLastSecondsOfAQuarter() {
        Result r = service.tick(new Input(QUARTER_START + 897, 897, 6400, 7110, 6000, 0, targetW, VOLTAGE, 27, 500, 6));
        assertEquals(27, r.amps());
    }

    @Test
    void startsWhenNotCharging() {
        requestedA = 0;
        cycles(3, 400, 0);
        assertEquals(27, requestedA);
    }

    @Test
    void noRoomToCharge() {
        targetW = 1000;
        requestedA = 0;
        assertEquals("start at 0A (expected house load 2000W)", cycle(2000, 0));
    }
}
