package es.ulpgc.urbanmove.relocation;

import static org.assertj.core.api.Assertions.assertThat;

import es.ulpgc.urbanmove.common.security.Role;
import es.ulpgc.urbanmove.relocation.order.OrderStatus;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * GET /api/v1/relocation-orders/summary (docs/apis/api-relocation-orders.md, sección 6). La base de datos se comparte
 * con los demás tests, así que se comprueba cuánto cambia cada contador, no su valor.
 */
@SuppressWarnings("rawtypes")
class SummaryApiTest extends AbstractOrderApiTest {

    @Autowired
    PlatformTransactionManager transactions;

    @Test
    void eachOrderCountsInItsStateAndTheFourStatesAlwaysCome() {
        Map before = summaryAsAdmin().getBody();

        newOrder();
        Order cancelled = newOrder();
        orders.cancel(cancelled.id());

        ResponseEntity<Map> after = summaryAsAdmin();
        assertThat(after.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(after.getBody()).containsOnlyKeys("OPEN", "IN_PROGRESS", "COMPLETED", "CANCELLED");
        assertThat(increase(before, after.getBody(), "OPEN")).isEqualTo(1);
        assertThat(increase(before, after.getBody(), "CANCELLED")).isEqualTo(1);
        assertThat(increase(before, after.getBody(), "IN_PROGRESS")).isZero();
        assertThat(increase(before, after.getBody(), "COMPLETED")).isZero();
    }

    /**
     * GROUP BY no devuelve los estados sin órdenes: sin el relleno a 0 faltarían claves. Se vacía la tabla en una
     * transacción que se deshace al final, para no borrar las órdenes de los demás tests.
     */
    @Test
    void withoutOrdersTheFourStatesAreZero() {
        TransactionTemplate rolledBack = new TransactionTemplate(transactions);

        Map<OrderStatus, Integer> summary = rolledBack.execute(transaction -> {
            jdbc.update("DELETE FROM relocation_order_vehicles");
            jdbc.update("DELETE FROM relocation_orders");
            Map<OrderStatus, Integer> counts = orders.summary();
            transaction.setRollbackOnly();
            return counts;
        });

        assertThat(summary).isEqualTo(Map.of(
                OrderStatus.OPEN, 0, OrderStatus.IN_PROGRESS, 0, OrderStatus.COMPLETED, 0, OrderStatus.CANCELLED, 0));
    }

    @Test
    void anOperatorCannotSeeTheSummary() {
        ResponseEntity<Map> response = rest.exchange(BASE + "/summary", HttpMethod.GET,
                new HttpEntity<>(bearer("m-1", Role.MAINTENANCE)), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void withoutTokenTheAnswerIsUnauthorized() {
        assertThat(rest.getForEntity(BASE + "/summary", Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private ResponseEntity<Map> summaryAsAdmin() {
        return rest.exchange(BASE + "/summary", HttpMethod.GET, new HttpEntity<>(bearer("a-1", Role.ADMIN)),
                Map.class);
    }

    private static int increase(Map before, Map after, String status) {
        return ((Number) after.get(status)).intValue() - ((Number) before.get(status)).intValue();
    }
}
