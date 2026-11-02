package homecontrol.services.powercontrol;

import homecontrol.metrics.MetricsLogger;
import homecontrol.services.config.ConfigService;
import homecontrol.services.ev.*;
import homecontrol.services.notications.NotificationService;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import org.junit.jupiter.api.Test;

import java.time.ZonedDateTime;

import static org.mockito.Mockito.*;

@QuarkusTest
public class EVControlServiceTest {
    @InjectMock
    @Named("tesla")
    private ElectricVehicle tesla;
    @InjectMock
    @Named("volvo")
    private ElectricVehicle volvo;
    @InjectMock
    private NotificationService notificationService;
    @InjectMock
    private MetricsLogger metricsLogger;
    @InjectMock
    private ConfigService configService;
    @InjectMock
    private Charger charger;

    @Inject
    private EVControlService evControlService;

    @Test
    public void testChangeCharging1() throws EVException {
        preset(50, 0);
        evControlService.changeCharging(9, 230);
        verify(charger).changeChargingAmps(9, 230);
    }

    @Test
    public void testChangeCharging2() throws EVException {
        preset(50, 2000);
        evControlService.changeCharging(10, 230);
        verify(charger).changeChargingAmps(10, 230);
    }

    @Test
    public void testChangeCharging3() throws EVException {
        preset(50, 2000);
        evControlService.changeCharging(0, 230);
        verify(charger).stopCharging();
    }

    @Test
    public void testChangeCharging4() throws EVException {
        preset(50, 1380);
        evControlService.changeCharging(6, 230);
        verify(charger, never()).stopCharging();
        verify(charger).changeChargingAmps(6, 230);
    }

    @Test
    public void testChangeCharging5() throws EVException {
        preset(50, 1100);
        evControlService.changeCharging(32, 230);
        verify(charger, never()).stopCharging();
        verify(charger).changeChargingAmps(32, 230);
    }

    private void preset(int batteryLevel, int power) throws EVException {
        EVState teslaState = new EVState();
        teslaState.setCharging_state("Connected");
        EVState volvoState = new EVState();
        volvoState.setCharging_state("Disconnected");
        when(tesla.getCurrentState(any())).thenReturn(teslaState);
        when(volvo.getCurrentState(any())).thenReturn(volvoState);
        if (power > 0) {
            evControlService.handleChargerState(new ChargerState().setState(ChargerState.State.InProgress).setTimestamp(ZonedDateTime.now()));
        } else {
            evControlService.handleChargerState(new ChargerState().setState(ChargerState.State.Waiting).setTimestamp(ZonedDateTime.now()));
        }
        when(configService.getMinimumChargingA()).thenReturn(6);
    }

}
