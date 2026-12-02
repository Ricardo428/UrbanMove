// Panel "Ahora mismo": flota por estado y por zona, y órdenes por estado, de GET /api/v1/analytics/overview.
// Analytics pregunta a cada servicio dueño en el momento; si uno no responde, su bloque llega null y su fuente DOWN,
// y este panel lo enseña sin dejar de pintar los demás bloques (degradación funcional).
import { api } from "./api.js";
import { latestOnly, onAdminChange, poller } from "./admin.js";
import { formatNumber, formatTime, renderTable, renderTiles, statusBadge } from "./dash-view.js";
import { show, showError } from "./ui.js";

const REFRESH_MS = 10_000;

// Los nueve estados de availability, en el orden en que se leen en la demo. Los seis primeros son los que pide
// el enunciado (disponibles, reservados, en uso, en carga, en reparación, retirados).
const FLEET_STATES = [
    ["AVAILABLE", "Disponibles"],
    ["RESERVED", "Reservados"],
    ["IN_USE", "En uso"],
    ["CHARGING", "En carga"],
    ["REPAIRING", "En reparación"],
    ["RETIRED", "Retirados (baja)"],
    ["WITHDRAWN", "Retirados para mantenimiento"],
    ["LOW_BATTERY", "Batería baja"],
    ["READY_FOR_SERVICE", "Listos para volver"],
];
const MAINTENANCE_STATES = [["OPEN", "Abiertas"], ["WITHDRAWN", "Recurso retirado"], ["IN_PROGRESS", "En curso"], ["COMPLETED", "Completadas"]];
const RELOCATION_STATES = [["OPEN", "Abiertas"], ["IN_PROGRESS", "En curso"], ["COMPLETED", "Completadas"], ["CANCELLED", "Canceladas"]];
const SOURCE_LABELS = { availability: "Availability", "maintenance-orders": "Maintenance Orders", "relocation-orders": "Relocation Orders" };

const fleetTiles = document.getElementById("fleet-tiles");
const fleetZones = document.getElementById("fleet-zones");
const maintenanceTiles = document.getElementById("orders-maintenance");
const relocationTiles = document.getElementById("orders-relocation");
const sourcesLine = document.getElementById("live-sources");
const updated = document.getElementById("live-updated");
const result = document.getElementById("live-result");

const guard = latestOnly();
const refresh = poller(REFRESH_MS, load);
// Lo último que se pintó de cada bloque, para enseñar el cambio en la siguiente recarga.
let previous = {};

onAdminChange(() => refresh.start(), clear);

async function load() {
    const ticket = guard.next();
    try {
        const overview = await api("GET", "/api/v1/analytics/overview");
        if (guard.isCurrent(ticket)) {
            paint(overview);
        }
    } catch (error) {
        if (guard.isCurrent(ticket)) {
            // Analytics no responde: se deja lo último pintado y se avisa. No es lo mismo que un dueño caído.
            showError(result, error);
        }
    }
}

// Un bloque null es un dueño que no respondió a Analytics: se avisa en su sitio y los demás bloques se pintan igual.
function paint(overview) {
    const { fleet, maintenanceOrders, relocationOrders } = overview;
    if (fleet) {
        renderTiles(fleetTiles, tiles(FLEET_STATES, fleet.byStatus), previous.fleet?.byStatus);
        paintZones(fleet.byZone);
    } else {
        showNoData(fleetTiles, "availability");
        fleetZones.replaceChildren();
    }
    if (maintenanceOrders) {
        renderTiles(maintenanceTiles, tiles(MAINTENANCE_STATES, maintenanceOrders), previous.maintenanceOrders);
    } else {
        showNoData(maintenanceTiles, "maintenance-orders");
    }
    if (relocationOrders) {
        renderTiles(relocationTiles, tiles(RELOCATION_STATES, relocationOrders), previous.relocationOrders);
    } else {
        showNoData(relocationTiles, "relocation-orders");
    }

    // Si un bloque no llegó, se conserva el último conocido para comparar cuando vuelva.
    previous = {
        fleet: fleet ?? previous.fleet,
        maintenanceOrders: maintenanceOrders ?? previous.maintenanceOrders,
        relocationOrders: relocationOrders ?? previous.relocationOrders,
    };
    paintSources(overview.sources);
    updated.textContent = "Actualizado a las " + formatTime(new Date(overview.generatedAt)) + ".";
    show(result, "", false);
}

function tiles(states, counts) {
    return states.map(([key, label]) => ({ key, label, value: counts[key] ?? 0 }));
}

function paintZones(byZone) {
    const columns = [{ label: "Zona", value: (zone) => zone.zoneId }];
    for (const [key, label] of FLEET_STATES) {
        columns.push({ label, numeric: true, value: (zone) => formatNumber(zone[key] ?? 0) });
    }
    columns.push({ label: "Total", numeric: true, value: (zone) => formatNumber(zoneTotal(zone)) });
    renderTable(fleetZones, columns, byZone, "No hay recursos registrados.");
}

function zoneTotal(zone) {
    return FLEET_STATES.reduce((sum, [key]) => sum + (zone[key] ?? 0), 0);
}

function paintSources(sources) {
    const parts = Object.entries(sources).map(([name, state]) =>
        statusBadge(state === "UP" ? "up" : "down", (SOURCE_LABELS[name] ?? name) + (state === "UP" ? " responde" : " no responde")));
    const label = document.createTextNode("Fuentes: ");
    sourcesLine.replaceChildren(label, ...parts.flatMap((part, index) => index === 0 ? [part] : [document.createTextNode(" · "), part]));
}

function showNoData(container, source) {
    const message = document.createElement("p");
    message.className = "hint";
    message.append(statusBadge("down", "Sin datos: " + (SOURCE_LABELS[source] ?? source) + " no responde."));
    container.replaceChildren(message);
}

function clear() {
    refresh.stop();
    guard.cancel();
    previous = {};
    for (const element of [fleetTiles, fleetZones, maintenanceTiles, relocationTiles, sourcesLine, updated]) {
        element.replaceChildren();
    }
    show(result, "", false);
}
