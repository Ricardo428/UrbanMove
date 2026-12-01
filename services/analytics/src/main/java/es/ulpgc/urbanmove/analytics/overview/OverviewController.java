package es.ulpgc.urbanmove.analytics.overview;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Contrato en docs/apis/api-analytics.md, secciones 7 (instantánea) y 8 (salud del sistema). Solo ADMIN. */
@RestController
@RequestMapping("/api/v1/analytics")
public class OverviewController {

    private final OverviewService overview;
    private final SystemHealthService health;

    public OverviewController(OverviewService overview, SystemHealthService health) {
        this.overview = overview;
        this.health = health;
    }

    @GetMapping("/overview")
    @PreAuthorize("hasRole('ADMIN')")
    public Overview overview() {
        return overview.overview();
    }

    @GetMapping("/system-health")
    @PreAuthorize("hasRole('ADMIN')")
    public SystemHealth systemHealth() {
        return health.systemHealth();
    }
}
