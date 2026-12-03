// Lo que comparten las dos listas de la app de mantenimiento: cargar órdenes, saber si son de este operario,
// pintar el estado y ejecutar una acción sin que se pueda pulsar dos veces.
import { api } from "./api.js";
import { session } from "./session.js";
import { show, showError } from "./ui.js";

const STATUS_KIND = { OPEN: "open", WITHDRAWN: "active", IN_PROGRESS: "active", COMPLETED: "done", CANCELLED: "closed" };
const STATUS_ICON = { open: "○", active: "◐", done: "●", closed: "✕" };

/**
 * Las órdenes que se ven con el filtro elegido. "ACTIVE" son las de activeStates, "ALL" todas, y cualquier otro valor
 * es un estado, que filtra el propio servicio (?status=). Las órdenes en estados de withDetail se completan con
 * GET /{orderId}: la lista no trae el operario, y sin él no se sabe si la orden es de este operario.
 */
export async function loadOrders(base, filter, activeStates, withDetail) {
    const query = filter === "ACTIVE" || filter === "ALL" ? "" : "?status=" + encodeURIComponent(filter);
    const list = await api("GET", base + query);
    const shown = filter === "ACTIVE" ? list.filter((order) => activeStates.includes(order.status)) : list;
    return Promise.all(shown.map(async (order) => {
        if (!withDetail.includes(order.status)) {
            return order;
        }
        try {
            return { ...order, ...(await api("GET", base + "/" + encodeURIComponent(order.orderId))) };
        } catch {
            return order; // Sin el detalle, la fila se ve igual; el servicio decide si la acción es suya.
        }
    }));
}

/** Si el id del operario aún no se conoce, se da por suya: el servicio rechaza con 403 la de otro. */
export function isMine(order) {
    const userId = session.current()?.userId;
    return !userId || !order.operatorId || order.operatorId === userId;
}

export function operatorText(order) {
    if (!order.operatorId) {
        return "–";
    }
    return order.operatorId === session.current()?.userId ? "Tú" : "Otro operario (" + order.operatorId + ")";
}

/** Estado con icono y texto, nunca solo color. */
export function statusBadge(status, labels) {
    const kind = STATUS_KIND[status] ?? "closed";
    const badge = document.createElement("span");
    badge.className = "status " + kind;
    badge.textContent = STATUS_ICON[kind] + " " + (labels[status] ?? status);
    return badge;
}

export function button(text, onClick) {
    const element = document.createElement("button");
    element.type = "button";
    element.textContent = text;
    element.addEventListener("click", onClick);
    return element;
}

export function actions(...elements) {
    const wrapper = document.createElement("span");
    wrapper.className = "actions";
    wrapper.append(...elements);
    return wrapper;
}

/**
 * Ejecuta una acción del operario: desactiva los botones de la lista mientras tanto (un doble clic no manda dos
 * peticiones), enseña el resultado o el error con su id de correlación, y vuelve a cargar la lista.
 */
export async function runAction(container, result, action, reload) {
    const buttons = [...container.querySelectorAll("button")];
    buttons.forEach((element) => (element.disabled = true));
    try {
        show(result, await action(), false);
    } catch (error) {
        showError(result, error);
    } finally {
        buttons.forEach((element) => (element.disabled = false));
        await reload();
    }
}
