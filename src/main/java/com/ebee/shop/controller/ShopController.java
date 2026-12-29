package com.ebee.shop.controller;

import com.ebee.common.repeat.BookOnce;
import com.ebee.common.response.ApiResponse;
import com.ebee.common.util.RequestUtils;
import com.ebee.shop.dto.ShopRequests;
import com.ebee.shop.dto.ShopResponses;
import com.ebee.shop.service.ShopAuthService;
import com.ebee.shop.service.ShopService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * The public shop. Customers have no staff account: the only thing that identifies them is their
 * own cookie, which only these endpoints read.
 */
@RestController
@RequestMapping("/api/shop")
public class ShopController {

    static final String COOKIE = "shop_session";

    private final ShopAuthService auth;
    private final ShopService shop;

    public ShopController(ShopAuthService auth, ShopService shop) {
        this.auth = auth;
        this.shop = shop;
    }

    @PostMapping("/auth/code")
    public ResponseEntity<ApiResponse<Void>> sendCode(@Valid @RequestBody ShopRequests.SendCode body,
                                                      HttpServletRequest request) {
        auth.sendCode(body.phone(), RequestUtils.getClientIp(request));
        return ResponseEntity.ok(ApiResponse.success("Code sent", null));
    }

    @PostMapping("/auth/verify")
    public ResponseEntity<ApiResponse<ShopResponses.Me>> verify(@Valid @RequestBody ShopRequests.VerifyCode body,
                                                                HttpServletRequest request,
                                                                HttpServletResponse response) {
        String token = auth.verify(body.phone(), body.code());
        setCookie(request, response, token, ShopAuthService.SESSION_LIFE);
        return ResponseEntity.ok(ApiResponse.success("Signed in", shop.me(body.phone())));
    }

    @PostMapping("/auth/sign-out")
    public ResponseEntity<ApiResponse<Void>> signOut(@CookieValue(name = COOKIE, required = false) String token,
                                                     HttpServletRequest request, HttpServletResponse response) {
        auth.signOut(token);
        setCookie(request, response, "", Duration.ZERO);
        return ResponseEntity.ok(ApiResponse.success("Signed out", null));
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<ShopResponses.Me>> me(@CookieValue(name = COOKIE, required = false) String token) {
        return ResponseEntity.ok(ApiResponse.success("Details", shop.me(phone(token))));
    }

    @PutMapping("/me")
    public ResponseEntity<ApiResponse<ShopResponses.Me>> saveDetails(
            @CookieValue(name = COOKIE, required = false) String token,
            @Valid @RequestBody ShopRequests.Details body) {
        return ResponseEntity.ok(ApiResponse.success("Saved", shop.saveDetails(phone(token), body)));
    }

    @DeleteMapping("/me/location")
    public ResponseEntity<ApiResponse<ShopResponses.Me>> removeLocation(
            @CookieValue(name = COOKIE, required = false) String token) {
        return ResponseEntity.ok(ApiResponse.success("Removed", shop.removeLocation(phone(token))));
    }

    @PostMapping("/live-ticket")
    public ResponseEntity<ApiResponse<String>> liveTicket(@CookieValue(name = COOKIE, required = false) String token) {
        return ResponseEntity.ok(ApiResponse.success("Ticket", auth.liveTicket(token)));
    }

    @PostMapping("/me/device-token")
    public ResponseEntity<ApiResponse<Void>> registerDeviceToken(
            @CookieValue(name = COOKIE, required = false) String token,
            @Valid @RequestBody ShopRequests.DeviceToken body) {
        auth.registerPushToken(token, body.fcmToken());
        return ResponseEntity.ok(ApiResponse.success("Notifications are on", null));
    }

    @BookOnce(seconds = 30)
    @PostMapping("/orders")
    public ResponseEntity<ApiResponse<ShopResponses.ShopOrder>> placeOrder(
            @CookieValue(name = COOKIE, required = false) String token,
            @Valid @RequestBody ShopRequests.PlaceOrder body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Order placed", shop.placeOrder(phone(token), body)));
    }

    @GetMapping("/orders")
    public ResponseEntity<ApiResponse<List<ShopResponses.ShopOrder>>> orders(
            @CookieValue(name = COOKIE, required = false) String token) {
        return ResponseEntity.ok(ApiResponse.success("Orders", shop.orders(phone(token))));
    }

    @GetMapping("/orders/{id}")
    public ResponseEntity<ApiResponse<ShopResponses.ShopOrder>> order(
            @CookieValue(name = COOKIE, required = false) String token, @PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success("Order", shop.order(phone(token), id)));
    }

    private String phone(String token) {
        return auth.require(token).getPhone();
    }

    private void setCookie(HttpServletRequest request, HttpServletResponse response, String value, Duration life) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE, value)
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Strict")
                .path("/api/shop")
                .maxAge(life)
                .build()
                .toString());
    }
}
