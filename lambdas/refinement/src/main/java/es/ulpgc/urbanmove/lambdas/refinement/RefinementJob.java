package es.ulpgc.urbanmove.lambdas.refinement;

import es.ulpgc.urbanmove.events.EventType;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Lógica de la Lambda de refinado, sin nada de AWS para poder probarla con un almacén en memoria.
 *
 * Reconstruye por completo las capas de unos días: de raw a trusted (validar, quitar duplicados, compactar) y de
 * trusted a curated (un dominio por cada familia de data marts). Es idempotente y recalculable por ventanas (ADR-013).
 */
public final class RefinementJob {

    public record Result(int trustedEvents, int duplicates, int rejected, int curatedFiles, int curatedRows) {

        public String summary() {
            return "trusted=" + trustedEvents + ", duplicados=" + duplicates + ", rechazados=" + rejected
                    + ", ficheros curated=" + curatedFiles + ", filas curated=" + curatedRows;
        }
    }

    private final LakeStore store;
    private final List<CuratedDomain> domains;
    private final Clock clock;

    RefinementJob(LakeStore store, List<CuratedDomain> domains, Clock clock) {
        this.store = store;
        this.domains = domains;
        this.clock = clock;
    }

    /** Los dominios de curated que hay hoy. Cada mart nuevo añade el suyo aquí. */
    static List<CuratedDomain> defaultDomains() {
        return List.of(new DemandDomain(), new RidesDomain(), new ReservationsDomain(), new MaintenanceDomain(),
                new OperationsDomain());
    }

    public Result run(DayRange window, Consumer<String> log) {
        // El instante en que empieza a leer raw: lo que llegó después no está en esta ejecución, así que es el
        // "datos hasta" más prudente que se puede declarar.
        Instant startedAt = clock.instant();
        // Algunos dominios juntan eventos de días distintos (un viaje que cruza la medianoche, una orden de
        // mantenimiento que se cierra días después). El día anterior a la ventana se refina igual que los de la ventana
        // (no depende de que una ejecución anterior lo hiciera); los más antiguos, que solo algún dominio necesita,
        // se leen de trusted tal como estén. Curated solo se escribe para los días de la ventana.
        int contextDays = domains.stream().mapToInt(CuratedDomain::contextDays).max().orElse(1);
        List<LocalDate> refineDays = new ArrayList<>();
        refineDays.add(window.from().minusDays(1));
        refineDays.addAll(window.days());
        TrustedStage.Result trusted = new TrustedStage(store).run(refineDays, log);
        List<LocalDate> readDays = new ArrayList<>();
        for (int back = contextDays; back >= 2; back--) {
            readDays.add(window.from().minusDays(back));
        }
        readDays.addAll(refineDays);

        Set<EventType> needed = EnumSet.noneOf(EventType.class);
        domains.forEach(domain -> needed.addAll(domain.reads()));
        TrustedView view = TrustedView.load(store, readDays, needed);

        int files = 0;
        int rows = 0;
        for (CuratedDomain domain : domains) {
            Map<LocalDate, List<String>> byDay = new TreeMap<>();
            for (CuratedDomain.Fact fact : domain.build(view)) {
                if (window.contains(fact.day())) {
                    byDay.computeIfAbsent(fact.day(), day -> new ArrayList<>()).add(fact.json());
                }
            }
            for (Map.Entry<LocalDate, List<String>> day : byDay.entrySet()) {
                store.write(LakeKeys.curatedFile(domain.name(), day.getKey(), domain.fileName()),
                        day.getValue().stream().collect(Collectors.joining("\n", "", "\n")));
                files++;
                rows += day.getValue().size();
            }
            log.accept("curated " + domain.name() + ": " + byDay.values().stream().mapToInt(List::size).sum()
                    + " filas en " + byDay.size() + " días");
        }
        writeWatermark(window, startedAt);
        Result result = new Result(trusted.accepted(), trusted.duplicates(), trusted.rejected(), files, rows);
        log.accept(result.summary());
        return result;
    }

    /**
     * Deja dicho hasta cuándo ha leído el lago esta ejecución. Solo si la ventana llega a hoy: recalcular un periodo
     * antiguo a mano no debe hacer creer a los marts que el lago está al día, ni al revés. Si el refinado deja de
     * ejecutarse, la marca se queda quieta y los marts (y quien los consulte) lo ven en dataUpTo.
     */
    private void writeWatermark(DayRange window, Instant startedAt) {
        LocalDate today = startedAt.atZone(ZoneOffset.UTC).toLocalDate();
        if (window.to().isBefore(today)) {
            return;
        }
        store.write(LakeKeys.refinementWatermark(),
                "{\"refinedUpTo\":\"" + startedAt + "\",\"fromDate\":\"" + window.from() + "\",\"toDate\":\""
                        + window.to() + "\"}\n");
    }
}
