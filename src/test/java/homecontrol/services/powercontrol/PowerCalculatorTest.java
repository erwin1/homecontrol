package homecontrol.services.powercontrol;

import homecontrol.services.config.EVChargingStrategy;
import homecontrol.services.ev.EVException;
import homecontrol.services.powermeter.ActivePower;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class PowerCalculatorTest {

    private final OptimalExportChargingService optimalExportChargingService = new OptimalExportChargingService();
    
    private final PowerCalculator powerCalculator = new PowerCalculator();
    EVChargingStrategy exp = new EVChargingStrategy(EVChargingStrategy.Type.EXP);
    EVChargingStrategy max = new EVChargingStrategy(EVChargingStrategy.Type.MAX);
    EVChargingStrategy maxOpt = new EVChargingStrategy(EVChargingStrategy.Type.MAX_OPT);
    EVChargingStrategy maxOpt2 = new EVChargingStrategy(EVChargingStrategy.Type.MAX_OPT2, 500, 0, 0);
    EVChargingStrategy expOpt1 = new EVChargingStrategy(EVChargingStrategy.Type.EXP_OPT1, 100, 500, 2);
    EVChargingStrategy expOpt2 = new EVChargingStrategy(EVChargingStrategy.Type.EXP_OPT2, 100, 1000, 2);

    int defaultMonthlyPeak = 2500;
    int minimumChargingA = 5;

    @BeforeEach
    public void beforeEach() {
        optimalExportChargingService.reset();
        powerCalculator.peakOptimizedChargingService = new PeakOptimizedChargingService();
    }

    @Test
    public void testOptExp2a() throws EVException {
        optimalExportChargingService.reset();
        assertEquals(9, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:05", -500, 0), 0, 100, defaultMonthlyPeak, 3000, 1500,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(9, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:06", 1500, 0), 0, 100, defaultMonthlyPeak, 1000, 2000,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:07", 1500, 0), 0, 100, defaultMonthlyPeak, 1000, 2000,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:08", 600, 0), 0, 100, defaultMonthlyPeak, 1000, 1100,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(0, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:09", 600, 0), 0, 100, defaultMonthlyPeak, 1000, 1100,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testOptExp2b() throws EVException {
        optimalExportChargingService.reset();
        assertEquals(9, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:05", -500, 0), 0, 100, defaultMonthlyPeak, 3000, 1500,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(9, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:06", 1500, 0), 0, 100, defaultMonthlyPeak, 1000, 2000,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:07", 1500, 0), 0, 100, defaultMonthlyPeak, 1000, 2000,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:08", 600, 0), 0, 100, defaultMonthlyPeak, 1000, 1100,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(14, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:09", -2000, 0), 0, 100, defaultMonthlyPeak, 1000, 1100,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testOptExp2c() throws EVException {
        optimalExportChargingService.reset();
        assertEquals(6, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:05", -500+800, 0), 800, 100, defaultMonthlyPeak, 3000, 1500,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(9, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:06", 1500+800, 0), 800, 100, defaultMonthlyPeak, 1000, 2000,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:07", 1500-800, 0), -800, 100, defaultMonthlyPeak, 1000, 2000,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:08", 600-800, 0), -800, 100, defaultMonthlyPeak, 1000, 1100,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(14, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:09", -2000-800, 0), -800, 100, defaultMonthlyPeak, 1000, 1100,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:10", 100, 0), -800, 100, defaultMonthlyPeak, 1000, 1100,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:11", 100, 0), -800, 100, defaultMonthlyPeak, 1000, 1100,  minimumChargingA, optimalExportChargingService
        ));
        // import (100W grid + 800W from battery) persists: :10 holds (flag1), :11 drops to min (hold 1/2),
        // :12 holds at min (hold 2/2), :13 hold exhausted -> stop
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:12", 100, 0), -800, 100, defaultMonthlyPeak, 1000, 1100,  minimumChargingA, optimalExportChargingService
        ));
        assertEquals(0, powerCalculator.calculateOptimalChargingA(
                expOpt2, activePower("05:05:13", 100, 0), -800, 100, defaultMonthlyPeak, 1000, 1100,  minimumChargingA, optimalExportChargingService
        ));
    }


    @Test
    public void testExp1() throws EVException {
        assertEquals(9, powerCalculator.calculateOptimalChargingA(
                exp, activePower("05:05:05", -500, 0), 0, 100, defaultMonthlyPeak, 3000, 1500,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testExp2() throws EVException {
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                exp, activePower("05:05:05", 1000, 0), 0, 100, defaultMonthlyPeak, 2000, 2200,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testExp3() throws EVException {
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                exp, activePower("05:05:05", 500, 0), 0, 100, defaultMonthlyPeak, 2000, 1500,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testExp3b() throws EVException {
        assertEquals(0, powerCalculator.calculateOptimalChargingA(
                exp, activePower("05:05:05", 600, 0), 0, 100, defaultMonthlyPeak, 2000, 1500,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testExp4() throws EVException {
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                exp, activePower("05:05:05", -1200, 0), 0, 100, defaultMonthlyPeak, 2000, 0, minimumChargingA,  optimalExportChargingService
        ));
    }

    @Test
    public void testExpOpt1() throws EVException {
        optimalExportChargingService.reset();
        assertEquals(8, powerCalculator.calculateOptimalChargingA(
                expOpt1, activePower("05:05:05", -450, 0), 800, 100, defaultMonthlyPeak, 3000, 1400, minimumChargingA,  optimalExportChargingService
        ));
    }

    @Test
    public void testExpOpt2() throws EVException {
        optimalExportChargingService.reset();
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt1, activePower("05:05:05", 0, 0), -450, 50, defaultMonthlyPeak, 3000, 1850, minimumChargingA,  optimalExportChargingService
        ));
    }

    @Test
    public void testMax1() {
        assertEquals(12, powerCalculator.calculateOptimalChargingA(
                max, activePower("00:01:00", 0, 0), 0, 100, defaultMonthlyPeak, 0, 0,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMax2() {
        assertEquals(16, powerCalculator.calculateOptimalChargingA(
                max, activePower("00:01:00", -1000, 0), 0, 100, defaultMonthlyPeak, 1000, 0,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMax3() {
        assertEquals(16, powerCalculator.calculateOptimalChargingA(
                max, activePower("00:01:00", -1000, 0), 0, 100, defaultMonthlyPeak, 2000, 0,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMax4() {
        assertEquals(11, powerCalculator.calculateOptimalChargingA(
                max, activePower("00:07:30", 0, 1250), 0, 100, defaultMonthlyPeak, 0, 0,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMax5() {
        assertEquals(9, powerCalculator.calculateOptimalChargingA(
                max, activePower("00:07:30", 500, 1250), 0, 100, defaultMonthlyPeak, 0, 0,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMax6() {
        assertEquals(9, powerCalculator.calculateOptimalChargingA(
                max, activePower("00:07:30", 500, 1250), 0, 100, defaultMonthlyPeak, 1000, 0,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMax7() {
        assertEquals(15, powerCalculator.calculateOptimalChargingA(
                max, activePower("00:07:30", 500, 1250), 0, 100, defaultMonthlyPeak, 1000, 1500,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMax8() {
        assertEquals(18, powerCalculator.calculateOptimalChargingA(
                max, activePower("00:07:30", 500, 1250), 0, 100, defaultMonthlyPeak, 2000, 2000,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMax9() {
        assertEquals(20, powerCalculator.calculateOptimalChargingA(
                max, activePower("00:07:30", -500, 1250), 0, 100, defaultMonthlyPeak, 2000, 1500,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMax10() {
        assertEquals(29, powerCalculator.calculateOptimalChargingA(
                max, activePower("00:10:00", -500, 1000), 0, 100, defaultMonthlyPeak, 2000, 1500,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMax11() {
        assertEquals(22, powerCalculator.calculateOptimalChargingA(
                max, activePower("00:13:30", 1200, 2000), 0, 100, defaultMonthlyPeak, 0, 1200,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMax12() {
        assertEquals(6, powerCalculator.calculateOptimalChargingA(
                max, activePower("00:10:00", 1200, 2000), 0, 100, defaultMonthlyPeak, 0, 1200,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMaxOpt1() {
        assertEquals(6, powerCalculator.calculateOptimalChargingA(
                maxOpt, activePower("00:00:30", 1500, 100), 0, 100, defaultMonthlyPeak, 0, 1380,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMaxOpt2() {
        assertEquals(10, powerCalculator.calculateOptimalChargingA(
                maxOpt, activePower("00:01:30", 1500, 150), 0, 100, defaultMonthlyPeak, 0, 1380,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMaxOpt3() {
        assertEquals(11, powerCalculator.calculateOptimalChargingA(
                maxOpt, activePower("00:03:00", 2600, 350), 0, 100, defaultMonthlyPeak, 0, 2420,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMaxOpt4() {
        assertEquals(9, powerCalculator.calculateOptimalChargingA(
                maxOpt, activePower("00:03:00", 2600, 600), 0, 100, defaultMonthlyPeak, 0, 2420,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMaxOpt5() {
        assertEquals(11, powerCalculator.calculateOptimalChargingA(
                maxOpt, activePower("00:03:00", 2600, 150), 0, 100, defaultMonthlyPeak, 0, 2420,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMaxOpt6() {
        assertEquals(11, powerCalculator.calculateOptimalChargingA(
                maxOpt, activePower("00:03:00", 300, 150), 0, 100, defaultMonthlyPeak, 0, 0,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMaxOpt7() {
        assertEquals(15, powerCalculator.calculateOptimalChargingA(
                maxOpt, activePower("00:03:00", 1600, 350), 0, 100, defaultMonthlyPeak, 1000, 2420,  minimumChargingA, optimalExportChargingService
        ));
    }



    @Test
    public void testExpPlus1() {
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt1, activePower("00:00:00", -600, 0), 0, 100, defaultMonthlyPeak, 800, 0,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testExpPlus2() {
        assertEquals(6, powerCalculator.calculateOptimalChargingA(
                expOpt1, activePower("00:00:00", -200, 0), 0, 100, defaultMonthlyPeak, 1500, 1100,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testExpPlus3() {
        assertEquals(0, powerCalculator.calculateOptimalChargingA(
                expOpt1, activePower("00:10:00",2000, 2000), 0, 100, defaultMonthlyPeak, 800, 1100,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testExpPlus4() {
        assertEquals(0, powerCalculator.calculateOptimalChargingA(
                expOpt1, activePower("00:10:00", 1000, 2000), 0, 100, defaultMonthlyPeak, 1800, 1100,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testExpPlus5() {
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt1, activePower("00:10:00", 500, 1965), 0, 100, defaultMonthlyPeak, 1800, 1100,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testExpPlus6() {
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt1, activePower("00:10:00",500, 2400), 0, 100, defaultMonthlyPeak, 1800, 1100,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testExpPlus7() {
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt1, activePower("00:05:00",500, 1500), 0, 100, defaultMonthlyPeak, 1800, 1100,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testExpPlus8() {
        assertEquals(5, powerCalculator.calculateOptimalChargingA(
                expOpt1, activePower("00:10:00",-500, 2000), 0, 100, defaultMonthlyPeak, 1000, 0,  minimumChargingA, optimalExportChargingService
        ));
    }

    /**
     * Reproduces a production log (Peblar, no solar, monthly peak 7124W): 29A was requested, but the car
     * draws 6088W at 234V = 26A. MAX_OPT must hold 29A instead of ratcheting down to the measured 26A.
     */
    @Test
    public void testMaxOptHoldsRequestedAmpsWhenCarDrawsLess() {
        ActivePower ap = new ActivePower(ZonedDateTime.parse("2023-10-23T00:17:27+02:00"), 6682, 682, new BigDecimal(234));
        assertEquals(29, powerCalculator.calculateOptimalChargingA(
                maxOpt, ap, 0, 3, 7124, 0, 6088, 29, minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMaxOptWithoutRequestedAmpsFallsBackToMeasured() {
        ActivePower ap = new ActivePower(ZonedDateTime.parse("2023-10-23T00:17:27+02:00"), 6682, 682, new BigDecimal(234));
        assertEquals(26, powerCalculator.calculateOptimalChargingA(
                maxOpt, ap, 0, 3, 7124, 0, 6088, 0, minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMaxOptStillReducesBelowRequestedAmpsWhenPeakRequiresIt() {
        ActivePower ap = new ActivePower(ZonedDateTime.parse("2023-10-23T00:17:27+02:00"), 6682, 682, new BigDecimal(234));
        assertEquals(14, powerCalculator.calculateOptimalChargingA(
                maxOpt, ap, 0, 3, 4000, 0, 6088, 29, minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMaxOptHoldsRequestedAmpsInFirstMinuteOfPeriod() {
        ActivePower ap = new ActivePower(ZonedDateTime.parse("2023-10-23T00:30:27+02:00"), 2577, 85, new BigDecimal(236));
        assertEquals(10, powerCalculator.calculateOptimalChargingA(
                maxOpt, ap, 0, 3, 7124, 0, 2219, 10, minimumChargingA, optimalExportChargingService
        ));
    }

    private String reasonFor(String time, int gridW, int avgW, int voltage, int peakW, int solarW, int chargingW, int requestedA) {
        ActivePower ap = new ActivePower(ZonedDateTime.parse("2023-10-23T" + time + "+02:00"), gridW, avgW, new BigDecimal(voltage));
        powerCalculator.calculateOptimalChargingA(maxOpt, ap, 0, 3, peakW, solarW, chargingW, requestedA, minimumChargingA, optimalExportChargingService);
        return powerCalculator.getLastDecision().reason();
    }

    @Test
    public void testMaxOptDecisionReasons() {
        assertEquals("first minute: hold", reasonFor("00:30:27", 2577, 85, 236, 7124, 0, 2219, 10));
        assertEquals("choose level (budget - 1A)", reasonFor("00:16:27", 2942, 297, 235, 7124, 0, 2514, 11));
        assertEquals("hold: no raise without solar", reasonFor("00:17:27", 6682, 682, 234, 7124, 0, 6088, 29));
        assertEquals("reduce for peak", reasonFor("00:17:27", 6682, 682, 234, 4000, 0, 6088, 29));
        assertEquals("follow peak budget", reasonFor("00:17:27", 6682, 682, 234, 7124, 500, 6088, 29));
    }

    private String expOptReasonFor(int gridW, int peakW, int homeBatterySoC, int solarW, int chargingW) {
        powerCalculator.calculateOptimalChargingA(expOpt1, activePower("05:05:05", gridW, 0), 0, homeBatterySoC, peakW, solarW, chargingW, minimumChargingA, optimalExportChargingService);
        return powerCalculator.getLastDecision().reason();
    }

    @Test
    public void testExpOptDecisionReasons() {
        assertEquals("follow surplus 500W", expOptReasonFor(-500, 10000, 100, 3000, 1500));
        assertEquals("charge at minimum: solar 1200W >= 100W and available 500W >= 500W", expOptReasonFor(-500, 10000, 100, 1200, 0));
        assertEquals("available 400W below minimum charging", expOptReasonFor(-400, 10000, 100, 1200, 0));
        assertEquals("throttle for import 440W", expOptReasonFor(440, 10000, 100, 0, 2200));
        assertEquals("charge at minimum: solar 1200W >= 100W and available 600W > 500W", expOptReasonFor(500, 10000, 100, 1200, 1100));
        assertEquals("not charging: import 300W", expOptReasonFor(300, 10000, 100, 0, 0));
        assertTrue(expOptReasonFor(-2000, 10000, 50, 3000, 1500).endsWith("W reserved for home battery)"));
    }

    @Test
    public void testExpOptDecisionReasonsWhileHolding() {
        assertEquals("import 1500W: hold current for one cycle", expOptReasonFor(1500, 10000, 100, 0, 1540));
        assertEquals("import 1500W: hold at minimum 1/2", expOptReasonFor(1500, 10000, 100, 0, 1540));
        assertEquals("import 1500W: hold at minimum 2/2", expOptReasonFor(1500, 10000, 100, 0, 1100));
        assertEquals("import 1500W: hold period exhausted (2/2): stop", expOptReasonFor(1500, 10000, 100, 0, 1100));
        assertTrue(expOptReasonFor(1500, 100, 100, 0, 1540).contains("minimum above allowed import"));
    }

    @Test
    public void testDecisionRecordsInputsAndOutcome() {
        ActivePower ap = new ActivePower(ZonedDateTime.parse("2023-10-23T00:17:27+02:00"), 6682, 682, new BigDecimal(234));
        int amps = powerCalculator.calculateOptimalChargingA(maxOpt, ap, -100, 3, 7124, 0, 6088, 29, minimumChargingA, optimalExportChargingService);

        ChargingDecision d = powerCalculator.getLastDecision();
        assertEquals("2023-10-23T00:17:27+02:00", d.time());
        assertEquals("MAX_OPT", d.strategy());
        assertEquals(6682, d.gridW());
        assertEquals(682, d.periodAverageW());
        assertEquals(6088, d.chargingW());
        assertEquals(-100, d.homeBatteryW());
        assertEquals(7124, d.targetPeakW());
        assertEquals(234, d.voltage());
        assertEquals(29, d.requestedA());
        assertEquals(26, d.measuredA());
        assertEquals(amps, d.newA());
    }

    @Test
    public void testDecisionReasonWhenBelowMinimum() {
        // nothing charging, peak budget (300W -> 600W for the rest of the quarter) leaves room for 2A only
        reasonFor("00:07:30", 0, 0, 230, 300, 0, 0, 0);
        assertEquals(0, powerCalculator.getLastDecision().newA());
        assertTrue(powerCalculator.getLastDecision().reason().endsWith("below minimum: stop"));
    }

    // MAX_OPT2: only how it is connected, the logic itself is covered by PeakOptimizedChargingServiceTest

    @Test
    public void testMaxOpt2UsesExtraSolarImmediately() {
        assertEquals(15, powerCalculator.calculateOptimalChargingA(
                maxOpt2, activePower("00:03:00", 1600, 350), 0, 100, defaultMonthlyPeak, 1000, 2420,  minimumChargingA, optimalExportChargingService
        ));
    }

    @Test
    public void testMaxOpt2RecordsPrediction() {
        ActivePower ap = new ActivePower(ZonedDateTime.parse("2023-10-23T00:17:27+02:00"), 6682, 682, new BigDecimal(234));
        assertEquals(29, powerCalculator.calculateOptimalChargingA(maxOpt2, ap, -100, 3, 7124, 0, 6088, 29, minimumChargingA, optimalExportChargingService));

        ChargingDecision d = powerCalculator.getLastDecision();
        assertEquals("MAX_OPT2", d.strategy());
        assertEquals("hold 29A", d.reason());
        //100W delivered by the home battery counts as import
        assertEquals(694, d.expectedHouseLoadW());
        assertEquals(6356, d.projectedAverageW());
    }

    @Test
    public void testMaxOpt2StopsBelowMinimum() {
        assertEquals(0, powerCalculator.calculateOptimalChargingA(
                maxOpt2, activePower("00:07:30", 0, 0), 0, 100, 300, 0, 0,  minimumChargingA, optimalExportChargingService
        ));
        assertTrue(powerCalculator.getLastDecision().reason().endsWith("below minimum: stop"));
    }

    @Test
    public void testOtherStrategyClearsMaxOpt2Prediction() {
        powerCalculator.calculateOptimalChargingA(maxOpt2, activePower("00:03:00", 5000, 1000), 0, 100, 7124, 0, 0, minimumChargingA, optimalExportChargingService);
        powerCalculator.calculateOptimalChargingA(maxOpt, activePower("00:04:00", 5000, 1000), 0, 100, 7124, 0, 0, minimumChargingA, optimalExportChargingService);
        assertNull(powerCalculator.getLastDecision().expectedHouseLoadW());
        powerCalculator.calculateOptimalChargingA(maxOpt2, activePower("00:05:00", 400, 1000), 0, 100, 7124, 0, 0, minimumChargingA, optimalExportChargingService);
        assertEquals(400, powerCalculator.getLastDecision().expectedHouseLoadW());
    }

    private ActivePower activePower(String time, int power, int avg) {
        return new ActivePower(ZonedDateTime.parse("2023-10-23T"+time+"+02:00"), power, avg, new BigDecimal(220));
    }
}
