package homecontrol.services.powercontrol;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Direct tests of the PV-only charging state machine. All powers are multiples of 230W so amps are exact.
 * Defaults: no home battery (SoC 100%), no import limit, min 6A / max 32A, solar threshold disabled, hold 2 ticks.
 */
public class OptimalExportChargingServiceTest {

    private static final float V = 230f;
    private static final int MIN_A = 6;
    private static final int NO_LIMIT = 100_000;

    private final OptimalExportChargingService service = new OptimalExportChargingService();

    /** grid: + import / - export. charging: current EV charging power. */
    private int tick(int gridW, int chargingW) {
        return tick(gridW, chargingW, 0, 0, 2);
    }

    private int tick(int gridW, int chargingW, int solarW, int solarThresholdW, int maxHold) {
        return service.tick(gridW, 0, 100, chargingW, NO_LIMIT, V, MIN_A, 32, solarW, 500, solarThresholdW, maxHold);
    }

    private int tickWithAllowedImport(int gridW, int chargingW, int allowedImportW) {
        return service.tick(gridW, 0, 100, chargingW, allowedImportW, V, MIN_A, 32, 0, 500, 0, 2);
    }

    private int tickWithBattery(int gridW, int chargingW, int batteryW, int socPct) {
        return service.tick(gridW, batteryW, socPct, chargingW, NO_LIMIT, V, MIN_A, 32, 0, 500, 0, 2);
    }

    private static int amps(int a) {
        return (int) (a * V);
    }

    @Nested
    class Surplus {

        @Test
        void notCharging_startsWithAvailableExport() {
            assertEquals(10, tick(-amps(10), 0));
        }

        @Test
        void charging_addsExportToCurrentCharging() {
            assertEquals(10, tick(-amps(4), amps(6)));
        }

        @Test
        void balancedGrid_keepsCurrentAmps() {
            assertEquals(8, tick(0, amps(8)));
        }

        @Test
        void cappedAtMaximum() {
            assertEquals(32, tick(-amps(40), 0));
        }

        /** Current behaviour: amps are rounded, so 5.5A of export already starts charging at 6A (importing ~115W). */
        @Test
        void halfAmpBelowMinimum_roundsUpAndStarts() {
            assertEquals(6, tick(-1265, 0)); // 5.5A
        }

        @Test
        void belowMinimum_withoutSolarThreshold_doesNotStart() {
            assertEquals(0, tick(-amps(5), 0));
        }

        @Test
        void belowMinimum_solarAboveThreshold_andEnoughSurplus_startsAtMinimum() {
            assertEquals(MIN_A, tick(-1000, 0, 2000, 1500, 2));
        }

        @Test
        void belowMinimum_solarAndSurplusExactlyAtThresholds_startsAtMinimum() {
            assertEquals(MIN_A, tick(-500, 0, 1500, 1500, 2));
        }

        @Test
        void belowMinimum_solarBelowThreshold_doesNotStart() {
            assertEquals(0, tick(-1000, 0, 1499, 1500, 2));
        }

        @Test
        void belowMinimum_surplusBelowMinSurplus_doesNotStart() {
            assertEquals(0, tick(-499, 0, 2000, 1500, 2));
        }

        @Test
        void surplusResetsHoldState() {
            assertEquals(10, tick(amps(5), amps(10)));   // import -> hold (flag1)
            assertEquals(10, tick(0, amps(10)));          // balanced -> clears flags
            assertEquals(10, tick(amps(5), amps(10)));   // import again -> holds again instead of dropping to min
        }
    }

    @Nested
    class Import {

        @Test
        void throttlesByImportedAmps() {
            assertEquals(7, tick(amps(3), amps(10)));
        }

        @Test
        void throttlesExactlyToMinimum() {
            assertEquals(MIN_A, tick(amps(4), amps(10)));
        }

        @Test
        void notCharging_staysOff() {
            assertEquals(0, tick(amps(2), 0));
        }

        @Test
        void belowMinimum_holdThenMinimumThenStop() {
            assertEquals(10, tick(amps(5), amps(10)));      // hold current amps once
            assertEquals(MIN_A, tick(amps(5), amps(10)));   // drop to minimum (hold 1/2)
            assertEquals(MIN_A, tick(amps(2), amps(6)));    // hold at minimum (2/2)
            assertEquals(0, tick(amps(2), amps(6)));        // hold exhausted
        }

        @Test
        void longerHold_staysAtMinimumLonger() {
            assertEquals(10, tick(amps(5), amps(10), 0, 0, 4));
            for (int i = 0; i < 4; i++) {
                assertEquals(MIN_A, tick(amps(2), amps(6), 0, 0, 4), "tick " + i);
            }
            assertEquals(0, tick(amps(2), amps(6), 0, 0, 4));
        }

        /** Current behaviour: the hold counter starts at 1, so maxHold 0 still holds one tick at minimum (same as maxHold 1). */
        @Test
        void maxHoldZero_stillHoldsOneTickAtMinimum() {
            assertEquals(10, tick(amps(5), amps(10), 0, 0, 0));
            assertEquals(MIN_A, tick(amps(2), amps(6), 0, 0, 0));
            assertEquals(0, tick(amps(2), amps(6), 0, 0, 0));
        }

        @Test
        void afterStop_newImportStartsAFreshHold() {
            tick(amps(5), amps(10));
            tick(amps(5), amps(10));
            tick(amps(2), amps(6));
            assertEquals(0, tick(amps(2), amps(6)));

            assertEquals(10, tick(amps(5), amps(10)));
        }

        @Test
        void solarAboveThreshold_andHouseExportsWithoutEV_keepsMinimumWithoutHold() {
            // house alone exports 1080W (> 500W minSurplus), EV at 6A causes 300W import
            for (int i = 0; i < 5; i++) {
                assertEquals(MIN_A, tick(300, amps(6), 2000, 1500, 2), "tick " + i);
            }
        }

        /** Current behaviour: import branch needs surplus strictly above minSurplus, the surplus branch accepts equal. */
        @Test
        void solarPath_surplusExactlyAtMinSurplus_fallsBackToHold() {
            int chargingW = amps(6);
            int gridW = chargingW - 500; // house alone exports exactly 500W
            assertEquals(6, tick(gridW, chargingW, 2000, 1500, 2));  // hold (flag1)
            assertEquals(6, tick(gridW, chargingW, 2000, 1500, 2));  // min (1/2)
            assertEquals(6, tick(gridW, chargingW, 2000, 1500, 2));  // min (2/2)
            assertEquals(0, tick(gridW, chargingW, 2000, 1500, 2));  // stop: so it was the hold path
        }

        /** Current behaviour: the solar path does not clear hold flags, so a following import skips the first hold tick. */
        @Test
        void solarPathKeepsEarlierHoldState() {
            assertEquals(6, tick(amps(5), amps(6)));               // hold (flag1)
            assertEquals(6, tick(300, amps(6), 2000, 1500, 2));    // solar path, flags untouched
            assertEquals(6, tick(amps(5), amps(6)));               // straight to min (1/2)
            assertEquals(6, tick(amps(5), amps(6)));               // min (2/2)
            assertEquals(0, tick(amps(5), amps(6)));               // stop: one tick earlier than a fresh hold
        }

        /**
         * Current behaviour: "not charging" does not clear the hold state. When charging resumes the old
         * state continues: it holds the (high) current amps once more and then stops, never going to minimum.
         */
        @Test
        void chargingInterrupted_holdStateSurvives() {
            assertEquals(10, tick(amps(5), amps(10)));      // hold
            assertEquals(MIN_A, tick(amps(5), amps(10)));   // min (1/2)
            assertEquals(0, tick(amps(2), 0));              // car paused: not charging

            assertEquals(10, tick(amps(5), amps(10)));      // resumes: hold counter 2/2 at current amps
            assertEquals(0, tick(amps(5), amps(10)));       // stop
        }

        @Test
        void resetClearsHoldState() {
            tick(amps(5), amps(10));
            tick(amps(5), amps(10));

            service.reset();

            // fresh hold sequence; without the reset it would continue at hold 2/2 and stop on the next tick
            assertEquals(10, tick(amps(5), amps(10)));
            assertEquals(MIN_A, tick(amps(5), amps(10)));
            assertEquals(MIN_A, tick(amps(2), amps(6)));
            assertEquals(0, tick(amps(2), amps(6)));
        }
    }

    @Nested
    class AllowedImport {

        @Test
        void holdAboveAllowedImport_dropsToMinimum() {
            assertEquals(MIN_A, tickWithAllowedImport(amps(5), amps(10), 1500));
        }

        @Test
        void holdWhenMinimumIsAboveAllowedImport_stops() {
            assertEquals(0, tickWithAllowedImport(amps(5), amps(10), 1000));
        }

        @Test
        void stopForAllowedImport_clearsHoldState() {
            assertEquals(0, tickWithAllowedImport(amps(5), amps(10), 1000));

            assertEquals(10, tick(amps(5), amps(10))); // fresh hold
        }

        @Test
        void holdWithinAllowedImport_keepsCurrentAmps() {
            assertEquals(10, tickWithAllowedImport(amps(5), amps(10), amps(10)));
        }

        /** Current behaviour: the allowed-import cap is only applied in the hold path, not when throttling. */
        @Test
        void throttling_ignoresAllowedImport() {
            assertEquals(8, tickWithAllowedImport(amps(2), amps(10), 100));
        }
    }

    @Nested
    class HomeBattery {

        @Test
        void batteryDischarging_countsAsImport() {
            // grid exports 300W but only because the battery supplies 500W -> 200W real import -> 1A
            assertEquals(9, tickWithBattery(-300, amps(10), -500, 100));
        }

        /** Current behaviour: with SoC >= 80% the battery's charging power is not offered to the EV. */
        @Test
        void batteryChargingAboveSoC80_keepsPriority() {
            assertEquals(6, tickWithBattery(-amps(6), 0, 1000, 90));
        }

        @Test
        void socExactly80_noReserve() {
            assertEquals(10, tickWithBattery(-amps(10), 0, 0, 80));
        }

        @Test
        void socBelow80_reservesForBatteryCharging() {
            int reserve = reserveForCurrentHour();
            int expected = Math.round((amps(14) - reserve) / V);
            assertEquals(expected, tickWithBattery(-amps(14), 0, 0, 50));
        }

        @Test
        void socBelow80_batteryAlreadyChargingAtReserve_noExtraReserve() {
            int reserve = reserveForCurrentHour();
            assertEquals(10, tickWithBattery(-amps(10), 0, reserve, 50));
        }

        /**
         * Current behaviour: below 80% SoC, battery charging above the reserve is offered to the EV
         * (above 80% it never is, see batteryChargingAboveSoC80_keepsPriority).
         */
        @Test
        void socBelow80_batteryChargingAboveReserve_isOfferedToEV() {
            int reserve = reserveForCurrentHour();
            int batteryW = reserve + amps(4);
            assertEquals(10, tickWithBattery(-amps(6), 0, batteryW, 50));
        }

        /** Mirrors the production logic, which reads the wall clock (LocalDateTime.now()) instead of the injected Clock. */
        private int reserveForCurrentHour() {
            int hour = LocalDateTime.now().getHour();
            return hour < 9 ? 200 : hour < 14 ? 400 : 800;
        }
    }

    @Test
    void chargingPowerIsRoundedToAmps() {
        // 1300W at 230V = 5.65A -> 6A; 2A import -> throttled to 4A < 6 -> hold at 6A
        assertEquals(6, tick(amps(2), 1300));
    }
}
