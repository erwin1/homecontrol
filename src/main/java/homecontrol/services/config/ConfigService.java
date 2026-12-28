package homecontrol.services.config;

import homecontrol.services.notications.NotificationType;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

@ApplicationScoped
public class ConfigService {
    private static final Logger LOGGER = Logger.getLogger(ConfigService.class.getName());
    private final TreeMap<LocalDate, BigDecimal> mutableTariffs = new TreeMap<>();
    Path configFile = Path.of("config/application.properties");

    @ConfigProperty(name = "max15minpeak")
    int max15minPeak;

    @ConfigProperty(name = "min15minpeak")
    int min15minPeak;

    @ConfigProperty(name = "peakstrategy")
    PeakStrategy peakStrategy;

    @ConfigProperty(name = "batteryLevelX")
    int batteryLevelX;

    @ConfigProperty(name = "batteryLevelY")
    int batteryLevelY;

    @ConfigProperty(name = "minimumPVYieldExp1")
    int minimumPVYieldExp1;

    @ConfigProperty(name = "minimumExportExp1")
    int minimumExportExp1;

    @ConfigProperty(name = "maxHoldAtMinChargingExp1", defaultValue = "2")
    int maxHoldAtMinChargingExp1;

    @ConfigProperty(name = "minimumPVYieldExp2")
    int minimumPVYieldExp2;

    @ConfigProperty(name = "minimumExportExp2")
    int minimumExportExp2;

    @ConfigProperty(name = "maxHoldAtMinChargingExp2", defaultValue = "2")
    int maxHoldAtMinChargingExp2;

    /** Solar yield from which MAX_OPT2 uses extra room right away. */
    @ConfigProperty(name = "minimumPVYieldMaxOpt2", defaultValue = "500")
    int minimumPVYieldMaxOpt2;

    @ConfigProperty(name = "p1")
    EVChargingStrategy.Type p1;
    @ConfigProperty(name = "p2")
    EVChargingStrategy.Type p2;
    @ConfigProperty(name = "p3")
    EVChargingStrategy.Type p3;
    @ConfigProperty(name = "o1")
    EVChargingStrategy.Type o1;
    @ConfigProperty(name = "o2")
    EVChargingStrategy.Type o2;
    @ConfigProperty(name = "o3")
    EVChargingStrategy.Type o3;

    @ConfigProperty(name = "mode")
    Mode currentMode;

    @ConfigProperty(name = "batteryMode")
    BatteryMode batteryMode;

    @ConfigProperty(name = "minimumChargingA")
    int minimumChargingA;

    @ConfigProperty(name = "EVCHARGING_FAILSAFE_A", defaultValue = "6")
    int failSafeChargingA;

    @ConfigProperty(name = "tariff")
    Optional<Map<String, String>> tariffConfig;

    @ConfigProperty(name = "enabledNotificationTypes", defaultValue = "ERROR,INFO,IMPORTANT,WARNING,DEBUG")
    Optional<String> enabledNotificationTypesRaw;

    private Set<NotificationType> enabledNotificationTypes;

    @PostConstruct
    void initTariffs() {
        tariffConfig.ifPresent(map -> map.forEach((key, value) -> {
            try {
                mutableTariffs.put(LocalDate.parse(key), new BigDecimal(value));
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "Skipping invalid tariff entry: " + key + "=" + value, e);
            }
        }));
        enabledNotificationTypes = enabledNotificationTypesRaw
                .filter(s -> !s.isEmpty())
                .map(s -> Arrays.stream(s.split(","))
                        .map(String::trim).filter(t -> !t.isEmpty())
                        .map(NotificationType::valueOf)
                        .collect(Collectors.toCollection(() -> EnumSet.noneOf(NotificationType.class))))
                .orElse(EnumSet.noneOf(NotificationType.class));
    }


    public Mode getCurrentMode() {
        return currentMode;
    }

    public void setCurrentMode(Mode currentMode) {
        this.currentMode = currentMode;
    }

    public BatteryMode getBatteryMode() {
        return batteryMode;
    }

    public ConfigService setBatteryMode(BatteryMode batteryMode) {
        this.batteryMode = batteryMode;
        return this;
    }

    public int getMax15minPeak() {
        return max15minPeak;
    }

    public void setMax15minPeak(int max15minPeak) {
        this.max15minPeak = max15minPeak;
    }

    public int getMin15minPeak() {
        return min15minPeak;
    }

    public void setMin15minPeak(int min15minPeak) {
        this.min15minPeak = min15minPeak;
    }

    public PeakStrategy getPeakStrategy() {
        return peakStrategy;
    }

    public void setPeakStrategy(PeakStrategy peakStrategy) {
        this.peakStrategy = peakStrategy;
    }

    public int getBatteryLevelX() {
        return batteryLevelX;
    }

    public void setBatteryLevelX(int batteryLevelX) {
        this.batteryLevelX = batteryLevelX;
    }

    public int getBatteryLevelY() {
        return batteryLevelY;
    }

    public void setBatteryLevelY(int batteryLevelY) {
        this.batteryLevelY = batteryLevelY;
    }

    public int getMinimumPVYieldExp1() {
        return minimumPVYieldExp1;
    }

    public void setMinimumPVYieldExp1(int minimumPVYieldExp1) {
        this.minimumPVYieldExp1 = minimumPVYieldExp1;
    }

    public int getMinimumExportExp1() {
        return minimumExportExp1;
    }

    public void setMinimumExportExp1(int minimumExportExp1) {
        this.minimumExportExp1 = minimumExportExp1;
    }

    public int getMaxHoldAtMinChargingExp1() {
        return maxHoldAtMinChargingExp1;
    }

    public void setMaxHoldAtMinChargingExp1(int maxHoldAtMinChargingExp1) {
        this.maxHoldAtMinChargingExp1 = maxHoldAtMinChargingExp1;
    }

    public int getMinimumPVYieldExp2() {
        return minimumPVYieldExp2;
    }

    public void setMinimumPVYieldExp2(int minimumPVYieldExp2) {
        this.minimumPVYieldExp2 = minimumPVYieldExp2;
    }

    public int getMinimumExportExp2() {
        return minimumExportExp2;
    }

    public void setMinimumExportExp2(int minimumExportExp2) {
        this.minimumExportExp2 = minimumExportExp2;
    }

    public int getMaxHoldAtMinChargingExp2() {
        return maxHoldAtMinChargingExp2;
    }

    public void setMaxHoldAtMinChargingExp2(int maxHoldAtMinChargingExp2) {
        this.maxHoldAtMinChargingExp2 = maxHoldAtMinChargingExp2;
    }

    public int getMinimumPVYieldMaxOpt2() {
        return minimumPVYieldMaxOpt2;
    }

    public void setMinimumPVYieldMaxOpt2(int minimumPVYieldMaxOpt2) {
        this.minimumPVYieldMaxOpt2 = minimumPVYieldMaxOpt2;
    }

    public EVChargingStrategy.Type getP1() {
        return p1;
    }

    public void setP1(EVChargingStrategy.Type p1) {
        this.p1 = p1;
    }

    public EVChargingStrategy.Type getP2() {
        return p2;
    }

    public void setP2(EVChargingStrategy.Type p2) {
        this.p2 = p2;
    }

    public EVChargingStrategy.Type getP3() {
        return p3;
    }

    public void setP3(EVChargingStrategy.Type p3) {
        this.p3 = p3;
    }

    public EVChargingStrategy.Type getO1() {
        return o1;
    }

    public void setO1(EVChargingStrategy.Type o1) {
        this.o1 = o1;
    }

    public EVChargingStrategy.Type getO2() {
        return o2;
    }

    public void setO2(EVChargingStrategy.Type o2) {
        this.o2 = o2;
    }

    public EVChargingStrategy.Type getO3() {
        return o3;
    }

    public void setO3(EVChargingStrategy.Type o3) {
        this.o3 = o3;
    }

    public int getMinimumChargingA() {
        return minimumChargingA;
    }

    public void setMinimumChargingA(int minimumChargingA) {
        this.minimumChargingA = minimumChargingA;
    }

    /**
     * @return the current to fall back to when the control loop keeps failing, 0 (or less) = stop charging
     */
    public int getFailSafeChargingA() {
        return failSafeChargingA;
    }

    public Set<NotificationType> getEnabledNotificationTypes() {
        return enabledNotificationTypes;
    }

    public void setEnabledNotificationTypes(Set<NotificationType> enabledNotificationTypes) {
        this.enabledNotificationTypes = enabledNotificationTypes;
    }


    public EVChargingConfigs getEVChargingConfigs() {
        EVChargingConfigs evChargingConfig = new EVChargingConfigs();

        evChargingConfig.addConfig(getBatteryLevelX(), TimeType.PEAK, createStrategy(getP1()));
        evChargingConfig.addConfig(getBatteryLevelX(), TimeType.OFF, createStrategy(getO1()));

        evChargingConfig.addConfig(getBatteryLevelY(), TimeType.PEAK, createStrategy(getP2()));
        evChargingConfig.addConfig(getBatteryLevelY(), TimeType.OFF, createStrategy(getO2()));

        evChargingConfig.addConfig(100, TimeType.PEAK, createStrategy(getP3()));
        evChargingConfig.addConfig(100, TimeType.OFF, createStrategy(getO3()));

        return evChargingConfig;
    }

    private EVChargingStrategy createStrategy(EVChargingStrategy.Type type) {
        return switch (type) {
            case EXP_OPT1 -> new EVChargingStrategy(type, getMinimumPVYieldExp1(), getMinimumExportExp1(), getMaxHoldAtMinChargingExp1());
            case EXP_OPT2 -> new EVChargingStrategy(type, getMinimumPVYieldExp2(), getMinimumExportExp2(), getMaxHoldAtMinChargingExp2());
            case MAX_OPT2 -> new EVChargingStrategy(type, getMinimumPVYieldMaxOpt2(), 0, 0);
            case EXP, MAX, MAX_OPT -> new EVChargingStrategy(type);
        };
    }

    public Optional<BigDecimal> getTariffFor(LocalDate month) {
        Map.Entry<LocalDate, BigDecimal> entry = mutableTariffs.floorEntry(month);
        return Optional.ofNullable(entry).map(Map.Entry::getValue);
    }

    public void setTariff(LocalDate effectiveFrom, BigDecimal value) {
        mutableTariffs.put(effectiveFrom, value);
    }

    public List<Map.Entry<LocalDate, BigDecimal>> getTariffEntries() {
        return new ArrayList<>(mutableTariffs.entrySet());
    }

    public synchronized void persist() {
        try {
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(configFile)) {
                properties.load(reader);
            }
            properties.setProperty("batteryLevelX", String.valueOf(getBatteryLevelX()));
            properties.setProperty("batteryLevelY", String.valueOf(getBatteryLevelY()));
            properties.setProperty("minimumPVYieldExp1", String.valueOf(getMinimumPVYieldExp1()));
            properties.setProperty("minimumExportExp1", String.valueOf(getMinimumExportExp1()));
            properties.setProperty("maxHoldAtMinChargingExp1", String.valueOf(getMaxHoldAtMinChargingExp1()));
            properties.setProperty("minimumPVYieldExp2", String.valueOf(getMinimumPVYieldExp2()));
            properties.setProperty("minimumExportExp2", String.valueOf(getMinimumExportExp2()));
            properties.setProperty("maxHoldAtMinChargingExp2", String.valueOf(getMaxHoldAtMinChargingExp2()));
            properties.setProperty("minimumPVYieldMaxOpt2", String.valueOf(getMinimumPVYieldMaxOpt2()));
            properties.setProperty("p1", String.valueOf(getP1()));
            properties.setProperty("p2", String.valueOf(getP2()));
            properties.setProperty("p3", String.valueOf(getP3()));
            properties.setProperty("o1", String.valueOf(getO1()));
            properties.setProperty("o2", String.valueOf(getO2()));
            properties.setProperty("o3", String.valueOf(getO3()));

            properties.setProperty("peakstrategy", String.valueOf(peakStrategy));
            properties.setProperty("minimumChargingA", String.valueOf(minimumChargingA));
            properties.setProperty("mode", String.valueOf(currentMode));
            properties.setProperty("batteryMode", String.valueOf(batteryMode));
            properties.setProperty("enabledNotificationTypes",
                    enabledNotificationTypes.stream().map(Enum::name).collect(Collectors.joining(",")));
            properties.stringPropertyNames().stream()
                    .filter(k -> k.startsWith("tariff."))
                    .collect(Collectors.toList())
                    .forEach(properties::remove);
            mutableTariffs.forEach((date, value) ->
                    properties.setProperty("tariff." + date, value.toPlainString()));
            store(properties);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Writes to a temporary file first and then replaces the config file in one step, so a crash or
     * power cut while saving never leaves a partial config file behind.
     */
    private void store(Properties properties) throws IOException {
        Path tempFile = configFile.resolveSibling(configFile.getFileName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tempFile.toFile());
             Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
            properties.store(writer, "config changed by app");
            //make sure the content is on disk before the rename
            out.getFD().sync();
        }
        Files.move(tempFile, configFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
