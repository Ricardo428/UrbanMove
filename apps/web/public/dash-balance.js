// Panel "Zonas con déficit o exceso" (docs/dashboard.md, sección 4). Ningún endpoint lo da tal cual: se compara,
// por zona y tipo, lo que hay disponible ahora (availability) con lo que se pidió en la última hora (mart de demanda).
// Es informativo: quien decide crear una orden de recolocación es la Lambda, con sus propios umbrales.
import { api } from "./api.js";
import { latestOnly, onAdminChange, poller } from "./admin.js";
import { TYPE_LABELS, formatNumber, formatTime, renderTable, statusBadge } from "./dash-view.js";
import { show } from "./ui.js";

const REFRESH_MS = 10_000;
// Exceso: aunque se repitiera la demanda de la última hora, sobrarían al menos estos recursos.
const EXCESS_MARGIN = 3;
const VEHICLE_TYPES = ["BIKE", "SCOOTER"];

const table = document.getElementById("balance-table");
const updated = document.getElementById("balance-updated");
const result = document.getElementById("balance-result");

const guard = latestOnly();
const refresh = poller(REFRESH_MS, load);

onAdminChange(() => refresh.start(), clear);

async function load() {
    const ticket = guard.next();
    // Las tres a la vez y cada una puede fallar sola: sin demanda se siguen viendo los disponibles, y al revés.
    const [zones, available, demand] = await Promise.allSettled([
        api("GET", "/api/v1/zones"),
        api("GET", "/api/v1/availability"),
        api("GET", "/api/v1/analytics/demand?windowMinutes=60"),
    ]);
    if (!guard.isCurrent(ticket)) {
        return;
    }
    const rows = buildRows(valueOf(zones), valueOf(available), valueOf(demand));
    paint(rows);
    paintStatus(zones, available, demand);
}

function valueOf(settled) {
    return settled.status === "fulfilled" ? settled.value : null;
}

/**
 * Una fila por zona y tipo. Salen todas las zonas aunque no tengan recursos ni demanda, para que una zona vacía con
 * peticiones se vea como déficit. Si falta un dato (su servicio no respondió), esa columna queda en null.
 */
function buildRows(zones, available, demand) {
    const zoneNames = new Map((zones ?? []).map((zone) => [zone.zoneId, zone.name]));
    const availableCount = new Map();
    for (const vehicle of available ?? []) {
        const key = vehicle.zoneId + "|" + vehicle.vehicleType;
        availableCount.set(key, (availableCount.get(key) ?? 0) + 1);
        zoneNames.set(vehicle.zoneId, zoneNames.get(vehicle.zoneId) ?? vehicle.zoneId);
    }
    const requests = new Map();
    for (const row of demand?.zones ?? []) {
        requests.set(row.zoneId + "|" + row.vehicleType, row.requests);
        zoneNames.set(row.zoneId, zoneNames.get(row.zoneId) ?? row.zoneId);
    }

    const rows = [];
    for (const [zoneId, name] of zoneNames) {
        for (const type of VEHICLE_TYPES) {
            const key = zoneId + "|" + type;
            const availableNow = available === null ? null : availableCount.get(key) ?? 0;
            const requested = demand === null ? null : requests.get(key) ?? 0;
            rows.push({ zoneId, name, type, availableNow, requested, ...classify(availableNow, requested) });
        }
    }
    // Primero los déficits más graves; luego por zona y tipo.
    return rows.sort((a, b) => (a.balance ?? 0) - (b.balance ?? 0) || a.name.localeCompare(b.name) || a.type.localeCompare(b.type));
}

function classify(availableNow, requested) {
    if (availableNow === null || requested === null) {
        return { balance: null, label: null };
    }
    const balance = availableNow - requested;
    if (requested > availableNow) {
        return { balance, label: "deficit" };
    }
    if (balance >= EXCESS_MARGIN) {
        return { balance, label: "excess" };
    }
    return { balance, label: "balanced" };
}

const LABELS = { deficit: "Déficit", excess: "Exceso", balanced: "Equilibrada" };

function paint(rows) {
    renderTable(table, [
        { label: "Zona", value: (row) => row.name },
        { label: "Tipo", value: (row) => TYPE_LABELS[row.type] },
        { label: "Disponibles", numeric: true, value: (row) => formatNumber(row.availableNow) },
        { label: "Peticiones 1 h", numeric: true, value: (row) => formatNumber(row.requested) },
        { label: "Balance", numeric: true, value: (row) => row.balance === null ? "–" : (row.balance > 0 ? "+" : "") + formatNumber(row.balance) },
        { label: "Estado", value: (row) => row.label ? statusBadge(row.label, LABELS[row.label]) : "–" },
    ], rows, "No hay zonas ni recursos registrados.");
}

function paintStatus(zones, available, demand) {
    const problems = [];
    if (available.status === "rejected") {
        problems.push("Availability no responde: faltan los disponibles");
    }
    if (demand.status === "rejected") {
        problems.push("Analytics no responde: falta la demanda");
    }
    if (zones.status === "rejected") {
        problems.push("Zones no responde: se muestran los identificadores de zona");
    }
    const firstError = [available, demand, zones].find((settled) => settled.status === "rejected")?.reason;
    show(result, problems.length === 0 ? "" : problems.join(". ") + (firstError?.correlationId ? " (id: " + firstError.correlationId + ")" : "") + ".", problems.length > 0);

    const parts = ["Actualizado a las " + formatTime(new Date()) + "."];
    const demandData = valueOf(demand);
    if (demandData) {
        parts.push(demandData.dataUpTo
            ? "Peticiones de " + hourMinute(demandData.windowStart) + " a " + hourMinute(demandData.windowEnd) +
              "; mart al día hasta las " + hourMinute(demandData.dataUpTo) + "."
            : "El mart de demanda aún no se ha construido.");
    }
    updated.textContent = parts.join(" ");
}

function hourMinute(iso) {
    return new Date(iso).toLocaleTimeString("es-ES", { hour: "2-digit", minute: "2-digit" });
}

function clear() {
    refresh.stop();
    guard.cancel();
    table.replaceChildren();
    updated.textContent = "";
    show(result, "", false);
}
