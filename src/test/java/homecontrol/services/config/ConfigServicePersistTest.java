package homecontrol.services.config;

import homecontrol.services.notications.NotificationType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

public class ConfigServicePersistTest {

    @TempDir
    Path dir;

    private final ConfigService config = new ConfigService();

    @BeforeEach
    void setup() {
        config.configFile = dir.resolve("application.properties");
        config.setCurrentMode(Mode.ON);
        config.setBatteryLevelX(60);
        config.setMinimumPVYieldMaxOpt2(750);
        config.setP1(EVChargingStrategy.Type.MAX_OPT);
        config.setEnabledNotificationTypes(EnumSet.of(NotificationType.ERROR));
        config.setTariff(LocalDate.parse("2026-04-01"), new BigDecimal("31.91"));
    }

    @Test
    void updatesSettingsAndKeepsUnknownOnes() throws IOException {
        Files.writeString(config.configFile, "mode=OFF\nbatteryLevelX=70\nchargerName=tëst\ntariff.2020-01-01=1\n");

        config.persist();

        Properties saved = new Properties();
        try (Reader reader = Files.newBufferedReader(config.configFile)) {
            saved.load(reader);
        }
        assertEquals("ON", saved.getProperty("mode"));
        assertEquals("60", saved.getProperty("batteryLevelX"));
        assertEquals("750", saved.getProperty("minimumPVYieldMaxOpt2"));
        assertEquals("MAX_OPT", saved.getProperty("p1"));
        assertEquals("ERROR", saved.getProperty("enabledNotificationTypes"));
        assertEquals("tëst", saved.getProperty("chargerName"));
        assertEquals("31.91", saved.getProperty("tariff.2026-04-01"));
        assertNull(saved.getProperty("tariff.2020-01-01"));
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(List.of(config.configFile), files.toList(), "no temporary file left behind");
        }
    }

    @Test
    void failedWrite_leavesExistingFileUntouched() throws IOException {
        Files.writeString(config.configFile, "mode=OFF\n");
        //a directory in place of the temporary file makes writing fail
        Files.createDirectory(dir.resolve("application.properties.tmp"));

        assertThrows(RuntimeException.class, config::persist);

        assertEquals("mode=OFF\n", Files.readString(config.configFile));
    }
}
