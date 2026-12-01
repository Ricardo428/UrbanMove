package es.ulpgc.urbanmove.availability;

import static org.assertj.core.api.Assertions.assertThat;

import es.ulpgc.urbanmove.availability.vehicle.FleetSummary;
import es.ulpgc.urbanmove.availability.vehicle.FleetSummary.ZoneStatusCount;
import es.ulpgc.urbanmove.availability.vehicle.VehicleStatus;
import java.util.List;
import org.junit.jupiter.api.Test;

class FleetSummaryTest {

    @Test
    void totalsAndByStatusAddUpTheGroupsAndEveryStateIsPresent() {
        FleetSummary summary = FleetSummary.of(List.of(
                new ZoneStatusCount("zone-norte", VehicleStatus.AVAILABLE, 4),
                new ZoneStatusCount("zone-centro", VehicleStatus.AVAILABLE, 3),
                new ZoneStatusCount("zone-centro", VehicleStatus.RESERVED, 1)));

        assertThat(summary.total()).isEqualTo(8);
        assertThat(summary.byStatus()).hasSize(VehicleStatus.values().length);
        assertThat(summary.byStatus().get(VehicleStatus.AVAILABLE)).isEqualTo(7);
        assertThat(summary.byStatus().get(VehicleStatus.RESERVED)).isEqualTo(1);
        assertThat(summary.byStatus().get(VehicleStatus.RETIRED)).isZero();
    }

    @Test
    void zonesAreSortedAndEachOneCarriesTheNineStatesAfterItsId() {
        FleetSummary summary = FleetSummary.of(List.of(
                new ZoneStatusCount("zone-norte", VehicleStatus.AVAILABLE, 4),
                new ZoneStatusCount("zone-centro", VehicleStatus.IN_USE, 2)));

        assertThat(summary.byZone()).hasSize(2);
        assertThat(summary.byZone().get(0).get("zoneId")).isEqualTo("zone-centro");
        assertThat(summary.byZone().get(1).get("zoneId")).isEqualTo("zone-norte");
        assertThat(summary.byZone().get(0).keySet()).startsWith("zoneId", "AVAILABLE", "RESERVED", "IN_USE");
        assertThat(summary.byZone().get(0)).hasSize(10);
        assertThat(summary.byZone().get(0).get("IN_USE")).isEqualTo(2);
        assertThat(summary.byZone().get(0).get("AVAILABLE")).isEqualTo(0);
    }

    @Test
    void withoutVehiclesEverythingIsZeroAndThereAreNoZones() {
        FleetSummary summary = FleetSummary.of(List.of());

        assertThat(summary.total()).isZero();
        assertThat(summary.byStatus()).hasSize(VehicleStatus.values().length);
        assertThat(summary.byZone()).isEmpty();
    }
}
