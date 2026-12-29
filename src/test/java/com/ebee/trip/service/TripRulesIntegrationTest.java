package com.ebee.trip.service;

import com.ebee.common.enums.District;
import com.ebee.common.port.StoragePort;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.delivery.dto.DeliveryStatusUpdateRequest;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.delivery.service.DeliveryService;
import com.ebee.delivery.service.DriverDeliveryTally;
import com.ebee.driver.dto.AvailabilityRequest;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.driver.service.DriverDeliveryService;
import com.ebee.driver.service.DriverService;
import com.ebee.driver.service.DriverTripService;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderSource;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.PaymentStatus;
import com.ebee.support.RealDatabaseTest;
import com.ebee.trip.dto.AddOrdersToTripRequest;
import com.ebee.trip.dto.CreateTripRequest;
import com.ebee.trip.dto.TripResponse;
import com.ebee.trip.dto.UpdateTripRequest;
import com.ebee.trip.enums.TripStatus;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What may still change on a trip, who may drive it, and what the driver sees and collects. */
@Transactional
class TripRulesIntegrationTest extends RealDatabaseTest {

    @Autowired private TripService trips;
    @Autowired private DriverTripService driverTrips;
    @Autowired private DriverDeliveryService driverDeliveries;
    @Autowired private DriverService drivers;
    @Autowired private DriverRepository driverRepository;
    @Autowired private DeliveryService deliveries;
    @Autowired private DriverDeliveryTally tally;
    @Autowired private jakarta.persistence.EntityManager em;
    @MockBean private StoragePort storage;

    private User driverUser;
    private Driver driver;

    @BeforeEach
    void setUpData() {
        driverUser = signInAsNewUser(RoleType.DRIVER);
        signInAs(admin);
        driver = driverRepository.save(Driver.builder().user(driverUser).isActive(true).build());
    }

    private TripResponse plan(LocalDate from, LocalDate to) {
        CreateTripRequest request = new CreateTripRequest();
        request.setName("Mannar " + UUID.randomUUID());
        request.setDriverId(driver.getId());
        request.setStartDate(from);
        request.setEndDate(to);
        return trips.createTrip(request);
    }

    private Order shipped(PaymentMethod method) {
        Customer customer = customer();
        customer.setAddress(Address.builder().customer(customer).district(District.MN).city("Mannar")
                .street("Main Street").country("Sri Lanka").build());
        customerRepository.save(customer);
        return orderRepository.save(Order.builder()
                .customer(customer).createdBy(admin)
                .orderNumber("T-" + UUID.randomUUID().toString().substring(0, 8))
                .totalAmount(new BigDecimal("885.00")).outstandingBalance(new BigDecimal("885.00"))
                .paymentMethod(method).paymentStatus(PaymentStatus.UNPAID)
                .status(OrderStatus.SHIPPED).deliveryStatus(DeliveryStatus.PENDING)
                .orderSource(OrderSource.AGENT).build());
    }

    private AddOrdersToTripRequest change(List<UUID> add, List<UUID> remove) {
        AddOrdersToTripRequest request = new AddOrdersToTripRequest();
        request.setOrderIdsToAdd(add);
        request.setOrderIdsToRemove(remove);
        return request;
    }

    private TripResponse runningTripWith(Order... orders) {
        TripResponse trip = plan(LocalDate.now(), LocalDate.now());
        trips.addOrdersToTrip(trip.getId(), change(java.util.Arrays.stream(orders).map(Order::getId).toList(), List.of()));
        trips.startTrip(trip.getId());
        em.flush();
        return trip;
    }

    private void move(Order order, DeliveryStatus... steps) {
        for (DeliveryStatus step : steps) {
            DeliveryStatusUpdateRequest request = new DeliveryStatusUpdateRequest();
            request.setStatus(step);
            request.setReason("Nobody home");
            deliveries.updateDeliveryStatus(order.getId(), request);
            em.flush();
        }
    }

    private void deliver(Order order) {
        move(order, DeliveryStatus.PICKED_UP, DeliveryStatus.IN_TRANSIT, DeliveryStatus.DELIVERED);
    }

    @Test
    void theDriverStillSeesTheOrdersAfterTheOfficeConfirms() {
        Order order = shipped(PaymentMethod.COD);
        TripResponse trip = runningTripWith(order);
        deliver(order);
        trips.completeTrip(trip.getId());
        em.flush();

        signInAs(driverUser);
        assertThat(driverDeliveries.getMyDeliveries(null, PageRequest.of(0, 10)).getContent()).hasSize(1);
        assertThat(driverTrips.getMyInProgressTrip().getStatus()).isEqualTo(TripStatus.ADMIN_COMPLETED);
    }

    @Test
    void aDeliveredOrderStaysOnItsTrip() {
        Order order = shipped(PaymentMethod.COD);
        TripResponse trip = runningTripWith(order);
        deliver(order);
        var takeOff = change(List.of(), List.of(order.getId()));

        assertThatThrownBy(() -> trips.addOrdersToTrip(trip.getId(), takeOff)).hasMessageContaining("already delivered");
        signInAs(driverUser);
        assertThatThrownBy(() -> driverTrips.addOrdersToTrip(trip.getId(), takeOff)).hasMessageContaining("already delivered");
    }

    @Test
    void mileageIsFixedOnceATripIsOver() {
        TripResponse trip = plan(LocalDate.now(), LocalDate.now());
        trips.updateMileage(trip.getId(), new BigDecimal("40"));
        trips.cancelTrip(trip.getId());
        BigDecimal km = new BigDecimal("7777");
        UpdateTripRequest edit = new UpdateTripRequest();
        edit.setMileageKm(km);

        assertThatThrownBy(() -> trips.updateMileage(trip.getId(), km)).hasMessageContaining("mileage");
        assertThatThrownBy(() -> trips.updateTrip(trip.getId(), edit)).hasMessageContaining("mileage");
        signInAs(driverUser);
        assertThatThrownBy(() -> driverTrips.updateMileage(trip.getId(), km)).hasMessageContaining("mileage");
    }

    @Test
    void aBlockedDriverGetsNoTrip() {
        TripResponse planned = plan(LocalDate.now(), LocalDate.now());
        setAvailability(DriverAvailability.SUSPENDED);

        assertThatThrownBy(() -> plan(LocalDate.now(), LocalDate.now())).hasMessageContaining("blocked");
        assertThatThrownBy(() -> trips.startTrip(planned.getId())).hasMessageContaining("blocked");
    }

    @Test
    void anUnblockedDriverWithAnOpenDeliveryIsOnATrip() {
        runningTripWith(shipped(PaymentMethod.COD));
        setAvailability(DriverAvailability.SUSPENDED);
        setAvailability(DriverAvailability.AVAILABLE);

        assertThat(driverRepository.findById(driver.getId()).orElseThrow().getAvailability())
                .isEqualTo(DriverAvailability.ON_TRIP);
    }

    private void setAvailability(DriverAvailability availability) {
        AvailabilityRequest request = new AvailabilityRequest();
        request.setAvailability(availability);
        drivers.updateAvailability(driver.getId(), request);
        em.flush();
    }

    @Test
    void aTripOverTwoMonthsIsInBoth() {
        TripResponse trip = plan(LocalDate.of(2031, 12, 31), LocalDate.of(2032, 1, 1));
        em.flush();

        assertThat(foundIn(LocalDate.of(2031, 12, 1), LocalDate.of(2031, 12, 31))).containsExactly(trip.getId());
        assertThat(foundIn(LocalDate.of(2032, 1, 1), LocalDate.of(2032, 1, 31))).containsExactly(trip.getId());
        assertThat(foundIn(LocalDate.of(2032, 1, 2), null)).isEmpty();
        assertThat(trips.countByStatus(driver.getId(), LocalDate.of(2032, 1, 1), null, null).get(TripStatus.PLANNED)).isEqualTo(1L);
    }

    private List<UUID> foundIn(LocalDate from, LocalDate to) {
        List<UUID> list = trips.getAllTrips(null, driver.getId(), from, to).stream().map(TripResponse::getId).toList();
        assertThat(trips.getAllTripsPaginated(null, driver.getId(), from, to, null, PageRequest.of(0, 5)).getContent())
                .extracting(TripResponse::getId).isEqualTo(list);
        return list;
    }

    @Test
    void theDriverReportCountsADeliveryOnTheDayItWasMade() {
        Order order = shipped(PaymentMethod.CREDIT);
        runningTripWith(order);
        deliver(order);
        LocalDateTime made = LocalDateTime.of(2023, 8, 26, 10, 0);
        em.createQuery("update Order o set o.deliveredAt = :at, o.updatedAt = :now where o.id = :id")
                .setParameter("at", made).setParameter("now", LocalDateTime.now()).setParameter("id", order.getId()).executeUpdate();

        assertThat(delivered(made.toLocalDate())).isEqualTo(1);
        assertThat(delivered(LocalDate.now())).isZero();
    }

    private long delivered(LocalDate day) {
        return tally.byDriver(day.atStartOfDay(), day.plusDays(1).atStartOfDay()).stream()
                .filter(r -> r.driverUserId().equals(driverUser.getId())).mapToLong(DriverDeliveryTally.Row::success).sum();
    }

    @Test
    void cashTakenOnACreditOrderIsAPayment() {
        Order order = shipped(PaymentMethod.CREDIT);
        runningTripWith(order);
        move(order, DeliveryStatus.PICKED_UP, DeliveryStatus.IN_TRANSIT);
        signInAs(driverUser);
        assertThat(driverDeliveries.getDeliveryDetail(order.getId()).getPaymentMethod()).isEqualTo(PaymentMethod.CREDIT);
        var file = new MockMultipartFile("photo", "p.png", "image/png", new byte[]{1});

        assertThatThrownBy(() -> driverDeliveries.completeDelivery(order.getId(), file, file, null, null, new BigDecimal("900")))
                .hasMessageContaining("885.00");
        org.mockito.Mockito.verifyNoInteractions(storage);
        driverDeliveries.completeDelivery(order.getId(), file, file, null, null, new BigDecimal("300.00"));
        em.flush();

        Order after = orderRepository.findById(order.getId()).orElseThrow();
        assertThat(after.getPaidAmount()).isEqualByComparingTo("300.00");
        assertThat(after.getOutstandingBalance()).isEqualByComparingTo("585.00");
    }

    @Test
    void theDriverAppMayAskForTheSameStepTwice() {
        Order order = shipped(PaymentMethod.COD);
        runningTripWith(order);
        signInAs(driverUser);
        com.ebee.driver.dto.DriverDeliveryStatusRequest pickedUp = new com.ebee.driver.dto.DriverDeliveryStatusRequest();
        pickedUp.setStatus(DeliveryStatus.PICKED_UP);
        driverDeliveries.updateDeliveryStatus(order.getId(), pickedUp);
        driverDeliveries.updateDeliveryStatus(order.getId(), pickedUp);
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getDeliveryStatus()).isEqualTo(DeliveryStatus.PICKED_UP);

        assertThatThrownBy(() -> driverDeliveries.completeDelivery(order.getId(), null, null, null, null, null))
                .hasMessage("Start this delivery before finishing it. It is picked up now");
        pickedUp.setStatus(DeliveryStatus.PENDING);
        assertThatThrownBy(() -> driverDeliveries.updateDeliveryStatus(order.getId(), pickedUp))
                .hasMessage("This delivery is picked up, so it can't be marked waiting");
    }
}
