package com.ebee.shop;

import com.ebee.agent.entity.Agent;
import com.ebee.auth.service.JwtService;
import com.ebee.commission.repository.CommissionRepository;
import com.ebee.customer.entity.Customer;
import com.ebee.stock.dto.StockRequest;
import com.ebee.stock.enums.StockMovementType;
import com.ebee.inventory.service.InventoryService;
import com.ebee.notification.model.NotificationResult;
import com.ebee.notification.model.SmsRequest;
import com.ebee.notification.sender.SmsSender;
import com.ebee.order.entity.Order;
import com.ebee.product.entity.Product;
import com.ebee.support.RealDatabaseTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Ordering without a staff account: the code by SMS, the order, and what a customer may not reach. */
@Transactional
@AutoConfigureMockMvc
class ShopFlowTest extends RealDatabaseTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper json;
    @Autowired private InventoryService inventory;
    @Autowired private CommissionRepository commissions;
    @Autowired private com.ebee.customer.repository.CustomerRepository customers;
    @Autowired private JwtService jwtService;
    @Autowired private com.ebee.shop.repository.CustomerSessionRepository customerSessions;
    @MockBean private SmsSender sms;

    private final Map<String, String> redis = new HashMap<>();
    private final Map<String, String> codes = new HashMap<>();
    private Product product;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenAnswer(call -> redis.putIfAbsent(call.getArgument(0), call.getArgument(1)) == null);
        when(values.increment(anyString())).thenAnswer(call -> Long.parseLong(
                redis.merge(call.getArgument(0), "1", (a, b) -> String.valueOf(Long.parseLong(a) + 1))));
        when(values.get(anyString())).thenAnswer(call -> redis.get(call.<String>getArgument(0)));
        org.mockito.Mockito.doAnswer(call -> redis.put(call.getArgument(0), call.getArgument(1)))
                .when(values).set(anyString(), anyString(), any(Duration.class));
        when(stringRedisTemplate.delete(anyString())).thenAnswer(call -> redis.remove(call.<String>getArgument(0)) != null);
        when(stringRedisTemplate.delete(anyCollection())).thenAnswer(call -> {
            call.<Collection<String>>getArgument(0).forEach(redis::remove);
            return 1L;
        });
        when(sms.send(any(SmsRequest.class))).thenAnswer(call -> {
            SmsRequest request = call.getArgument(0);
            var found = Pattern.compile("\\d{6}").matcher(request.getMessage());
            if (found.find()) {
                request.getPhoneNumbers().forEach(phone -> codes.put(phone, found.group()));
            }
            return NotificationResult.builder().success(true).build();
        });

        product = product("1000.00");
        StockRequest stock = new StockRequest();
        stock.setProductId(product.getId());
        stock.setQuantityChange(BigDecimal.valueOf(50));
        stock.setMovementType(StockMovementType.IN);
        stock.setUnitCost(new BigDecimal("600.00"));
        inventory.adjustStock(stock);
        // Everything below comes from a visitor, not from the admin who set the data up.
        TestSecurityContextHolder.clearContext();
    }

    private static String mobile() {
        return "07" + String.format("%08d", ThreadLocalRandom.current().nextInt(100_000_000));
    }

    private ResultActions send(String path, String body, Cookie... cookies) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).content(body);
        if (cookies.length > 0) {
            request.cookie(cookies);
        }
        return mockMvc.perform(request);
    }

    private static int statusOf(ResultActions result) {
        return result.andReturn().getResponse().getStatus();
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
    }

    private Cookie signIn(String phone) throws Exception {
        redis.remove("shop:wait:" + phone);
        assertThat(statusOf(send("/api/shop/auth/code", "{\"phone\":\"" + phone + "\"}"))).isEqualTo(200);
        var response = send("/api/shop/auth/verify",
                "{\"phone\":\"" + phone + "\",\"code\":\"" + codes.get(phone) + "\"}").andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Set-Cookie")).contains("HttpOnly").contains("SameSite=Strict")
                .contains("Path=/api/shop");
        return response.getCookie("shop_session");
    }

    private String order(int quantity) {
        return "{\"details\":{\"name\":\"Meena Kumar\",\"district\":\"Mannar\",\"address\":\"14 Temple Road\"},"
                + "\"items\":[{\"itemCode\":\"" + product.getItemCode() + "\",\"quantity\":" + quantity + "}]}";
    }

    @Test
    void aVisitorOrdersWithAPhoneCodeAndNobodyEarnsCommission() throws Exception {
        String phone = mobile();
        Cookie session = signIn(phone);
        assertThat(data(mockMvc.perform(get("/api/shop/me").cookie(session))).get("name").isNull()).isTrue();

        ResultActions placed = send("/api/shop/orders", order(2), session);

        assertThat(statusOf(placed)).isEqualTo(201);
        Order saved = orderRepository.findById(java.util.UUID.fromString(data(placed).get("id").asText())).orElseThrow();
        assertThat(saved.getCreatedBy()).isNull();
        assertThat(saved.getAgent()).isNull();
        assertThat(saved.getPaymentMethod().name()).isEqualTo("COD");
        assertThat(saved.getTotalAmount()).isEqualByComparingTo("2000.00");
        assertThat(commissions.findAll()).noneMatch(c -> c.getOrder() != null && c.getOrder().getId().equals(saved.getId()));
        Customer customer = customerRepository.findByPhoneNumber(phone).orElseThrow();
        assertThat(customer.getFirstName()).isEqualTo("Meena");
        assertThat(customer.getCreatedByUserId()).isNull();
        JsonNode me = data(mockMvc.perform(get("/api/shop/me").cookie(session)));
        assertThat(me.get("district").asText()).isEqualTo("Mannar");
        assertThat(data(mockMvc.perform(get("/api/shop/orders").cookie(session)))).hasSize(1);
    }

    @Test
    void ordersGoToTheAddressOnRecord() throws Exception {
        Cookie session = signIn(mobile());
        assertThat(statusOf(send("/api/shop/orders", order(1), session))).isEqualTo(201);

        String elsewhere = order(1).replace("Mannar", "Jaffna").replace("14 Temple Road", "2 Hospital Road");
        assertThat(statusOf(send("/api/shop/orders", elsewhere, session))).isEqualTo(201);

        JsonNode me = data(mockMvc.perform(get("/api/shop/me").cookie(session)));
        assertThat(me.get("district").asText()).isEqualTo("Mannar");
        assertThat(me.get("address").asText()).isEqualTo("14 Temple Road");
    }

    @Test
    void anOrderKeepsThePinItWasPlacedWith() throws Exception {
        String phone = mobile();
        Cookie session = signIn(phone);
        String pinned = order(1).replace("\"14 Temple Road\"}",
                "\"14 Temple Road\",\"location\":{\"latitude\":8.981,\"longitude\":79.904,\"accuracy\":12}}");
        ResultActions placed = send("/api/shop/orders", pinned, session);
        assertThat(statusOf(placed)).isEqualTo(201);
        java.util.UUID id = java.util.UUID.fromString(data(placed).get("id").asText());

        Order saved = orderRepository.findById(id).orElseThrow();
        assertThat(saved.getDeliveryLatitude()).isEqualTo(8.981);
        assertThat(saved.getDeliveryLongitude()).isEqualTo(79.904);
        assertThat(saved.getDeliveryLocationSource()).isEqualTo(com.ebee.customer.entity.LocationSource.CUSTOMER);
        assertThat(saved.getDeliveryLocatedAt()).isNotNull();
        assertThat(data(mockMvc.perform(get("/api/shop/me").cookie(session))).get("located").asBoolean()).isTrue();
        var address = customers.findByPhoneNumber(phone).orElseThrow().getAddress();
        assertThat(address.getLocationAccuracy()).isEqualTo(12);
        assertThat(address.getLocationSource()).isEqualTo(com.ebee.customer.entity.LocationSource.CUSTOMER);
        assertThat(address.getLocatedAt()).isNotNull();

        // Admins can read the point from the customer's record; agents cannot.
        var id2 = customers.findByPhoneNumber(phone).orElseThrow().getId();
        var admin = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("a").roles("ADMIN");
        var agent = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("b").roles("AGENT");
        assertThat(data(mockMvc.perform(get("/api/customers/" + id2 + "/location").with(admin))).get("latitude").asDouble())
                .isEqualTo(8.981);
        assertThat(statusOf(mockMvc.perform(get("/api/customers/" + id2 + "/location").with(agent)))).isEqualTo(403);

        // Without a new reading, the next order goes to the pin on the address.
        ResultActions again = send("/api/shop/orders", order(1), session);
        assertThat(orderRepository.findById(java.util.UUID.fromString(data(again).get("id").asText()))
                .orElseThrow().getDeliveryLatitude()).isEqualTo(8.981);

        // A new address drops the pin, and the order already placed keeps its own.
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/shop/me")
                .contentType(MediaType.APPLICATION_JSON).cookie(session)
                .content("{\"name\":\"Meena Kumar\",\"district\":\"Mannar\",\"address\":\"9 Sea Street\"}"));
        assertThat(data(mockMvc.perform(get("/api/shop/me").cookie(session))).get("located").asBoolean()).isFalse();
        assertThat(orderRepository.findById(id).orElseThrow().getDeliveryLatitude()).isEqualTo(8.981);
    }

    @Test
    void aRoughReadingIsNotKeptAndAnImpossibleOneIsRefused() throws Exception {
        Cookie session = signIn(mobile());
        String rough = order(1).replace("\"14 Temple Road\"}",
                "\"14 Temple Road\",\"location\":{\"latitude\":8.981,\"longitude\":79.904,\"accuracy\":900}}");
        ResultActions placed = send("/api/shop/orders", rough, session);
        assertThat(statusOf(placed)).isEqualTo(201);
        assertThat(data(mockMvc.perform(get("/api/shop/me").cookie(session))).get("located").asBoolean()).isFalse();

        String impossible = rough.replace("8.981", "98.1");
        assertThat(statusOf(send("/api/shop/orders", impossible, session))).isEqualTo(400);
    }

    @Test
    void anAgentsCustomerSeesThatOrderAndNothingPrivate() throws Exception {
        Agent agent = agent();
        Customer known = customer();
        known.setPhoneNumber(mobile());
        known.setCreditLimit(new BigDecimal("5000.00"));
        customerRepository.save(known);
        Order theirs = order(agent, known, "1500.00");

        Cookie session = signIn(known.getPhoneNumber());
        String listed = mockMvc.perform(get("/api/shop/orders").cookie(session)).andReturn().getResponse().getContentAsString();
        String me = mockMvc.perform(get("/api/shop/me").cookie(session)).andReturn().getResponse().getContentAsString();

        assertThat(listed).contains(theirs.getOrderNumber()).doesNotContain("cost", "commission", "agent", "note");
        assertThat(me).doesNotContain("credit", "balance", "outstanding");
    }

    @Test
    void oneCustomerCannotReadAnothersOrder() throws Exception {
        String first = mobile();
        String id = data(send("/api/shop/orders", order(1), signIn(first))).get("id").asText();

        Cookie other = signIn(mobile());

        assertThat(mockMvc.perform(get("/api/shop/orders/" + id).cookie(other)).andReturn().getResponse().getStatus())
                .isEqualTo(404);
        assertThat(data(mockMvc.perform(get("/api/shop/orders").cookie(other)))).isEmpty();
    }

    @Test
    void customerAndStaffSignInsDoNotOpenEachOthersDoors() throws Exception {
        Agent agent = agent();
        Cookie session = signIn(mobile());
        String staff = "Bearer " + jwtService.generateToken(new UsernamePasswordAuthenticationToken(
                agent.getUser().getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));

        assertThat(SecurityContextHolder.getContext().getAuthentication()).as("nobody left signed in").isNull();
        for (String path : List.of("/api/orders/my", "/api/customers", "/api/agents/me", "/api/profile",
                "/api/commissions/my", "/api/alerts")) {
            assertThat(mockMvc.perform(get(path).cookie(session)).andReturn().getResponse().getStatus())
                    .as(path).isEqualTo(401);
        }
        for (String path : List.of("/api/shop/me", "/api/shop/orders")) {
            assertThat(mockMvc.perform(get(path)).andReturn().getResponse().getStatus()).as(path).isEqualTo(401);
            assertThat(mockMvc.perform(get(path).header("Authorization", staff)).andReturn().getResponse().getStatus())
                    .as(path).isEqualTo(401);
        }
        assertThat(statusOf(send("/api/shop/orders", order(1)))).isEqualTo(401);

        assertThat(statusOf(send("/api/shop/auth/sign-out", "{}", session))).isEqualTo(200);
        assertThat(mockMvc.perform(get("/api/shop/me").cookie(session)).andReturn().getResponse().getStatus())
                .isEqualTo(401);
    }

    @Test
    void codesAreLimited() throws Exception {
        String phone = mobile();
        String body = "{\"phone\":\"" + phone + "\"}";
        assertThat(statusOf(send("/api/shop/auth/code", body))).isEqualTo(200);
        assertThat(statusOf(send("/api/shop/auth/code", body))).as("asked again at once").isEqualTo(429);

        String wrong = codes.get(phone).equals("000000") ? "111111" : "000000";
        String guess = "{\"phone\":\"" + phone + "\",\"code\":\"" + wrong + "\"}";
        for (int i = 0; i < 5; i++) {
            assertThat(statusOf(send("/api/shop/auth/verify", guess))).isEqualTo(400);
        }
        assertThat(statusOf(send("/api/shop/auth/verify", guess))).isEqualTo(429);
        assertThat(statusOf(send("/api/shop/auth/verify",
                "{\"phone\":\"" + phone + "\",\"code\":\"" + codes.get(phone) + "\"}")))
                .as("the code is dead").isEqualTo(400);

        for (int i = 0; i < 2; i++) {
            redis.remove("shop:wait:" + phone);
            assertThat(statusOf(send("/api/shop/auth/code", body))).isEqualTo(200);
        }
        redis.remove("shop:wait:" + phone);
        assertThat(statusOf(send("/api/shop/auth/code", body))).as("fourth in the hour").isEqualTo(429);
    }

    @Test
    void aFourthUnconfirmedOrderIsRefused() throws Exception {
        Cookie session = signIn(mobile());
        for (int quantity = 1; quantity <= 3; quantity++) {
            assertThat(statusOf(send("/api/shop/orders", order(quantity), session))).isEqualTo(201);
        }

        // A different order, so it is the limit that refuses it and not the guard against sending one twice.
        var refused = send("/api/shop/orders", order(4), session).andReturn().getResponse();
        assertThat(refused.getStatus()).isEqualTo(409);
        assertThat(refused.getContentAsString()).contains("orders waiting for our call");
    }

    @Test
    void aPlaceOutsideTheDeliveryAreaIsRefused() throws Exception {
        Cookie session = signIn(mobile());

        assertThat(statusOf(send("/api/shop/orders", order(1).replace("Mannar", "Colombo"), session))).isEqualTo(400);
    }

    @Test
    void theLastSignInOnAPhoneGetsItsMessagesUntilItSignsOut() throws Exception {
        String first = mobile();
        String second = mobile();
        Cookie one = signIn(first);
        Cookie two = signIn(second);
        String body = "{\"fcmToken\":\"phone-token\"}";

        assertThat(statusOf(send("/api/shop/me/device-token", body))).isEqualTo(401);
        assertThat(statusOf(send("/api/shop/me/device-token", body, one))).isEqualTo(200);
        assertThat(statusOf(send("/api/shop/me/device-token", body, one))).isEqualTo(200);
        assertThat(tokensFor(first)).containsExactly("phone-token");

        assertThat(statusOf(send("/api/shop/me/device-token", body, two))).isEqualTo(200);
        assertThat(tokensFor(first)).isEmpty();
        assertThat(tokensFor(second)).containsExactly("phone-token");

        assertThat(statusOf(send("/api/shop/auth/sign-out", "{}", two))).isEqualTo(200);
        assertThat(tokensFor(second)).isEmpty();
    }

    private List<String> tokensFor(String phone) {
        return customerSessions.findPushTokens(phone, java.time.LocalDateTime.now());
    }
}
