package homecontrol.services.ev;

import java.time.ZonedDateTime;

public class ChargerState {
    public enum State {
        NotConnected,
        Initializing,
        Waiting,
        InProgress
    }

    private State state;
    private ZonedDateTime timestamp;

    public State getState() {
        return state;
    }

    public ChargerState setState(State state) {
        this.state = state;
        return this;
    }

    public ZonedDateTime getTimestamp() {
        return timestamp;
    }

    public ChargerState setTimestamp(ZonedDateTime timestamp) {
        this.timestamp = timestamp;
        return this;
    }

    @Override
    public String toString() {
        return "ChargerState{" +
                "state=" + state +
                ", timestamp=" + timestamp +
                '}';
    }
}
