package es.ulpgc.urbanmove.lambdas.marts;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import java.time.Clock;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Punto de entrada de la Lambda. EventBridge la invoca cada minuto y reconstruye los marts de los últimos
 * MARTS_LOOKBACK_DAYS días (2 por defecto: ayer y hoy). Si algún mart no se pudo escribir, lanza una excepción para que
 * la invocación conste como fallida; no se reintenta (Terraform) porque la ejecución del minuto siguiente lo repite.
 */
public class MartsHandler implements RequestHandler<Map<String, Object>, String> {

    static final int DEFAULT_LOOKBACK_DAYS = 2;
    static final int MAX_LOOKBACK_DAYS = 14;

    private final Supplier<LakeReader> lake;
    private final Supplier<AnalyticsClient> analytics;
    private final Clock clock;
    private final int lookbackDays;

    /** Lo que usa Lambda. Una variable mal puesta hace fallar el arranque, no se sigue con otro valor. */
    public MartsHandler() {
        this(S3LakeReader::fromEnvironment, AnalyticsClient::fromEnvironment, Clock.systemUTC(),
                lookbackDays(System.getenv("MARTS_LOOKBACK_DAYS")));
    }

    MartsHandler(Supplier<LakeReader> lake, Supplier<AnalyticsClient> analytics, Clock clock, int lookbackDays) {
        this.lake = lake;
        this.analytics = analytics;
        this.clock = clock;
        this.lookbackDays = lookbackDays;
    }

    @Override
    public String handleRequest(Map<String, Object> event, Context context) {
        MartsJob job = new MartsJob(lake.get(), analytics.get(), MartsJob.defaultMarts(), clock, lookbackDays);
        MartsJob.Result result = job.run(message -> context.getLogger().log(message + "\n"));
        if (!result.failed().isEmpty()) {
            throw new IllegalStateException("No se pudieron escribir marts: " + result.failed());
        }
        return result.summary();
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
                "MARTS_LOOKBACK_DAYS debe ser un entero entre 1 y " + MAX_LOOKBACK_DAYS + ", no '" + value + "'");
    }
}
