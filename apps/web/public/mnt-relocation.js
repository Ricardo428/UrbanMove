// Órdenes de recolocación (paso 6 del flujo 11.3): recoger recursos en la zona origen y completarlas en la destino.
// Para recoger, el operario elige qué recursos se lleva entre los disponibles del tipo de la orden en la zona origen.
import { api } from "./api.js";
import { onRoleChange, poller, latestOnly } from "./admin.js";
import { TYPE_LABELS, formatDateTime, formatTime, renderTable } from "./dash-view.js";
import { actions, button, isMine, loadOrders, operatorText, runAction, statusBadge } from "./mnt-common.js";
import { show, showError } from "./ui.js";

const BASE = "/api/v1/relocation-orders";
const ACTIVE = ["OPEN", "IN_PROGRESS"];
const LABELS = { OPEN: "Abierta", IN_PROGRESS: "En curso", COMPLETED: "Completada", CANCELLED: "Cancelada" };

const filter = document.getElementById("ro-filter");
const table = document.getElementById("ro-table");
const result = document.getElementById("ro-result");
const updated = document.getElementById("ro-updated");
const pickupForm = document.getElementById("ro-pickup");
const pickupTitle = document.getElementById("ro-pickup-title");
const pickupHint = document.getElementById("ro-pickup-hint");
const pickupList = document.getElementById("ro-pickup-list");
const section = table.closest("section");

const guard = latestOnly();
const refresher = poller(10_000, load);
let pickupOrder = null; // la orden cuya recogida está abierta

async function load() {
    const ticket = guard.next();
    try {
        const orders = await loadOrders(BASE, filter.value, ACTIVE, ["IN_PROGRESS", "COMPLETED"]);
        if (!guard.isCurrent(ticket)) {
            return;
        }
        render(orders);
        show(updated, "Actualizado a las " + formatTime(new Date()) + ".", false);
    } catch (error) {
        if (guard.isCurrent(ticket)) {
            showError(updated, error);
        }
    }
}

function render(orders) {
    renderTable(table, [
        { label: "Orden", value: (order) => order.orderId },
        { label: "Tipo", value: (order) => TYPE_LABELS[order.vehicleType] ?? order.vehicleType },
        { label: "Desde", value: (order) => order.fromZoneId },
        { label: "Hasta", value: (order) => order.toZoneId },
        { label: "Cantidad", value: (order) => order.quantity, numeric: true },
        { label: "Estado", value: (order) => statusBadge(order.status, LABELS) },
        { label: "Recursos recogidos", value: (order) => order.vehicleIds?.length ? order.vehicleIds.join(", ") : "–" },
        { label: "Operario", value: operatorText },
        { label: "Creada", value: (order) => formatDateTime(order.createdAt) },
        { label: "Acción", value: actionsFor },
    ], orders, "No hay órdenes con este filtro.");
}

function actionsFor(order) {
    if (order.status === "OPEN") {
        return actions(button("Recoger…", () => openPickup(order)));
    }
    if (order.status !== "IN_PROGRESS" || !isMine(order)) {
        return "–";
    }
    const buttons = [button("Completar", () => complete(order))];
    // Recoger otra vez sirve para llevarse más hasta la cantidad, o para repetir un recurso sin respuesta.
    if ((order.vehicleIds?.length ?? 0) < order.quantity) {
        buttons.push(button("Recoger más…", () => openPickup(order)));
    }
    return actions(...buttons);
}

function complete(order) {
    return runAction(section, result, async () => {
        const body = await api("POST", BASE + "/" + encodeURIComponent(order.orderId) + "/complete");
        return "Orden " + body.orderId + " completada: " + body.vehicleIds.join(", ") + " ya están en " + body.toZoneId + ".";
    }, load);
}

/**
 * Abre la selección de recursos: los disponibles del tipo de la orden en la zona origen (Availability). Si la orden
 * ya está en curso, los que ya reclamó van marcados y se envían otra vez: el PUT de Availability es idempotente, así
 * que repetirlos confirma los que se quedaron sin respuesta.
 */
async function openPickup(order) {
    pickupOrder = order;
    const claimed = order.vehicleIds ?? [];
    pickupTitle.textContent = "Recoger para " + order.orderId + ": " + order.quantity + " "
        + (TYPE_LABELS[order.vehicleType] ?? order.vehicleType).toLowerCase() + "(s) de " + order.fromZoneId
        + " a " + order.toZoneId;
    pickupList.replaceChildren();
    pickupForm.hidden = false;
    show(pickupHint, "Cargando los recursos disponibles en " + order.fromZoneId + "…", false);
    try {
        const query = "?zoneId=" + encodeURIComponent(order.fromZoneId) + "&type=" + encodeURIComponent(order.vehicleType);
        const available = await api("GET", "/api/v1/availability" + query);
        if (pickupOrder !== order) {
            return; // Mientras cargaba se abrió otra orden o se cerró.
        }
        const ids = [...claimed, ...available.map((vehicle) => vehicle.vehicleId).filter((id) => !claimed.includes(id))];
        pickupList.replaceChildren(...ids.map((id, index) => checkbox(id, claimed.includes(id), index < order.quantity)));
        limitToQuantity();
        show(pickupHint, ids.length === 0
            ? "No hay ningún recurso disponible de ese tipo en " + order.fromZoneId + " ahora mismo."
            : "Marca como mucho " + order.quantity + ". Se proponen los primeros; si alguno ya no está disponible,"
                + " se recogen los demás y la respuesta dice cuál falló.", ids.length === 0);
    } catch (error) {
        if (pickupOrder === order) {
            showError(pickupHint, error);
        }
    }
}

function checkbox(vehicleId, claimed, checked) {
    const label = document.createElement("label");
    const input = document.createElement("input");
    input.type = "checkbox";
    input.value = vehicleId;
    input.checked = checked;
    input.addEventListener("change", limitToQuantity);
    label.append(input, " " + vehicleId + (claimed ? " (ya reclamado por esta orden)" : ""));
    return label;
}

// No se pueden marcar más que la cantidad de la orden: el servicio respondería 400.
function limitToQuantity() {
    const boxes = [...pickupList.querySelectorAll("input")];
    const full = boxes.filter((box) => box.checked).length >= pickupOrder.quantity;
    boxes.forEach((box) => (box.disabled = full && !box.checked));
}

function closePickup() {
    pickupOrder = null;
    pickupForm.hidden = true;
    pickupList.replaceChildren();
}

pickupForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    const order = pickupOrder;
    const vehicleIds = [...pickupList.querySelectorAll("input:checked")].map((box) => box.value);
    if (vehicleIds.length === 0) {
        show(pickupHint, "Marca al menos un recurso.", true);
        return;
    }
    await runAction(section, result, async () => {
        const body = await api("POST", BASE + "/" + encodeURIComponent(order.orderId) + "/pickup", { vehicleIds });
        closePickup();
        const rejected = body.rejected.map((item) => item.vehicleId + " (" + item.reason + ")");
        return "Orden " + body.orderId + " en curso. Retirados: " + (body.withdrawn.join(", ") || "ninguno") + "."
            + (rejected.length ? " No se pudieron recoger: " + rejected.join("; ") + "." : "");
    }, load);
});

document.getElementById("ro-pickup-close").addEventListener("click", closePickup);
filter.addEventListener("change", load);

onRoleChange("MAINTENANCE", () => refresher.start(), () => {
    refresher.stop();
    guard.cancel();
    closePickup();
    table.replaceChildren();
    show(result, "", false);
    show(updated, "", false);
});

// Al confirmarse el id del operario se sabe qué órdenes son suyas: se vuelve a pintar con los botones correctos.
window.addEventListener("session-changed", () => {
    if (table.childElementCount > 0) {
        load();
    }
});
