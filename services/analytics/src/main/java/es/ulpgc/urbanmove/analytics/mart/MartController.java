package es.ulpgc.urbanmove.analytics.mart;

import es.ulpgc.urbanmove.common.error.ApiException;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Contrato en docs/apis/api-analytics.md, secciones 9 (estado de los marts) y 10 (escribir una ventana). */
@RestController
@RequestMapping("/api/v1/analytics/marts")
public class MartController {

    private final List<MartWriter> writers;
    private final MartRefreshRepository refreshes;

    public MartController(List<MartWriter> writers, MartRefreshRepository refreshes) {
        this.writers = writers;
        this.refreshes = refreshes;
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public List<MartRefresh> status() {
        return refreshes.findAll();
    }

    @PutMapping("/{mart}")
    @PreAuthorize("hasRole('ADMIN')")
    public MartWriteResult write(@PathVariable String mart, @RequestBody(required = false) MartWriteRequest request) {
        MartWriter writer = writers.stream().filter(candidate -> candidate.name().equals(mart)).findFirst()
                .orElseThrow(() -> ApiException.badRequest("Mart desconocido: " + mart));
        if (request == null) {
            throw ApiException.badRequest("Falta el cuerpo con windowFrom, windowTo, dataUpTo y rows");
        }
        return writer.write(request);
    }
}
