package homecontrol.resources;

import homecontrol.services.config.ConfigService;
import homecontrol.services.config.EVChargingStrategy;
import homecontrol.services.config.Mode;
import homecontrol.services.config.PeakStrategy;
import homecontrol.services.config.BatteryMode;
import homecontrol.services.powermeter.ElectricalPowerMeter;
import homecontrol.services.powermeter.MonthlyPowerPeak;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@QuarkusTest
public class ConfigResourceTest {

    @InjectMock
    ConfigService configService;
    @InjectMock
    ElectricalPowerMeter electricalPowerMeter;

    @Inject
    ConfigResource configResource;

    @BeforeEach
    void setup() {
        EVChargingStrategy.Type maxOpt2 = EVChargingStrategy.Type.MAX_OPT2;
        when(configService.getCurrentMode()).thenReturn(Mode.OFF);
        when(configService.getBatteryMode()).thenReturn(BatteryMode.ZERO);
        when(configService.getPeakStrategy()).thenReturn(PeakStrategy.STATIC_LIMITED);
        when(configService.getP1()).thenReturn(maxOpt2);
        when(configService.getP2()).thenReturn(maxOpt2);
        when(configService.getP3()).thenReturn(maxOpt2);
        when(configService.getO1()).thenReturn(maxOpt2);
        when(configService.getO2()).thenReturn(maxOpt2);
        when(configService.getO3()).thenReturn(maxOpt2);
        when(configService.getTariffEntries()).thenReturn(List.of());
        when(configService.getEnabledNotificationTypes()).thenReturn(EnumSet.noneOf(homecontrol.services.notications.NotificationType.class));
        when(electricalPowerMeter.getMonthlyPowerPeak()).thenReturn(new MonthlyPowerPeak(ZonedDateTime.now(), 7124));
    }

    @Test
    void showsTheConfiguredSolarThreshold() {
        when(configService.getMinimumPVYieldMaxOpt2()).thenReturn(750);

        String html = configResource.config().render();

        String select = html.substring(html.indexOf("<select name=\"minimumPVYieldMaxOpt2\""));
        select = select.substring(0, select.indexOf("</select>"));
        assertTrue(select.contains("<option value=\"750\" selected=\"selected\">"), select);
    }

    @Test
    void maxOpt2CanBeSelectedInEverySlot() {
        String html = configResource.config().render();

        assertEquals(6, html.split("<option value=\"MAX_OPT2\" selected=\"selected\">", -1).length - 1);
    }

    @Test
    void savesTheSolarThreshold() {
        EVChargingStrategy.Type exp = EVChargingStrategy.Type.EXP;
        configResource.changeMode(Mode.OFF, PeakStrategy.STATIC_LIMITED, 70, 85, 100, 500, 2, 100, 500, 2, 1000,
                exp, exp, exp, exp, exp, exp, List.of(), BatteryMode.ZERO);

        verify(configService).setMinimumPVYieldMaxOpt2(1000);
        verify(configService, Mockito.times(1)).persist();
    }
}
