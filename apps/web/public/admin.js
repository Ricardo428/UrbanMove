// Lo que comparten las páginas de operación (dashboard y app de mantenimiento): saber si la sesión es del rol
// de la página y recargarse cada cierto tiempo.
import { session } from "./session.js";

export function hasRole(role) {
    return session.current()?.role === role;
}

export function isAdmin() {
    return hasRole("ADMIN");
}

/**
 * Llama a onStart cuando empieza una sesión con ese rol y a onStop cuando termina (logout, token caducado).
 * Si la pestaña ya tenía esa sesión, onStart se llama enseguida. Cada panel se engancha aquí por su cuenta.
 */
export function onRoleChange(role, onStart, onStop) {
    let active = false;
    const check = () => {
        const nowActive = hasRole(role);
        if (nowActive && !active) {
            active = true;
            onStart();
        } else if (!nowActive && active) {
            active = false;
            onStop();
        }
    };
    window.addEventListener("session-changed", check);
    check();
}

export function onAdminChange(onStart, onStop) {
    onRoleChange("ADMIN", onStart, onStop);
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
