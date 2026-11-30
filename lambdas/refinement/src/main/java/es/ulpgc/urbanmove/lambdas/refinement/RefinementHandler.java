package es.ulpgc.urbanmove.lambdas.refinement;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import java.time.Clock;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Punto de entrada de la Lambda. EventBridge la invoca cada minuto y reconstruye los últimos
 * REFINEMENT_LOOKBACK_DAYS días (2 por defecto: ayer y hoy, para cubrir lo que llega cerca de la medianoche). Para
 * recalcular un periodo concreto se invoca a mano con {@code {"fromDate":"2026-11-20","toDate":"2026-11-29"}}.
 * Si algo falla, lanza una excepción para que la invocación conste como fallida; no se reintenta (Terraform) porque
 * la ejecución del minuto siguiente reconstruye lo mismo.
 */
public class RefinementHandler implements RequestHandler<Map<String, Object>, String> {

    static final int DEFAULT_LOOKBACK_DAYS = 2;
    static final int MAX_LOOKBACK_DAYS = 14;

    private final Supplier<LakeStore> store;
    private final Clock clock;
    private final int lookbackDays;

    /** Lo que usa Lambda. Una variable mal puesta hace fallar el arranque, no se sigue con otro valor. */
    public RefinementHandler() {
        this(S3LakeStore::fromEnvironment, Clock.systemUTC(), lookbackDays(System.getenv("REFINEMENT_LOOKBACK_DAYS")));
    }

    RefinementHandler(Supplier<LakeStore> store, Clock clock, int lookbackDays) {
        this.store = store;
        this.clock = clock;
        this.lookbackDays = lookbackDays;
    }

    @Override
    public String handleRequest(Map<String, Object> event, Context context) {
        DayRange range = DayRange.of(event, clock, lookbackDays);
        RefinementJob job = new RefinementJob(store.get(), RefinementJob.defaultDomains(), clock);
        return job.run(range, message -> context.getLogger().log(message + "\n")).summary();
    }

    static int lookbackDays(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_LOOKBACK_DAYS;
        }
        try {
            int days = Integer.parseInt(value.trim());
            if (days >= 1 && days <= MAX_LOOKBACK_DAYS) {
                return days;
            }
        } catch (NumberFormatException e) {
            // cae al error de abajo
        }
        throw new IllegalStateException(
                "REFINEMENT_LOOKBACK_DAYS debe ser un entero entre 1 y " + MAX_LOOKBACK_DAYS + ", no '" + value + "'");
    }
}
