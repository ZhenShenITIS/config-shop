package tg.configshop.web;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tg.configshop.alerting.AlertService;
import tg.configshop.constants.BalanceLogType;
import tg.configshop.constants.SubscriptionChangeStatus;
import tg.configshop.dto.OperationView;
import tg.configshop.dto.PaymentLimits;
import tg.configshop.dto.PlategaCallback;
import tg.configshop.dto.PromoActivation.AccessDays;
import tg.configshop.dto.RenewalOperation;
import tg.configshop.dto.RenewalTerms;
import tg.configshop.dto.TopUpView;
import tg.configshop.dto.TrafficPurchase;
import tg.configshop.exceptions.AccountNotFoundException;
import tg.configshop.exceptions.subscription.InsufficientBalanceException;
import tg.configshop.exceptions.subscription.SubscriptionAccessException;
import tg.configshop.exceptions.traffic.TrafficPackageNotFoundException;
import tg.configshop.external_api.remnawave.webhook.InvalidRemnawaveWebhookSignatureException;
import tg.configshop.external_api.remnawave.webhook.RemnawaveWebhookController;
import tg.configshop.external_api.remnawave.webhook.RemnawaveWebhookVerificationService;
import tg.configshop.model.TrafficPackage;
import tg.configshop.model.WebUser;
import tg.configshop.repositories.WebUserRepository;
import tg.configshop.services.ExternalTrafficService;
import tg.configshop.services.AdminAccountService;
import tg.configshop.services.AdminPromoCodeService;
import tg.configshop.services.OperationsService;
import tg.configshop.services.PaymentService;
import tg.configshop.services.PlategaCallbackService;
import tg.configshop.services.PromoCodeService;
import tg.configshop.services.YooKassaNotificationService;
import org.springframework.web.client.ResourceAccessException;
import tg.configshop.services.SubscriptionChangeService;
import tg.configshop.services.TrafficPackageService;
import tg.configshop.telegram.bot.WebhookBot;
import tg.configshop.telegram.bot.WebhookController;
import tg.configshop.telegram.config.TelegramWebhookSecret;
import tg.configshop.web.security.WebJwtAuthenticationConverter;
import tg.configshop.web.security.WebSecurityConfig;
import tg.configshop.web.admin.AdminController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = MeController.class, properties = {
        "web.auth.jwt-secret-base64=" + WebSecurityTest.SECRET_BASE64,
        "web.auth.issuer=config-shop", "web.auth.audience=config-shop-web-api", "start.webhook=true",
        "WEB_ADMIN_EMAILS= Admin@Example.com , OWNER@EXAMPLE.COM ",
        "TELEGRAM_BOT_TOKEN=test-token", "PAY_MERCHANT_ID=test-merchant", "PAY_SECRET=test-payment-secret"
})
@Import({WebSecurityConfig.class, WebJwtAuthenticationConverter.class, RemnawaveWebhookController.class,
        WebhookController.class, TelegramWebhookSecret.class, WebSecurityTest.TestRoutes.class,
        PlategaWebhookController.class, YooKassaWebhookController.class, WebTopUpController.class,
        WebRenewalController.class, WebOperationsController.class, WebPromoCodeController.class,
        WebTrafficPurchaseController.class, WebAuthExceptionHandler.class, AdminController.class})
@ActiveProfiles("dev")
class WebSecurityTest {
    static final String SECRET_BASE64 = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWYwMTIzNDU2Nzg5YWJjZGVmMDEyMzQ1Njc4OWFiY2RlZg==";
    private static final byte[] SECRET = Base64.getDecoder().decode(SECRET_BASE64);
    private static final UUID USER_ID = UUID.fromString("f143f358-e302-4caa-af34-a19bf4e326d8");
    private static final UUID ACCOUNT_ID = UUID.fromString("eb75af1b-955b-4313-a5e4-d58f6425a122");
    private static final Instant VERIFIED_AT = Instant.parse("2026-01-01T00:00:00Z");

    @Autowired MockMvc mvc;
    @MockitoBean WebUserRepository users;
    @MockitoBean RemnawaveWebhookVerificationService webhookVerification;
    @MockitoBean ExternalTrafficService traffic;
    @MockitoBean WebhookBot webhookBot;
    @MockitoBean AlertService alerts;
    @MockitoBean PlategaCallbackService paymentCallbacks;
    @MockitoBean YooKassaNotificationService yooKassaCallbacks;
    @MockitoBean PaymentService payments;
    @MockitoBean SubscriptionChangeService renewals;
    @MockitoBean OperationsService operations;
    @MockitoBean PromoCodeService promoCodes;
    @MockitoBean TrafficPackageService trafficPurchases;
    @MockitoBean AdminAccountService adminAccounts;
    @MockitoBean AdminPromoCodeService adminPromos;

    @BeforeEach
    void user() {
        setUserEmail("user@example.com", VERIFIED_AT);
    }

    private void setUserEmail(String email, Instant verifiedAt) {
        when(users.findById(USER_ID)).thenReturn(Optional.of(WebUser.builder()
                .id(USER_ID).accountId(ACCOUNT_ID).email(email)
                .passwordHash("must-not-leak").emailVerifiedAt(verifiedAt).build()));
    }

    @Test
    void adminRoutesRequireAnAuthenticatedAllowlistedUser() throws Exception {
        String authorization = "Bearer " + sign(validClaims().claim("email", "admin@example.com")
                .claim("roles", List.of("ADMIN")).build());
        for (String path : List.of("/api/admin", "/api/admin/test")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, authorization))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("forbidden"));
        }
    }

    @Test
    void adminAccessUsesTheCurrentVerifiedEmailOnEachRequest() throws Exception {
        String authorization = "Bearer " + sign(validClaims().build());
        for (String email : List.of("admin@example.com", "Owner@example.com")) {
            setUserEmail(email, VERIFIED_AT);
            mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, authorization))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.admin").value(true));
            mvc.perform(get("/api/admin/test").header(HttpHeaders.AUTHORIZATION, authorization))
                    .andExpect(status().isOk());
        }
        setUserEmail("user@example.com", VERIFIED_AT);
        mvc.perform(get("/api/admin/test").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isForbidden());
        setUserEmail("admin@example.com", null);
        mvc.perform(get("/api/admin/test").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void returnsOwnProfileWithoutSessionOrPassword() throws Exception {
        var result = mvc.perform(get("/api/me").param("accountId", UUID.randomUUID().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + sign(validClaims().build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.webUserId").value(USER_ID.toString()))
                .andExpect(jsonPath("$.accountId").value(ACCOUNT_ID.toString()))
                .andExpect(jsonPath("$.email").value("user@example.com"))
                .andExpect(jsonPath("$.emailVerifiedAt").value(VERIFIED_AT.toString()))
                .andExpect(jsonPath("$.admin").value(false))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.status").doesNotExist())
                .andExpect(content().string(not(containsString("must-not-leak"))))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE)).andReturn();
        assertNull(result.getRequest().getSession(false));
    }

    @Test
    void onlyAdminCanAccessAccountOperationsAndSubmitAnExactBalanceChange() throws Exception {
        String authorization = "Bearer " + sign(validClaims().build());
        String adjustment = "/api/admin/accounts/" + ACCOUNT_ID + "/balance-adjustments";
        String body = """
                {"amount":-20,"expectedBalance":100}
                """;
        mvc.perform(get("/api/admin/accounts").param("query", "123").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isForbidden());
        mvc.perform(post(adjustment).header(HttpHeaders.AUTHORIZATION, authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        verifyNoInteractions(adminAccounts);
        setUserEmail("admin@example.com", VERIFIED_AT);
        when(adminAccounts.adjustBalance(ACCOUNT_ID, -20, 100)).thenReturn(new AdminAccountService.AccountDetails(
                ACCOUNT_ID, null, List.of("123"), 80, BigDecimal.ZERO, BigDecimal.ZERO));
        mvc.perform(post(adjustment).header(HttpHeaders.AUTHORIZATION, authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.balance").value(80));
        mvc.perform(post(adjustment).header(HttpHeaders.AUTHORIZATION, authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(body.replace("-20", "-20.5")))
                .andExpect(status().isBadRequest());
        verify(adminAccounts).adjustBalance(ACCOUNT_ID, -20, 100);
        verifyNoMoreInteractions(adminAccounts);
    }

    @Test
    void requiresBearerHeaderAndDoesNotAcceptTokenFromQueryOrCookie() throws Exception {
        mvc.perform(get("/api/me").param("access_token", sign(validClaims().build()))
                        .cookie(new jakarta.servlet.http.Cookie("access_token", sign(validClaims().build()))))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("unauthorized"));
        verifyNoInteractions(users);
    }

    @Test
    void yooKassaWebhookValidatesEnvelopeAndRetriesTemporaryVerificationFailures() throws Exception {
        String path = "/api/webhooks/yookassa";
        var id = UUID.randomUUID();
        String template = """
                {"type":"%s","event":"%s","object":{"id":"%s","status":"untrusted","amount":{"value":"999999"}}}
                """;
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                        .content(template.formatted("invalid", "payment.succeeded", id))).andExpect(status().isBadRequest());
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                        .content(template.formatted("notification", "payment.succeeded", "malformed"))).andExpect(status().isBadRequest());
        verifyNoInteractions(yooKassaCallbacks);
        for (String event : List.of("payment.succeeded", "payment.canceled", "refund.succeeded")) {
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                            .content(template.formatted("notification", event, id))).andExpect(status().isOk());
        }
        verify(yooKassaCallbacks, times(2)).reconcileYooKassaPayment(id.toString());
        verify(yooKassaCallbacks).recordYooKassaRefund(id.toString());
        doThrow(new ResourceAccessException("timeout")).when(yooKassaCallbacks).reconcileYooKassaPayment(id.toString());
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                        .content(template.formatted("notification", "payment.succeeded", id))).andExpect(status().isServiceUnavailable());
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @Test
    void plategaWebhookUsesProviderHeadersAndDoesNotRequireJwt() throws Exception {
        UUID id = UUID.randomUUID();
        String body = """
                {"id":"%s","amount":100.25,"currency":"RUB","status":"CONFIRMED","paymentMethod":2,"payload":"test"}
                """.formatted(id);
        mvc.perform(post("/api/webhooks/platega").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header("X-MerchantId", "test-merchant").header("X-Secret", "wrong"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/webhooks/platega").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header("X-MerchantId", "wrong").header("X-Secret", "test-payment-secret"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(paymentCallbacks);

        var callback = new PlategaCallback(id.toString(), new BigDecimal("100.25"), "RUB", "CONFIRMED", 2, "test");
        mvc.perform(post("/api/webhooks/platega").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header("X-MerchantId", "test-merchant").header("X-Secret", "test-payment-secret"))
                .andExpect(status().isOk()).andExpect(content().string(""));
        verify(paymentCallbacks).applyCallback(callback);
        mvc.perform(get("/api/webhooks/platega")).andExpect(status().isUnauthorized());
    }

    @Test
    void promoActivationUsesBearerAccountForRedemptionAndStatus() throws Exception {
        String path = "/api/me/promo-activations";
        UUID subscription = UUID.randomUUID(), operation = UUID.randomUUID();
        var pending = new AccessDays(operation, subscription, 7, AccessDays.Status.PENDING, true);
        String body = """
                {"code":"FREE7","subscriptionId":"%s","accountId":"%s"}
                """.formatted(subscription, UUID.randomUUID());
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(path + "/" + operation)).andExpect(status().isUnauthorized());
        verifyNoInteractions(promoCodes);

        String bearer = "Bearer " + sign(validClaims().build());
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{\"code\":\" \"}")
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_request"));
        verifyNoInteractions(promoCodes);
        when(promoCodes.activatePromoCode("FREE7", ACCOUNT_ID, subscription)).thenReturn(pending);
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.reward").value("ACCESS_DAYS"))
                .andExpect(jsonPath("$.operationId").value(operation.toString()));
        when(promoCodes.activationStatus(operation, ACCOUNT_ID)).thenReturn(Optional.of(
                new AccessDays(operation, subscription, 7, AccessDays.Status.APPLIED, true)));
        mvc.perform(get(path + "/" + operation).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.days").value(7));
    }

    @Test
    void trafficPurchaseRequiresBearerAndPassesExactTermsForTheAuthenticatedAccount() throws Exception {
        var subscription = UUID.randomUUID();
        var request = UUID.randomUUID();
        var path = "/api/me/subscriptions/" + subscription + "/traffic-purchases";
        var catalog = "/api/me/traffic-packages";
        var auth = "Bearer " + sign(validClaims().build());
        var template = """
                {"id":"%s","trafficGb":%s,"price":47}
                """;
        var body = template.formatted(request, 30);
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(catalog)).andExpect(status().isUnauthorized());
        for (var invalidAmount : List.of("7.5", "2147483648", "null")) {
            mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, auth)
                            .contentType(MediaType.APPLICATION_JSON).content(template.formatted(request, invalidAmount)))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(trafficPurchases);

        when(trafficPurchases.getAvailableTrafficPackages(ACCOUNT_ID))
                .thenReturn(List.of(TrafficPackage.builder().trafficGb(30).cost(47L).build()));
        mvc.perform(get(catalog).header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].trafficGb").value(30))
                .andExpect(jsonPath("$[0].price").value(47));

        when(trafficPurchases.buyTraffic(ACCOUNT_ID, subscription, request, 30, 47))
                .thenReturn(new TrafficPurchase(request, 30, 47, TrafficPurchase.Status.COMPLETED))
                .thenThrow(new InsufficientBalanceException())
                .thenThrow(new SubscriptionAccessException());
        when(trafficPurchases.buyTraffic(ACCOUNT_ID, subscription, request, 7, 47))
                .thenThrow(new TrafficPackageNotFoundException());
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(request.toString()))
                .andExpect(jsonPath("$.status").value("COMPLETED")).andExpect(jsonPath("$.trafficGb").value(30))
                .andExpect(jsonPath("$.price").value(47));
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isPaymentRequired()).andExpect(jsonPath("$.error").value("insufficient_balance"));
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("subscription_not_found"));
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON)
                        .content(template.formatted(request, 7)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("traffic_package_not_found"));
    }

    @Test
    void webRenewalUsesBearerAccountAndSubscriptionAndValidatesTheRequest() throws Exception {
        var subscription = UUID.randomUUID();
        var operation = UUID.randomUUID();
        var expiry = Instant.parse("2090-01-01T00:00:00Z");
        var path = "/api/me/subscriptions/" + subscription + "/renewals";
        var authorization = "Bearer " + sign(validClaims().build());
        var body = """
                {"id":"%s","days":%s,"deviceLimit":2,"price":110,"currentExpiresAt":"%s"}
                """;
        mvc.perform(get(path + "/" + operation)).andExpect(status().isUnauthorized());
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, authorization).contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(operation, "30.5", expiry)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_renewal"));
        verifyNoInteractions(renewals);

        var terms = new RenewalTerms(30, 110, expiry);
        when(renewals.confirmRenewal(operation, ACCOUNT_ID, subscription, terms))
                .thenReturn(new RenewalOperation(operation, subscription, 110, SubscriptionChangeStatus.TERMS_CHANGED, false, null));
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, authorization).contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(operation, "30", expiry)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(operation.toString()))
                .andExpect(jsonPath("$.status").value("TERMS_CHANGED"))
                .andExpect(jsonPath("$.charged").value(false));
        mvc.perform(get(path + "/" + operation).header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("renewal_not_found"));
        verify(renewals).renewalStatus(operation, ACCOUNT_ID, subscription);
    }

    @Test
    void initialPurchaseUsesTheBearerAccountAndAcceptsNoCurrentExpiry() throws Exception {
        var operation = UUID.randomUUID();
        var subscription = UUID.randomUUID();
        var path = "/api/me/subscriptions/initial/renewals";
        var authorization = "Bearer " + sign(validClaims().build());
        var body = """
                {"id":"%s","days":30,"price":179,"currentExpiresAt":null}
                """.formatted(operation);
        var purchase = new RenewalOperation(operation, subscription, 179, SubscriptionChangeStatus.APPLYING, true, null);
        when(renewals.confirmInitialPurchase(operation, ACCOUNT_ID, new RenewalTerms(30, 179, null))).thenReturn(purchase);
        when(renewals.initialPurchaseStatus(operation, ACCOUNT_ID)).thenReturn(java.util.Optional.of(purchase));

        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, authorization).contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.subscriptionId").value(subscription.toString()));
        mvc.perform(get(path + "/" + operation).header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPLYING"));
    }

    @Test
    void historyRequiresAuthenticationAndValidPage() throws Exception {
        String path = "/api/me/operations";
        String authorization = "Bearer " + sign(validClaims().build());
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        for (String page : List.of("-1", "abc", "214748365")) {
            mvc.perform(get(path).param("page", page).header(HttpHeaders.AUTHORIZATION, authorization))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_request"));
        }
        verifyNoInteractions(operations);
    }

    @Test
    void historyUsesTheVerifiedAccountAndMapsThePage() throws Exception {
        var item = mock(OperationView.class);
        var operationId = UUID.randomUUID();
        when(item.getId()).thenReturn(operationId);
        when(item.getLedgerType()).thenReturn(BalanceLogType.TRAFFIC_PURCHASE);
        when(item.getAmount()).thenReturn(-50L);
        when(item.getDate()).thenReturn(VERIFIED_AT);
        when(item.getTrafficGb()).thenReturn(10);
        when(operations.getOperations(ACCOUNT_ID, 1, 10))
                .thenReturn(new PageImpl<>(List.of(item), PageRequest.of(1, 10), 11));

        String authorization = "Bearer " + sign(validClaims().build());
        mvc.perform(get("/api/me/operations").header(HttpHeaders.AUTHORIZATION, authorization)
                        .param("page", "1").param("accountId", UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[0].id").value(operationId.toString()))
                .andExpect(jsonPath("$.items[0].type").value("TRAFFIC_PURCHASE"))
                .andExpect(jsonPath("$.items[0].amount").value(-50))
                .andExpect(jsonPath("$.items[0].createdAt").value(VERIFIED_AT.toString()))
                .andExpect(jsonPath("$.items[0].trafficGb").value(10));
        verify(operations).getOperations(ACCOUNT_ID, 1, 10);

        when(operations.getOperations(ACCOUNT_ID, 0, 10)).thenReturn(Page.empty(PageRequest.of(0, 10)));
        mvc.perform(get("/api/me/operations").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.totalPages").value(0))
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void historyRequestsSessionRefreshIfTheAccountWasMergedAfterAuthentication() throws Exception {
        when(operations.getOperations(ACCOUNT_ID, 0, 10)).thenThrow(new AccountNotFoundException());
        mvc.perform(get("/api/me/operations").header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + sign(validClaims().build())))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("unauthorized"));
    }

    @Test
    void webTopUpUsesVerifiedProfileAndOwnPaymentIdentifier() throws Exception {
        UUID id = UUID.randomUUID();
        String path = "/api/me/top-ups";
        String authorization = "Bearer " + sign(validClaims().build());
        mvc.perform(get(path + "/" + id)).andExpect(status().isUnauthorized());
        verifyNoInteractions(payments);
        when(payments.limits()).thenReturn(new PaymentLimits(100, 10_000));
        when(payments.supportsNewTopUpMethod(2)).thenReturn(true);
        when(payments.supportsNewTopUpMethod(11)).thenReturn(true);
        mvc.perform(get(path + "/options").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isOk()).andExpect(jsonPath("$.defaultMethod").value(2));
        when(payments.getTopUp(id, ACCOUNT_ID)).thenReturn(Optional.of(
                new TopUpView(id, 100, TopUpView.State.PENDING, "https://example.invalid/pay")));
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, authorization).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":"%s","amount":100.5,"paymentMethod":2}
                                """.formatted(id)))
                .andExpect(status().isBadRequest());
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, authorization).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":"%s","amount":100,"paymentMethod":2}
                                """.formatted(id)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("PENDING"));
        String url = "https://crumpapp.xyz/dashboard?topUp=" + id;
        verify(payments).createTopUp(id, 100L, 2, ACCOUNT_ID, "user@example.com", url, url);
        mvc.perform(get(path + "/" + UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @MethodSource("invalidClaims")
    void rejectsInvalidClaims(JWTClaimsSet claims) throws Exception {
        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + sign(claims)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("unauthorized"));
        verifyNoInteractions(users);
    }

    static Stream<JWTClaimsSet> invalidClaims() {
        Instant now = Instant.now();
        return Stream.of(
                validClaims().issuer("other").build(),
                validClaims().issuer(null).build(),
                validClaims().audience("other").build(),
                validClaims().claim("aud", null).build(),
                validClaims().subject("invalid-uuid").build(),
                validClaims().subject(null).build(),
                validClaims().subject("1-1-1-1-1").build(),
                validClaims().claim("account_id", "invalid-uuid").build(),
                validClaims().claim("account_id", null).build(),
                validClaims().claim("account_id", 42).build(),
                validClaims().expirationTime(null).build(),
                validClaims().issueTime(null).build(),
                validClaims().issueTime(Date.from(now.minusSeconds(600)))
                        .expirationTime(Date.from(now.minusSeconds(120))).build(),
                validClaims().notBeforeTime(Date.from(now.plusSeconds(300))).build(),
                validClaims().issueTime(Date.from(now.plusSeconds(300))).build(),
                validClaims().expirationTime(Date.from(now.plusSeconds(1800))).build(),
                validClaims().expirationTime(Date.from(now.minusSeconds(60))).build()
        );
    }

    @Test
    void rejectsUnsignedMalformedWrongSignatureAndWrongAlgorithmTokens() throws Exception {
        var claims = validClaims().build();
        for (String token : new String[]{"not-a-jwt", new PlainJWT(claims).serialize(),
                sign(claims, JWSAlgorithm.HS256, new byte[64]), sign(claims, JWSAlgorithm.HS384, SECRET)}) {
            mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("unauthorized"));
        }
        verifyNoInteractions(users);
    }

    @Test
    void rejectsDeletedUserAndMismatchedAccount() throws Exception {
        when(users.findById(USER_ID)).thenReturn(Optional.empty());
        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + sign(validClaims().build())))
                .andExpect(status().isUnauthorized());
        user();
        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + sign(validClaims().claim("account_id", UUID.randomUUID().toString()).build())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void bearerPostWorksWithoutCsrfAndForbiddenResponseIsJson() throws Exception {
        String token = sign(validClaims().build());
        mvc.perform(post("/api/test/update").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(get("/api/test/forbidden").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("forbidden"));
    }

    @Test
    void integrationsDoNotRequireJwtOrCsrfAndRemnawaveStillChecksSignature() throws Exception {
        when(webhookVerification.verifyAndExtractLimitedEvent(any(), eq("valid"))).thenReturn(Optional.empty());
        mvc.perform(post("/internal/remnawave/webhook").contentType(MediaType.APPLICATION_JSON).content("{}")
                        .header("X-Remnawave-Signature", "valid").header(HttpHeaders.AUTHORIZATION, "Bearer invalid"))
                .andExpect(status().isOk());
        when(webhookVerification.verifyAndExtractLimitedEvent(any(), eq("invalid")))
                .thenThrow(new InvalidRemnawaveWebhookSignatureException());
        mvc.perform(post("/internal/remnawave/webhook").content("{}").header("X-Remnawave-Signature", "invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/webhook").contentType(MediaType.APPLICATION_JSON).content("{\"update_id\":1}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/webhook").contentType(MediaType.APPLICATION_JSON).content("{\"update_id\":1}")
                        .header(TelegramWebhookSecret.HEADER, "wrong-secret"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(webhookBot);
        mvc.perform(post("/webhook").contentType(MediaType.APPLICATION_JSON).content("{\"update_id\":1}")
                        .header(TelegramWebhookSecret.HEADER,
                                "3dec8899493df720bc659a0e35049b43e18254a0a70cd54f8fa0e73f78ba625d"))
                .andExpect(status().isOk());
        verify(webhookBot, timeout(1000)).processUpdate(any());
        verifyNoInteractions(users);
    }

    @Test
    void monitoringRemainsAccessibleAndOtherRoutesAreDenied() throws Exception {
        for (String path : new String[]{"/actuator/health", "/actuator/prometheus", "/actuator/info"}) {
            mvc.perform(get(path)).andExpect(status().isOk());
        }
        mvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/future")).andExpect(status().isUnauthorized());
    }

    private static JWTClaimsSet.Builder validClaims() {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder().issuer("config-shop").audience("config-shop-web-api")
                .subject(USER_ID.toString()).claim("account_id", ACCOUNT_ID.toString())
                .issueTime(Date.from(now.minusSeconds(30))).expirationTime(Date.from(now.plusSeconds(600)));
    }

    private static String sign(JWTClaimsSet claims) throws Exception {
        return sign(claims, JWSAlgorithm.HS256, SECRET);
    }

    private static String sign(JWTClaimsSet claims, JWSAlgorithm algorithm, byte[] key) throws Exception {
        var jwt = new SignedJWT(new JWSHeader.Builder(algorithm).type(JOSEObjectType.JWT).build(), claims);
        jwt.sign(new MACSigner(key));
        return jwt.serialize();
    }

    @RestController
    static class TestRoutes {
        @GetMapping({"/api/admin", "/api/admin/test"})
        Map<String, String> admin() { return Map.of("result", "ok"); }

        @PostMapping("/api/test/update")
        Map<String, String> update() { return Map.of("result", "ok"); }

        @GetMapping("/api/test/forbidden")
        void forbidden() { throw new AccessDeniedException("forbidden"); }

        @GetMapping({"/actuator/health", "/actuator/prometheus", "/actuator/info"})
        Map<String, String> monitoring() { return Map.of("status", "UP"); }
    }
}
