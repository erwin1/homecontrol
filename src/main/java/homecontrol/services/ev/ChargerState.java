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
    private Long sessionNumber;
    private String vehicleTag;
    private boolean waitingForTag;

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

    /** Number the charger gave to the charging session, null when unknown. */
    public Long getSessionNumber() {
        return sessionNumber;
    }

    public ChargerState setSessionNumber(Long sessionNumber) {
        this.sessionNumber = sessionNumber;
        return this;
    }

    /** RFID tag that started the charging session, null when unknown. */
    public String getVehicleTag() {
        return vehicleTag;
    }

    public ChargerState setVehicleTag(String vehicleTag) {
        this.vehicleTag = vehicleTag;
        return this;
    }

    /** True when a vehicle is plugged in, but the RFID tag that will identify it has not been scanned yet. */
    public boolean isWaitingForTag() {
        return waitingForTag;
    }

    public ChargerState setWaitingForTag(boolean waitingForTag) {
        this.waitingForTag = waitingForTag;
        return this;
    }

    @Override
    public String toString() {
        return "ChargerState{" +
                "state=" + state +
                ", timestamp=" + timestamp +
                ", sessionNumber=" + sessionNumber +
                ", vehicleTag=" + vehicleTag +
                ", waitingForTag=" + waitingForTag +
                '}';
    }
}
