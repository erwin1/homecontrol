package homecontrol.metrics;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class YearlyCsvFileTest {

    @TempDir
    Path dir;

    private YearlyCsvFile file;

    @BeforeEach
    void setup() {
        file = new YearlyCsvFile(dir, "pv");
    }

    @Test
    void appendsToFileOfTheYearInBrussels() throws IOException {
        file.append(ZonedDateTime.parse("2026-12-31T22:59:00Z"), 1);
        file.append(ZonedDateTime.parse("2026-12-31T23:00:00Z"), 2, "Tesla");

        assertEquals("2026-12-31T23:59:00+0100,1\n", content("pv_2026.csv"));
        assertEquals("2027-01-01T00:00:00+0100,2,Tesla\n", content("pv_2027.csv"));
    }

    @Test
    void neverWritesToTheFileWithoutYear() throws IOException {
        write("pv.csv", "2026-01-01T00:00:00+0100,1\n");
        file.append(ZonedDateTime.parse("2026-12-31T12:00:00Z"), 2);
        assertEquals("2026-01-01T00:00:00+0100,1\n", content("pv.csv"));
    }

    @Test
    void joinsAllYearsOldestFirst() throws IOException {
        write("pv_2027.csv", "2027-01-01T00:00:00+0100,3\n");
        write("pv.csv", "2025-01-01T00:00:00+0100,1\n");
        write("pv_2026.csv", "2026-01-01T00:00:00+0100,2\n");
        write("pv_other.csv", "2026-01-01T00:00:00+0100,99\n");
        assertEquals(List.of("1", "2", "3"), values(2027));
    }

    @Test
    void skipsInvalidLines() throws IOException {
        write("pv_2026.csv", "2026-01-01T00:00:00+0100,1\ngarbage\n\n2026-01-01T01:00:00+0100\n2026-01-01T02:00:00+0100,null\n\0\0\0\n2026-01-01T03:00:00+0100,4\n");
        assertEquals(List.of("1", "4"), values(2026));
    }

    @Test
    void invalidCharacters_onlyAffectTheirOwnLine() throws IOException {
        Files.write(dir.resolve("pv_2026.csv"), "2026-01-01T00:00:00+0100,1\n\u00ff\u00fe\n2026-01-01T01:00:00+0100,2\n".getBytes(StandardCharsets.ISO_8859_1));
        assertEquals(List.of("1", "2"), values(2026));
    }

    @Test
    void incompleteLastLine_isIgnoredAndRemovedOnNextWrite() throws IOException {
        write("pv_2026.csv", "2026-01-01T00:00:00+0100,27508173\n2026-01-01T01:00:00+0100,27508");
        assertEquals(List.of("27508173"), values(2026));

        file.append(ZonedDateTime.parse("2026-01-01T02:00:00+01:00"), 27508200);

        assertEquals("2026-01-01T00:00:00+0100,27508173\n2026-01-01T02:00:00+0100,27508200\n", content("pv_2026.csv"));
    }

    @Test
    void onlyAnIncompleteLine_isReplaced() throws IOException {
        write("pv_2026.csv", "2026-01-01T0");
        file.append(ZonedDateTime.parse("2026-01-01T02:00:00+01:00"), 5);
        assertEquals("2026-01-01T02:00:00+0100,5\n", content("pv_2026.csv"));
    }

    @Test
    void missingFilesOrDirectory_giveNoData() throws IOException {
        assertTrue(file.read(2026).isEmpty());
        assertTrue(new YearlyCsvFile(dir.resolve("missing"), "pv").read(2026).isEmpty());
    }

    @Test
    void zeroAfterHigherReading_isSkippedAlsoAcrossFiles() throws IOException {
        write("pv.csv", "2025-01-01T00:00:00+0100,0\n2025-01-01T01:00:00+0100,10\n2025-01-01T02:00:00+0100,0\n");
        write("pv_2026.csv", "2026-01-01T00:00:00+0100,0\n2026-01-01T01:00:00+0100,12\n");
        assertEquals(List.of("0", "10", "12"), values(2026));
    }

    @Test
    void onlyCurrentYearIsReadAgain() throws IOException {
        write("pv.csv", "2025-01-01T00:00:00+0100,1\n");
        write("pv_2026.csv", "2026-01-01T00:00:00+0100,2\n");
        assertEquals(List.of("1", "2"), values(2026));

        write("pv.csv", "2025-01-01T00:00:00+0100,100\n");
        write("pv_2026.csv", "2026-01-01T00:00:00+0100,3\n");
        assertEquals(List.of("1", "3"), values(2026));

        //the last lines of a year may be written after the last read in that year
        write("pv_2026.csv", "2026-01-01T00:00:00+0100,4\n");
        assertEquals(List.of("1", "4"), values(2027));
    }

    private List<String> values(int currentYear) throws IOException {
        return file.read(currentYear).stream().map(YearlyCsvFile.Row::value).map(BigDecimal::toPlainString).toList();
    }

    private void write(String name, String content) throws IOException {
        Files.writeString(dir.resolve(name), content);
    }

    private String content(String name) throws IOException {
        return Files.readString(dir.resolve(name));
    }
}
