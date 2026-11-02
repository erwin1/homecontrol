package homecontrol.services.powercontrol;

import homecontrol.services.config.BatteryMode;
import homecontrol.services.config.ConfigService;
import homecontrol.services.powercontrol.BatteryControlService.ChargeEvent;
import homecontrol.services.powermeter.BatteryPower;
import homecontrol.services.powermeter.HomeBatteryPowerMeter;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

/**
 * Plain unit test (no Quarkus): the service keeps the boost flag and a cached battery reading,
 * so every test needs a fresh instance.
 */
public class BatteryControlServiceTest {

    private static final List<String> ALLOWED = List.of("charge_allowed", "discharge_allowed");
    private static final List<String> BLOCKED = List.of("charge_allowed");

    final ConfigService configService = mock(ConfigService.class);
    final HomeBatteryPowerMeter meter = mock(HomeBatteryPowerMeter.class);

    final BatteryControlService service = new BatteryControlService();

    @BeforeEach
    void setup() throws Exception {
        inject("configService", configService);
        inject("homeBatteryPowerMeter", meter);
        inject("clock", Clock.fixed(Instant.parse("2026-11-02T10:07:00Z"), ZoneId.of("Europe/Brussels")));
        mode(BatteryMode.HOLD_ON_GRID_CHARGING);
        meterReports(ALLOWED);
    }

    @Nested
    class HoldOnGridCharging {

        @Test
        void gridCharging_blocksDischarging() {
            service.onChargeEvent(ChargeEvent.FROM_GRID);
            verify(meter).changePermissions(false, true);
        }

        @Test
        void gridCharging_alreadyBlocked_noCall() {
            meterReports(BLOCKED);
            service.onChargeEvent(ChargeEvent.FROM_GRID);
            verify(meter, never()).changePermissions(anyBoolean(), anyBoolean());
        }

        @Test
        void pvCharging_allowsDischarging() {
            meterReports(BLOCKED);
            service.onChargeEvent(ChargeEvent.FROM_PV);
            verify(meter).changePermissions(true, true);
        }

        @Test
        void pvCharging_alreadyAllowed_noCall() {
            service.onChargeEvent(ChargeEvent.FROM_PV);
            verify(meter, never()).changePermissions(anyBoolean(), anyBoolean());
        }

        @Test
        void noCharging_allowsDischarging() {
            meterReports(BLOCKED);
            service.onChargeEvent(ChargeEvent.NO_CHARGING);
            verify(meter).changePermissions(true, true);
        }
    }

    @Nested
    class ZeroMode {

        @BeforeEach
        void zero() {
            mode(BatteryMode.ZERO);
        }

        @Test
        void gridCharging_neverBlocksDischarging() {
            service.onChargeEvent(ChargeEvent.FROM_GRID);
            verify(meter, never()).changePermissions(anyBoolean(), anyBoolean());
        }

        @Test
        void gridCharging_reallowsBlockedDischarging() {
            meterReports(BLOCKED);
            service.onChargeEvent(ChargeEvent.FROM_GRID);
            verify(meter).changePermissions(true, true);
        }

        @Test
        void boostIsIgnored() {
            service.enableTemporaryBoost();

            assertFalse(service.isTemporaryBoostActive());
            verifyNoInteractions(meter);
        }
    }

    @Nested
    class CachedReading {

        @Test
        void usesReadingFromControlLoopWithoutReadingMeter() {
            service.set(new BatteryPower(0, "zero", ALLOWED));

            service.onChargeEvent(ChargeEvent.FROM_GRID);

            verify(meter, never()).getActivePower();
            verify(meter).changePermissions(false, true);
        }

        @Test
        void noReadingYet_readsMeter() {
            service.onChargeEvent(ChargeEvent.FROM_PV);
            verify(meter).getActivePower();
        }

        @Test
        void unchangedPermissions_keepCachedReading() {
            service.onChargeEvent(ChargeEvent.FROM_PV);
            service.onChargeEvent(ChargeEvent.NO_CHARGING);
            service.onChargeEvent(ChargeEvent.FROM_PV);

            verify(meter, times(1)).getActivePower();
        }

        @Test
        void permissionChange_invalidatesCachedReading() {
            service.onChargeEvent(ChargeEvent.FROM_GRID);   // allowed -> block
            meterReports(BLOCKED);
            service.onChargeEvent(ChargeEvent.FROM_GRID);   // re-read: already blocked

            verify(meter, times(2)).getActivePower();
            verify(meter, times(1)).changePermissions(false, true);
        }

        /** Without invalidation a stale "allowed" reading would block again on every cycle. */
        @Test
        void staleReadingIsNotReused_afterBlocking() {
            service.set(new BatteryPower(0, "zero", ALLOWED));
            service.onChargeEvent(ChargeEvent.FROM_GRID);
            meterReports(BLOCKED);

            service.onChargeEvent(ChargeEvent.FROM_GRID);

            verify(meter, times(1)).changePermissions(false, true);
        }
    }

    @Nested
    class TemporaryBoost {

        @Test
        void boost_allowsDischargingAndIsActive() {
            meterReports(BLOCKED);

            service.enableTemporaryBoost();

            assertTrue(service.isTemporaryBoostActive());
            verify(meter).changePermissions(true, true);
        }

        @Test
        void gridChargingDuringBoost_keepsDischargingAllowed() {
            service.enableTemporaryBoost();

            service.onChargeEvent(ChargeEvent.FROM_GRID);

            verify(meter, never()).changePermissions(false, true);
        }

        @Test
        void gridChargingDuringBoost_reallowsIfBlocked() {
            service.enableTemporaryBoost();
            service.set(new BatteryPower(0, "zero", BLOCKED)); // fresh reading from the control loop

            service.onChargeEvent(ChargeEvent.FROM_GRID);

            verify(meter).changePermissions(true, true);
        }

        @Test
        void endWithoutBoost_doesNothing() {
            service.endTemporaryBoost();

            verifyNoInteractions(meter);
        }

        @Test
        void endOfBoost_blocksDischargingAgain() {
            service.enableTemporaryBoost();

            service.endTemporaryBoost();

            assertFalse(service.isTemporaryBoostActive());
            verify(meter).changePermissions(false, true);
        }

        @Test
        void afterBoostEnded_gridChargingBlocksAgain() {
            service.enableTemporaryBoost();
            service.endTemporaryBoost();
            meterReports(ALLOWED); // e.g. re-allowed in between
            clearInvocations(meter);

            service.onChargeEvent(ChargeEvent.FROM_GRID);

            verify(meter).changePermissions(false, true);
        }

        @Test
        void modeSwitchedToZeroDuringBoost_endDoesNotBlock() {
            service.enableTemporaryBoost();
            mode(BatteryMode.ZERO);

            service.endTemporaryBoost();

            assertFalse(service.isTemporaryBoostActive());
            verify(meter, never()).changePermissions(false, true);
        }

        @Test
        void repeatedBoost_endsOnce() {
            service.enableTemporaryBoost();
            service.enableTemporaryBoost();

            service.endTemporaryBoost();
            service.endTemporaryBoost();

            verify(meter, times(1)).changePermissions(false, true);
        }

        /**
         * Current behaviour: the end of a boost blocks discharging even when nothing is charging from
         * the grid any more (e.g. the car was unplugged). The next control loop re-allows it within a minute.
         */
        @Test
        void endOfBoost_blocksEvenWhenNoLongerChargingFromGrid() {
            service.enableTemporaryBoost();
            service.onChargeEvent(ChargeEvent.NO_CHARGING);

            service.endTemporaryBoost();

            verify(meter).changePermissions(false, true);
        }

        @Test
        void boostEndsAtEveryQuarterBoundary() throws NoSuchMethodException {
            Scheduled scheduled = BatteryControlService.class.getDeclaredMethod("endTemporaryBoost").getAnnotation(Scheduled.class);
            assertEquals("0 0,15,30,45 * * * ?", scheduled.cron());
        }
    }

    @Nested
    class Errors {

        /** Current behaviour: a meter failure propagates to the caller (the control loop alerts on it). */
        @Test
        void meterFailure_propagates() {
            when(meter.getActivePower()).thenReturn(Uni.createFrom().failure(new RuntimeException("battery offline")));

            RuntimeException e = assertThrows(RuntimeException.class, () -> service.onChargeEvent(ChargeEvent.FROM_GRID));
            assertEquals("battery offline", e.getMessage());
        }

        /** Current behaviour: the boost flag is cleared before blocking, so a failure leaves discharging allowed until the next grid event. */
        @Test
        void batteryFailureAtEndOfBoost_stillClearsBoost() {
            service.enableTemporaryBoost();
            doThrow(new RuntimeException("battery offline")).when(meter).changePermissions(false, true);

            assertThrows(RuntimeException.class, service::endTemporaryBoost);
            assertFalse(service.isTemporaryBoostActive());
        }

        /** Current behaviour: a reading without permissions crashes. Flip to assertDoesNotThrow if guarded. */
        @Test
        void readingWithoutPermissions_throwsNPE() {
            when(meter.getActivePower()).thenReturn(Uni.createFrom().item(new BatteryPower()));

            assertThrows(NullPointerException.class, () -> service.onChargeEvent(ChargeEvent.FROM_PV));
        }
    }

    // --- helpers ------------------------------------------------------------

    private void inject(String field, Object value) throws ReflectiveOperationException {
        Field f = BatteryControlService.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(service, value);
    }

    private void mode(BatteryMode mode) {
        when(configService.getBatteryMode()).thenReturn(mode);
    }

    private void meterReports(List<String> permissions) {
        when(meter.getActivePower()).thenReturn(Uni.createFrom().item(new BatteryPower(0, "zero", permissions)));
    }
}
