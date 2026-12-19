package homecontrol.services.ev;

import homecontrol.impl.peblar.PeblarCharger;
import homecontrol.impl.sma.SMACharger;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.logging.Logger;

/**
 * Selects the active {@link Charger} implementation at runtime via {@code EVCHARGING_CHARGER_TYPE}
 * ({@code SMA} or {@code PEBLAR}). Only the selected implementation is instantiated.
 */
@ApplicationScoped
public class ChargerProducer {
    private static final Logger LOGGER = Logger.getLogger(ChargerProducer.class.getName());

    public enum ChargerType { SMA, PEBLAR }

    @Produces
    @ApplicationScoped
    Charger charger(@ConfigProperty(name = "EVCHARGING_CHARGER_TYPE", defaultValue = "PEBLAR") ChargerType type,
                    Instance<SMACharger> sma,
                    Instance<PeblarCharger> peblar) {
        LOGGER.info("Using charger implementation " + type);
        return switch (type) {
            case SMA -> sma.get();
            case PEBLAR -> peblar.get();
        };
    }
}
