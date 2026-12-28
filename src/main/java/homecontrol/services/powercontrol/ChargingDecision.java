package homecontrol.services.powercontrol;

/**
 * Inputs and outcome of one charging calculation, logged every control cycle for debugging.
 *
 * @param time              ISO-8601 timestamp of the grid measurement (Europe/Brussels offset)
 * @param strategy          active charging strategy
 * @param gridW             current grid power (positive = import)
 * @param periodAverageW    average grid power so far in the current quarter hour
 * @param chargingW         measured EV charging power
 * @param solarW            current solar yield
 * @param homeBatteryW      home battery power (negative = discharging)
 * @param homeBatterySoCPct home battery state of charge
 * @param targetPeakW       quarter-hour peak the calculation aims to stay under
 * @param powerDifferenceW  extra power still allowed in this quarter hour
 * @param voltage           grid voltage
 * @param requestedA        current requested from the charger before this cycle (0 = unknown)
 * @param measuredA         charging current derived from the measured charging power
 * @param newA              current decided in this cycle (0 = stop)
 * @param reason            why this current was chosen
 * @param expectedHouseLoadW predicted power of everything except the EV, null if the strategy does not use it
 * @param projectedAverageW quarter-hour average to expect at the current power, null if the strategy does not use it
 */
public record ChargingDecision(
        String time,
        String strategy,
        int gridW,
        int periodAverageW,
        int chargingW,
        int solarW,
        int homeBatteryW,
        int homeBatterySoCPct,
        int targetPeakW,
        int powerDifferenceW,
        int voltage,
        int requestedA,
        int measuredA,
        int newA,
        String reason,
        Integer expectedHouseLoadW,
        Integer projectedAverageW) {

    public static final String CSV_HEADER = "time,strategy,gridW,periodAverageW,chargingW,solarW,homeBatteryW,homeBatterySoCPct,targetPeakW,powerDifferenceW,voltage,requestedA,measuredA,newA,reason,expectedHouseLoadW,projectedAverageW";

    public String toCsv() {
        return String.join(",",
                time, strategy,
                String.valueOf(gridW), String.valueOf(periodAverageW), String.valueOf(chargingW),
                String.valueOf(solarW), String.valueOf(homeBatteryW), String.valueOf(homeBatterySoCPct),
                String.valueOf(targetPeakW), String.valueOf(powerDifferenceW), String.valueOf(voltage),
                String.valueOf(requestedA), String.valueOf(measuredA), String.valueOf(newA),
                reason == null ? "" : reason.replace(',', ';').replace('\n', ' '),
                expectedHouseLoadW == null ? "" : expectedHouseLoadW.toString(),
                projectedAverageW == null ? "" : projectedAverageW.toString());
    }

    public static ChargingDecision fromCsv(String line) {
        String[] f = line.split(",", -1);
        //lines written by older versions do not have the last 2 fields
        if (f.length != 15 && f.length != 17) {
            throw new IllegalArgumentException("expected 15 or 17 fields: " + line);
        }
        return new ChargingDecision(
                f[0], f[1],
                Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]),
                Integer.parseInt(f[5]), Integer.parseInt(f[6]), Integer.parseInt(f[7]),
                Integer.parseInt(f[8]), Integer.parseInt(f[9]), Integer.parseInt(f[10]),
                Integer.parseInt(f[11]), Integer.parseInt(f[12]), Integer.parseInt(f[13]),
                f[14],
                f.length > 15 ? parseOptional(f[15]) : null,
                f.length > 16 ? parseOptional(f[16]) : null);
    }

    private static Integer parseOptional(String value) {
        return value.isEmpty() ? null : Integer.valueOf(value);
    }
}
