package homecontrol.metrics;

import homecontrol.services.ev.Charger;
import homecontrol.services.ev.ElectricVehicle;
import homecontrol.services.notications.NotificationType;
import homecontrol.services.notications.NotificationService;
import homecontrol.services.powercontrol.EVControlService;
import homecontrol.services.powermeter.BatteryMeterReading;
import homecontrol.services.powermeter.ElectricalPowerMeter;
import homecontrol.services.powermeter.HomeBatteryPowerMeter;
import homecontrol.services.powermeter.MeterReading;
import homecontrol.services.solar.Inverter;
import io.quarkus.scheduler.Scheduled;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

@ApplicationScoped
public class MetricsLogger {
    public static final Logger LOGGER = Logger.getLogger(MetricsLogger.class.getName());
    private static final ZoneId BRUSSELS = ZoneId.of("Europe/Brussels");

    @ConfigProperty(name = "METRICSLOGGER_DATA")
    Optional<String> dataPath;

    @ConfigProperty(name = "METRICSLOGGER_LABEL_IF_UNKNOWN")
    String labelIfUnknown;

    @Inject
    ElectricalPowerMeter powerMeter;
    @Inject
    HomeBatteryPowerMeter homeBatteryPowerMeter;

    @Inject
    private EVControlService evControlService;

    @Inject
    Charger evCharger;
    @Inject
    Inverter inverter;

    @Inject
    NotificationService notificationService;

    private YearlyCsvFile importT1File;
    private YearlyCsvFile importT2File;
    private YearlyCsvFile exportT1File;
    private YearlyCsvFile exportT2File;
    private YearlyCsvFile gasFile;
    private YearlyCsvFile chargerFile;
    private YearlyCsvFile pvFile;
    private YearlyCsvFile batteryExportFile;
    private YearlyCsvFile batteryImportFile;
    private YearlyCsvFile evChargingStatesFile;

    private volatile List<Metrics> gridImport = List.of();
    private volatile List<Metrics> gridExport = List.of();
    private volatile List<Metrics> charger = List.of();
    private volatile List<Metrics> pv = List.of();
    private volatile List<Metrics> homeBatteryExport = List.of();
    private volatile List<Metrics> homeBatteryImport = List.of();

    @PostConstruct
    void init() {
        if (!dataPath.isPresent()) {
            LOGGER.severe("no data logger defined. no metrics available.");
            return;
        }
        LOGGER.info("initializing metrics logger");
        Path path = Path.of(dataPath.get());
        importT1File = new YearlyCsvFile(path, "total_power_import_t1_kwh");
        importT2File = new YearlyCsvFile(path, "total_power_import_t2_kwh");
        exportT1File = new YearlyCsvFile(path, "total_power_export_t1_kwh");
        exportT2File = new YearlyCsvFile(path, "total_power_export_t2_kwh");
        gasFile = new YearlyCsvFile(path, "total_gas_m3");
        chargerFile = new YearlyCsvFile(path, "total_power_charger_kwh");
        pvFile = new YearlyCsvFile(path, "total_power_pv_kwh");
        batteryExportFile = new YearlyCsvFile(path, "battery_power_export_kwh");
        batteryImportFile = new YearlyCsvFile(path, "battery_power_import_kwh");
        evChargingStatesFile = new YearlyCsvFile(path, "ev_charging_statechanges");
        readFiles(ZonedDateTime.now(BRUSSELS).getYear());
        LOGGER.info("initializing metrics logger done");
    }

    /**
     * Reloads all metrics. When reading one of them fails, its previously loaded data is kept.
     */
    void readFiles(int currentYear) {
        gridImport = readOrKeep("grid import", gridImport, () -> readFiles(importT1File, importT2File, currentYear));
        gridExport = readOrKeep("grid export", gridExport, () -> readFiles(exportT1File, exportT2File, currentYear));
        charger = readOrKeep("charger", charger, () -> readFile(chargerFile, 1000, currentYear));
        pv = readOrKeep("PV", pv, () -> readFile(pvFile, 1000, currentYear));
        homeBatteryExport = readOrKeep("home battery export", homeBatteryExport, () -> readFile(batteryExportFile, 1, currentYear));
        homeBatteryImport = readOrKeep("home battery import", homeBatteryImport, () -> readFile(batteryImportFile, 1, currentYear));
    }

    private List<Metrics> readOrKeep(String description, List<Metrics> current, Callable<List<Metrics>> reader) {
        try {
            return reader.call();
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "could not read " + description + " metrics", e);
            notificationService.sendNotification(NotificationType.ERROR, "MetricsLogger: Could not read " + description + " metrics "+e);
            return current;
        }
    }

    public List<Metrics> getGridImport() {
        return gridImport;
    }

    public List<Metrics> getGridExport() {
        return gridExport;
    }

    public List<Metrics> getCharger() {
        return charger;
    }

    public List<Metrics> getPv() {
        return pv;
    }

    public List<Metrics> getHomeBatteryExport() {
        return homeBatteryExport;
    }

    public List<Metrics> getHomeBatteryImport() {
        return homeBatteryImport;
    }

    @Scheduled(cron="0 0 * * * ?")
    void log() {
        if (!dataPath.isPresent()) {
            LOGGER.severe("no data logger defined. not logging.");
            return;
        }
        LOGGER.log(Level.INFO, "Logging metrics");
        ZonedDateTime ts = ZonedDateTime.now(BRUSSELS).withMinute(0).withSecond(0).withNano(0);

        try {
            MeterReading data = powerMeter.getCurrentReading();
            importT1File.append(ts, data.getTotal_power_import_t1_kwh());
            importT2File.append(ts, data.getTotal_power_import_t2_kwh());
            exportT1File.append(ts, data.getTotal_power_export_t1_kwh());
            exportT2File.append(ts, data.getTotal_power_export_t2_kwh());
            if (data.getTotal_gas_m3() != null) {
                gasFile.append(ts, data.getTotal_gas_m3());
            }
        } catch(Exception e) {
            e.printStackTrace();
            notificationService.sendNotification(NotificationType.ERROR, "MetricsLogger: Could not log hwep1 data "+e);
        }

        try {
            pvFile.append(ts, inverter.getYieldMeterReading());
        } catch(Exception e) {
            e.printStackTrace();
            notificationService.sendNotification(NotificationType.ERROR, "MetricsLogger: Could not log SMA PV data "+e);
        }

        try {
            BatteryMeterReading batteryMeterReading = homeBatteryPowerMeter.getCurrentReading().await().atMost(Duration.ofSeconds(5));
            batteryExportFile.append(ts, batteryMeterReading.getEnergy_export_kwh());
            batteryImportFile.append(ts, batteryMeterReading.getEnergy_import_kwh());
        } catch(Exception e) {
            e.printStackTrace();
            notificationService.sendNotification(NotificationType.ERROR, "MetricsLogger: Could not log home battery data "+e);
        }

        try {
            long chargerReading = evCharger.getChargingMeterReading();
            String label = "none";
            ElectricVehicle connectedVehicle = evControlService.getConnectedVehicle();
            if (connectedVehicle != null) {
                label = connectedVehicle.getName();
            }
            chargerFile.append(ts, chargerReading, label);
        } catch (Exception e) {
            e.printStackTrace();
            notificationService.sendNotification(NotificationType.ERROR, "MetricsLogger: Could not log SMA Charger data "+e);
        }

        readFiles(ts.getYear());
    }

    private List<Metrics> readFiles(YearlyCsvFile t1, YearlyCsvFile t2, int currentYear) throws IOException {
        Map<ZonedDateTime, Metrics> combined = new HashMap<>();

        List<YearlyCsvFile.Row> rowst1 = t1.read(currentYear);
        for(int i = 0; i < rowst1.size() - 1; i++) {
            ZonedDateTime time = rowst1.get(i).timestamp();
            combined.computeIfAbsent(time, k -> new Metrics(time, "hour", BigDecimal.ZERO, BigDecimal.ZERO))
                    .setValuet1(rowst1.get(i + 1).value().subtract(rowst1.get(i).value()));
        }
        List<YearlyCsvFile.Row> rowst2 = t2.read(currentYear);
        for(int i = 0; i < rowst2.size() - 1; i++) {
            ZonedDateTime time = rowst2.get(i).timestamp();
            combined.computeIfAbsent(time, k -> new Metrics(time, "hour", BigDecimal.ZERO, BigDecimal.ZERO))
                    .setValuet2(rowst2.get(i + 1).value().subtract(rowst2.get(i).value()));
        }

        return combined.values().stream().sorted(Comparator.comparing(Metrics::getTimestamp)).collect(Collectors.toList());
    }

    public void logChargerDataPoint(String label) {
        if (!dataPath.isPresent()) {
            LOGGER.severe("no data logger defined. not logging.");
            return;
        }
        LOGGER.log(Level.INFO, "Logging charging data point");

        ZonedDateTime ts = ZonedDateTime.now(BRUSSELS);
        try {
            chargerFile.append(ts, evCharger.getChargingMeterReading(), label);
        } catch (Exception e) {
            e.printStackTrace();
            notificationService.sendNotification(NotificationType.ERROR, "MetricsLogger: Could not log extra SMA Charger data point "+e);
        }
    }

    public void logEVCharging(String action, int chargeAmps) {
        if (!dataPath.isPresent()) {
            LOGGER.severe("no data logger defined. not logging.");
            return;
        }
        LOGGER.log(Level.INFO, "Logging charging state change");

        try {
            evChargingStatesFile.append(ZonedDateTime.now(BRUSSELS), action, chargeAmps);
        } catch (Exception e) {
            e.printStackTrace();
            notificationService.sendNotification(NotificationType.ERROR, "MetricsLogger: Could not log EV Charging data "+e);
        }
    }

    private List<Metrics> readFile(YearlyCsvFile file, int scale, int currentYear) throws IOException {
        List<YearlyCsvFile.Row> rows = file.read(currentYear);
        BigDecimal divisor = new BigDecimal(scale);

        List<Metrics> resultMetrics = new ArrayList<>();
        for(int i = 0; i < rows.size() - 1; i++) {
            YearlyCsvFile.Row row = rows.get(i);
            ZonedDateTime time = row.timestamp();
            BigDecimal value = rows.get(i + 1).value().divide(divisor).subtract(row.value().divide(divisor));
            String label = row.label() != null ? row.label() : labelIfUnknown;
            resultMetrics.add(new Metrics(time, null, inPeakHours(time) ? value : BigDecimal.ZERO, inPeakHours(time) ? BigDecimal.ZERO : value, label));
        }
        return resultMetrics;
    }

    private boolean inPeakHours(ZonedDateTime time) {
        if (time.getDayOfWeek().equals(DayOfWeek.SATURDAY) || time.getDayOfWeek().equals(DayOfWeek.SUNDAY)) {
            return false;
        }
        if (time.getHour() >= 22 || time.getHour() < 7) {
            return false;
        }
        return true;
    }
}
