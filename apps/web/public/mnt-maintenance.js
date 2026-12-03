// Órdenes de mantenimiento (pasos 3 a 5 del flujo 11.2): retirar el recurso, registrar la tarea y devolverlo
// al servicio. Cada botón es un POST a maintenance-orders, que cambia el estado del recurso en Availability.
import { api } from "./api.js";
import { onRoleChange, poller, latestOnly } from "./admin.js";
import { formatDateTime, formatTime, renderTable } from "./dash-view.js";
import { actions, button, isMine, loadOrders, operatorText, runAction, statusBadge } from "./mnt-common.js";
import { show, showError } from "./ui.js";

const BASE = "/api/v1/maintenance-orders";
const ACTIVE = ["OPEN", "WITHDRAWN", "IN_PROGRESS"];
const LABELS = { OPEN: "Abierta", WITHDRAWN: "Retirada", IN_PROGRESS: "En tarea", COMPLETED: "Completada" };
const REASONS = { BATTERY_LOW: "Batería baja", FAULT: "Avería", USAGE: "Uso" };
const TASKS = { RECHARGE: "Recarga", REPAIR: "Reparación", REVIEW: "Revisión" };
// La tarea que se propone según el motivo de la orden; el operario puede cambiarla.
const DEFAULT_TASK = { BATTERY_LOW: "RECHARGE", FAULT: "REPAIR", USAGE: "REVIEW" };

const filter = document.getElementById("mo-filter");
const table = document.getElementById("mo-table");
const result = document.getElementById("mo-result");
const updated = document.getElementById("mo-updated");
const section = table.closest("section");

// La tarea elegida en cada fila sobrevive a la recarga de la lista.
const chosenTask = new Map();
const guard = latestOnly();
const refresher = poller(10_000, load);

async function load() {
    const ticket = guard.next();
    try {
        const orders = await loadOrders(BASE, filter.value, ACTIVE, ["WITHDRAWN", "IN_PROGRESS"]);
        if (!guard.isCurrent(ticket)) {
            return;
        }
        render(orders);
        show(updated, "Actualizado a las " + formatTime(new Date()) + ".", false);
    } catch (error) {
        if (guard.isCurrent(ticket)) {
            // Se deja la última lista que se pudo cargar y se avisa al lado.
            showError(updated, error);
        }
    }
}

function render(orders) {
    renderTable(table, [
        { label: "Orden", value: (order) => order.orderId },
        { label: "Recurso", value: (order) => order.vehicleId },
        { label: "Motivo", value: (order) => REASONS[order.reason] ?? order.reason },
        { label: "Batería", value: (order) => (order.batteryLevelPercent ?? "–") + " %", numeric: true },
        { label: "Estado", value: (order) => statusBadge(order.status, LABELS) },
        { label: "Tarea", value: (order) => TASKS[order.task] ?? "–" },
        { label: "Operario", value: operatorText },
        { label: "Detectada", value: (order) => formatDateTime(order.detectedAt) },
        { label: "Acción", value: actionsFor },
    ], orders, "No hay órdenes con este filtro.");
}

function actionsFor(order) {
    if (order.status === "OPEN") {
        return actions(button("Retirar", () => act("POST", order, "withdraw", undefined,
            (body) => "Orden " + body.orderId + ": recurso " + body.vehicleId + " retirado de la calle.")));
    }
    if (!isMine(order)) {
        return "–";
    }
    if (order.status === "WITHDRAWN") {
        const select = document.createElement("select");
        select.setAttribute("aria-label", "Tarea para " + order.orderId);
        for (const [value, text] of Object.entries(TASKS)) {
            select.append(new Option(text, value));
        }
        select.value = chosenTask.get(order.orderId) ?? DEFAULT_TASK[order.reason] ?? "RECHARGE";
        select.addEventListener("change", () => chosenTask.set(order.orderId, select.value));
        return actions(select, button("Empezar tarea", () => act("POST", order, "start", { task: select.value },
            (body) => "Orden " + body.orderId + ": " + TASKS[body.task].toLowerCase() + " en curso.")));
    }
    if (order.status === "IN_PROGRESS") {
        return actions(button("Volver al servicio", () => act("POST", order, "complete", undefined,
            (body) => "Orden " + body.orderId + " completada: " + body.vehicleId + " vuelve a estar disponible en "
                + body.zoneId + ".")));
    }
    return "–";
}

function act(method, order, step, body, describe) {
    return runAction(section, result, async () => {
        const response = await api(method, BASE + "/" + encodeURIComponent(order.orderId) + "/" + step, body);
        return describe(response);
    }, load);
}

filter.addEventListener("change", load);

onRoleChange("MAINTENANCE", () => refresher.start(), () => {
    refresher.stop();
    guard.cancel();
    chosenTask.clear();
    table.replaceChildren();
    show(result, "", false);
    show(updated, "", false);
});

// Al confirmarse el id del operario se sabe qué órdenes son suyas: se vuelve a pintar con los botones correctos.
window.addEventListener("session-changed", () => {
    if (!table.hidden && table.childElementCount > 0) {
        load();
    }
});
