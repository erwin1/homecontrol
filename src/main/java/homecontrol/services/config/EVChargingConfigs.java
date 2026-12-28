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
     * Battery level (%) up to which MAX, MAX_OPT or MAX_OPT2 is used, in peak or off-peak time.
     * 0 when none is used.
     */
    public int getMaxChargingLevel() {
        for (int level = 100; level > 0; level--) {
            for (TimeType timeType : TimeType.values()) {
                if (getEVChargingStrategy(level - 1, timeType).getType().isMax()) {
                    return level;
                }
            }
        }
        return 0;
    }





}
