package homecontrol.services.powercontrol;

import homecontrol.services.powercontrol.PeakOptimizedChargingService.Input;
import homecontrol.services.powercontrol.PeakOptimizedChargingService.Result;
import org.junit.jupiter.api.Test;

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
                targetW, VOLTAGE, requestedA, 500));
        requestedA = last.amps();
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
        Result r = service.tick(new Input(QUARTER_START + 850, 850, 5080, 6770, 4680, 0, targetW, VOLTAGE, 20, 500));
        assertEquals(20, r.amps());
        assertEquals("hold 20A: raise after the start of the next quarter", r.reason());
        r = service.tick(new Input(QUARTER_START + 910, 10, 5080, 56, 4680, 0, targetW, VOLTAGE, 20, 500));
        assertEquals("new quarter: 27A (expected house load 400W)", r.reason());
    }

    @Test
    void notStoppedInTheLastSecondsOfAQuarter() {
        Result r = service.tick(new Input(QUARTER_START + 897, 897, 6400, 7110, 6000, 0, targetW, VOLTAGE, 27, 500));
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
