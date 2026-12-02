// Dashboard operativo: login de ADMIN y qué parte de la página se ve. Cada panel es su propio módulo y se
// engancha a la sesión por su cuenta (onAdminChange), así que este fichero no sabe qué paneles hay ni qué piden.
import { api } from "./api.js";
import { isAdmin } from "./admin.js";
import { session } from "./session.js";
import { show, showError } from "./ui.js";
import "./dash-live.js"; // ahora mismo: flota y órdenes
import "./dash-balance.js"; // zonas con déficit o exceso
import "./dash-health.js"; // salud del sistema
import "./dash-trends.js"; // tendencias: los data marts

const loginSection = document.getElementById("dash-login");
const forbiddenSection = document.getElementById("dash-forbidden");
const panels = document.getElementById("dash-panels");
const userBox = document.getElementById("dash-user");
const whoami = document.getElementById("dash-whoami");
const loginForm = document.getElementById("dash-login-form");
const loginResult = document.getElementById("dash-login-result");

loginForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    const email = loginForm.email.value.trim();
    const password = loginForm.password.value;
    try {
        const login = await api("POST", "/api/v1/identity/login", { email, password });
        // La página no guarda la sesión de otro rol: no le serviría de nada. Quien protege los datos son los
        // servicios, que responden 403 a cualquier token que no sea de ADMIN.
        if (login.role !== "ADMIN") {
            show(loginResult, "Esta cuenta no es de administrador (rol " + login.role + ").", true);
            return;
        }
        session.start(email, login);
        loginForm.reset();
        show(loginResult, "", false);
    } catch (error) {
        showError(loginResult, error);
    }
});

document.getElementById("dash-logout").addEventListener("click", () => session.end());

// Login, logout o token caducado: se vuelve a decidir qué se ve.
window.addEventListener("session-changed", render);

function render() {
    const current = session.current();
    const admin = isAdmin();
    loginSection.hidden = current !== null;
    forbiddenSection.hidden = current === null || admin;
    panels.hidden = !admin;
    userBox.hidden = current === null;
    if (current) {
        whoami.textContent = current.email + " (" + current.role + ") ";
    }
}

render();
