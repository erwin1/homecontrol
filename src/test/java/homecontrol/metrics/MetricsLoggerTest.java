package homecontrol.metrics;

import homecontrol.services.notications.NotificationService;
import homecontrol.services.notications.NotificationType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class MetricsLoggerTest {

    @TempDir
    Path dir;

    @Test
    void usageInLastHourOfTheYear_isKept() throws IOException {
        write("total_power_charger_kwh_2026.csv", "2026-12-31T22:00:00+0100,1000,Tesla\n2026-12-31T23:00:00+0100,3000,Tesla\n");
        write("total_power_charger_kwh_2027.csv", "2027-01-01T00:00:00+0100,7000,none\n");
        write("total_power_import_t2_kwh_2026.csv", "2026-12-31T23:00:00+0100,10.5\n");
        write("total_power_import_t2_kwh_2027.csv", "2027-01-01T00:00:00+0100,12.0\n");

        MetricsLogger logger = create(Optional.of(dir.toString()));

        List<Metrics> charger = logger.getCharger();
        assertEquals(2, charger.size());
        assertEquals("2026-12-31T23:00+01:00[Europe/Brussels]", charger.get(1).getTimestamp().toString());
        assertEquals(0, new BigDecimal(4).compareTo(charger.get(1).getValuet2()));
        assertEquals("Tesla", charger.get(1).getLabel());
        assertEquals(new BigDecimal("1.5"), logger.getGridImport().get(0).getValuet2());
    }

    @Test
    void noDataYet_startsEmpty() {
        for (Optional<String> path : List.of(Optional.of(dir.toString()), Optional.<String>empty())) {
            MetricsLogger logger = create(path);
            assertTrue(logger.getCharger().isEmpty());
            assertTrue(logger.getGridImport().isEmpty());
            assertTrue(logger.getHomeBatteryExport().isEmpty());
        }
    }

    @Test
    void failedReload_keepsPreviousDataAndReloadsTheRest() throws IOException {
        //the file of a past year is not read again
        int year = ZonedDateTime.now(ZoneId.of("Europe/Brussels")).getYear();
        Path pv = write("total_power_pv_kwh_" + year + ".csv", "2026-01-01T00:00:00+0100,1000\n2026-01-01T01:00:00+0100,2000\n");
        MetricsLogger logger = create(Optional.of(dir.toString()));
        assertEquals(1, logger.getPv().size());

        //a directory cannot be read as a file
        Files.delete(pv);
        Files.createDirectory(pv);
        write("battery_power_import_kwh_" + year + ".csv", "2026-01-01T00:00:00+0100,1\n2026-01-01T01:00:00+0100,2\n");
        logger.readFiles(year);

        assertEquals(1, logger.getPv().size());
        assertEquals(1, logger.getHomeBatteryImport().size());
        verify(logger.notificationService).sendNotification(eq(NotificationType.ERROR), contains("Could not read PV"));
    }

    private MetricsLogger create(Optional<String> path) {
        MetricsLogger logger = new MetricsLogger();
        logger.dataPath = path;
        logger.labelIfUnknown = "unknown";
        logger.notificationService = mock(NotificationService.class);
        logger.init();
        return logger;
    }

    private Path write(String name, String content) throws IOException {
        return Files.writeString(dir.resolve(name), content);
    }
}
