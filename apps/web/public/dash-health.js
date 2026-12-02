// Panel "Salud del sistema": servicios activos y eventos fallidos, de GET /api/v1/analytics/system-health.
// Un servicio está activo si su /actuator/health responde UP; un evento fallido es un mensaje que acabó en una
// dead-letter queue tras 3 intentos (o que no era un evento válido).
import { api } from "./api.js";
import { latestOnly, onAdminChange, poller } from "./admin.js";
import { formatNumber, formatTime, renderTable, renderTiles, statusBadge } from "./dash-view.js";
import { show, showError } from "./ui.js";

const REFRESH_MS = 10_000;

const tilesBox = document.getElementById("health-tiles");
const servicesTable = document.getElementById("health-services");
const queuesTable = document.getElementById("health-dlq");
const updated = document.getElementById("health-updated");
const result = document.getElementById("health-result");

const guard = latestOnly();
const refresh = poller(REFRESH_MS, load);
let previous = null;

onAdminChange(() => refresh.start(), clear);

async function load() {
    const ticket = guard.next();
    try {
        const health = await api("GET", "/api/v1/analytics/system-health");
        if (guard.isCurrent(ticket)) {
            paint(health);
        }
    } catch (error) {
        if (guard.isCurrent(ticket)) {
            showError(result, error);
        }
    }
}

function paint(health) {
    const up = health.services.filter((service) => service.status === "UP").length;
    const counts = { up, down: health.services.length - up, failedEvents: health.failedEvents };
    renderTiles(tilesBox, [
        { key: "up", label: "Servicios activos", value: counts.up },
        { key: "down", label: "Servicios caídos", value: counts.down },
        { key: "failedEvents", label: "Eventos fallidos (DLQ)", value: counts.failedEvents },
    ], previous);
    previous = counts;

    // Los caídos primero: es lo que hay que ver de un vistazo.
    const services = [...health.services].sort((a, b) => (a.status === "UP") - (b.status === "UP") || a.name.localeCompare(b.name));
    renderTable(servicesTable, [
        { label: "Servicio", value: (service) => service.name },
        { label: "Estado", value: (service) => service.status === "UP" ? statusBadge("up", "Activo") : statusBadge("down", "No responde") },
    ], services, "Analytics no vigila ningún servicio.");

    if (health.deadLetterQueues === null) {
        // Analytics no pudo leer SQS: los servicios sí se informan, las colas no.
        renderTable(queuesTable, [{ label: "Cola", value: () => "" }], [], "No se han podido leer las colas (SQS no responde).");
    } else {
        const queues = [...health.deadLetterQueues].sort((a, b) => b.messages - a.messages || a.queue.localeCompare(b.queue));
        renderTable(queuesTable, [
            { label: "Dead-letter queue", value: (queue) => queue.queue },
            { label: "Mensajes", numeric: true, value: (queue) => queue.messages > 0
                ? statusBadge("down", formatNumber(queue.messages)) : formatNumber(queue.messages) },
        ], queues, "No hay dead-letter queues.");
    }
    updated.textContent = "Actualizado a las " + formatTime(new Date(health.generatedAt)) + ".";
    show(result, "", false);
}

function clear() {
    refresh.stop();
    guard.cancel();
    previous = null;
    for (const element of [tilesBox, servicesTable, queuesTable, updated]) {
        element.replaceChildren();
    }
    show(result, "", false);
}
