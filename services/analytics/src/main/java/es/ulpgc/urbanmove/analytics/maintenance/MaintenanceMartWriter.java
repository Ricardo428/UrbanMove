package es.ulpgc.urbanmove.analytics.maintenance;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import es.ulpgc.urbanmove.analytics.mart.MartRefresh;
import es.ulpgc.urbanmove.analytics.mart.MartRefreshRepository;
import es.ulpgc.urbanmove.analytics.mart.MartWriteRequest;
import es.ulpgc.urbanmove.analytics.mart.MartWriteResult;
import es.ulpgc.urbanmove.analytics.mart.MartWriter;
import es.ulpgc.urbanmove.common.error.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Escribe mart_maintenance por ventanas de días enteros: borra los días de [windowFrom, windowTo) e inserta las filas,
 * y apunta en mart_refresh hasta dónde ha leído el lago esta construcción. Es todo una transacción: una petición
 * repetida deja el mismo resultado y una petición inválida no toca nada.
 */
@Component
public class MaintenanceMartWriter implements MartWriter {

    static final String REFRESH_NAME = "mart_maintenance";

    private final MaintenanceRepository maintenance;
    private final MartRefreshRepository refreshes;
    private final ObjectMapper mapper;
    private final Clock clock;

    public MaintenanceMartWriter(MaintenanceRepository maintenance, MartRefreshRepository refreshes,
            ObjectMapper mapper, Clock clock) {
        this.maintenance = maintenance;
        this.refreshes = refreshes;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override
    public String name() {
        return "maintenance";
    }

    @Override
    @Transactional
    public MartWriteResult write(MartWriteRequest request) {
        List<MaintenanceRowRequest> raw = null;
        if (request.rows() != null && !request.rows().isNull()) {
            try {
                raw = mapper.convertValue(request.rows(), new TypeReference<List<MaintenanceRowRequest>>() { });
            } catch (IllegalArgumentException e) {
                // Una fecha mal escrita, una cuenta que no es un número o rows que no es una lista
                throw ApiException.badRequest("rows no tiene el formato del mart maintenance");
            }
        }
        List<MaintenanceRow> rows;
        try {
            rows = MaintenanceWriteValidator.validate(request.windowFrom(), request.windowTo(), request.dataUpTo(), raw);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        }
        maintenance.replaceWindow(MaintenanceWriteValidator.date(request.windowFrom()),
                MaintenanceWriteValidator.date(request.windowTo()), rows);
        Instant now = clock.instant();
        refreshes.record(new MartRefresh(REFRESH_NAME, now, request.dataUpTo(), request.windowFrom(),
                request.windowTo(), rows.size()));
        return new MartWriteResult(name(), request.windowFrom(), request.windowTo(), rows.size(), now);
    }
}
