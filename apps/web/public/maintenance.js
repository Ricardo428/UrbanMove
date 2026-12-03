// App de mantenimiento: login de MAINTENANCE y qué parte de la página se ve. Cada lista es su propio módulo y se
// engancha a la sesión por su cuenta (onRoleChange), igual que los paneles del dashboard.
import { api } from "./api.js";
import { hasRole } from "./admin.js";
import { session } from "./session.js";
import { show, showError } from "./ui.js";
import "./mnt-maintenance.js"; // órdenes de mantenimiento
import "./mnt-relocation.js"; // órdenes de recolocación

const loginSection = document.getElementById("mnt-login");
const forbiddenSection = document.getElementById("mnt-forbidden");
const panels = document.getElementById("mnt-panels");
const userBox = document.getElementById("mnt-user");
const whoami = document.getElementById("mnt-whoami");
const loginForm = document.getElementById("mnt-login-form");
const loginResult = document.getElementById("mnt-login-result");

loginForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    const email = loginForm.email.value.trim();
    const password = loginForm.password.value;
    try {
        const login = await api("POST", "/api/v1/identity/login", { email, password });
        // Solo un operario puede retirar, recoger o completar: los servicios responden 403 a cualquier otro rol.
        if (login.role !== "MAINTENANCE") {
            show(loginResult, "Esta cuenta no es de mantenimiento (rol " + login.role + ").", true);
            return;
        }
        session.start(email, login);
        loginForm.reset();
        show(loginResult, "", false);
        await confirmOperator();
    } catch (error) {
        showError(loginResult, error);
    }
});

document.getElementById("mnt-logout").addEventListener("click", () => session.end());

// El login no dice el id del usuario. Identity lo da al validar el token, y las listas lo usan para saber
// qué órdenes son de este operario (operatorId). Si falla, las listas funcionan igual: decide el servicio.
async function confirmOperator() {
    const current = session.current();
    if (!current || current.userId || current.role !== "MAINTENANCE") {
        return;
    }
    try {
        const result = await api("GET", "/api/v1/identity/validate");
        session.confirm(result.userId);
    } catch {
        // Sin el id, los botones se muestran en todas las órdenes y el servicio rechaza las de otro operario.
    }
}

// Login, logout, token caducado o id confirmado: se vuelve a decidir qué se ve.
window.addEventListener("session-changed", render);

function render() {
    const current = session.current();
    const operator = hasRole("MAINTENANCE");
    loginSection.hidden = current !== null;
    forbiddenSection.hidden = current === null || operator;
    panels.hidden = !operator;
    userBox.hidden = current === null;
    if (current) {
        whoami.textContent = current.email + " (" + current.role + ") ";
    }
}

render();
confirmOperator();
