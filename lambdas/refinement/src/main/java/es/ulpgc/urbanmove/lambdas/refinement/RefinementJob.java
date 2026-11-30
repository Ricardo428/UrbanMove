package es.ulpgc.urbanmove.lambdas.refinement;

import es.ulpgc.urbanmove.events.EventType;
import java.time.LocalDate;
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

    RefinementJob(LakeStore store, List<CuratedDomain> domains) {
        this.store = store;
        this.domains = domains;
    }

    /** Los dominios de curated que hay hoy. Cada mart nuevo añade el suyo aquí. */
    static List<CuratedDomain> defaultDomains() {
        return List.of(new DemandDomain());
    }

    public Result run(DayRange window, Consumer<String> log) {
        TrustedStage.Result trusted = new TrustedStage(store).run(window.days(), log);

        // Algunos dominios juntan eventos de días distintos (un viaje que cruza la medianoche): leen también el día
        // anterior a la ventana, pero solo escriben los días de la ventana.
        Set<EventType> needed = EnumSet.noneOf(EventType.class);
        domains.forEach(domain -> needed.addAll(domain.reads()));
        List<LocalDate> readDays = new ArrayList<>();
        readDays.add(window.from().minusDays(1));
        readDays.addAll(window.days());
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
        Result result = new Result(trusted.accepted(), trusted.duplicates(), trusted.rejected(), files, rows);
        log.accept(result.summary());
        return result;
    }
}
