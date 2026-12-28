package homecontrol.config;

import homecontrol.services.config.ConfigService;
import homecontrol.services.config.EVChargingStrategy;
import homecontrol.services.config.EVChargingStrategy.Type;
import homecontrol.services.config.TimeType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Each strategy slot must get the thresholds of its own type, whatever the other slots are set to. */
public class ConfigServiceStrategyTest {

    private record Slot(String name, int batteryLevel, TimeType timeType, BiConsumer<ConfigService, Type> setter) {
    }

    private static final List<Slot> SLOTS = List.of(
            new Slot("p1", 10, TimeType.PEAK, ConfigService::setP1),
            new Slot("p2", 75, TimeType.PEAK, ConfigService::setP2),
            new Slot("p3", 90, TimeType.PEAK, ConfigService::setP3),
            new Slot("o1", 10, TimeType.OFF, ConfigService::setO1),
            new Slot("o2", 75, TimeType.OFF, ConfigService::setO2),
            new Slot("o3", 90, TimeType.OFF, ConfigService::setO3));

    @Test
    public void slotUsesThresholdsOfItsOwnType() {
        for (Slot slot : SLOTS) {
            for (Type others : Type.values()) {
                assertThresholds(slot, Type.EXP_OPT1, others, 101, 1001, 3);
                assertThresholds(slot, Type.EXP_OPT2, others, 202, 2002, 4);
                assertThresholds(slot, Type.MAX_OPT2, others, 303, 0, 0);
            }
        }
    }

    private void assertThresholds(Slot slot, Type type, Type others, int solarYield, int export, int hold) {
        ConfigService config = new ConfigService();
        config.setBatteryLevelX(70);
        config.setBatteryLevelY(85);
        config.setMinimumPVYieldExp1(101);
        config.setMinimumExportExp1(1001);
        config.setMaxHoldAtMinChargingExp1(3);
        config.setMinimumPVYieldExp2(202);
        config.setMinimumExportExp2(2002);
        config.setMaxHoldAtMinChargingExp2(4);
        config.setMinimumPVYieldMaxOpt2(303);
        SLOTS.forEach(s -> s.setter().accept(config, others));
        slot.setter().accept(config, type);

        EVChargingStrategy strategy = config.getEVChargingConfigs().getEVChargingStrategy(slot.batteryLevel(), slot.timeType());

        String description = slot.name() + "=" + type + ", others=" + others;
        assertEquals(type, strategy.getType(), description);
        assertEquals(solarYield, strategy.getMinSolarYieldW(), description);
        assertEquals(export, strategy.getMinPowerExportW(), description);
        assertEquals(hold, strategy.getMaxHoldAtMinCharging(), description);
    }
}
