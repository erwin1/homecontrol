// Charging decision debug page: plots one row per control cycle from /metrics/decisions.

const css = getComputedStyle(document.documentElement);
const color = (name, fallback) => (css.getPropertyValue(name) || fallback).trim();

let decisions = [];
let chart;

const dateInput = document.getElementById('date');
const fromHour = document.getElementById('fromHour');
const toHour = document.getElementById('toHour');

for (let h = 0; h <= 24; h++) {
    const label = String(h).padStart(2, '0') + ':00';
    if (h < 24) fromHour.add(new Option(label, h));
    if (h > 0) toHour.add(new Option(label, h));
}

function hourOf(d) { return parseInt(d.time.substring(11, 13), 10); }
function minuteOf(d) { return parseInt(d.time.substring(14, 16), 10); }
function hhmm(d) { return d.time.substring(11, 16); }

/**
 * PV power the car could use: the export if the car were not charging, without what the home battery
 * delivers. Same calculation as exportWhenChargingIsExcluded in PowerCalculator.
 */
function pvSurplusW(d) { return Math.max(0, d.chargingW - d.gridW + Math.min(0, d.homeBatteryW)); }

function today() {
    const now = new Date();
    const pad = n => String(n).padStart(2, '0');
    return now.getFullYear() + '-' + pad(now.getMonth() + 1) + '-' + pad(now.getDate());
}

/** Select the hours around the cycles in which the car was charging (or asked to charge). */
function selectChargingPeriod() {
    const active = decisions.filter(d => d.chargingW > 0 || d.newA > 0);
    if (active.length === 0) {
        fromHour.value = 0;
        toHour.value = 24;
    } else {
        fromHour.value = hourOf(active[0]);
        toHour.value = Math.min(24, hourOf(active[active.length - 1]) + 1);
    }
}

function load() {
    fetch('/metrics/decisions?date=' + encodeURIComponent(dateInput.value))
        .then(r => {
            if (!r.ok) throw new Error('HTTP ' + r.status);
            return r.json();
        })
        .then(data => {
            decisions = data;
            selectChargingPeriod();
            render();
        })
        .catch(e => {
            decisions = [];
            render('Could not load decisions: ' + e.message);
        });
}

function summarize(rows) {
    if (rows.length === 0) return '';
    // the last average of each quarter hour is (close to) that quarter's peak value
    const quarters = new Map();
    rows.forEach(d => {
        const key = d.time.substring(0, 13) + ':' + Math.floor(minuteOf(d) / 15);
        quarters.set(key, d);
    });
    let highest = null;
    quarters.forEach(d => { if (!highest || d.periodAverageW > highest.periodAverageW) highest = d; });

    let changes = 0;
    for (let i = 1; i < rows.length; i++) {
        if (rows[i].newA !== rows[i - 1].newA) changes++;
    }
    const chargedWh = rows.reduce((sum, d) => sum + d.chargingW / 60, 0);
    const solarWh = rows.reduce((sum, d) => sum + d.solarW / 60, 0);
    const maxSolar = rows.reduce((max, d) => d.solarW > max.solarW ? d : max, rows[0]);
    const target = rows[rows.length - 1].targetPeakW;

    return `<span>Highest quarter-hour average: <strong>${highest.periodAverageW} W</strong> (${hhmm(highest)}, target ${target} W)</span>` +
        `<span>Current changes: <strong>${changes}</strong> in ${rows.length} cycles</span>` +
        `<span>Charged: <strong>${(chargedWh / 1000).toFixed(1)} kWh</strong></span>` +
        `<span>Solar in these cycles: <strong>${(solarWh / 1000).toFixed(1)} kWh</strong>` +
        (maxSolar.solarW > 0 ? ` (max ${maxSolar.solarW} W at ${hhmm(maxSolar)})` : '') + `</span>`;
}

function render(message) {
    const from = parseInt(fromHour.value, 10);
    const to = parseInt(toHour.value, 10);
    const rows = decisions.filter(d => hourOf(d) >= from && hourOf(d) < to);

    document.getElementById('message').textContent =
        message || (decisions.length === 0 ? 'No charging decisions logged on this day.' : (rows.length === 0 ? 'No decisions in the selected hours.' : ''));
    document.getElementById('summary').innerHTML = summarize(rows);

    const isQuarterStart = i => i < rows.length && minuteOf(rows[i]) % 15 === 0;

    const data = {
        labels: rows.map(hhmm),
        datasets: [
            {label: 'Grid (W)', data: rows.map(d => d.gridW), borderColor: color('--color-gridin', '#e3110e'), yAxisID: 'y'},
            {label: 'EV charging (W)', data: rows.map(d => d.chargingW), borderColor: color('--color-ev', '#25a5f5'), yAxisID: 'y'},
            {label: 'Solar (W)', data: rows.map(d => d.solarW), borderColor: color('--color-pv', '#43de66'), backgroundColor: 'rgba(67,222,102,0.15)', fill: 'origin', yAxisID: 'y'},
            {label: 'PV surplus for EV (W)', data: rows.map(pvSurplusW), borderColor: '#15803d', borderDash: [4, 3], yAxisID: 'y'},
            {label: 'Quarter-hour average (W)', data: rows.map(d => d.periodAverageW), borderColor: color('--color-gridinnoev', '#ff9b4a'), yAxisID: 'y'},
            {label: 'Projected quarter average (W)', data: rows.map(d => d.projectedAverageW), borderColor: '#a855f7', borderDash: [4, 3], yAxisID: 'y'},
            {label: 'Expected house load (W)', data: rows.map(d => d.expectedHouseLoadW), borderColor: '#b45309', borderDash: [4, 3], yAxisID: 'y'},
            {label: 'Target peak (W)', data: rows.map(d => d.targetPeakW), borderColor: '#64748b', borderDash: [6, 4], yAxisID: 'y'},
            {label: 'Requested (A)', data: rows.map(d => d.newA), borderColor: '#1e293b', stepped: true, yAxisID: 'amps'},
            {label: 'Measured (A)', data: rows.map(d => d.measuredA), borderColor: '#94a3b8', borderDash: [2, 2], yAxisID: 'amps'},
        ].map(ds => Object.assign({pointRadius: 0, borderWidth: 2, tension: 0}, ds)),
    };

    const options = {
        animation: false,
        maintainAspectRatio: false,
        interaction: {mode: 'index', intersect: false},
        scales: {
            x: {
                ticks: {
                    autoSkip: false,
                    maxRotation: 0,
                    callback: (value, i) => isQuarterStart(i) && (to - from <= 3 || minuteOf(rows[i]) === 0) ? hhmm(rows[i]) : '',
                },
                grid: {color: ctx => isQuarterStart(ctx.index) ? 'rgba(100,116,139,0.35)' : 'transparent'},
            },
            y: {position: 'left', title: {display: true, text: 'W'}},
            amps: {position: 'right', min: 0, max: 34, title: {display: true, text: 'A'}, grid: {drawOnChartArea: false}},
        },
        plugins: {
            tooltip: {
                callbacks: {
                    title: items => rows[items[0].dataIndex].time.substring(11, 19),
                    afterBody: items => {
                        const d = rows[items[0].dataIndex];
                        return [
                            '',
                            'Strategy: ' + d.strategy,
                            'Reason: ' + d.reason,
                            'Previously requested: ' + d.requestedA + ' A',
                            'Power difference: ' + d.powerDifferenceW + ' W',
                            'Home battery: ' + d.homeBatteryW + ' W (' + d.homeBatterySoCPct + '%)',
                            'Voltage: ' + d.voltage + ' V',
                        ];
                    },
                },
            },
        },
    };

    if (chart) chart.destroy();
    chart = new Chart(document.getElementById('decisionChart'), {type: 'line', data, options});
}

dateInput.value = new URLSearchParams(location.search).get('date') || today();
dateInput.addEventListener('change', load);
fromHour.addEventListener('change', () => render());
toHour.addEventListener('change', () => render());
document.getElementById('chargingOnly').addEventListener('click', () => { selectChargingPeriod(); render(); });
load();
