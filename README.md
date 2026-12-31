# homecontrol

## What?

Use power metrics from
 - Solar inverter
 - EV charger
 - Smart power meter
 - Home battery

to
- Control EV charging for optimal power usage
- Monitor live and historical power usage
- Get alerts e.g. high usage

Supported devices:

| Device | Supported | Connection |
|---|---|---|
| EV charger | Peblar, SMA EV Charger | Peblar: local REST API, SMA: local web API |
| Solar inverter | SMA | Modbus TCP |
| Smart power meter | HomeWizard P1 meter | local API |
| Home battery | HomeWizard Plug-In Battery | local API |
| Vehicle | Tesla, Volvo | Tesla: BLE + Tesla API, Volvo: Volvo Cars API |

The project is set up so that new devices are easily pluggable. Get in touch if
you're interested in adding more device implementations.

```mermaid
flowchart TD
    user((User)) -->|"configure + monitor"| app[homecontrol app]

    app -->|"get grid import/export"| meter["Digital meter<br/>(HomeWizard P1)"]
    app -->|"get PV yield"| inverter["Solar inverter<br/>(SMA)"]
    app -->|"get power + state,<br/>set charging current"| charger["EV charger<br/>(Peblar / SMA)"]
    app -->|"get battery level +<br/>charge limit"| ev["EV<br/>(Tesla / Volvo)"]
    app -->|"get power,<br/>allow/block discharging"| battery["Home battery<br/>(HomeWizard)"]
    app -->|"notifications"| slack[Slack]
    app -->|"monthly EV report"| mail[Email]

    charger ---|"charging cable"| ev
```

## Why?

The most important reason to start this project was the introduction of 
the "capacity tariff" in Flanders (Belgium), which changed the way electricity 
consumption was charged. Part of the tariff is now based on how much
electricity is used at the same time. 

EV charging is obviously a major electrity consumer, but luckily it is also
relatively easy to control, which is where this project comes in.

## Get started

### Configure

Make sure to configure these settings in `.env`:
```
#EV CHARGER
EVCHARGING_CHARGER_TYPE=PEBLAR             # PEBLAR or SMA (default PEBLAR)
EVCHARGING_CHARGER_IP=...
EVCHARGING_CHARGER_APITOKEN=...            # Peblar only
EVCHARGING_CHARGER_WEBPASSWORD=...         # Peblar only, optional: recognize the car by its RFID tag
EVCHARGING_CHARGER_USERNAME=...            # SMA only
EVCHARGING_CHARGER_PASSWORD=...            # SMA only
EVCHARGING_CONSUMPTIONMETER_OFFSET=0       # optional, Wh added to the charger's meter reading
EVCHARGING_FAILSAFE_A=6                    # optional, amps to fall back to when control keeps failing, 0 = stop (default 6)
#SMA INVERTER
EVCHARGING_INVERTER_IP=...
#TESLA
EVCHARGING_TESLA_NAME=...
EVCHARGING_TESLA_VEHICLE=...               # leave unset to disable Tesla
EVCHARGING_TESLA_VEHICLE_VIN=...
EVCHARGING_TESLA_KEY_NAME=...
EVCHARGING_TESLA_TOKEN_NAME=...
EVCHARGING_TESLA_CACHE_FILE=...
EVCHARGING_TESLA_COMMAND_SDK=...
EVCHARGING_TESLA_REFRESHTOKEN=...
EVCHARGING_TESLA_TAGS=...                  # optional, RFID tag(s) used for this car, comma separated
#VOLVO
EVCHARGING_VOLVO_NAME=...
EVCHARGING_VOLVO_VEHICLE_VIN=...           # leave unset to disable Volvo
EVCHARGING_VOLVO_APIKEY=...
EVCHARGING_VOLVO_TAGS=...                  # optional, RFID tag(s) used for this car, comma separated
#SLACK
EVCHARGING_SLACK_URL=...
EVCHARGING_SLACK_CHANNEL=...
#HOMEWIZARD
EVCHARGING_HWEP1_IP=...
EVCHARGING_HWEP1_TOKEN=...
EVCHARGING_HWEP1_BATTERY_IP=...
EVCHARGING_HWEP1_BATTERY_TOKEN=...
#METRICS
METRICSLOGGER_DATA=...path/to/data...
```

*Peblar*

Set `EVCHARGING_CHARGER_TYPE=PEBLAR`. In the Peblar admin web interface:

- Enable the **Local REST API**, generate an API token with **write access** and configure it as `EVCHARGING_CHARGER_APITOKEN`.
  Modbus is not needed and can stay disabled.
- Set the charging mode to **Standard**. The Peblar's own solar or scheduled modes would override the
  charging current homecontrol sets.
- Optionally set a **household power limit** as a safety net (e.g. when homecontrol is not running).
  The charger always uses the lowest of this limit and the current set by homecontrol.

Check the API works:

```shell
curl -s -H "Authorization: <token>" http://<peblar-ip>/api/wlac/v1/health
```

This should return `"AccessMode" : "ReadWrite"`.

To recognize the car by the RFID tag used to start charging, set `EVCHARGING_CHARGER_WEBPASSWORD` to the password of
the admin web interface, and `EVCHARGING_TESLA_TAGS` / `EVCHARGING_VOLVO_TAGS` to the tag identifiers shown in its
authorization settings. This also detects a car change between two runs of the control loop. It uses the undocumented
API of the web interface, so it can stop working after a firmware update. Without it, or for an unknown tag,
homecontrol asks the cars themselves which one is connected.

Between plugging in and scanning the tag, homecontrol waits and does not contact the cars. If the tag is still not
scanned at the next check, you get a notification: 1 to 2 minutes after plugging in.

To stop charging, homecontrol sets the charging current to 0 A, and this stays set on the charger. If homecontrol
is not running, charging will not start when a car is plugged in. Switching the mode to OFF in the config page
resets the current to 32 A.

If the control loop fails 2 times in a row (e.g. the P1 meter is offline), homecontrol limits charging to
`EVCHARGING_FAILSAFE_A` until it works again. This never starts charging or raises a lower current. Both supported
chargers have a minimum of 6 A, so 1-5 results in 6 A. It cannot help when the charger itself is unreachable.

When replacing a charger, set `EVCHARGING_CONSUMPTIONMETER_OFFSET` to the last logged meter reading of the old
charger, so the charger energy history stays continuous.

*SMA*

For the SMA EV Charger, set `EVCHARGING_CHARGER_TYPE=SMA` and configure the local IP address and the username
and password of its admin web interface.

The SMA inverter is read over Modbus TCP, which is disabled by default. Enable it in the inverter's web interface
under Device Configuration -> External Communication -> Modbus -> TCP Server (port 502).

*Tesla*

This tool communicates with a Tesla vehicle via BLE using the `tesla-control` SDK from [this repository](https://github.com/teslamotors/vehicle-command).
Using BLE requires you to run this tool on a bluetooth-capable device in range of the vehicle. 

Follow [these instructions](https://github.com/teslamotors/vehicle-command?tab=readme-ov-file#installing-locally) to install the `tesla-control` tool locally.

Then follow the [instructions to configure](https://github.com/teslamotors/vehicle-command/blob/main/cmd/tesla-control/README.md)  the Tesla SDK. 
This involves generating a key pair on the bluetooth device you will be running this tool from, and allowing access to it inside your vehicle (by tapping your keycard when requested).

Make sure to run some commands to make sure everything works as expected. e.g.

```shell
./tesla-control -ble -debug wake
./tesla-control -ble -debug honk
```

If your car honks, it works!

Then make sure to configure the path of the command SDK in `.env` as `EVCHARGING_TESLA_COMMAND_SDK`, together with the other 
env variables the Tesla SDK requires: `EVCHARGING_TESLA_VEHICLE_VIN`, `EVCHARGING_TESLA_KEY_NAME` and  `EVCHARGING_TESLA_TOKEN_NAME`.

*Volvo*

Volvo vehicles are read via the [Volvo Cars API](https://developer.volvocars.com). Create an application to get an API key,
then visit http://localhost:8080/volvo-setup once homecontrol is running to authorize access to your vehicle.

*HomeWizard*

Check [this page](https://api-documentation.homewizard.com/docs/discovery) on how to find the local IP address of the
P1 meter and the battery, and how to get an API token for each.

*Slack*

This is optional. When configured, this slack webhook will be used to send useful notifications.

### Run

Build and run:

```shell
./mvnw quarkus:run
```

Or package and run with Java:

```shell
./mvnw package
java -jar target/quarkus-app/quarkus-run.jar
```

Once running, you can visit:

- Live dashboard: http://localhost:8080
- Historical data: http://localhost:8080/details.html
- Config: http://localhost:8080/config
