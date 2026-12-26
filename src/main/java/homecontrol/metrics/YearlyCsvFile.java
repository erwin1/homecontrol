package homecontrol.metrics;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Time series stored as {@code timestamp,value[,label]} lines in one file per year: {@code name_2027.csv}.
 * A file without year ({@code name.csv}) holds the data from before the yearly files. It is read, but never written.
 */
class YearlyCsvFile {
    private static final Logger LOGGER = Logger.getLogger(YearlyCsvFile.class.getName());
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssZZ");
    private static final ZoneId BRUSSELS = ZoneId.of("Europe/Brussels");
    /** Sorts the file without year before all others. */
    private static final int NO_YEAR = 0;

    /** @param label null if the line has no label */
    record Row(ZonedDateTime timestamp, BigDecimal value, String label) {
    }

    private final Path directory;
    private final String name;

    /** Content of the files that are no longer written to. */
    private final Map<Path, List<Row>> completedFiles = new HashMap<>();
    /** To log every problem only once, and not again on every reload. */
    private final Set<String> loggedProblems = new HashSet<>();

    YearlyCsvFile(Path directory, String name) {
        this.directory = directory;
        this.name = name;
    }

    /**
     * Appends a line to the file of the year (Europe/Brussels) of the timestamp.
     */
    synchronized void append(ZonedDateTime timestamp, Object... values) throws IOException {
        ZonedDateTime ts = timestamp.withZoneSameInstant(BRUSSELS);
        StringBuilder line = new StringBuilder(ts.format(FORMATTER));
        for (Object value : values) {
            line.append(',').append(value);
        }
        line.append('\n');

        Path file = directory.resolve(name + "_" + ts.getYear() + ".csv");
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            long end = endOfLastCompleteLine(channel);
            if (end < channel.size()) {
                LOGGER.warning("removing incomplete last line from " + file);
                channel.truncate(end);
            }
            channel.position(end);
            ByteBuffer buffer = ByteBuffer.wrap(line.toString().getBytes(StandardCharsets.UTF_8));
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
        }
    }

    private static long endOfLastCompleteLine(FileChannel channel) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(1);
        for (long end = channel.size(); end > 0; end--) {
            b.clear();
            channel.read(b, end - 1);
            if (b.get(0) == '\n') {
                return end;
            }
        }
        return 0;
    }

    /**
     * Reads the files of all years as one series, oldest first. Files from before the current year are only read once.
     * Invalid lines are skipped, and so are zero readings after a higher one: a meter never goes back to zero.
     */
    synchronized List<Row> read(int currentYear) throws IOException {
        List<Row> result = new ArrayList<>();
        boolean nonZeroSeen = false;
        for (Map.Entry<Integer, Path> entry : findFiles().entrySet()) {
            Path file = entry.getValue();
            List<Row> rows = completedFiles.get(file);
            if (rows == null) {
                rows = parse(file);
                if (entry.getKey() < currentYear) {
                    completedFiles.put(file, rows);
                }
            }
            for (Row row : rows) {
                if (row.value().signum() != 0) {
                    nonZeroSeen = true;
                } else if (nonZeroSeen) {
                    logOnce("ignoring zero reading in " + file + " at " + row.timestamp());
                    continue;
                }
                result.add(row);
            }
        }
        return result;
    }

    private TreeMap<Integer, Path> findFiles() throws IOException {
        TreeMap<Integer, Path> files = new TreeMap<>();
        if (!Files.isDirectory(directory)) {
            return files;
        }
        Pattern pattern = Pattern.compile(Pattern.quote(name) + "(?:_(\\d{4}))?\\.csv");
        try (Stream<Path> stream = Files.list(directory)) {
            stream.forEach(file -> {
                Matcher matcher = pattern.matcher(file.getFileName().toString());
                if (matcher.matches()) {
                    files.put(matcher.group(1) == null ? NO_YEAR : Integer.parseInt(matcher.group(1)), file);
                }
            });
        }
        return files;
    }

    private List<Row> parse(Path file) throws IOException {
        //not Files.readAllLines: that fails on the whole file if it contains invalid characters
        String content = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        int end = content.lastIndexOf('\n') + 1;
        if (end < content.length()) {
            //may be cut off in the middle of a number, so it cannot be trusted even if it can be parsed
            logOnce("ignoring incomplete last line of " + file);
        }
        List<Row> rows = new ArrayList<>();
        int lineNumber = 0;
        for (String line : (Iterable<String>) content.substring(0, end).lines()::iterator) {
            lineNumber++;
            if (line.isBlank()) {
                continue;
            }
            try {
                String[] parts = line.split(",");
                ZonedDateTime timestamp = ZonedDateTime.parse(parts[0], FORMATTER).withZoneSameInstant(BRUSSELS);
                rows.add(new Row(timestamp, new BigDecimal(parts[1]), parts.length > 2 ? parts[2] : null));
            } catch (RuntimeException e) {
                logOnce("skipping invalid line " + lineNumber + " of " + file + ": " + line);
            }
        }
        return rows;
    }

    private void logOnce(String problem) {
        if (loggedProblems.add(problem)) {
            LOGGER.warning(problem);
        }
    }
}
