package homecontrol.services.powercontrol;

import homecontrol.services.config.ConfigService;
import homecontrol.services.config.PeakStrategy;
import homecontrol.services.ev.Charger;
import homecontrol.services.ev.ChargerState;
import homecontrol.services.ev.StateRefresh;
import homecontrol.services.notications.NotificationService;
import homecontrol.services.notications.NotificationType;
import homecontrol.services.powermeter.ActivePower;
import homecontrol.services.powermeter.ElectricalPowerMeter;
import homecontrol.services.powermeter.MonthlyPowerPeak;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Plain unit test (no Quarkus): checkPeak keeps state (last seen peak, last alert time),
 * so every test needs a fresh PowerPeakService.
 */
public class PowerPeakServiceTest {

    private static final ZoneId BRUSSELS = ZoneId.of("Europe/Brussels");
    private static final int MIN_PEAK = 2500;
    private static final int MAX_PEAK = 4000;

    final ConfigService configService = mock(ConfigService.class);
    final ElectricalPowerMeter electricalPowerMeter = mock(ElectricalPowerMeter.class);
    final Charger charger = mock(Charger.class);
    final NotificationService notificationService = mock(NotificationService.class);
    final BatteryControlService batteryControlService = mock(BatteryControlService.class);

    final PowerPeakService powerPeakService = new PowerPeakService();

    @BeforeEach
    void setup() throws Exception {
        inject("configService", configService);
        inject("electricalPowerMeter", electricalPowerMeter);
        inject("charger", charger);
        inject("notificationService", notificationService);
        inject("batteryControlService", batteryControlService);
        clockAt(ZonedDateTime.parse("2023-10-30T00:00:00+01:00"));
        when(configService.getMax15minPeak()).thenReturn(MAX_PEAK);
        when(configService.getMin15minPeak()).thenReturn(MIN_PEAK);
        when(configService.getPeakStrategy()).thenReturn(PeakStrategy.DYNAMIC_LIMITED);
        charging(0);
    }

    @Nested
    class CurrentMonthPeak {

        @Test
        void dynamicUnlimited_usesMonthPeak() {
            presetCurrentMonthPeak(3000, PeakStrategy.DYNAMIC_UNLIMITED);
            assertEquals(3000, powerPeakService.getCurrentMonth15minPeak());
        }

        @Test
        void dynamicUnlimited_belowMinimum_usesMinimum() {
            presetCurrentMonthPeak(2400, PeakStrategy.DYNAMIC_UNLIMITED);
            assertEquals(2500, powerPeakService.getCurrentMonth15minPeak());
        }

        @Test
        void dynamicUnlimited_aboveMaximum_isNotCapped() {
            presetCurrentMonthPeak(4100, PeakStrategy.DYNAMIC_UNLIMITED);
            assertEquals(4100, powerPeakService.getCurrentMonth15minPeak());
        }

        @Test
        void dynamicLimited_usesMonthPeak() {
            presetCurrentMonthPeak(3000, PeakStrategy.DYNAMIC_LIMITED);
            assertEquals(3000, powerPeakService.getCurrentMonth15minPeak());
        }

        @Test
        void dynamicLimited_belowMinimum_usesMinimum() {
            presetCurrentMonthPeak(2400, PeakStrategy.DYNAMIC_LIMITED);
            assertEquals(2500, powerPeakService.getCurrentMonth15minPeak());
        }

        @Test
        void dynamicLimited_aboveMaximum_isCapped() {
            presetCurrentMonthPeak(4100, PeakStrategy.DYNAMIC_LIMITED);
            assertEquals(4000, powerPeakService.getCurrentMonth15minPeak());
        }

        @Test
        void dynamicLimited_exactlyMaximum() {
            presetCurrentMonthPeak(4000, PeakStrategy.DYNAMIC_LIMITED);
            assertEquals(4000, powerPeakService.getCurrentMonth15minPeak());
        }

        @Test
        void staticLimited_alwaysMaximum() {
            presetCurrentMonthPeak(3000, PeakStrategy.STATIC_LIMITED);
            assertEquals(4000, powerPeakService.getCurrentMonth15minPeak());
        }

        @Test
        void staticLimited_alwaysMaximum_lowPeak() {
            presetCurrentMonthPeak(2400, PeakStrategy.STATIC_LIMITED);
            assertEquals(4000, powerPeakService.getCurrentMonth15minPeak());
        }

        @Test
        void staticLimited_alwaysMaximum_highPeak() {
            presetCurrentMonthPeak(4100, PeakStrategy.STATIC_LIMITED);
            assertEquals(4000, powerPeakService.getCurrentMonth15minPeak());
        }

        @Test
        void staticLimited_doesNotReadMeter() {
            presetCurrentMonthPeak(3000, PeakStrategy.STATIC_LIMITED);
            powerPeakService.getCurrentMonth15minPeak();
            verifyNoInteractions(electricalPowerMeter);
        }

        @Test
        void meterFailure_usesMinimum() {
            when(configService.getPeakStrategy()).thenReturn(PeakStrategy.DYNAMIC_UNLIMITED);
            when(electricalPowerMeter.getMonthlyPowerPeak()).thenThrow(new RuntimeException("unexpected error"));

            assertEquals(2500, powerPeakService.getCurrentMonth15minPeak());
        }

        @Test
        void noPeakReported_usesMinimum() {
            when(electricalPowerMeter.getMonthlyPowerPeak()).thenReturn(null);
            assertEquals(2500, powerPeakService.getCurrentMonth15minPeak());
        }

        @Test
        void peakFromPreviousMonth_usesMinimum() {
            clockAt(ZonedDateTime.parse("2023-11-01T08:00:00+01:00"));
            when(electricalPowerMeter.getMonthlyPowerPeak()).thenReturn(
                    new MonthlyPowerPeak(ZonedDateTime.parse("2023-10-15T12:00:00+02:00"), 3500));

            assertEquals(2500, powerPeakService.getCurrentMonth15minPeak());
        }

        /** Current behaviour: only the month is compared, not the year. Flip to 2500 if the year is checked too. */
        @Test
        void peakFromSameMonthLastYear_isTreatedAsCurrent() {
            when(electricalPowerMeter.getMonthlyPowerPeak()).thenReturn(
                    new MonthlyPowerPeak(ZonedDateTime.parse("2022-10-15T12:00:00+02:00"), 3500));

            assertEquals(3500, powerPeakService.getCurrentMonth15minPeak());
        }
    }

    @Nested
    class Estimate {

        @Test
        void startOfPeriod_currentPower() {
            mockEstimate("00:00:00", 2000, 0, 0);
            assertEquals(2000, powerPeakService.estimatePeakInCurrentPeriod().getItem1());
        }

        @Test
        void afterOneMinute_extrapolatesAverage() {
            mockEstimate("00:01:00", 2000, 100, 0);
            assertEquals(1500, powerPeakService.estimatePeakInCurrentPeriod().getItem1());
        }

        @Test
        void afterTenMinutes_extrapolatesAverage() {
            mockEstimate("00:10:00", 5000, 1000, 0);
            assertEquals(1500, powerPeakService.estimatePeakInCurrentPeriod().getItem1());
        }

        @Test
        void startOfPeriod_excludesCharging() {
            mockEstimate("00:00:00", 2000, 0, 1000);
            assertEquals(1000, powerPeakService.estimatePeakInCurrentPeriod().getItem1());
        }

        @Test
        void afterOneMinute_excludesChargingForRemainingTime() {
            mockEstimate("00:01:00", 2000, 100, 1000);
            assertEquals(568, powerPeakService.estimatePeakInCurrentPeriod().getItem1());
        }

        @Test
        void afterTenMinutes_excludesChargingForRemainingTime() {
            mockEstimate("00:10:00", 5000, 1000, 1000);
            assertEquals(1168, powerPeakService.estimatePeakInCurrentPeriod().getItem1());
        }

        @Test
        void halfwayThroughPeriod_doublesUsageSoFar() {
            assertEquals(3200, powerPeakService.estimatePeakInCurrentPeriod(activePower("10:22:30", 9999, 1600), 0));
        }

        @Test
        void periodBoundaryIsDetectedInEveryQuarter() {
            assertEquals(1234, powerPeakService.estimatePeakInCurrentPeriod(activePower("10:45:00", 1234, 999), 0));
            assertEquals(1234, powerPeakService.estimatePeakInCurrentPeriod(activePower("10:30:00", 1234, 999), 0));
            assertEquals(1234, powerPeakService.estimatePeakInCurrentPeriod(activePower("10:15:00", 1234, 999), 0));
        }

        @Test
        void lastSecondOfPeriod_isAlmostTheAverage() {
            // passed 899s, remaining 1s: 1000Wh/899*1 -> 1Wh extra
            assertEquals(4004, powerPeakService.estimatePeakInCurrentPeriod(activePower("10:14:59", 0, 4000), 0));
        }

        /** Current behaviour: charging that only just started is subtracted in full, so the estimate can go negative. */
        @Test
        void chargingJustStarted_estimateCanBeNegative() {
            assertTrue(powerPeakService.estimatePeakInCurrentPeriod(activePower("10:01:00", 7400, 100), 7400) < 0);
        }

        @Test
        void chargerNotCharging_chargingPowerIsNotRead() {
            mockEstimate("00:05:00", 2000, 400, 0);
            when(charger.getCurrentState(any())).thenReturn(new ChargerState().setState(ChargerState.State.Waiting));

            var tuple = powerPeakService.estimatePeakInCurrentPeriod();

            assertEquals(0, tuple.getItem3());
            verify(charger).getCurrentState(StateRefresh.CACHED);
            verify(charger, never()).getActivePowerW();
        }

        @Test
        void tupleCarriesReadingsUsed() {
            mockEstimate("00:05:00", 2000, 400, 1500);

            var tuple = powerPeakService.estimatePeakInCurrentPeriod();

            assertEquals(2000, tuple.getItem2().getActivePower());
            assertEquals(1500, tuple.getItem3());
        }
    }

    @Nested
    class CheckPeak {

        private final ZonedDateTime peakTs = ZonedDateTime.parse("2023-10-15T12:00:00+02:00");

        @BeforeEach
        void monthPeak() {
            when(electricalPowerMeter.getMonthlyPowerPeak()).thenReturn(new MonthlyPowerPeak(peakTs, 3000));
        }

        @Test
        void firstCheck_doesNotReportNewPeak() {
            estimateAt("10:07:30", 1000);

            powerPeakService.checkPeak();

            verifyNoInteractions(notificationService, batteryControlService);
        }

        @Test
        void unchangedPeak_isNotReported() {
            estimateAt("10:07:30", 1000);

            powerPeakService.checkPeak();
            powerPeakService.checkPeak();

            verifyNoInteractions(notificationService);
        }

        @Test
        void changedPeak_isReported() {
            estimateAt("10:07:30", 1000);
            powerPeakService.checkPeak();

            ZonedDateTime newTs = ZonedDateTime.parse("2023-10-28T10:00:00+02:00");
            when(electricalPowerMeter.getMonthlyPowerPeak()).thenReturn(new MonthlyPowerPeak(newTs, 3200));
            powerPeakService.checkPeak();

            verify(notificationService).sendNotification(NotificationType.WARNING, "!!! New Peak: 3200W\n" + newTs);
        }

        @Test
        void estimateBelowMonthPeak_noWarning() {
            estimateAt("10:07:30", 2800);

            powerPeakService.checkPeak();

            verifyNoInteractions(notificationService, batteryControlService);
        }

        @Test
        void estimateEqualToMonthPeak_noWarning() {
            estimateAt("10:07:30", 3000);

            powerPeakService.checkPeak();

            verifyNoInteractions(notificationService, batteryControlService);
        }

        @Test
        void estimateAboveMonthPeak_warnsAndBoostsHomeBattery() {
            estimateAt("10:07:30", 3200);

            powerPeakService.checkPeak();

            verify(notificationService).sendNotification(eq(NotificationType.WARNING), contains("PEAK WARNING"));
            verify(batteryControlService).enableTemporaryBoost();
        }

        @Test
        void monthPeakBelowMinimum_comparesAgainstMinimum() {
            when(electricalPowerMeter.getMonthlyPowerPeak()).thenReturn(new MonthlyPowerPeak(peakTs, 1500));
            estimateAt("10:07:30", 2400);

            powerPeakService.checkPeak();

            verifyNoInteractions(notificationService, batteryControlService);
        }

        @Test
        void warningOnlyOncePerQuarter() {
            estimateAt("10:07:30", 3200);
            powerPeakService.checkPeak();
            estimateAt("10:11:00", 3600);
            powerPeakService.checkPeak();
            estimateAt("10:14:00", 3600);
            powerPeakService.checkPeak();

            verify(notificationService, times(1)).sendNotification(eq(NotificationType.WARNING), contains("PEAK WARNING"));
            verify(batteryControlService, times(1)).enableTemporaryBoost();
        }

        @Test
        void warningAgainInNextQuarter() {
            estimateAt("10:07:30", 3200);
            powerPeakService.checkPeak();
            estimateAt("10:22:30", 3200);
            powerPeakService.checkPeak();

            verify(notificationService, times(2)).sendNotification(eq(NotificationType.WARNING), contains("PEAK WARNING"));
            verify(batteryControlService, times(2)).enableTemporaryBoost();
        }

        @Test
        void warningAgainInSameQuarterOnAnotherDay() {
            estimateAt("2023-10-26", "10:07:30", 3200);
            powerPeakService.checkPeak();
            estimateAt("2023-10-27", "10:07:30", 3200);
            powerPeakService.checkPeak();

            verify(batteryControlService, times(2)).enableTemporaryBoost();
        }

        /**
         * Current behaviour: the warning compares against the actual month peak, ignoring the
         * peak strategy, so STATIC_LIMITED (max 4000W) still warns and boosts at 3200W.
         */
        @Test
        void staticLimited_stillWarnsAboveMonthPeak() {
            when(configService.getPeakStrategy()).thenReturn(PeakStrategy.STATIC_LIMITED);
            estimateAt("10:07:30", 3200);

            powerPeakService.checkPeak();

            verify(batteryControlService).enableTemporaryBoost();
        }

        /** Current behaviour: a missing month peak crashes the job (getCurrentMonth15minPeak handles null). */
        @Test
        void noPeakReported_throwsNPE() {
            when(electricalPowerMeter.getMonthlyPowerPeak()).thenReturn(null);
            estimateAt("10:07:30", 1000);

            assertThrows(NullPointerException.class, powerPeakService::checkPeak);
        }

        private void estimateAt(String time, int estimatedPeakW) {
            estimateAt("2023-10-28", time, estimatedPeakW);
        }

        /** Times are chosen halfway a quarter (x:07:30, x:22:30) or later; avg is set so the estimate is exact. */
        private void estimateAt(String date, String time, int estimatedPeakW) {
            ZonedDateTime ts = ZonedDateTime.parse(date + "T" + time + "+02:00");
            int passed = (ts.getMinute() % 15) * 60 + ts.getSecond();
            // estimate = 4 * (avg/4) * 900 / passed  ->  avg = estimate * passed / 900
            int avg = estimatedPeakW * passed / 900;
            assertEquals(estimatedPeakW, powerPeakService.estimatePeakInCurrentPeriod(new ActivePower(ts, 0, avg, new BigDecimal(230)), 0),
                    "test setup: estimate is not exact for " + time);
            clockAt(ts);
            when(electricalPowerMeter.getActivePower()).thenReturn(Uni.createFrom().item(new ActivePower(ts, 0, avg, new BigDecimal(230))));
        }
    }

    // --- helpers ------------------------------------------------------------

    private void inject(String field, Object value) throws ReflectiveOperationException {
        Field f = PowerPeakService.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(powerPeakService, value);
    }

    private void clockAt(ZonedDateTime time) {
        try {
            inject("clock", Clock.fixed(time.toInstant(), BRUSSELS));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private void presetCurrentMonthPeak(int monthPeak, PeakStrategy peakStrategy) {
        when(electricalPowerMeter.getMonthlyPowerPeak()).thenReturn(
                new MonthlyPowerPeak(ZonedDateTime.parse("2023-10-15T12:00:00+02:00"), monthPeak));
        when(configService.getPeakStrategy()).thenReturn(peakStrategy);
    }

    private void mockEstimate(String time, int activePower, int activePowerAvg, int chargingW) {
        ActivePower ap = activePower(time, activePower, activePowerAvg);
        clockAt(ap.getTimestamp());
        charging(chargingW);
        when(electricalPowerMeter.getActivePower()).thenReturn(Uni.createFrom().item(ap));
    }

    private void charging(int chargingW) {
        if (chargingW == 0) {
            when(charger.getCurrentState(any())).thenReturn(new ChargerState().setState(ChargerState.State.NotConnected));
        } else {
            when(charger.getCurrentState(any())).thenReturn(new ChargerState().setState(ChargerState.State.InProgress));
            when(charger.getActivePowerW()).thenReturn(Uni.createFrom().item(chargingW));
        }
    }

    private static ActivePower activePower(String time, int power, int avg) {
        return new ActivePower(ZonedDateTime.parse("2023-10-28T" + time + "+02:00"), power, avg, new BigDecimal("228.2"));
    }
}
