package homecontrol.services.ev;

import io.smallrye.mutiny.Uni;

public interface Charger {

    ChargerState getCurrentState(StateRefresh stateRefresh);

    Uni<Integer> getActivePowerW();

    int getCurrentChargingAmps();

    int getLastKnownActivePower();

    int getChargingMeterReading();

    void changeChargingAmps(int amps, int voltage);

    void stopCharging();

}
