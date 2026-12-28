package homecontrol.metrics;

import homecontrol.services.powercontrol.ChargingDecision;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ChargingDecisionLoggerTest {

    @TempDir
    Path dir;

    private final ChargingDecisionLogger logger = new ChargingDecisionLogger();

    @BeforeEach
    void setUp() {
        logger.dataPath = Optional.of(dir.toString());
    }

    private ChargingDecision decision(String time, int newA, String reason) {
        return new ChargingDecision(time, "MAX_OPT", 6682, 682, 6088, 0, 0, 3, 7124, 1038, 234, 29, 26, newA, reason, 594, 6272);
    }

    @Test
    void writesMonthlyFileWithHeaderAndReadsBackOneDay() throws Exception {
        logger.log(decision("2026-12-22T23:59:27+01:00", 10, "hold"));
        logger.log(decision("2026-12-23T00:16:27+01:00", 29, "choose level (budget - 1A)"));
        logger.log(decision("2026-12-23T00:17:27+01:00", 29, "hold (no solar)"));

        Path file = dir.resolve("decisions_2026-12.csv");
        List<String> lines = Files.readAllLines(file);
        assertEquals(ChargingDecision.CSV_HEADER, lines.get(0));
        assertEquals(4, lines.size());

        List<ChargingDecision> day = logger.read(LocalDate.of(2026, 12, 23));
        assertEquals(2, day.size());
        assertEquals(decision("2026-12-23T00:16:27+01:00", 29, "choose level (budget - 1A)"), day.get(0));
        assertEquals("hold (no solar)", day.get(1).reason());
    }

    @Test
    void commasInReasonDoNotBreakTheCsv() throws Exception {
        logger.log(decision("2026-12-23T00:16:27+01:00", 0, "a, b"));
        assertEquals("a; b", logger.read(LocalDate.of(2026, 12, 23)).get(0).reason());
    }

    @Test
    void readsLinesOfOlderVersionsWithoutTheLastFields() throws Exception {
        Files.writeString(dir.resolve("decisions_2026-12.csv"),
                "2026-12-23T00:17:27+01:00,MAX_OPT,6682,682,6088,0,0,3,7124,1038,234,29,26,29,hold (no solar)\n");

        ChargingDecision d = logger.read(LocalDate.of(2026, 12, 23)).get(0);
        assertEquals("hold (no solar)", d.reason());
        assertNull(d.expectedHouseLoadW());
        assertNull(d.projectedAverageW());
    }

    @Test
    void emptyLastFieldsAreReadAsNull() throws Exception {
        ChargingDecision exp = new ChargingDecision("2026-12-23T00:17:27+01:00", "EXP", 0, 0, 0, 0, 0, 3, 7124, 0, 234, 0, 0, 0, "charge from export", null, null);
        logger.log(exp);
        assertEquals(exp, logger.read(LocalDate.of(2026, 12, 23)).get(0));
    }

    @Test
    void separateFilePerMonth() throws Exception {
        logger.log(decision("2026-11-30T23:59:27+01:00", 10, "hold"));
        logger.log(decision("2026-12-01T00:00:27+01:00", 10, "first minute: hold"));
        assertTrue(Files.exists(dir.resolve("decisions_2026-11.csv")));
        assertTrue(Files.exists(dir.resolve("decisions_2026-12.csv")));
        assertEquals(1, logger.read(LocalDate.of(2026, 12, 1)).size());
    }

    @Test
    void missingFileOrNoDataPathGivesEmptyList() throws Exception {
        assertTrue(logger.read(LocalDate.of(2026, 1, 1)).isEmpty());
        logger.dataPath = Optional.empty();
        logger.log(decision("2026-12-23T00:16:27+01:00", 29, "hold"));
        assertTrue(logger.read(LocalDate.of(2026, 12, 23)).isEmpty());
    }
}
