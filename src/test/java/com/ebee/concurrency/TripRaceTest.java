package com.ebee.concurrency;

import com.ebee.common.enums.District;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderSource;
import com.ebee.order.enums.OrderStatus;
import com.ebee.support.RealDatabaseTest;
import com.ebee.trip.dto.AddOrdersToTripRequest;
import com.ebee.trip.dto.CreateTripRequest;
import com.ebee.trip.enums.TripStatus;
import com.ebee.trip.repository.TripRepository;
import com.ebee.trip.service.TripService;
import com.ebee.user.enums.RoleType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two people act on one trip or one driver at the same moment. Not @Transactional (each request is its
 * own transaction, as in production); its trips are cancelled afterwards. Run it only on a scratch database.
 */
class TripRaceTest extends RealDatabaseTest {

    @Autowired private TripService trips;
    @Autowired private TripRepository tripRepository;
    @Autowired private DriverRepository drivers;
    @Autowired private JdbcTemplate jdbc;

    private Driver driver;

    @BeforeEach
    void setUpDriver() {
        var user = signInAsNewUser(RoleType.DRIVER);
        signInAs(admin);
        driver = drivers.save(Driver.builder().user(user).isActive(true).build());
    }

    @AfterEach
    void closeTrips() {
        jdbc.update("UPDATE orders SET trip_id = NULL WHERE trip_id IN (SELECT id FROM delivery_trips WHERE driver_id = ?)", driver.getId());
        jdbc.update("UPDATE delivery_trips SET status = 'CANCELLED' WHERE driver_id = ?", driver.getId());
    }

    private UUID plan() {
        CreateTripRequest request = new CreateTripRequest();
        request.setName("Race " + UUID.randomUUID());
        request.setDriverId(driver.getId());
        request.setStartDate(LocalDate.now());
        request.setEndDate(LocalDate.now());
        return trips.createTrip(request).getId();
    }

    private Order shipped() {
        Customer customer = Customer.builder().firstName("Test").lastName("Customer " + suffix).phoneNumber(nextPhone())
                .customerCode("CU-" + UUID.randomUUID().toString().substring(0, 8)).build();
        customer.setAddress(Address.builder().customer(customer).district(District.JF)
                .city("Jaffna").street("Main Street").country("Sri Lanka").build());
        return orderRepository.save(Order.builder()
                .customer(customerRepository.save(customer)).createdBy(admin)
                .orderNumber("T-" + UUID.randomUUID().toString().substring(0, 8))
                .totalAmount(new BigDecimal("100.00")).status(OrderStatus.SHIPPED)
                .deliveryStatus(DeliveryStatus.PENDING).orderSource(OrderSource.AGENT).build());
    }

    private void add(UUID tripId, Order order) {
        AddOrdersToTripRequest request = new AddOrdersToTripRequest();
        request.setOrderIdsToAdd(List.of(order.getId()));
        trips.addOrdersToTrip(tripId, request);
    }

    @RepeatedTest(5)
    void oneDriverRunsOneTrip() throws Exception {
        UUID first = plan();
        UUID second = plan();

        atOnce(() -> trips.startTrip(first), () -> trips.startTrip(second));

        assertThat(tripRepository.findByDriverIdAndStatusIn(driver.getId(), List.of(TripStatus.IN_PROGRESS))).hasSize(1);
    }

    @RepeatedTest(5)
    void noOrderIsLeftOnACancelledTrip() throws Exception {
        UUID trip = plan();
        trips.startTrip(trip);
        Order order = shipped();

        atOnce(() -> add(trip, order), () -> trips.cancelTrip(trip));

        assertThat(jdbc.queryForObject("SELECT trip_id FROM orders WHERE id = ?", UUID.class, order.getId())).isNull();
    }

    @RepeatedTest(5)
    void anOrderAddedWhileTheTripStartsIsAssigned() throws Exception {
        UUID trip = plan();
        Order order = shipped();

        atOnce(() -> add(trip, order), () -> trips.startTrip(trip));

        var row = jdbc.queryForMap("SELECT trip_id, delivery_status FROM orders WHERE id = ?", order.getId());
        assertThat(row.get("trip_id")).isEqualTo(trip);
        assertThat(row.get("delivery_status")).isEqualTo("ASSIGNED");
    }

    private void atOnce(Runnable one, Runnable two) throws Exception {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> sent = List.of(pool.submit(() -> run(one, auth, go)), pool.submit(() -> run(two, auth, go)));
            go.countDown();
            for (Future<?> f : sent) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static Void run(Runnable action, Authentication auth, CountDownLatch go) throws InterruptedException {
        SecurityContextHolder.getContext().setAuthentication(auth);
        go.await();
        try {
            action.run();
        } catch (IllegalStateException refused) {
            // One of the two may be refused, for a reason the user can read.
        } finally {
            SecurityContextHolder.clearContext();
        }
        return null;
    }
}
