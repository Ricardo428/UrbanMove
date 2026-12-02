// Panel "Tendencias": los cinco data marts de Analytics y su estado. Responden a "qué ha pasado" por franja, zona y
// tipo; los construye la Lambda de marts desde la capa curated/ del Data Lake, así que van algo por detrás de la
// realidad, y cada tabla lo dice ("datos de las 16:04"). Cada consulta se pinta y falla por su cuenta.
import { api } from "./api.js";
import { latestOnly, onAdminChange, poller } from "./admin.js";
import { TYPE_LABELS, barCell, formatDateTime, formatNumber, renderTable } from "./dash-view.js";
import { show, showError } from "./ui.js";

// La Lambda de marts se ejecuta cada minuto: recargar más a menudo no trae datos nuevos.
const REFRESH_MS = 60_000;
const DEFAULT_HOURS = 24;

const MART_LABELS = {
    mart_demand: "Demanda", mart_rides: "Viajes", mart_reservations: "Reservas",
    mart_maintenance: "Mantenimiento", mart_operations: "Recolocación",
};
const REASON_LABELS = { BATTERY_LOW: "Batería baja", FAULT: "Avería", USAGE: "Uso", UNKNOWN: "Desconocido" };

const form = document.getElementById("trends-filters");
const zoneSelect = form.zoneId;
const result = document.getElementById("trends-result");
const element = (id) => document.getElementById(id);

const guard = latestOnly();
const refresh = poller(REFRESH_MS, load);
// Nombre de cada zona, para no enseñar identificadores técnicos. Si zones no responde, se usan los identificadores.
let zoneNames = new Map();

form.addEventListener("submit", (event) => {
    event.preventDefault();
    refresh.start(); // consulta ya y reinicia el ciclo de 60 s con los filtros nuevos
});
onAdminChange(start, clear);

async function start() {
    setDefaultInterval();
    try {
        const zones = await api("GET", "/api/v1/zones");
        zoneNames = new Map(zones.map((zone) => [zone.zoneId, zone.name]));
        zoneSelect.replaceChildren(new Option("Todas", ""), ...zones.map((zone) => new Option(zone.name, zone.zoneId)));
    } catch {
        // Sin zonas se puede consultar igual, sin filtrar por zona.
    }
    refresh.start();
}

/** Las últimas 24 h hasta la hora en punto siguiente, en hora local (lo que muestra datetime-local). */
function setDefaultInterval() {
    const to = new Date();
    to.setMinutes(60, 0, 0);
    const from = new Date(to.getTime() - DEFAULT_HOURS * 3_600_000);
    form.from.value = toLocalInput(from);
    form.to.value = toLocalInput(to);
}

function toLocalInput(date) {
    const pad = (n) => String(n).padStart(2, "0");
    return date.getFullYear() + "-" + pad(date.getMonth() + 1) + "-" + pad(date.getDate()) + "T" +
        pad(date.getHours()) + ":" + pad(date.getMinutes());
}

/**
 * Los filtros como query string. Las fechas se eligen en hora local y se envían en UTC (ISO 8601), que es lo que
 * espera Analytics. Los filtros vacíos no se envían: "todas" es no filtrar.
 */
function filters({ zone = true, type = true } = {}) {
    const params = new URLSearchParams();
    params.set("from", new Date(form.from.value).toISOString());
    params.set("to", new Date(form.to.value).toISOString());
    if (zone && zoneSelect.value) {
        params.set("zoneId", zoneSelect.value);
    }
    if (type && form.vehicleType.value) {
        params.set("vehicleType", form.vehicleType.value);
    }
    return params;
}

async function load() {
    if (!form.reportValidity()) {
        return;
    }
    if (new Date(form.from.value) >= new Date(form.to.value)) {
        show(result, "«Desde» tiene que ser anterior a «Hasta».", true);
        return;
    }
    show(result, "", false);
    const ticket = guard.next();
    const routes = filters();
    routes.set("groupBy", "route");
    const hourly = (params) => {
        params.set("granularity", "hour");
        return params;
    };

    // Todas a la vez; cada panel recibe su respuesta o su error y se pinta solo.
    const panels = [
        ["/api/v1/analytics/marts", paintMarts, "marts-status"],
        ["/api/v1/analytics/demand/series?" + hourly(filters()), paintDemand, "demand-table"],
        ["/api/v1/analytics/rides?" + hourly(filters()), paintRides, "rides-table"],
        ["/api/v1/analytics/rides?" + routes, paintRoutes, "routes-table"],
        ["/api/v1/analytics/reservations?" + filters(), paintReservations, "reservations-table"],
        ["/api/v1/analytics/maintenance?" + filters({ zone: false, type: false }), paintMaintenance, "maintenance-table"],
        ["/api/v1/analytics/operations?" + filters(), paintOperations, "operations-table"],
    ];
    const responses = await Promise.allSettled(panels.map(([path]) => api("GET", path)));
    if (!guard.isCurrent(ticket)) {
        return;
    }
    responses.forEach((response, index) => {
        const [, paint, tableId] = panels[index];
        if (response.status === "fulfilled") {
            paint(response.value);
        } else {
            paintError(tableId, response.reason);
        }
    });
}

function paintError(tableId, error) {
    const table = element(tableId);
    table.replaceChildren();
    const meta = element(tableId.replace("-table", "-meta"));
    showError(meta ?? result, error);
}

/** "Datos de las 16:04" o, si la Lambda aún no ha escrito ese mart, que no hay datos todavía. */
function paintMeta(id, response, extra = "") {
    const meta = element(id);
    meta.classList.remove("error");
    meta.textContent = response.dataAsOf
        ? "Datos del mart a " + formatDateTime(response.dataAsOf) + "." + extra
        : "Este mart aún no se ha construido: la Lambda de marts no ha escrito todavía." + extra;
}

const zone = (id) => zoneNames.get(id) ?? id;
const type = (value) => TYPE_LABELS[value] ?? value;
const hour = (iso) => formatDateTime(iso);
const max = (rows, field) => Math.max(0, ...rows.map((row) => row[field]));

function paintMarts(marts) {
    renderTable(element("marts-status"), [
        { label: "Mart", value: (m) => MART_LABELS[m.mart] ?? m.mart },
        { label: "Actualizado", value: (m) => formatDateTime(m.refreshedAt) },
        { label: "Datos hasta", value: (m) => formatDateTime(m.dataUpTo) },
        { label: "Ventana recalculada", value: (m) => formatDateTime(m.windowFrom) + " → " + formatDateTime(m.windowTo) },
        { label: "Filas", numeric: true, value: (m) => formatNumber(m.rowsWritten) },
    ], marts, "Ningún mart se ha construido todavía.");
}

function paintDemand(response) {
    paintMeta("demand-meta", response, " Peticiones = reservas + viajes sin reserva.");
    const top = max(response.rows, "requests");
    renderTable(element("demand-table"), [
        { label: "Hora", value: (r) => hour(r.bucketStart) },
        { label: "Zona", value: (r) => zone(r.zoneId) },
        { label: "Tipo", value: (r) => type(r.vehicleType) },
        { label: "Reservas", numeric: true, value: (r) => formatNumber(r.reservations) },
        { label: "Viajes sin reserva", numeric: true, value: (r) => formatNumber(r.ridesWithoutReservation) },
        { label: "Peticiones", value: (r) => barCell(r.requests, top) },
    ], response.rows);
}

function paintRides(response) {
    paintMeta("rides-meta", response, " Por hora de fin del viaje; la zona filtra el origen.");
    const top = max(response.rows, "rides");
    renderTable(element("rides-table"), [
        { label: "Hora", value: (r) => hour(r.bucketStart) },
        { label: "Origen", value: (r) => zone(r.originZoneId) },
        { label: "Destino", value: (r) => zone(r.destinationZoneId) },
        { label: "Tipo", value: (r) => type(r.vehicleType) },
        { label: "Viajes", value: (r) => barCell(r.rides, top) },
        { label: "Duración media (min)", numeric: true, value: (r) => formatNumber(r.avgDurationMinutes, 1) },
        { label: "Coste total (€)", numeric: true, value: (r) => formatNumber(r.totalCost, 2) },
    ], response.rows);
}

function paintRoutes(response) {
    const top = max(response.rows, "rides");
    renderTable(element("routes-table"), [
        { label: "Origen", value: (r) => zone(r.originZoneId) },
        { label: "Destino", value: (r) => zone(r.destinationZoneId) },
        { label: "Viajes", value: (r) => barCell(r.rides, top) },
        { label: "Duración media (min)", numeric: true, value: (r) => formatNumber(r.avgDurationMinutes, 1) },
        { label: "Coste total (€)", numeric: true, value: (r) => formatNumber(r.totalCost, 2) },
    ], response.rows);
}

function paintReservations(response) {
    paintMeta("reservations-meta", response, " Por día de creación (UTC): entra un día si empieza dentro del intervalo.");
    renderTable(element("reservations-table"), [
        { label: "Día", value: (r) => r.day },
        { label: "Zona", value: (r) => zone(r.zoneId) },
        { label: "Tipo", value: (r) => type(r.vehicleType) },
        { label: "Creadas", numeric: true, value: (r) => formatNumber(r.created) },
        { label: "Usadas", numeric: true, value: (r) => formatNumber(r.used) },
        { label: "Canceladas", numeric: true, value: (r) => formatNumber(r.cancelled) },
        { label: "Caducadas", numeric: true, value: (r) => formatNumber(r.expired) },
        { label: "Sin resolver", numeric: true, value: (r) => formatNumber(r.pending) },
        { label: "Tasa de caducidad", numeric: true, value: (r) => formatNumber(r.expiredRate * 100, 1) + " %" },
    ], response.rows);
}

function paintMaintenance(response) {
    paintMeta("maintenance-meta", response, " Por día (UTC). Este mart no tiene zona ni tipo: esos filtros no se aplican.");
    renderTable(element("maintenance-table"), [
        { label: "Día", value: (r) => r.day },
        { label: "Motivo", value: (r) => REASON_LABELS[r.reason] ?? r.reason },
        { label: "Detectadas", numeric: true, value: (r) => formatNumber(r.detected) },
        { label: "Retiradas", numeric: true, value: (r) => formatNumber(r.withdrawn) },
        { label: "Reincorporadas", numeric: true, value: (r) => formatNumber(r.returned) },
        { label: "Horas fuera de servicio (media)", numeric: true, value: (r) => formatNumber(r.avgHoursOutOfService, 1) },
    ], response.rows);
}

function paintOperations(response) {
    paintMeta("operations-meta", response, " Por día (UTC); la zona es la de destino de la orden.");
    renderTable(element("operations-table"), [
        { label: "Día", value: (r) => r.day },
        { label: "Zona", value: (r) => zone(r.zoneId) },
        { label: "Tipo", value: (r) => type(r.vehicleType) },
        { label: "Hotspots", numeric: true, value: (r) => formatNumber(r.hotspots) },
        { label: "Órdenes creadas", numeric: true, value: (r) => formatNumber(r.ordersCreated) },
        { label: "Completadas", numeric: true, value: (r) => formatNumber(r.ordersCompleted) },
        { label: "Retraso medio (min)", numeric: true, value: (r) => formatNumber(r.avgDelayMinutes, 1) },
    ], response.rows);
}

function clear() {
    refresh.stop();
    guard.cancel();
    for (const id of ["marts-status", "demand-table", "rides-table", "routes-table", "reservations-table",
        "maintenance-table", "operations-table"]) {
        element(id).replaceChildren();
    }
    for (const id of ["demand-meta", "rides-meta", "reservations-meta", "maintenance-meta", "operations-meta"]) {
        element(id).textContent = "";
    }
    zoneSelect.replaceChildren(new Option("Todas", ""));
    show(result, "", false);
}
