// Piezas de pintado que comparten los paneles del dashboard: fichas de un número, tablas, estados y fechas.
// Todo se crea con textContent, nunca con innerHTML: lo que llega de la API se muestra, no se ejecuta.

export const TYPE_LABELS = { BIKE: "Bicicleta", SCOOTER: "Patinete", UNKNOWN: "Sin tipo" };

/** Un número con separador de miles en español. null o undefined se muestran como "–". */
export function formatNumber(value, decimals = 0) {
    if (value === null || value === undefined) {
        return "–";
    }
    return Number(value).toLocaleString("es-ES", { minimumFractionDigits: decimals, maximumFractionDigits: decimals });
}

/** Fecha y hora local corta, por ejemplo "02/12/26, 16:04". */
export function formatDateTime(iso) {
    return iso ? new Date(iso).toLocaleString("es-ES", { dateStyle: "short", timeStyle: "short" }) : "–";
}

/** Solo la hora local, con segundos: para "actualizado a las 16:04:12". */
export function formatTime(date) {
    return date.toLocaleTimeString("es-ES");
}

/**
 * Pinta fichas de un número (etiqueta y valor) y, si hay valores anteriores, el cambio entre paréntesis.
 * items: [{ key, label, value }]. previous: { key: valorAnterior } o null la primera vez.
 */
export function renderTiles(container, items, previous) {
    container.replaceChildren(...items.map((item) => {
        const tile = document.createElement("div");
        tile.className = "tile";
        const label = document.createElement("dt");
        label.textContent = item.label;
        const value = document.createElement("dd");
        value.textContent = formatNumber(item.value);
        const before = previous?.[item.key];
        if (before !== undefined && before !== null && item.value !== null && item.value !== before) {
            const delta = document.createElement("span");
            delta.className = "delta";
            const change = item.value - before;
            delta.textContent = "(" + (change > 0 ? "+" : "") + formatNumber(change) + ")";
            delta.title = "Antes: " + formatNumber(before);
            value.append(delta);
        }
        tile.append(label, value);
        return tile;
    }));
}

/**
 * Pinta una tabla. columns: [{ label, value: (fila) => texto o nodo, numeric? }].
 * Si no hay filas, una sola celda con emptyText.
 */
export function renderTable(table, columns, rows, emptyText = "Sin datos en este intervalo.") {
    const headRow = document.createElement("tr");
    headRow.append(...columns.map((column) => {
        const th = document.createElement("th");
        th.scope = "col";
        th.textContent = column.label;
        if (column.numeric) {
            th.className = "num";
        }
        return th;
    }));
    const head = document.createElement("thead");
    head.append(headRow);

    const body = document.createElement("tbody");
    if (rows.length === 0) {
        const cell = document.createElement("td");
        cell.colSpan = columns.length;
        cell.className = "empty";
        cell.textContent = emptyText;
        const row = document.createElement("tr");
        row.append(cell);
        body.append(row);
    }
    for (const rowData of rows) {
        const row = document.createElement("tr");
        row.append(...columns.map((column) => {
            const cell = document.createElement("td");
            if (column.numeric) {
                cell.className = "num";
            }
            const content = column.value(rowData);
            cell.append(content instanceof Node ? content : String(content ?? "–"));
            return cell;
        }));
        body.append(row);
    }
    table.replaceChildren(head, body);
}

/** Un estado con icono y texto (nunca solo color). kind: up, down, deficit, excess, balanced. */
export function statusBadge(kind, text) {
    const icons = { up: "●", down: "✕", deficit: "▼", excess: "▲", balanced: "●" };
    const badge = document.createElement("span");
    badge.className = "status " + kind;
    badge.textContent = icons[kind] + " " + text;
    return badge;
}

/** Barra horizontal proporcional a value/max con el número al lado, para comparar filas de una columna. */
export function barCell(value, max) {
    const wrapper = document.createElement("span");
    wrapper.className = "bar-cell";
    const bar = document.createElement("span");
    bar.className = "bar";
    bar.style.width = (max > 0 ? Math.round((value / max) * 8) : 0) + "rem";
    const number = document.createElement("span");
    number.textContent = formatNumber(value);
    wrapper.append(bar, number);
    return wrapper;
}
