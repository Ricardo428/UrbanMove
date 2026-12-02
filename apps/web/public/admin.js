// Lo que comparten los paneles del dashboard: saber si hay una sesión de ADMIN y recargarse cada cierto tiempo.
import { session } from "./session.js";

export function isAdmin() {
    return session.current()?.role === "ADMIN";
}

/**
 * Llama a onStart cuando empieza una sesión de ADMIN y a onStop cuando termina (logout, token caducado).
 * Si la pestaña ya tenía sesión de ADMIN, onStart se llama enseguida. Cada panel se engancha aquí por su cuenta.
 */
export function onAdminChange(onStart, onStop) {
    let active = false;
    const check = () => {
        const nowAdmin = isAdmin();
        if (nowAdmin && !active) {
            active = true;
            onStart();
        } else if (!nowAdmin && active) {
            active = false;
            onStop();
        }
    };
    window.addEventListener("session-changed", check);
    check();
}

/**
 * Ejecuta load ahora y luego cada intervalMs, mientras la pestaña esté visible: en segundo plano no se pide nada.
 * Al volver a la pestaña se recarga enseguida, para no enseñar datos viejos hasta el siguiente intervalo.
 */
export function poller(intervalMs, load) {
    let timer = null;
    const onVisible = () => {
        if (!document.hidden) {
            load();
        }
    };
    return {
        start() {
            this.stop();
            load();
            timer = setInterval(() => {
                if (!document.hidden) {
                    load();
                }
            }, intervalMs);
            document.addEventListener("visibilitychange", onVisible);
        },
        stop() {
            clearInterval(timer);
            timer = null;
            document.removeEventListener("visibilitychange", onVisible);
        },
    };
}

/**
 * Descarta respuestas viejas: si se pide otra vez antes de que llegue la anterior, o se cierra sesión,
 * solo cuenta la última petición. Uso: const ticket = guard.next(); ... if (guard.isCurrent(ticket)) pintar.
 */
export function latestOnly() {
    let latest = 0;
    return {
        next: () => ++latest,
        isCurrent: (ticket) => ticket === latest,
        cancel: () => {
            latest++;
        },
    };
}
