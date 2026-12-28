package homecontrol.config;

import homecontrol.services.config.EVChargingConfigs;
import homecontrol.services.config.EVChargingStrategy;
import homecontrol.services.config.TimeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class EVChargingConfigsTest {

    private EVChargingConfigs configs;

    @BeforeEach
    public void setup() {
        configs = new EVChargingConfigs();
        EVChargingStrategy typeExp = new EVChargingStrategy(EVChargingStrategy.Type.EXP);
        EVChargingStrategy typeMax = new EVChargingStrategy(EVChargingStrategy.Type.MAX);
        EVChargingStrategy typeMin = new EVChargingStrategy(EVChargingStrategy.Type.EXP_OPT1, 100, 500, 2);

        configs.addConfig(50, TimeType.PEAK, typeExp);
        configs.addConfig(50, TimeType.OFF, typeMax);

        configs.addConfig(75, TimeType.PEAK, typeExp);
        configs.addConfig(75, TimeType.OFF, typeMin);
    }

    @Test
    public void test1() {
        assertEquals(EVChargingStrategy.Type.MAX, configs.getEVChargingStrategy(40, TimeType.OFF).getType());
    }

    @Test
    public void test2() {
        assertEquals(EVChargingStrategy.Type.EXP_OPT1, configs.getEVChargingStrategy(50, TimeType.OFF).getType());
        assertEquals(500, configs.getEVChargingStrategy(50, TimeType.OFF).getMinPowerExportW());
        assertEquals(100, configs.getEVChargingStrategy(50, TimeType.OFF).getMinSolarYieldW());
    }

    @Test
    public void test3() {
        assertEquals(EVChargingStrategy.Type.EXP_OPT1, configs.getEVChargingStrategy(74, TimeType.OFF).getType());
        assertEquals(500, configs.getEVChargingStrategy(74, TimeType.OFF).getMinPowerExportW());
        assertEquals(100, configs.getEVChargingStrategy(74, TimeType.OFF).getMinSolarYieldW());
    }

    @Test
    public void test4() {
        assertEquals(EVChargingStrategy.Type.EXP, configs.getEVChargingStrategy(75, TimeType.OFF).getType());
    }

    @Test
    public void test5() {
        assertEquals(EVChargingStrategy.Type.EXP, configs.getEVChargingStrategy(99, TimeType.OFF).getType());
    }

    @Test
    public void test6() {
        assertEquals(EVChargingStrategy.Type.EXP, configs.getEVChargingStrategy(100, TimeType.OFF).getType());
    }

    @Test
    public void test7() {
        assertEquals(EVChargingStrategy.Type.EXP, configs.getEVChargingStrategy(40, TimeType.PEAK).getType());
    }

    @Test
    public void test8() {
        assertEquals(EVChargingStrategy.Type.EXP, configs.getEVChargingStrategy(50, TimeType.PEAK).getType());
    }

    @Test
    public void test9() {
        assertEquals(EVChargingStrategy.Type.EXP, configs.getEVChargingStrategy(74, TimeType.PEAK).getType());
    }

    @Test
    public void test10() {
        assertEquals(EVChargingStrategy.Type.EXP, configs.getEVChargingStrategy(75, TimeType.PEAK).getType());
    }

    @Test
    public void test11() {
        assertEquals(EVChargingStrategy.Type.EXP, configs.getEVChargingStrategy(99, TimeType.PEAK).getType());
    }

    @Test
    public void test12() {
        assertEquals(EVChargingStrategy.Type.EXP, configs.getEVChargingStrategy(100, TimeType.PEAK).getType());
    }

    @Test
    public void maxChargingLevel_isTheEndOfTheHighestMaxBand() {
        assertEquals(50, configs.getMaxChargingLevel());
        assertEquals(70, maxLevel("MAX", "EXP", "EXP", "EXP", "EXP", "EXP"));
        assertEquals(85, maxLevel("MAX", "EXP", "EXP", "MAX", "MAX_OPT", "EXP"));
        assertEquals(85, maxLevel("MAX", "EXP", "EXP", "MAX", "MAX_OPT2", "EXP"));
        assertEquals(100, maxLevel("EXP", "EXP", "EXP", "EXP", "EXP", "MAX"));
    }

    @Test
    public void maxChargingLevel_isZeroWithoutMaxStrategy() {
        assertEquals(0, maxLevel("EXP", "EXP_OPT1", "EXP_OPT2", "EXP", "EXP_OPT1", "EXP_OPT2"));
    }

    /** Order: p1, p2, p3, o1, o2, o3 with bands ending at 70, 85 and 100%. */
    private static int maxLevel(String... types) {
        EVChargingConfigs c = new EVChargingConfigs();
        int[] levels = {70, 85, 100};
        for (int i = 0; i < types.length; i++) {
            c.addConfig(levels[i % 3], i < 3 ? TimeType.PEAK : TimeType.OFF,
                    new EVChargingStrategy(EVChargingStrategy.Type.valueOf(types[i])));
        }
        return c.getMaxChargingLevel();
    }

}
