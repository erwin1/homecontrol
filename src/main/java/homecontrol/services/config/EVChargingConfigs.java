package homecontrol.services.config;

import java.util.LinkedList;
import java.util.List;

public class EVChargingConfigs {

    private List<EVChargingConfig> configs = new LinkedList<>();

    public EVChargingStrategy getEVChargingStrategy(int batteryLevel, TimeType timeType) {
        return configs.stream()
                .filter(x -> batteryLevel < x.getMaxBatteryLevel())
                .filter(x -> x.getTimeType().equals(timeType))
                .findFirst()
                .orElse(new EVChargingConfig(100, timeType, new EVChargingStrategy(EVChargingStrategy.Type.EXP)))
                .getChargingStrategy();
    }

    public void addConfig(int batteryLevel, TimeType timeType, EVChargingStrategy evChargingStrategy) {
        configs.add(new EVChargingConfig(batteryLevel, timeType, evChargingStrategy));
    }

    /**
     * Battery level (%) up to which MAX or MAX_OPT is used, in peak or off-peak time.
     * 0 when neither is used.
     */
    public int getMaxChargingLevel() {
        for (int level = 100; level > 0; level--) {
            for (TimeType timeType : TimeType.values()) {
                EVChargingStrategy.Type type = getEVChargingStrategy(level - 1, timeType).getType();
                if (type == EVChargingStrategy.Type.MAX || type == EVChargingStrategy.Type.MAX_OPT) {
                    return level;
                }
            }
        }
        return 0;
    }





}
