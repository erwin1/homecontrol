package homecontrol.services.powercontrol;

import homecontrol.impl.tesla.TeslaException;
import homecontrol.metrics.DetailedMetricsService;
import homecontrol.services.config.*;
import homecontrol.services.ev.*;
import homecontrol.services.notications.NotificationService;
import homecontrol.services.notications.NotificationType;
import homecontrol.services.powercontrol.BatteryControlService.ChargeEvent;
import homecontrol.services.powermeter.*;
import homecontrol.services.solar.Inverter;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Branch-level unit test of the control loop: every collaborator is mocked, so this checks
 * the orchestration (what is read, what is decided, what is called) and not the amps calculation.
 * The end-to-end calculation is covered by the Quarkus-based PowerControlServiceTest.
 */
public class PowerControlServiceUnitTest {

    private static final ZoneId BRUSSELS = ZoneId.of("Europe/Brussels");
    /** Monday 12:00 -> PEAK */
    private static final ZonedDateTime MONDAY_NOON = ZonedDateTime.of(2026, 11, 2, 12, 0, 0, 0, BRUSSELS);
    /** Saturday 12:00 -> OFF */
    private static final ZonedDateTime SATURDAY_NOON = ZonedDateTime.of(2026, 10, 31, 12, 0, 0, 0, BRUSSELS);

    final ElectricalPowerMeter electricalPowerMeter = mock(ElectricalPowerMeter.class);
    final HomeBatteryPowerMeter homeBatteryPowerMeter = mock(HomeBatteryPowerMeter.class);
    final Inverter inverter = mock(Inverter.class);
    final Charger charger = mock(Charger.class);
    final ConfigService configService = mock(ConfigService.class);
    final NotificationService notificationService = mock(NotificationService.class);
    final PowerCalculator powerCalculator = mock(PowerCalculator.class);
    final PowerPeakService powerPeakService = mock(PowerPeakService.class);
    final EVControlService evControlService = mock(EVControlService.class);
    final DetailedMetricsService detailedMetricsService = mock(DetailedMetricsService.class);
    final OptimalExportChargingService optimalExportChargingService = mock(OptimalExportChargingService.class);
    final BatteryControlService batteryControlService = mock(BatteryControlService.class);
    final homecontrol.metrics.ChargingDecisionLogger chargingDecisionLogger = mock(homecontrol.metrics.ChargingDecisionLogger.class);
    final EVChargingConfigs evChargingConfigs = mock(EVChargingConfigs.class);
    final ElectricVehicle vehicle = mock(ElectricVehicle.class);

    final PowerControlService service = new PowerControlService();

    final EVChargingStrategy exp = new EVChargingStrategy(EVChargingStrategy.Type.EXP);
    final ActivePower activePower = new ActivePower(MONDAY_NOON, -1500, 200, new BigDecimal("229.6"));
    final BatteryPower batteryPower = new BatteryPower(-300, "zero", List.of("charge_allowed", "discharge_allowed"));

    @BeforeEach
    void setup() throws Exception {
        inject("electricalPowerMeter", electricalPowerMeter);
        inject("homeBatteryPowerMeter", homeBatteryPowerMeter);
        inject("inverter", inverter);
        inject("charger", charger);
        inject("configService", configService);
        inject("notificationService", notificationService);
        inject("powerCalculator", powerCalculator);
        inject("powerPeakService", powerPeakService);
        inject("evControlService", evControlService);
        inject("detailedMetricsService", detailedMetricsService);
        inject("optimalExportChargingService", optimalExportChargingService);
        inject("batteryControlService", batteryControlService);
        inject("chargingDecisionLogger", chargingDecisionLogger);
        clockAt(MONDAY_NOON);

        when(configService.getCurrentMode()).thenReturn(Mode.ON);
        when(configService.getMinimumChargingA()).thenReturn(6);
        when(configService.getEVChargingConfigs()).thenReturn(evChargingConfigs);
        when(evChargingConfigs.getEVChargingStrategy(anyInt(), any())).thenReturn(exp);
        when(powerPeakService.getCurrentMonth15minPeak()).thenReturn(2500);

        chargerState(ChargerState.State.InProgress);
        when(vehicle.getName()).thenReturn("Tesla");
        when(evControlService.getConnectedVehicle()).thenReturn(vehicle);
        evState(50, 80);

        when(electricalPowerMeter.getActivePower()).thenReturn(Uni.createFrom().item(activePower));
        when(homeBatteryPowerMeter.getActivePower()).thenReturn(Uni.createFrom().item(batteryPower));
        when(homeBatteryPowerMeter.getCurrentReading()).thenReturn(Uni.createFrom().item(new BatteryMeterReading().setState_of_charge_pct(65)));
        when(inverter.getCurrentYield()).thenReturn(Uni.createFrom().item(3000));
        when(charger.getActivePowerW()).thenReturn(Uni.createFrom().item(1400));
        when(charger.getCurrentChargingAmps()).thenReturn(7);
        calculatedAmps(10);
    }

    @Nested
    class EarlyExits {

        @Test
        void modeOff_onlyReleasesHomeBattery() {
            when(configService.getCurrentMode()).thenReturn(Mode.OFF);

            service.controlEVCharging();

            verify(batteryControlService).onChargeEvent(ChargeEvent.NO_CHARGING);
            verifyNoInteractions(charger, evControlService, electricalPowerMeter, powerCalculator, notificationService);
        }

        @Test
        void chargerNotConnected_releasesHomeBatteryWithoutReadingMeters() {
            chargerState(ChargerState.State.NotConnected);

            service.controlEVCharging();

            verify(evControlService).handleChargerState(any());
            verify(batteryControlService).onChargeEvent(ChargeEvent.NO_CHARGING);
            verify(evControlService, never()).changeCharging(anyInt(), anyInt());
            verifyNoInteractions(electricalPowerMeter, inverter, powerCalculator);
        }

        @Test
        void waitingForTag_releasesHomeBatteryWithoutChangingCharging() throws EVException {
            when(evControlService.isWaitingForTag()).thenReturn(true);

            service.controlEVCharging();

            verify(batteryControlService).onChargeEvent(ChargeEvent.NO_CHARGING);
            verify(evControlService, never()).changeCharging(anyInt(), anyInt());
            verify(evControlService, never()).getCurrentState(any());
            verifyNoInteractions(electricalPowerMeter, inverter, powerCalculator, notificationService);
        }

        @Test
        void chargerStateIsPassedToEVControlServiceEveryCycle() {
            ChargerState state = chargerState(ChargerState.State.Waiting);

            service.controlEVCharging();

            verify(charger).getCurrentState(StateRefresh.REFRESH_ALWAYS);
            verify(evControlService).handleChargerState(same(state));
        }
    }

    @Nested
    class ChargeLimit {

        @Test
        void atLimit_notifiesAndReleasesHomeBatteryWithoutChangingCharging() throws EVException {
            evState(80, 80);

            service.controlEVCharging();

            verify(notificationService).sendNotification(NotificationType.IMPORTANT, "Tesla fully charged");
            verify(batteryControlService).onChargeEvent(ChargeEvent.NO_CHARGING);
            verify(evControlService, never()).changeCharging(anyInt(), anyInt());
            verifyNoInteractions(powerCalculator);
        }

        @Test
        void aboveLimit_isTreatedAsAtLimit() throws EVException {
            evState(85, 80);

            service.controlEVCharging();

            verify(notificationService).sendNotification(NotificationType.IMPORTANT, "Tesla fully charged");
            verifyNoInteractions(powerCalculator);
        }

        @Test
        void oneBelowLimit_keepsCharging() throws EVException {
            evState(79, 80);

            service.controlEVCharging();

            verify(evControlService).changeCharging(10, 230);
            verifyNoInteractions(notificationService);
        }

        @Test
        void fullyChargedIsNotifiedOnlyOnce() throws EVException {
            evState(80, 80);

            service.controlEVCharging();
            service.controlEVCharging();
            service.controlEVCharging();

            verify(notificationService, times(1)).sendNotification(NotificationType.IMPORTANT, "Tesla fully charged");
        }

        @Test
        void unplugResetsTheNotification() throws EVException {
            evState(80, 80);
            service.controlEVCharging();

            chargerState(ChargerState.State.NotConnected);
            service.controlEVCharging();

            chargerState(ChargerState.State.InProgress);
            service.controlEVCharging();

            verify(notificationService, times(2)).sendNotification(NotificationType.IMPORTANT, "Tesla fully charged");
        }

        @Test
        void otherVehicleWithoutUnplugSeen_isNotifiedToo() throws EVException {
            evState(80, 80);
            service.controlEVCharging();

            when(vehicle.getName()).thenReturn("Volvo");
            service.controlEVCharging();

            verify(notificationService).sendNotification(NotificationType.IMPORTANT, "Tesla fully charged");
            verify(notificationService).sendNotification(NotificationType.IMPORTANT, "Volvo fully charged");
        }

        /** Current behaviour: only unplugging or another vehicle resets it, so reaching a raised limit is not notified. */
        @Test
        void raisedLimitReachedWithoutUnplug_isNotNotifiedAgain() throws EVException {
            evState(80, 80);
            service.controlEVCharging();

            evState(80, 90);
            service.controlEVCharging();
            evState(90, 90);
            service.controlEVCharging();

            verify(notificationService, times(1)).sendNotification(eq(NotificationType.IMPORTANT), anyString());
        }
    }

    @Nested
    class StrategySelection {

        @Test
        void usesBatteryLevelAndPeakTime() throws EVException {
            evState(42, 80);

            service.controlEVCharging();

            verify(evChargingConfigs).getEVChargingStrategy(42, TimeType.PEAK);
        }

        @Test
        void weekendIsOffPeak() {
            clockAt(SATURDAY_NOON);

            service.controlEVCharging();

            verify(evChargingConfigs).getEVChargingStrategy(50, TimeType.OFF);
        }

        @Test
        void unknownVehicle_usesBatteryLevelZero() throws EVException {
            when(evControlService.getCurrentState(any())).thenReturn(null);

            service.controlEVCharging();

            verify(evChargingConfigs).getEVChargingStrategy(0, TimeType.PEAK);
            verify(evControlService).changeCharging(10, 230);
            verifyNoInteractions(notificationService);
        }

        @Test
        void vehicleStateIsReadFromCache() throws EVException {
            service.controlEVCharging();

            verify(evControlService).getCurrentState(StateRefresh.CACHED);
        }
    }

    @Nested
    class Calculation {

        @Test
        void passesAllReadingsToCalculator() {
            service.controlEVCharging();

            verify(powerCalculator).calculateOptimalChargingA(
                    same(exp), same(activePower), eq(-300), eq(65), eq(2500), eq(3000), eq(1400), eq(7), eq(6),
                    same(optimalExportChargingService));
        }

        @Test
        void logsTheCalculatorDecision() {
            ChargingDecision decision = new ChargingDecision("2026-10-26T12:00:00+01:00", "EXP", -1500, 200, 1400, 3000, -300, 65, 2500, 0, 230, 7, 6, 7, "charge from export", null, null);
            when(powerCalculator.getLastDecision()).thenReturn(decision);

            service.controlEVCharging();

            verify(chargingDecisionLogger).log(same(decision));
        }

        @Test
        void noDecisionNothingLogged() {
            service.controlEVCharging();

            verify(chargingDecisionLogger, never()).log(any());
        }

        @Test
        void batteryPowerIsHandedToBatteryControlBeforeCalculating() {
            service.controlEVCharging();

            InOrder inOrder = inOrder(batteryControlService, powerCalculator);
            inOrder.verify(batteryControlService).set(same(batteryPower));
            inOrder.verify(powerCalculator).calculateOptimalChargingA(any(), any(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), any());
        }

        @Test
        void appliesCalculatedAmpsWithRoundedVoltage() {
            calculatedAmps(13);

            service.controlEVCharging();

            verify(evControlService).changeCharging(13, 230); // 229.6V -> 230
        }

        @Test
        void voltageRoundsHalfUp() {
            when(electricalPowerMeter.getActivePower()).thenReturn(Uni.createFrom().item(
                    new ActivePower(MONDAY_NOON, 0, 0, new BigDecimal("228.5"))));

            service.controlEVCharging();

            verify(evControlService).changeCharging(10, 229);
        }

        @Test
        void zeroAmpsIsStillPassedOn() {
            calculatedAmps(0);

            service.controlEVCharging();

            verify(evControlService).changeCharging(0, 230);
        }
    }

    @Nested
    class HomeBattery {

        @Test
        void exportStrategy_chargesFromPV() {
            service.controlEVCharging();

            verify(batteryControlService).onChargeEvent(ChargeEvent.FROM_PV);
            verify(batteryControlService, never()).enableTemporaryBoost();
        }

        @Test
        void exportOptStrategy_chargesFromPV() {
            strategy(EVChargingStrategy.Type.EXP_OPT1);
            calculatedAmps(0);

            service.controlEVCharging();

            verify(batteryControlService).onChargeEvent(ChargeEvent.FROM_PV);
            verify(batteryControlService, never()).enableTemporaryBoost();
        }

        @ParameterizedTest
        @EnumSource(value = EVChargingStrategy.Type.class, names = "MAX.*", mode = EnumSource.Mode.MATCH_ALL)
        void maxStrategies_chargeFromGrid(EVChargingStrategy.Type type) {
            strategy(type);

            service.controlEVCharging();

            verify(batteryControlService).onChargeEvent(ChargeEvent.FROM_GRID);
            verify(batteryControlService, never()).enableTemporaryBoost();
        }

        @ParameterizedTest
        @EnumSource(value = EVChargingStrategy.Type.class, names = "MAX.*", mode = EnumSource.Mode.MATCH_ALL)
        void maxStrategiesForcedToStop_boostHomeBatteryBeforeGridEvent(EVChargingStrategy.Type type) {
            strategy(type);
            calculatedAmps(0);

            service.controlEVCharging();

            InOrder inOrder = inOrder(batteryControlService, evControlService);
            inOrder.verify(batteryControlService).enableTemporaryBoost();
            inOrder.verify(batteryControlService).onChargeEvent(ChargeEvent.FROM_GRID);
            inOrder.verify(evControlService).changeCharging(0, 230);
        }
    }

    @Nested
    class Errors {

        @Test
        void meterFailure_alertsAndLeavesChargingUntouched() {
            when(electricalPowerMeter.getActivePower()).thenReturn(Uni.createFrom().failure(new RuntimeException("P1 offline")));

            assertDoesNotThrow(service::controlEVCharging);

            verify(notificationService).sendNotification(eq(NotificationType.ERROR), contains("P1 offline"));
            verify(evControlService, never()).changeCharging(anyInt(), anyInt());
            verifyNoInteractions(powerCalculator);
        }

        @Test
        void chargerUnreachable_alerts() {
            when(charger.getCurrentState(any())).thenThrow(new RuntimeException("SEMP read failed"));

            assertDoesNotThrow(service::controlEVCharging);

            verify(notificationService).sendNotification(eq(NotificationType.ERROR), contains("SEMP read failed"));
            verifyNoInteractions(batteryControlService);
        }

        @Test
        void teslaConflict409_isNotAlerted() throws EVException {
            when(evControlService.getCurrentState(any())).thenThrow(new EVException(new TeslaException(409, "vehicle unavailable")));

            assertDoesNotThrow(service::controlEVCharging);

            verifyNoInteractions(notificationService);
            verify(evControlService, never()).changeCharging(anyInt(), anyInt());
        }

        @Test
        void otherTeslaError_isAlerted() throws EVException {
            when(evControlService.getCurrentState(any())).thenThrow(new EVException(new TeslaException(500, "server error")));

            service.controlEVCharging();

            verify(notificationService).sendNotification(eq(NotificationType.ERROR), anyString());
        }

        @Test
        void calculatorFailure_alerts() {
            when(powerCalculator.calculateOptimalChargingA(any(), any(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), any()))
                    .thenThrow(new IllegalStateException("boom"));

            service.controlEVCharging();

            verify(notificationService).sendNotification(eq(NotificationType.ERROR), contains("boom"));
            verify(evControlService, never()).changeCharging(anyInt(), anyInt());
        }

        @Test
        void exceptionWithoutStackTrace_isAlerted() {
            RuntimeException noTrace = new RuntimeException("no trace");
            noTrace.setStackTrace(new StackTraceElement[0]);
            // thenAnswer, not thenThrow: Mockito's thenThrow refills the stack trace
            when(charger.getCurrentState(any())).thenAnswer(i -> { throw noTrace; });

            assertDoesNotThrow(service::controlEVCharging);

            verify(notificationService).sendNotification(eq(NotificationType.ERROR), contains("no trace"));
        }
    }

    @Nested
    class FailSafe {

        @BeforeEach
        void setup() {
            when(configService.getFailSafeChargingA()).thenReturn(6);
            when(evControlService.applyFailSafe()).thenReturn(true);
        }

        @Test
        void singleFailure_doesNotApplyFailSafe() {
            meterOffline();
            service.controlEVCharging();
            verify(evControlService, never()).applyFailSafe();
        }

        @Test
        void secondFailureInARow_appliesFailSafeAndNotifies() {
            meterOffline();
            service.controlEVCharging();
            service.controlEVCharging();
            verify(evControlService).applyFailSafe();
            verify(notificationService).sendNotification(eq(NotificationType.WARNING), contains("limited to 6A"));
        }

        @Test
        void successInBetween_resetsTheCount() {
            meterOffline();
            service.controlEVCharging();
            when(electricalPowerMeter.getActivePower()).thenReturn(Uni.createFrom().item(activePower));
            service.controlEVCharging();
            meterOffline();
            service.controlEVCharging();
            verify(evControlService, never()).applyFailSafe();
        }

        @Test
        void nothingChanged_doesNotNotify() {
            when(evControlService.applyFailSafe()).thenReturn(false);
            meterOffline();
            service.controlEVCharging();
            service.controlEVCharging();
            verify(notificationService, never()).sendNotification(eq(NotificationType.WARNING), anyString());
        }

        @Test
        void failSafeFails_isRetriedNextCycle() {
            when(evControlService.applyFailSafe()).thenThrow(new RuntimeException("charger offline"));
            meterOffline();
            service.controlEVCharging();
            assertDoesNotThrow(service::controlEVCharging);
            assertDoesNotThrow(service::controlEVCharging);
            verify(evControlService, times(2)).applyFailSafe();
        }

        @Test
        void switchedOffDuringFailingCycle_leavesChargerAlone() {
            meterOffline();
            service.controlEVCharging();
            when(configService.getCurrentMode()).thenReturn(Mode.ON, Mode.OFF);
            service.controlEVCharging();
            verify(evControlService, never()).applyFailSafe();
        }

        private void meterOffline() {
            when(electricalPowerMeter.getActivePower()).thenReturn(Uni.createFrom().failure(new RuntimeException("P1 offline")));
        }
    }

    @Test
    void refreshChargerState_delegatesToEVControlService() {
        ChargerState state = chargerState(ChargerState.State.Waiting);
        when(evControlService.handleChargerState(state)).thenReturn(true);

        assertTrue(service.refreshChargerState());
        verify(charger).getCurrentState(StateRefresh.REFRESH_ALWAYS);
    }

    // --- helpers ------------------------------------------------------------

    private void inject(String field, Object value) throws ReflectiveOperationException {
        Field f = PowerControlService.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(service, value);
    }

    private void clockAt(ZonedDateTime time) {
        try {
            inject("clock", Clock.fixed(time.toInstant(), BRUSSELS));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private ChargerState chargerState(ChargerState.State state) {
        ChargerState s = new ChargerState().setState(state).setTimestamp(MONDAY_NOON);
        when(charger.getCurrentState(any())).thenReturn(s);
        return s;
    }

    private void evState(int batteryLevel, int chargeLimit) throws EVException {
        EVState s = new EVState();
        s.setBattery_level(batteryLevel);
        s.setCharge_limit_soc(chargeLimit);
        when(evControlService.getCurrentState(any())).thenReturn(s);
    }

    private void strategy(EVChargingStrategy.Type type) {
        when(evChargingConfigs.getEVChargingStrategy(anyInt(), any())).thenReturn(new EVChargingStrategy(type));
    }

    private void calculatedAmps(int amps) {
        when(powerCalculator.calculateOptimalChargingA(any(), any(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), any()))
                .thenReturn(amps);
    }
}
