package homecontrol.services.powercontrol;

import homecontrol.metrics.MetricsLogger;
import homecontrol.services.config.ConfigService;
import homecontrol.services.config.EVChargingConfigs;
import homecontrol.services.ev.*;
import homecontrol.services.notications.NotificationService;
import homecontrol.services.notications.NotificationType;
import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Plain unit test (no Quarkus): EVControlService is a stateful singleton, so a fresh
 * instance per test keeps storedChargerState / connectedVehicle / currentPowerA isolated.
 */
public class EVControlServiceTest {

    private static final ZonedDateTime T1 = ZonedDateTime.parse("2026-11-02T10:00:00+01:00");
    private static final ZonedDateTime T2 = ZonedDateTime.parse("2026-11-02T12:00:00+01:00");

    @SuppressWarnings("unchecked")
    final Instance<ElectricVehicle> allVehicles = mock(Instance.class);
    final NotificationService notificationService = mock(NotificationService.class);
    final MetricsLogger metricsLogger = mock(MetricsLogger.class);
    final ConfigService configService = mock(ConfigService.class);
    final Charger charger = mock(Charger.class);
    final Clock clock = mock(Clock.class);
    final ElectricVehicle tesla = mock(ElectricVehicle.class);
    final ElectricVehicle volvo = mock(ElectricVehicle.class);

    final EVControlService evControlService = new EVControlService();

    @BeforeEach
    void setup() throws Exception {
        // explicit by field name: Mockito's @InjectMocks also targets the connectedVehicle field
        inject("allVehicles", allVehicles);
        inject("notificationService", notificationService);
        inject("metricsLogger", metricsLogger);
        inject("configService", configService);
        inject("charger", charger);
        inject("clock", clock);
        when(clock.instant()).thenReturn(T1.toInstant());
        when(allVehicles.iterator()).thenAnswer(i -> List.of(tesla, volvo).iterator());
        when(tesla.getName()).thenReturn("Tesla");
        when(volvo.getName()).thenReturn("Volvo");
        when(tesla.isConfigured()).thenReturn(true);
        when(volvo.isConfigured()).thenReturn(true);
        vehicleState(tesla, "Disconnected");
        vehicleState(volvo, "Disconnected");
        when(configService.getMinimumChargingA()).thenReturn(6);
    }

    @Nested
    class StateTransitions {

        @Test
        void firstCallNotConnected_storesStateWithoutDetecting() throws EVException {
            assertFalse(evControlService.handleChargerState(state(ChargerState.State.NotConnected, T1)));

            verify(tesla, never()).getCurrentState(any());
            verify(volvo, never()).getCurrentState(any());
            assertNull(evControlService.getConnectedVehicle());
            verifyNoInteractions(notificationService, charger);
        }

        /** Current behaviour: a vehicle is detected but the call reports "no change". Flip the assertFalse if that is changed. */
        @Test
        void firstCallWhileConnected_detectsVehicleButReturnsFalse() throws EVException {
            vehicleState(volvo, "Connected");

            assertFalse(evControlService.handleChargerState(state(ChargerState.State.Waiting, T1)));

            assertSame(volvo, evControlService.getConnectedVehicle());
            verify(notificationService).sendNotification(NotificationType.IMPORTANT, "Vehicle connected : Volvo");
        }

        @Test
        void replugWhileConnected_newTimestampSameState_redetectsVehicle() throws EVException {
            vehicleState(tesla, "Charging");
            evControlService.handleChargerState(state(ChargerState.State.InProgress, T1));
            assertSame(tesla, evControlService.getConnectedVehicle());

            vehicleState(tesla, "Disconnected");
            vehicleState(volvo, "Charging");
            assertTrue(evControlService.handleChargerState(state(ChargerState.State.InProgress, T2)));

            assertSame(volvo, evControlService.getConnectedVehicle());
            verify(notificationService).sendNotification(NotificationType.IMPORTANT, "Vehicle connected : Volvo");
            verify(charger, never()).stopCharging();
        }

        @Test
        void unplug_stopsChargingAndClearsVehicle() throws EVException {
            vehicleState(tesla, "Charging");
            evControlService.handleChargerState(state(ChargerState.State.InProgress, T1));

            assertTrue(evControlService.handleChargerState(state(ChargerState.State.NotConnected, T1)));

            verify(charger).stopCharging();
            verify(metricsLogger).logEVCharging("STOP", 0);
            assertNull(evControlService.getConnectedVehicle());
            verify(notificationService).sendNotification(NotificationType.IMPORTANT, "Vehicle disconnected");
        }

        @Test
        void unplugWithNewTimestamp_takesUnplugPathNotRedetect() throws EVException {
            vehicleState(tesla, "Charging");
            evControlService.handleChargerState(state(ChargerState.State.Waiting, T1));
            clearInvocations(tesla, volvo, notificationService);

            assertTrue(evControlService.handleChargerState(state(ChargerState.State.NotConnected, T2)));

            verify(charger).stopCharging();
            assertNull(evControlService.getConnectedVehicle());
            verify(tesla, never()).getCurrentState(any());
            verify(volvo, never()).getCurrentState(any());
            verify(notificationService).sendNotification(NotificationType.IMPORTANT, "Vehicle disconnected");
            verify(notificationService, never()).sendNotification(eq(NotificationType.IMPORTANT), startsWith("Vehicle connected"));
        }

        @Test
        void plugIn_sameTimestamp_detectsVehicle() throws EVException {
            evControlService.handleChargerState(state(ChargerState.State.NotConnected, T1));
            vehicleState(volvo, "Connected");

            assertTrue(evControlService.handleChargerState(state(ChargerState.State.Waiting, T1)));

            assertSame(volvo, evControlService.getConnectedVehicle());
            verify(metricsLogger).logEVCharging("VEHICLE_DETECTED_VOLVO", 0);
            verify(metricsLogger).logChargerDataPoint("Volvo");
        }

        @Test
        void changeBetweenConnectedStates_returnsTrueWithoutDetecting() throws EVException {
            vehicleState(volvo, "Connected");
            evControlService.handleChargerState(state(ChargerState.State.Waiting, T1));
            clearInvocations(tesla, volvo, notificationService);

            assertTrue(evControlService.handleChargerState(state(ChargerState.State.InProgress, T1)));

            verify(tesla, never()).getCurrentState(any());
            verify(volvo, never()).getCurrentState(any());
            verifyNoInteractions(notificationService);
            assertSame(volvo, evControlService.getConnectedVehicle());
        }

        @Test
        void noChange_returnsFalseWithoutSideEffects() throws EVException {
            vehicleState(volvo, "Connected");
            evControlService.handleChargerState(state(ChargerState.State.Waiting, T1));
            clearInvocations(tesla, volvo, notificationService, metricsLogger);

            assertFalse(evControlService.handleChargerState(state(ChargerState.State.Waiting, T1)));

            verify(tesla, never()).getCurrentState(any());
            verify(volvo, never()).getCurrentState(any());
            verifyNoInteractions(notificationService, metricsLogger, charger);
        }

        /** Current behaviour: a state without timestamp crashes once a state is stored. Flip to assertDoesNotThrow if guarded. */
        @Test
        void nullTimestampAfterStoredState_throwsNPE() {
            evControlService.handleChargerState(state(ChargerState.State.NotConnected, null));

            assertThrows(NullPointerException.class,
                    () -> evControlService.handleChargerState(state(ChargerState.State.Waiting, T1)));
        }
    }

    @Nested
    class VehicleDetection {

        @Test
        void singleConnectedVehicle_isSelected() throws EVException {
            vehicleState(volvo, "Connected");

            evControlService.handleChargerState(state(ChargerState.State.Waiting, T1));

            assertSame(volvo, evControlService.getConnectedVehicle());
            assertSame(volvo.getCurrentState(StateRefresh.CACHED), evControlService.getCurrentState(StateRefresh.CACHED));
            verify(notificationService, never()).sendNotification(eq(NotificationType.ERROR), anyString());
        }

        @Test
        void noConnectedVehicle_fallsBackToOther() {
            evControlService.handleChargerState(state(ChargerState.State.Waiting, T1));

            assertInstanceOf(OtherElectricVehicle.class, evControlService.getConnectedVehicle());
            verify(metricsLogger).logEVCharging("VEHICLE_DETECTED_OTHER", 0);
            verify(metricsLogger).logChargerDataPoint("Other");
            verify(notificationService).sendNotification(NotificationType.IMPORTANT, "Vehicle connected : Other");
        }

        @Test
        void twoConnectedVehicles_selectsFirstAndReportsConflict() throws EVException {
            vehicleState(tesla, "Connected");
            vehicleState(volvo, "Charging");

            evControlService.handleChargerState(state(ChargerState.State.Waiting, T1));

            assertSame(tesla, evControlService.getConnectedVehicle());
            verify(notificationService).sendNotification(NotificationType.ERROR,
                    "Detect Vehicle Conflict: More than 1 vehicle connected. Selected Tesla");
        }

        @Test
        void vehicleThrowingEVException_isSkippedAndReported() throws EVException {
            when(tesla.getCurrentState(any())).thenThrow(new EVException("offline"));
            vehicleState(volvo, "Connected");

            evControlService.handleChargerState(state(ChargerState.State.Waiting, T1));

            assertSame(volvo, evControlService.getConnectedVehicle());
            verify(notificationService).sendNotification(eq(NotificationType.ERROR), startsWith("Detect Vehicle: error contacting Tesla"));
        }

        @Test
        void unconfiguredVehicle_isNeverQueried() throws EVException {
            when(tesla.isConfigured()).thenReturn(false);
            vehicleState(volvo, "Connected");

            evControlService.handleChargerState(state(ChargerState.State.Waiting, T1));

            verify(tesla, never()).getCurrentState(any());
            assertSame(volvo, evControlService.getConnectedVehicle());
        }

        /** Current behaviour: only EVException is caught. Flip to assertDoesNotThrow if guarded. */
        @Test
        void vehicleReturningNullChargingState_throwsNPE() throws EVException {
            when(tesla.getCurrentState(any())).thenReturn(new EVState());

            assertThrows(NullPointerException.class,
                    () -> evControlService.handleChargerState(state(ChargerState.State.Waiting, T1)));
        }
    }

    @Nested
    class ConnectedNotification {

        @Test
        void targetBelowMaxCharging_warns() throws EVException {
            connectVolvo(42, 60, 70);
            verify(notificationService).sendNotification(NotificationType.IMPORTANT, "Vehicle connected : Volvo\nBattery 42%, maximum charging up to 70%"
                    + "\nWarning: the car's own limit is 60%, so it will stop charging sooner");
        }

        @Test
        void targetEqualToMaxCharging_doesNotWarn() throws EVException {
            connectVolvo(42, 70, 70);
            verify(notificationService).sendNotification(NotificationType.IMPORTANT, "Vehicle connected : Volvo\nBattery 42%, maximum charging up to 70%");
        }

        @Test
        void batteryAtOrAboveMaxCharging_saysItDoesNotApply() throws EVException {
            connectVolvo(70, 90, 70);
            verify(notificationService).sendNotification(NotificationType.IMPORTANT,
                    "Vehicle connected : Volvo\nBattery 70%, no maximum charging (only below 70%), car limit 90%");
        }

        @Test
        void batteryJustBelowMaxCharging_showsTheConfiguredLevel() throws EVException {
            connectVolvo(69, 90, 70);
            verify(notificationService).sendNotification(NotificationType.IMPORTANT,
                    "Vehicle connected : Volvo\nBattery 69%, maximum charging up to 70%");
        }

        @Test
        void noMaxCharging_showsTheCarLimit() throws EVException {
            connectVolvo(42, 50, 0);
            verify(notificationService).sendNotification(NotificationType.IMPORTANT, "Vehicle connected : Volvo\nBattery 42%, car limit 50%");
        }

        @Test
        void vehicleSelectedByTagWithHigherTarget_showsOnlyTheConfiguredLevel() throws EVException {
            when(volvo.getTags()).thenReturn(List.of("6C3DC05F"));
            connectVolvo(42, 80, 70);
            verify(notificationService).sendNotification(NotificationType.IMPORTANT, "Vehicle connected : Volvo\nBattery 42%, maximum charging up to 70%");
        }

        private void connectVolvo(int level, int target, int maxChargingLevel) throws EVException {
            EVChargingConfigs configs = mock(EVChargingConfigs.class);
            when(configs.getMaxChargingLevel()).thenReturn(maxChargingLevel);
            when(configService.getEVChargingConfigs()).thenReturn(configs);
            EVState s = new EVState();
            s.setCharging_state("Connected");
            s.setBattery_level(level);
            s.setCharge_limit_soc(target);
            when(volvo.getCurrentState(any())).thenReturn(s);
            evControlService.handleChargerState(state(ChargerState.State.Waiting, T1).setVehicleTag("6C3DC05F"));
        }
    }

    @Nested
    class VehicleTags {

        @BeforeEach
        void setup() {
            when(tesla.getTags()).thenReturn(List.of("1D03C73D010003"));
            when(volvo.getTags()).thenReturn(List.of("other", "6c3dc05f"));
        }

        @Test
        void tagSelectsVehicleWithoutAskingTheOthers() throws EVException {
            vehicleState(tesla, "Connected");

            evControlService.handleChargerState(tagged(T1, 8, "6C3DC05F"));

            assertSame(volvo, evControlService.getConnectedVehicle());
            verify(volvo).getCurrentState(StateRefresh.REFRESH_ALWAYS);
            verify(tesla, never()).getCurrentState(any());
        }

        @Test
        void unknownTag_fallsBackToDetection() throws EVException {
            vehicleState(tesla, "Connected");
            evControlService.handleChargerState(tagged(T1, 8, "FFFF"));
            assertSame(tesla, evControlService.getConnectedVehicle());
        }

        @Test
        void tagOfUnconfiguredVehicle_fallsBackToDetection() throws EVException {
            when(volvo.isConfigured()).thenReturn(false);
            vehicleState(tesla, "Connected");
            evControlService.handleChargerState(tagged(T1, 8, "6C3DC05F"));
            assertSame(tesla, evControlService.getConnectedVehicle());
        }

        @Test
        void swapWithoutUnplugSeen_stopsFirstAndSelectsNewVehicle() {
            evControlService.handleChargerState(tagged(T1, 8, "6C3DC05F"));
            evControlService.changeCharging(16, 230);

            assertTrue(evControlService.handleChargerState(tagged(T2, 9, "1D03C73D010003")));
            verify(charger).stopCharging();
            assertSame(tesla, evControlService.getConnectedVehicle());

            evControlService.changeCharging(16, 230);
            verify(charger, times(2)).changeChargingAmps(16, 230);
        }

        @Test
        void failedStopOnSwap_isRetriedNextCycle() {
            evControlService.handleChargerState(tagged(T1, 8, "6C3DC05F"));
            doThrow(new RuntimeException("timeout")).doNothing().when(charger).stopCharging();

            assertThrows(RuntimeException.class, () -> evControlService.handleChargerState(tagged(T2, 9, "1D03C73D010003")));
            evControlService.handleChargerState(tagged(T2, 9, "1D03C73D010003"));

            verify(charger, times(2)).stopCharging();
            assertSame(tesla, evControlService.getConnectedVehicle());
        }

        @Test
        void lateTagOfAnotherVehicle_correctsTheDetectionWithoutStopping() throws EVException {
            vehicleState(volvo, "Connected");
            evControlService.handleChargerState(state(ChargerState.State.Waiting, T1));
            assertSame(volvo, evControlService.getConnectedVehicle());

            evControlService.handleChargerState(tagged(T1, 9, "1D03C73D010003"));

            assertSame(tesla, evControlService.getConnectedVehicle());
            verify(charger, never()).stopCharging();
        }

        @Test
        void lateTagOfTheDetectedVehicle_isNotNotifiedAgain() throws EVException {
            vehicleState(volvo, "Connected");
            evControlService.handleChargerState(state(ChargerState.State.Waiting, T1));
            evControlService.handleChargerState(tagged(T1, 9, "6C3DC05F"));
            verify(notificationService, times(1)).sendNotification(NotificationType.IMPORTANT, "Vehicle connected : Volvo");
        }

        @Test
        void unreachableTaggedVehicle_isKeptButItsStateIsUnknown() throws EVException {
            when(tesla.getCurrentState(any())).thenThrow(new EVException("offline"));

            evControlService.handleChargerState(tagged(T1, 9, "1D03C73D010003"));

            assertSame(tesla, evControlService.getConnectedVehicle());
            assertNull(evControlService.getCurrentState(StateRefresh.CACHED));
        }

        @Test
        void waitingForTag_doesNotContactAnyVehicle() throws EVException {
            evControlService.handleChargerState(state(ChargerState.State.NotConnected, T1));
            evControlService.handleChargerState(waiting(T2));
            evControlService.handleChargerState(waiting(T2));

            assertTrue(evControlService.isWaitingForTag());
            assertNull(evControlService.getConnectedVehicle());
            verify(tesla, never()).getCurrentState(any());
            verify(volvo, never()).getCurrentState(any());
            verifyNoInteractions(notificationService);

            evControlService.handleChargerState(tagged(T2, 9, "6C3DC05F"));

            assertFalse(evControlService.isWaitingForTag());
            assertSame(volvo, evControlService.getConnectedVehicle());
            verify(tesla, never()).getCurrentState(any());
        }

        @Test
        void tagNotScanned_isRemindedOncePerPlugIn() {
            plugInAndForgetTag();
            plugInAndForgetTag();
            verify(notificationService, times(2)).sendNotification(eq(NotificationType.IMPORTANT), contains("no tag scanned"));
        }

        @Test
        void scanWithNewTimestamp_selectsOnlyTheTaggedVehicle() throws EVException {
            evControlService.handleChargerState(state(ChargerState.State.NotConnected, T1));
            evControlService.handleChargerState(waiting(T2));

            evControlService.handleChargerState(state(ChargerState.State.Waiting, T2.plusMinutes(1))
                    .setSessionNumber(12L).setVehicleTag("6C3DC05F"));

            assertFalse(evControlService.isWaitingForTag());
            assertSame(volvo, evControlService.getConnectedVehicle());
            verify(tesla, never()).getCurrentState(any());
            verifyNoInteractions(charger);
        }

        @Test
        void tagNotScanned_isNotRemindedTooEarly() {
            evControlService.handleChargerState(waiting(T1));
            when(clock.instant()).thenReturn(T1.toInstant().plusSeconds(119));
            evControlService.handleChargerState(waiting(T1));
            verifyNoInteractions(notificationService);
        }

        private void plugInAndForgetTag() {
            Instant start = T1.toInstant();
            evControlService.handleChargerState(state(ChargerState.State.NotConnected, T1));
            for (int second : new int[]{0, 60, 119, 120, 180, 240}) {
                when(clock.instant()).thenReturn(start.plusSeconds(second));
                evControlService.handleChargerState(waiting(T1));
            }
            evControlService.handleChargerState(state(ChargerState.State.NotConnected, T1));
            assertFalse(evControlService.isWaitingForTag());
        }

        @Test
        void noTagExpectedAnymore_fallsBackToDetection() throws EVException {
            vehicleState(tesla, "Connected");
            evControlService.handleChargerState(waiting(T1));
            evControlService.handleChargerState(state(ChargerState.State.Waiting, T1));
            assertSame(tesla, evControlService.getConnectedVehicle());
            assertFalse(evControlService.isWaitingForTag());
        }

        @Test
        void waitingAfterDetection_keepsTheDetectedVehicle() throws EVException {
            vehicleState(tesla, "Connected");
            evControlService.handleChargerState(state(ChargerState.State.Waiting, T1));
            evControlService.handleChargerState(waiting(T1));
            assertSame(tesla, evControlService.getConnectedVehicle());
            assertFalse(evControlService.isWaitingForTag());
        }

        private ChargerState waiting(ZonedDateTime timestamp) {
            return state(ChargerState.State.Waiting, timestamp).setWaitingForTag(true);
        }

        private ChargerState tagged(ZonedDateTime timestamp, long sessionNumber, String tag) {
            return state(ChargerState.State.InProgress, timestamp).setSessionNumber(sessionNumber).setVehicleTag(tag);
        }
    }

    @Nested
    class ChangeCharging {

        @Test
        void startCharging() {
            connect(ChargerState.State.Waiting);
            evControlService.changeCharging(9, 230);
            verify(charger).changeChargingAmps(9, 230);
            verify(metricsLogger).logEVCharging("CHANGEAMPS", 9);
        }

        @Test
        void changeAmpsWhileCharging() {
            connect(ChargerState.State.InProgress);
            evControlService.changeCharging(10, 230);
            verify(charger).changeChargingAmps(10, 230);
        }

        @Test
        void sameAmpsTwice_onlySentOnce() {
            connect(ChargerState.State.Waiting);
            evControlService.changeCharging(10, 230);
            evControlService.changeCharging(10, 230);
            verify(charger, times(1)).changeChargingAmps(10, 230);
        }

        @Test
        void zeroAmpsWhileInProgress_stopsCharging() {
            connect(ChargerState.State.InProgress);
            evControlService.changeCharging(0, 230);
            verify(charger).stopCharging();
            verify(charger, never()).changeChargingAmps(anyInt(), anyInt());
        }

        @Test
        void belowMinimumWhileWaitingAndNeverStarted_doesNothing() {
            connect(ChargerState.State.Waiting);
            evControlService.changeCharging(5, 230);
            verifyNoInteractions(charger);
        }

        @Test
        void belowMinimumAfterStarting_stopsCharging() {
            connect(ChargerState.State.Waiting);
            evControlService.changeCharging(10, 230);
            evControlService.changeCharging(5, 230);
            verify(charger).stopCharging();
        }

        @Test
        void atMinimum_charges() {
            connect(ChargerState.State.InProgress);
            evControlService.changeCharging(6, 230);
            verify(charger, never()).stopCharging();
            verify(charger).changeChargingAmps(6, 230);
        }

        @Test
        void maxAmps_charges() {
            connect(ChargerState.State.InProgress);
            evControlService.changeCharging(32, 230);
            verify(charger, never()).stopCharging();
            verify(charger).changeChargingAmps(32, 230);
        }

        @Test
        void unplugResetsAmps_soSameAmpsAreSentAgainAfterReplug() {
            connect(ChargerState.State.InProgress);
            evControlService.changeCharging(10, 230);

            evControlService.handleChargerState(state(ChargerState.State.NotConnected, T1));
            evControlService.handleChargerState(state(ChargerState.State.Waiting, T2));
            evControlService.changeCharging(10, 230);

            verify(charger, times(2)).changeChargingAmps(10, 230);
        }

        @Test
        void firstStateInProgress_zeroAmpsStopsEvenWithoutPreviousChange() {
            connect(ChargerState.State.InProgress);
            evControlService.changeCharging(0, 230);
            verify(charger).stopCharging();
        }

        @Test
        void failedChange_isSentAgainEvenForThePreviousAmps() {
            connect(ChargerState.State.InProgress);
            evControlService.changeCharging(10, 230);
            doThrow(new RuntimeException("timeout")).when(charger).changeChargingAmps(20, 230);
            assertThrows(RuntimeException.class, () -> evControlService.changeCharging(20, 230));

            evControlService.changeCharging(10, 230);

            verify(charger, times(2)).changeChargingAmps(10, 230);
        }

        @Test
        void releaseCharger_soSameAmpsAreSentAgainAfterwards() {
            connect(ChargerState.State.InProgress);
            evControlService.changeCharging(10, 230);
            evControlService.releaseCharger();
            evControlService.changeCharging(10, 230);

            verify(charger).changeChargingAmps(32, 230);
            verify(charger, times(2)).changeChargingAmps(10, 230);
        }
    }

    @Nested
    class FailSafe {

        @BeforeEach
        void setup() {
            when(configService.getFailSafeChargingA()).thenReturn(8);
        }

        @Test
        void higherCurrent_isLoweredOnce() {
            connect(ChargerState.State.InProgress);
            evControlService.changeCharging(32, 230);
            assertTrue(evControlService.applyFailSafe());
            assertFalse(evControlService.applyFailSafe());
            verify(charger, times(1)).changeChargingAmps(8, 230);
        }

        @Test
        void lowerCurrent_isNotRaised() {
            connect(ChargerState.State.InProgress);
            evControlService.changeCharging(6, 230);
            assertFalse(evControlService.applyFailSafe());
            verify(charger, never()).changeChargingAmps(8, 230);
        }

        @Test
        void notCharging_isNotStarted() {
            connect(ChargerState.State.Waiting);
            assertFalse(evControlService.applyFailSafe());
            verifyNoInteractions(charger);
        }

        @Test
        void chargingAtUnknownCurrentAfterRestart_isLimited() {
            connect(ChargerState.State.InProgress);
            assertTrue(evControlService.applyFailSafe());
            verify(charger).changeChargingAmps(8, 230);
        }

        @Test
        void unconfirmedChange_isLimitedEvenIfPreviousCurrentWasLower() {
            connect(ChargerState.State.InProgress);
            evControlService.changeCharging(6, 230);
            doThrow(new RuntimeException("timeout")).when(charger).changeChargingAmps(32, 230);
            assertThrows(RuntimeException.class, () -> evControlService.changeCharging(32, 230));
            assertTrue(evControlService.applyFailSafe());
            verify(charger).changeChargingAmps(8, 230);
        }

        @Test
        void zero_stopsCharging() {
            when(configService.getFailSafeChargingA()).thenReturn(0);
            connect(ChargerState.State.InProgress);
            evControlService.changeCharging(16, 230);
            assertTrue(evControlService.applyFailSafe());
            verify(charger).stopCharging();
        }
    }

    private void connect(ChargerState.State chargerState) {
        evControlService.handleChargerState(state(chargerState, T1));
    }

    private void inject(String field, Object value) throws ReflectiveOperationException {
        Field f = EVControlService.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(evControlService, value);
    }

    private static ChargerState state(ChargerState.State state, ZonedDateTime timestamp) {
        return new ChargerState().setState(state).setTimestamp(timestamp);
    }

    private static void vehicleState(ElectricVehicle ev, String chargingState) throws EVException {
        EVState s = new EVState();
        s.setCharging_state(chargingState);
        when(ev.getCurrentState(any())).thenReturn(s);
    }
}
