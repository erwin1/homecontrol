package homecontrol.metrics;

import homecontrol.services.powercontrol.ChargingDecision;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * Stores every charging decision in {@code $METRICSLOGGER_DATA/decisions_yyyy-MM.csv} (one line per
 * control cycle) so they can be plotted on the debug page.
 */
@ApplicationScoped
public class ChargingDecisionLogger {
    private static final Logger LOGGER = Logger.getLogger(ChargingDecisionLogger.class.getName());
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    @ConfigProperty(name = "METRICSLOGGER_DATA")
    Optional<String> dataPath;

    /**
     * Appends the decision. Never throws: logging must not interfere with charging control.
     */
    public synchronized void log(ChargingDecision decision) {
        if (dataPath.isEmpty() || decision == null) {
            return;
        }
        try {
            Path file = fileFor(LocalDate.parse(decision.time().substring(0, 10)));
            boolean isNew = !Files.exists(file);
            try (BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                if (isNew) {
                    w.write(ChargingDecision.CSV_HEADER + "\n");
                }
                w.write(decision.toCsv() + "\n");
            }
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Failed to log charging decision", e);
        }
    }

    /**
     * @return all decisions of the given day (Europe/Brussels), oldest first
     */
    public List<ChargingDecision> read(LocalDate date) throws IOException {
        List<ChargingDecision> result = new ArrayList<>();
        if (dataPath.isEmpty()) {
            return result;
        }
        Path file = fileFor(date);
        if (!Files.exists(file)) {
            return result;
        }
        String prefix = date.toString();
        try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
            lines.filter(l -> l.startsWith(prefix)).forEach(l -> {
                try {
                    result.add(ChargingDecision.fromCsv(l));
                } catch (Exception e) {
                    LOGGER.log(Level.FINE, "skipping invalid decision line: " + l, e);
                }
            });
        }
        return result;
    }

    private Path fileFor(LocalDate date) {
        return Path.of(dataPath.get()).resolve("decisions_" + MONTH.format(date) + ".csv");
    }
}
