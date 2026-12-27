package tg.configshop.database;

import tg.configshop.external_api.pay.dto.CreatePaymentResponse;
import tg.configshop.external_api.pay.dto.PaymentStatusResponse;

import tg.configshop.exceptions.subscription.InsufficientBalanceException;
import tg.configshop.exceptions.promocode.PromoCodeEndedException;
import tg.configshop.exceptions.promocode.CyclicReferralException;
import tg.configshop.exceptions.promocode.SelfReferralException;
import tg.configshop.exceptions.promocode.ReferralPromoCodeAlreadyUsedException;
import tg.configshop.exceptions.promocode.PromoCodeNotFoundException;
import tg.configshop.exceptions.promocode.PromoSubscriptionRequiredException;
import tg.configshop.exceptions.subscription.SubscriptionAccessException;
import tg.configshop.exceptions.subscription.SubscriptionChangeInProgressException;
import tg.configshop.exceptions.promocode.PromoCodeAlreadyUsedException;

import jakarta.persistence.EntityManagerFactory;
import liquibase.*;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.orm.jpa.*;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.HttpServerErrorException;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import tg.configshop.constants.*;
import tg.configshop.dto.PaymentView;
import tg.configshop.dto.PlategaCallback;
import tg.configshop.dto.PromoActivation.AccessDays;
import tg.configshop.dto.RemnawaveUser;
import tg.configshop.dto.RenewalTerms;
import tg.configshop.dto.TopUpView;
import tg.configshop.dto.TrafficPurchase;
import tg.configshop.dto.WithdrawalRequest;
import tg.configshop.external_api.remnawave.RemnawaveClient;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserResponse;
import tg.configshop.exceptions.traffic.TrafficPurchaseConflictException;
import tg.configshop.exceptions.traffic.TrafficPackageNotFoundException;
import tg.configshop.telegram.TelegramUserService;
import tg.configshop.events.PaymentConfirmedEvent;
import tg.configshop.external_api.pay.*;
import tg.configshop.external_api.pay.constants.*;
import tg.configshop.listeners.PaymentConfirmedListener;
import tg.configshop.model.*;
import tg.configshop.repositories.*;
import tg.configshop.services.*;
import tg.configshop.services.impl.*;
import tg.configshop.telegram.callbacks.impl.referrals.ReferralCallback;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Testcontainers(disabledWithoutDocker = true)
class AccountOperationsTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");
    private AnnotationConfigApplicationContext context;
    private JdbcTemplate jdbc;
    private BalanceService balance;
    private BotUser buyer;

    @BeforeEach void setup() throws Exception {
        var ds = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        var db = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(ds.getConnection()));
        try (var lb = new Liquibase("db/changelog/db.changelog-master.yaml", new ClassLoaderResourceAccessor(), db)) {
            lb.update(new Contexts(), new LabelExpression());
        }
        context = new AnnotationConfigApplicationContext();
        context.registerBean(DataSource.class, () -> ds);
        context.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("prices", Map.ofEntries(
                Map.entry("TRAFFIC_PACKAGE_10_PRICE", 10), Map.entry("TRAFFIC_PACKAGE_30_PRICE", 47), Map.entry("TRAFFIC_PACKAGE_50_PRICE", 50),
                Map.entry("TRAFFIC_PACKAGE_100_PRICE", 100), Map.entry("TRAFFIC_PACKAGE_250_PRICE", 250), Map.entry("TRAFFIC_PACKAGE_500_PRICE", 500),
                Map.entry("remnawave.squads.whitelist-uuid", "whitelist"),
                Map.entry("remnawave.squads.traffic-limit-uuid", "limited"))));
        context.register(Config.class);
        context.refresh();
        balance = bean(BalanceService.class);
        buyer = user(10);
    }
    @AfterEach void close() { if (context != null) context.close(); }
    private <T> T bean(Class<T> type) { return context.getBean(type); }
    private BotUser user(long telegramId) {
        var account = bean(AccountRepository.class).saveAndFlush(Account.builder().build());
        bean(RemnawaveSubscriptionRepository.class).saveAndFlush(RemnawaveSubscription.builder()
                .account(account).remnawaveId(telegramId).build());
        bean(BotUserRepository.class).saveAndFlush(BotUser.builder().telegramId(telegramId).name("User " + telegramId).account(account).build());
        return bean(BotUserRepository.class).findById(telegramId).orElseThrow();
    }
    private void credit(BotUser user, long amount) {
        balance.credit(TopUp.builder().account(user.getAccount()).value(amount).topUpSource(TopUpSource.ADMIN).build());
    }
    private UUID accountId(long telegramId) { return bean(BotUserRepository.class).findById(telegramId).orElseThrow().getAccount().getId(); }
    private Purchase purchase(BotUser user, long amount) {
        return Purchase.builder().account(user.getAccount()).remnawaveSubscription(user.getSubscription())
                .paidAmount(amount).purchaseType(PurchaseType.DEVICE).deviceCount(1).build();
    }
    @Test void adminCorrectionsCanOverdrawAndRestoreBalance() {
        var users = balance;
        users.adjustAsAdmin(accountId(10), 100L);
        users.adjustAsAdmin(accountId(10), -150L);
        assertEquals(-50, users.balance(accountId(10)));
        users.adjustAsAdmin(accountId(10), -25L);
        assertEquals(-75, users.balance(accountId(10)));
        assertEquals(0L, bean(ReferralService.class).getAvailableSumToWithdraw(accountId(10)));
        assertThrows(tg.configshop.exceptions.subscription.InsufficientBalanceException.class,
                () -> balance.purchase(purchase(buyer, 1)));
        users.adjustAsAdmin(accountId(10), 125L);
        assertEquals(50, users.balance(accountId(10)));
        assertEquals(List.of(-150L, -25L, 100L, 125L), jdbc.queryForList(
                "select amount from balance_log where type='ADMIN' order by amount", Long.class));
        assertEquals(4, bean(TopUpRepository.class).count());
        assertEquals(4, bean(BalanceLogRepository.class).count());
        assertEquals(0, bean(PurchaseRepository.class).count());
    }
    @Test void negativeNonAdminCreditsAreRejected() {
        for (var source : List.of(TopUpSource.EXTERNAL, TopUpSource.PROMO_CODE, TopUpSource.REFERRAL)) {
            assertThrows(IllegalArgumentException.class, () -> balance.credit(TopUp.builder()
                    .account(buyer.getAccount()).value(-100L).topUpSource(source).build()));
        }
        assertEquals(0, balance.balance(buyer.getAccount().getId()));
        assertEquals(0, bean(TopUpRepository.class).count());
        assertEquals(0, bean(BalanceLogRepository.class).count());
    }
    @Test void recordsSourcesOnceAndRejectsForeignSubscription() {
        credit(buyer, 100);
        var p = purchase(buyer, 30);
        balance.purchase(p);
        balance.purchase(p);
        assertEquals(70, balance.balance(buyer.getAccount().getId()));
        assertEquals(1, bean(PurchaseRepository.class).count());
        var foreign = user(20);
        var invalid = purchase(buyer, 10);
        invalid.setRemnawaveSubscription(foreign.getSubscription());
        assertThrows(IllegalArgumentException.class, () -> balance.purchase(invalid));
        assertEquals(70, balance.balance(buyer.getAccount().getId()));
    }
    @Test void concurrentPurchasesCannotOverspend() throws Exception {
        credit(buyer, 100);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> task = () -> {
                start.await();
                try { balance.purchase(purchase(buyer, 70)); return true; }
                catch (InsufficientBalanceException e) { return false; }
            };
            var a = pool.submit(task); var b = pool.submit(task); start.countDown();
            assertNotEquals(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
        assertEquals(30, balance.balance(buyer.getAccount().getId()));
        assertEquals(1, bean(PurchaseRepository.class).count());
    }
    private PaymentAttempt payment(BotUser user, String id) {
        return bean(PaymentAttemptRepository.class).saveAndFlush(PaymentAttempt.builder()
                .account(user.getAccount()).transactionId(id).amount(new BigDecimal("1000.00"))
                .currency("RUB").paymentMethod(PaymentMethod.SBP).status(PaymentStatus.PENDING).build());
    }
    private static PaymentStatusResponse confirmedPayment(String id) {
        return new PaymentStatusResponse(id, PaymentStatus.CONFIRMED,
                new PaymentStatusResponse.Details(new BigDecimal("1000"), "RUB"));
    }
    @Test void newPaymentsPersistOwnerAndSeparateProviderId() {
        when(bean(PlategaClient.class).createPayment(any())).thenReturn(
            new CreatePaymentResponse("provider-id",PaymentMethod.SBP,"https://example.invalid/pay",
                null,"1000.00 RUB",PaymentStatus.PENDING,null,null,null,null));
        var p = bean(PaymentService.class).createTopUp(UUID.randomUUID(), 1000L, 2, accountId(10), "buyer@example.com", "https://example.invalid/return", "https://example.invalid/fail");
        var loaded = bean(PaymentAttemptRepository.class).findById(p.id()).orElseThrow();
        assertEquals("provider-id", loaded.getTransactionId());
        assertEquals(buyer.getAccount().getId(), loaded.getAccount().getId());
        assertEquals(PaymentMethod.SBP, loaded.getPaymentMethod());
        assertEquals(0, loaded.getAmount().compareTo(new BigDecimal("1000.00")));
    }
    @Test void callbackRecoversUncertainCreationAndLateConfirmationWithoutDoubleCredit() {
        var owner = accountId(10);
        var request = UUID.randomUUID();
        var providerId = UUID.randomUUID().toString();
        var provider = bean(PlategaClient.class);
        String url = "https://example.invalid/dashboard?topUp=" + request;
        when(provider.createPayment(any())).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            var sent = invocation.<tg.configshop.external_api.pay.dto.CreatePaymentRequest>getArgument(0);
            assertEquals("buyer@example.com", sent.metadata().userEmail());
            assertEquals(url, sent.returnUrl());
            assertEquals("config-shop:" + request, sent.payload());
            throw new ResourceAccessException("timeout");
        });

        var payments = bean(PaymentService.class);
        for (int i = 0; i < 2; i++) {
            payments.createTopUp(request, 1000L, 2, owner, "buyer@example.com", url, url);
        }
        verify(provider).createPayment(any());
        assertEquals(TopUpView.State.MANUAL_REVIEW, payments.getTopUp(request, owner).orElseThrow().state());
        assertTrue(payments.getTopUp(request, user(20).getAccount().getId()).isEmpty());

        var callbacks = bean(PlategaCallbackService.class);
        var canceled = callback(providerId, "CANCELED", request);
        var confirmed = callback(providerId, "CONFIRMED", request);
        callbacks.applyCallback(canceled);
        assertEquals(TopUpView.State.CANCELED, payments.getTopUp(request, owner).orElseThrow().state());
        assertThrows(IllegalArgumentException.class, () -> callbacks.applyCallback(
                new PlategaCallback(providerId, BigDecimal.valueOf(999), "RUB", "CONFIRMED", 2, confirmed.payload())));
        callbacks.applyCallback(confirmed);
        callbacks.applyCallback(canceled);
        callbacks.applyCallback(confirmed);
        assertEquals(TopUpView.State.CONFIRMED, payments.getTopUp(request, owner).orElseThrow().state());
        assertEquals(1000, balance.balance(owner));
        assertEquals(1, bean(TopUpRepository.class).count());
        assertEquals(1, bean(BalanceLogRepository.class).count());
        verifyNoMoreInteractions(provider);
    }

    @Test void callbackWinsRaceWithPollingAndUsesNewOwnerAfterMerge() throws Exception {
        var retained = accountId(10);
        var movedUser = user(20);
        var moved = movedUser.getAccount().getId();
        var providerId = UUID.randomUUID().toString();
        payment(movedUser, providerId);
        var provider = bean(PlategaClient.class);
        var fetchStarted = new CountDownLatch(1);
        var releaseFetch = new CountDownLatch(1);
        when(provider.getPayment(providerId)).thenAnswer(invocation -> {
            fetchStarted.countDown();
            assertTrue(releaseFetch.await(10, TimeUnit.SECONDS));
            return confirmedPayment(providerId);
        });
        assertEquals(retained, new TransactionTemplate(bean(PlatformTransactionManager.class))
                .execute(tx -> bean(AccountMergeService.class).merge(retained, moved)));
        try (var pool = Executors.newSingleThreadExecutor()) {
            var polling = pool.submit(() -> bean(PaymentService.class).checkPayment(providerId, retained));
            try {
                assertTrue(fetchStarted.await(10, TimeUnit.SECONDS));
                bean(PlategaCallbackService.class).applyCallback(callback(providerId, "CONFIRMED", null));
            } finally {
                releaseFetch.countDown();
            }
            assertEquals(PaymentResult.CONFIRMED, polling.get(10, TimeUnit.SECONDS));
        }
        assertEquals(1000, balance.balance(retained));
        assertEquals(1, bean(BalanceLogRepository.class).count());
    }

    @Test void yooKassaRetriesLostCreationWithOriginalParametersAfterConfigRollbackAndPollsKnownId() {
        var request = UUID.randomUUID();
        var providerId = UUID.randomUUID().toString();
        var owner = accountId(10);
        String url = "https://example.invalid/dashboard?topUp=" + request;
        var client = bean(YooKassaClient.class);
        var payments = bean(PaymentService.class);
        useProvider(PaymentProvider.YOOKASSA);
        when(client.create(request, new BigDecimal("1000.00"), "sbp", url)).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals("YOOKASSA", jdbc.queryForObject("SELECT provider FROM platega_payments WHERE request_id = ?",
                    String.class, request));
            throw new ResourceAccessException("timeout");
        }).thenReturn(yooPayment(providerId, request, "pending", "sbp"));

        assertEquals(PaymentStatus.CREATION_UNCERTAIN, payments.createTopUp(request, 1000L, 2, owner, null, url, url).status());
        assertEquals(TopUpView.State.CREATING, payments.getTopUp(request, owner).orElseThrow().state());
        useProvider(PaymentProvider.PLATEGA);
        String changedUrl = "https://other.invalid/dashboard";
        var resumed = payments.createTopUp(request, 1000L, 2, owner, null, changedUrl, changedUrl);
        assertEquals(providerId, resumed.transactionId());
        assertEquals("https://example.invalid/pay", resumed.redirect());

        when(client.payment(providerId)).thenThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR))
                .thenReturn(yooPayment(providerId, request, "succeeded", "sbp"));
        bean(PaymentPollingService.class).checkPendingPayments();
        assertEquals(TopUpView.State.PENDING, payments.getTopUp(request, owner).orElseThrow().state());
        bean(PaymentPollingService.class).checkPendingPayments();
        assertEquals(TopUpView.State.CONFIRMED, payments.getTopUp(request, owner).orElseThrow().state());
        assertEquals(1000, balance.balance(owner));
        verify(client, times(2)).create(request, new BigDecimal("1000.00"), "sbp", url);
        verify(client, times(2)).payment(providerId);
        verifyNoInteractions(bean(PlategaClient.class));
    }

    @Test void yooKassaRecoversLostResponseByMetadataAndCanceledPaymentDoesNotCredit() {
        var request = UUID.randomUUID();
        var paymentId = UUID.randomUUID().toString();
        var owner = accountId(10);
        var client = bean(YooKassaClient.class);
        var callbacks = bean(YooKassaNotificationService.class);
        useProvider(PaymentProvider.YOOKASSA);
        when(client.create(eq(request), any(), eq("bank_card"), anyString()))
                .thenThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR));
        createYooTopUp(request, owner, 11);
        when(client.payment(paymentId)).thenReturn(yooPayment(paymentId, request, "canceled", "bank_card"));
        callbacks.reconcileYooKassaPayment(paymentId);
        callbacks.reconcileYooKassaPayment(paymentId);

        var snapshot = bean(PaymentAttemptRepository.class).findForRequest(request).orElseThrow();
        assertEquals(paymentId, snapshot.getProviderPaymentId());
        assertEquals(TopUpView.State.CANCELED, bean(PaymentService.class).getTopUp(request, owner).orElseThrow().state());
        assertEquals(0, balance.balance(owner));
        assertEquals(0, bean(BalanceLogRepository.class).count());
    }

    @Test void yooKassaExpiredIdempotenceWindowStopsCreationAndAllowsLaterVerifiedWebhook() {
        var request = UUID.randomUUID();
        var owner = accountId(10);
        var paymentId = UUID.randomUUID().toString();
        var client = bean(YooKassaClient.class);
        useProvider(PaymentProvider.YOOKASSA);
        when(client.create(eq(request), any(), eq("sbp"), anyString())).thenThrow(new ResourceAccessException("timeout"));
        createYooTopUp(request, owner, 2);
        jdbc.update("UPDATE platega_payments SET first_request_at = now() - interval '24 hours' WHERE request_id = ?", request);
        bean(PaymentPollingService.class).checkPendingPayments();
        assertEquals(TopUpView.State.MANUAL_REVIEW, bean(PaymentService.class).getTopUp(request, owner).orElseThrow().state());
        verify(client, times(1)).create(eq(request), any(), eq("sbp"), anyString());

        when(client.payment(paymentId)).thenReturn(yooPayment(paymentId, request, "succeeded", "sbp"));
        bean(YooKassaNotificationService.class).reconcileYooKassaPayment(paymentId);
        assertEquals(1000, balance.balance(owner));
    }

    @Test void concurrentYooKassaWebhookAndManualCheckCreditMergedAccountAndReferrerOnce() throws Exception {
        var retained = accountId(10);
        var moved = user(20).getAccount().getId();
        var referrer = user(30).getAccount().getId();
        link(referrer, retained);
        var request = UUID.randomUUID();
        var paymentId = UUID.randomUUID().toString();
        var client = bean(YooKassaClient.class);
        useProvider(PaymentProvider.YOOKASSA);
        when(client.create(eq(request), any(), eq("bank_card"), anyString()))
                .thenReturn(yooPayment(paymentId, request, "pending", "bank_card"));
        createYooTopUp(request, moved, 11);
        assertEquals(retained, new TransactionTemplate(bean(PlatformTransactionManager.class))
                .execute(tx -> bean(AccountMergeService.class).merge(retained, moved)));
        var payments = bean(PaymentService.class);
        assertTrue(payments.getTopUp(request, moved).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> payments.checkTopUp(request, moved));

        var bothInProvider = new CountDownLatch(2);
        when(client.payment(paymentId)).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            bothInProvider.countDown();
            assertTrue(bothInProvider.await(10, TimeUnit.SECONDS));
            return yooPayment(paymentId, request, "succeeded", "sberbank");
        });
        var callbacks = bean(YooKassaNotificationService.class);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var manual = pool.submit(() -> payments.checkTopUp(request, retained));
            var webhook = pool.submit(() -> callbacks.reconcileYooKassaPayment(paymentId));
            assertEquals(PaymentResult.CONFIRMED, manual.get(15, TimeUnit.SECONDS));
            webhook.get(15, TimeUnit.SECONDS);
        }
        callbacks.reconcileYooKassaPayment(paymentId);
        assertEquals(1000, balance.balance(retained));
        assertEquals(350, balance.balance(referrer));
        assertEquals(2, bean(TopUpRepository.class).count());
        assertEquals(2, bean(BalanceLogRepository.class).count());
    }

    @Test void yooKassaRequiresMatchingDetailsAndSendsUnexpectedCaptureToManualReview() {
        var request = UUID.randomUUID();
        var paymentId = UUID.randomUUID().toString();
        var owner = accountId(10);
        var client = bean(YooKassaClient.class);
        useProvider(PaymentProvider.YOOKASSA);
        when(client.create(eq(request), any(), eq("sbp"), anyString()))
                .thenReturn(yooPayment(paymentId, request, "pending", "sbp"));
        createYooTopUp(request, owner, 2);
        var callbacks = bean(YooKassaNotificationService.class);
        when(client.payment(paymentId)).thenReturn(yooPayment(paymentId, UUID.randomUUID(), "succeeded", "sbp"),
                new YooKassaClient.Payment(paymentId, "succeeded", new YooKassaClient.Amount("1000", "USD"),
                        new YooKassaClient.Metadata(request), new YooKassaClient.Method("sbp"), null),
                yooPayment(paymentId, request, "waiting_for_capture", "sbp"));
        assertThrows(RestClientException.class, () -> callbacks.reconcileYooKassaPayment(paymentId));
        assertThrows(RestClientException.class, () -> callbacks.reconcileYooKassaPayment(paymentId));
        callbacks.reconcileYooKassaPayment(paymentId);
        assertEquals(TopUpView.State.MANUAL_REVIEW, bean(PaymentService.class).getTopUp(request, owner).orElseThrow().state());
        assertEquals(0, balance.balance(owner));
    }

    @Test void yooKassaRefundIsRecordedOnceForManualAdjustmentWithoutChangingBalanceOrBonus() {
        var request = UUID.randomUUID();
        var paymentId = UUID.randomUUID().toString();
        var refundId = UUID.randomUUID().toString();
        var owner = accountId(10);
        var referrer = user(30).getAccount().getId();
        link(referrer, owner);
        var client = bean(YooKassaClient.class);
        useProvider(PaymentProvider.YOOKASSA);
        when(client.create(eq(request), any(), eq("sbp"), anyString()))
                .thenReturn(yooPayment(paymentId, request, "pending", "sbp"));
        var attempt = createYooTopUp(request, owner, 2);
        when(client.payment(paymentId)).thenReturn(yooPayment(paymentId, request, "succeeded", "sbp"));
        when(client.refund(refundId)).thenReturn(
                new YooKassaClient.Refund(refundId, "succeeded", new YooKassaClient.Amount("100.01", "RUB"), paymentId));
        var callbacks = bean(YooKassaNotificationService.class);
        callbacks.reconcileYooKassaPayment(paymentId);
        callbacks.recordYooKassaRefund(refundId);
        callbacks.recordYooKassaRefund(refundId);
        callbacks.reconcileYooKassaPayment(paymentId);
        var refunds = bean(YooKassaRefundRepository.class);
        assertEquals(1, refunds.count());
        var refund = refunds.findById(refundId).orElseThrow();
        assertEquals(attempt.id(), refund.getPaymentAttempt().getId());
        assertEquals(new BigDecimal("100.01"), refund.getAmount());
        assertEquals(TopUpView.State.MANUAL_REVIEW, bean(PaymentService.class).getTopUp(request, owner).orElseThrow().state());
        assertEquals(1000, balance.balance(owner));
        assertEquals(350, balance.balance(referrer));
        assertEquals(2, bean(BalanceLogRepository.class).count());
    }

    private void useProvider(PaymentProvider provider) {
        ReflectionTestUtils.setField(bean(PaymentService.class), "newProvider", provider);
    }

    private PaymentView createYooTopUp(UUID request, UUID owner, int method) {
        String url = "https://example.invalid/dashboard?topUp=" + request;
        return bean(PaymentService.class).createTopUp(request, 1000L, method, owner, null, url, url);
    }

    private static YooKassaClient.Payment yooPayment(String id, UUID request, String status, String method) {
        return new YooKassaClient.Payment(id, status, new YooKassaClient.Amount("1000.00", "RUB"),
                new YooKassaClient.Metadata(request), new YooKassaClient.Method(method),
                new YooKassaClient.Confirmation("redirect", "https://example.invalid/pay"));
    }

    private static PlategaCallback callback(String providerId, String status, UUID request) {
        return new PlategaCallback(providerId, BigDecimal.valueOf(1000), "RUB", status, 2,
                request == null ? "legacy" : "config-shop:" + request);
    }

    @Test void paymentAndReferralRewardsAreAtomicAndNotRepeated() {
        var first = user(20); var second = user(30); var third = user(40);
        var referrals = bean(ReferralService.class);
        link(accountId(20), accountId(10)); link(accountId(30), accountId(20)); link(accountId(40), accountId(30));
        var p = payment(buyer, "payment");
        when(bean(PlategaClient.class).getPayment("payment")).thenReturn(confirmedPayment("payment"));
        assertEquals(PaymentResult.CONFIRMED, bean(PaymentService.class).checkPayment("payment", accountId(10)));
        assertEquals(PaymentResult.CONFIRMED, bean(PaymentService.class).checkPayment("payment", accountId(10)));
        context.publishEvent(new PaymentConfirmedEvent(accountId(10), 1000L, p.getId()));
        assertEquals(1000, balance.balance(buyer.getAccount().getId()));
        assertEquals(350, balance.balance(first.getAccount().getId()));
        assertEquals(200, balance.balance(second.getAccount().getId()));
        assertEquals(100, balance.balance(third.getAccount().getId()));
        assertEquals(4, bean(TopUpRepository.class).count());
        assertEquals(4, bean(BalanceLogRepository.class).count());
    }
    @Test void paymentOwnershipAndUnmigratedPaymentAreHandledWithoutCredit() {
        var other = user(20);
        payment(other, "foreign");
        assertThrows(IllegalArgumentException.class, () -> bean(PaymentService.class).checkPayment("foreign", accountId(10)));
        assertEquals(PaymentResult.MANUAL_REVIEW, bean(PaymentService.class).checkPayment("old-pending", accountId(10)));
        assertEquals(0, bean(BalanceLogRepository.class).count());
        verifyNoInteractions(bean(PlategaClient.class));
    }
    @Test void historicallyCreditedPendingPaymentCannotBeCreditedAgain() {
        var p = payment(buyer, "old-credited");
        balance.credit(TopUp.builder().account(buyer.getAccount()).value(1000L)
                .topUpSource(TopUpSource.EXTERNAL).paymentAttempt(p).build());
        assertEquals(PaymentResult.CONFIRMED, bean(PaymentService.class).checkPayment("old-credited", accountId(10)));
        assertEquals(1000, balance.balance(buyer.getAccount().getId()));
        assertEquals(1, bean(BalanceLogRepository.class).count());
        assertEquals(PaymentStatus.PENDING, bean(PaymentAttemptRepository.class).findById(p.getId()).orElseThrow().getStatus());
        bean(PaymentPollingService.class).checkPendingPayments();
        verifyNoInteractions(bean(PlategaClient.class));
    }
    @Test void providerRequestRunsWithoutTransactionOrPaymentLockEvenForTransactionalCaller() {
        payment(buyer, "outside-transaction");
        UUID owner = buyer.getAccount().getId();
        var events = new AtomicInteger();
        context.addApplicationListener(event -> {
            if (event instanceof org.springframework.context.PayloadApplicationEvent<?> payload
                    && payload.getPayload() instanceof PaymentConfirmedEvent) {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                events.incrementAndGet();
            }
        });
        when(bean(PlategaClient.class).getPayment("outside-transaction")).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals("outside-transaction", jdbc.queryForObject(
                    "SELECT provider_payment_id FROM platega_payments WHERE provider_payment_id=? FOR UPDATE NOWAIT",
                    String.class, "outside-transaction"));
            return confirmedPayment("outside-transaction");
        });
        new TransactionTemplate(bean(PlatformTransactionManager.class)).execute(tx -> {
            assertEquals(PaymentResult.CONFIRMED, bean(PaymentService.class).checkPayment("outside-transaction", owner));
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        });
        assertEquals(1000, balance.balance(owner));
        assertEquals(1, events.get());
    }

    @Test void concurrentManualAndBackgroundChecksCreditPaymentAndReferralsOnce() throws Exception {
        var referrer = user(20);
        UUID owner = buyer.getAccount().getId();
        link(referrer.getAccount().getId(), owner);
        payment(buyer, "concurrent-payment");
        var bothRequests = new CyclicBarrier(2);
        var events = new AtomicInteger();
        context.addApplicationListener(event -> {
            if (event instanceof org.springframework.context.PayloadApplicationEvent<?> payload
                    && payload.getPayload() instanceof PaymentConfirmedEvent) events.incrementAndGet();
        });
        when(bean(PlategaClient.class).getPayment("concurrent-payment")).thenAnswer(invocation -> {
            bothRequests.await(10, TimeUnit.SECONDS);
            return confirmedPayment("concurrent-payment");
        });
        try (var pool = Executors.newFixedThreadPool(2)) {
            var manual = pool.submit(() -> bean(PaymentService.class).checkPayment("concurrent-payment", owner));
            var background = pool.submit(() -> bean(PaymentPollingService.class).checkPendingPayments());
            assertEquals(PaymentResult.CONFIRMED, manual.get(15, TimeUnit.SECONDS));
            background.get(15, TimeUnit.SECONDS);
        }
        assertEquals(1000, balance.balance(owner));
        assertEquals(350, balance.balance(referrer.getAccount().getId()));
        assertEquals(2, bean(TopUpRepository.class).count());
        assertEquals(2, bean(BalanceLogRepository.class).count());
        assertEquals(1, events.get());
    }

    @Test void latePendingResponseDoesNotOverwriteConfirmedPayment() throws Exception {
        var payment = payment(buyer, "late-pending");
        UUID owner = buyer.getAccount().getId();
        var pendingStarted = new CountDownLatch(1);
        var releasePending = new CountDownLatch(1);
        var calls = new AtomicInteger();
        when(bean(PlategaClient.class).getPayment("late-pending")).thenAnswer(invocation -> {
            if (calls.getAndIncrement() == 0) {
                pendingStarted.countDown();
                assertTrue(releasePending.await(10, TimeUnit.SECONDS));
                return new PaymentStatusResponse("late-pending", PaymentStatus.PENDING, confirmedPayment("late-pending").paymentDetails());
            }
            return confirmedPayment("late-pending");
        });
        try (var pool = Executors.newSingleThreadExecutor()) {
            var late = pool.submit(() -> bean(PaymentService.class).checkPayment("late-pending", owner));
            try {
                assertTrue(pendingStarted.await(10, TimeUnit.SECONDS));
                assertEquals(PaymentResult.CONFIRMED, bean(PaymentService.class).checkPayment("late-pending", owner));
            } finally {
                releasePending.countDown();
            }
            assertEquals(PaymentResult.CONFIRMED, late.get(15, TimeUnit.SECONDS));
        }
        assertEquals(PaymentStatus.CONFIRMED, bean(PaymentAttemptRepository.class).findById(payment.getId()).orElseThrow().getStatus());
        assertEquals(1000, balance.balance(owner));
        assertEquals(1, bean(BalanceLogRepository.class).count());
    }

    static Stream<PaymentStatusResponse> invalidPaymentResponses() {
        return Stream.of(null,
                new PaymentStatusResponse("wrong-id", PaymentStatus.CONFIRMED, confirmedPayment("invalid").paymentDetails()),
                new PaymentStatusResponse("invalid", PaymentStatus.CONFIRMED, new PaymentStatusResponse.Details(new BigDecimal("999"), "RUB")),
                new PaymentStatusResponse("invalid", PaymentStatus.CONFIRMED, new PaymentStatusResponse.Details(new BigDecimal("1000"), "USD")),
                new PaymentStatusResponse("invalid", PaymentStatus.CONFIRMED, new PaymentStatusResponse.Details(null, "RUB")),
                new PaymentStatusResponse("invalid", PaymentStatus.CONFIRMED, null),
                new PaymentStatusResponse("invalid", null, confirmedPayment("invalid").paymentDetails()));
    }

    @ParameterizedTest @MethodSource("invalidPaymentResponses")
    void invalidProviderResponseCannotConfirmOrCreditPayment(PaymentStatusResponse response) {
        var payment = payment(buyer, "invalid");
        when(bean(PlategaClient.class).getPayment("invalid")).thenReturn(response);
        assertEquals(PaymentResult.MANUAL_REVIEW, bean(PaymentService.class).checkPayment("invalid", buyer.getAccount().getId()));
        assertEquals(PaymentStatus.PENDING, bean(PaymentAttemptRepository.class).findById(payment.getId()).orElseThrow().getStatus());
        assertEquals(0, bean(TopUpRepository.class).count());
        assertEquals(0, bean(BalanceLogRepository.class).count());
    }

    @ParameterizedTest @EnumSource(value = PaymentStatus.class, names = {"CANCELED", "CHARGEBACKED"})
    void terminalUnpaidStatusIsSavedWithoutCreditAndRepeatedRequest(PaymentStatus status) {
        var payment = payment(buyer, "unpaid");
        when(bean(PlategaClient.class).getPayment("unpaid"))
                .thenReturn(new PaymentStatusResponse("unpaid", status, confirmedPayment("unpaid").paymentDetails()));
        PaymentResult expected = status == PaymentStatus.CANCELED ? PaymentResult.CANCELED : PaymentResult.MANUAL_REVIEW;
        assertEquals(expected, bean(PaymentService.class).checkPayment("unpaid", buyer.getAccount().getId()));
        assertEquals(expected, bean(PaymentService.class).checkPayment("unpaid", buyer.getAccount().getId()));
        assertEquals(status, bean(PaymentAttemptRepository.class).findById(payment.getId()).orElseThrow().getStatus());
        assertEquals(0, bean(BalanceLogRepository.class).count());
        verify(bean(PlategaClient.class)).getPayment("unpaid");
    }

    @Test void pollingContinuesAfterProviderFailureAndRetriesUnfinishedPaymentFromDatabase() {
        payment(buyer, "failed-request");
        payment(buyer, "still-pending");
        payment(buyer, "paid-request");
        var client = bean(PlategaClient.class);
        when(client.getPayment("failed-request")).thenThrow(new ResourceAccessException("timeout"))
                .thenReturn(confirmedPayment("failed-request"));
        when(client.getPayment("still-pending")).thenReturn(new PaymentStatusResponse(
                "still-pending", PaymentStatus.PENDING, confirmedPayment("still-pending").paymentDetails()));
        when(client.getPayment("paid-request")).thenReturn(confirmedPayment("paid-request"));
        bean(PaymentPollingService.class).checkPendingPayments();
        assertEquals(1000, balance.balance(buyer.getAccount().getId()));
        new PaymentPollingService(bean(PaymentAttemptRepository.class), bean(PaymentService.class)).checkPendingPayments();
        assertEquals(2000, balance.balance(buyer.getAccount().getId()));
        assertEquals(2, bean(BalanceLogRepository.class).count());
        verify(client, times(2)).getPayment("failed-request");
        verify(client, times(2)).getPayment("still-pending");
        verify(client).getPayment("paid-request");
    }

    @Test void pollingDoesNotSkipPaymentsWhenConfirmedRowsDisappearBetweenPages() {
        jdbc.update("""
                INSERT INTO platega_payments(provider_payment_id, account_id, amount, currency, status, payment_method, created_at)
                SELECT 'paged-' || n, ?, 1000, 'RUB', 'PENDING', 'SBPQR', '2026-01-01T00:00:00Z'
                FROM generate_series(1, 105) n
                """, buyer.getAccount().getId());
        when(bean(PlategaClient.class).getPayment(startsWith("paged-")))
                .thenAnswer(invocation -> confirmedPayment(invocation.getArgument(0)));
        bean(PaymentPollingService.class).checkPendingPayments();
        assertEquals(105000, balance.balance(buyer.getAccount().getId()));
        assertEquals(105, bean(TopUpRepository.class).count());
        assertEquals(105, bean(BalanceLogRepository.class).count());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM platega_payments WHERE status='PENDING'", Integer.class));
        verify(bean(PlategaClient.class), times(105)).getPayment(anyString());
    }

    @Test void failedSettlementDoesNotStopPollingAndIsRetriedOnNextRun() {
        var failed = payment(buyer, "failed-settlement");
        payment(buyer, "successful-settlement");
        var failOnce = new AtomicBoolean(true);
        context.addApplicationListener(event -> {
            if (event instanceof org.springframework.context.PayloadApplicationEvent<?> payload
                    && payload.getPayload() instanceof PaymentConfirmedEvent confirmed
                    && confirmed.paymentId().equals(failed.getId()) && failOnce.getAndSet(false)) {
                throw new IllegalStateException("settlement failure");
            }
        });
        when(bean(PlategaClient.class).getPayment(anyString()))
                .thenAnswer(invocation -> confirmedPayment(invocation.getArgument(0)));
        bean(PaymentPollingService.class).checkPendingPayments();
        assertEquals(1000, balance.balance(buyer.getAccount().getId()));
        assertEquals(PaymentStatus.PENDING, bean(PaymentAttemptRepository.class).findById(failed.getId()).orElseThrow().getStatus());
        assertEquals(1, bean(BalanceLogRepository.class).count());
        bean(PaymentPollingService.class).checkPendingPayments();
        assertEquals(2000, balance.balance(buyer.getAccount().getId()));
        assertEquals(2, bean(TopUpRepository.class).count());
        assertEquals(2, bean(BalanceLogRepository.class).count());
    }

    @ParameterizedTest @ValueSource(strings = {"120", "date", "invalid"})
    void rateLimitPausesBothManualAndBackgroundProviderRequests(String retryAfter) {
        payment(buyer, "rate-limited");
        var headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, retryAfter.equals("date")
                ? ZonedDateTime.now(java.time.ZoneOffset.UTC).plusMinutes(2).format(DateTimeFormatter.RFC_1123_DATE_TIME) : retryAfter);
        when(bean(PlategaClient.class).getPayment("rate-limited")).thenThrow(HttpClientErrorException.create(
                HttpStatus.TOO_MANY_REQUESTS, "rate limited", headers, new byte[0], java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(PaymentResult.PROCESSING, bean(PaymentService.class).checkPayment("rate-limited", buyer.getAccount().getId()));
        bean(PaymentPollingService.class).checkPendingPayments();
        assertEquals(PaymentResult.PROCESSING, bean(PaymentService.class).checkPayment("rate-limited", buyer.getAccount().getId()));
        verify(bean(PlategaClient.class)).getPayment("rate-limited");
        assertEquals(0, bean(BalanceLogRepository.class).count());
    }

    @Test void fractionalPaymentDoesNotTruncateOrPartiallyConfirm() {
        var p = payment(buyer, "fractional"); p.setAmount(new BigDecimal("1000.50"));
        bean(PaymentAttemptRepository.class).saveAndFlush(p);
        when(bean(PlategaClient.class).getPayment("fractional")).thenReturn(new PaymentStatusResponse("fractional", PaymentStatus.CONFIRMED,
                new PaymentStatusResponse.Details(new BigDecimal("1000.50"), "RUB")));
        assertThrows(ArithmeticException.class, () -> bean(PaymentService.class).checkPayment("fractional", accountId(10)));
        assertEquals(PaymentStatus.PENDING, bean(PaymentAttemptRepository.class).findById(p.getId()).orElseThrow().getStatus());
        assertEquals(0, bean(BalanceLogRepository.class).count());
    }
    @Test void promoCodeUseAndBalanceAreCommittedTogetherOnce() {
        bean(PromoCodeRepository.class).saveAndFlush(PromoCode.builder().code("PROMO").amount(100L).maxUses(2).build());
        var promo = bean(PromoCodeService.class);
        promo.activatePromoCode("promo", accountId(10));
        assertThrows(PromoCodeAlreadyUsedException.class, () -> promo.activatePromoCode("PROMO", accountId(10)));
        assertEquals(100, balance.balance(buyer.getAccount().getId()));
        assertEquals(1, bean(PromoCodeUseRepository.class).count());
        assertEquals(1, bean(PromoCodeRepository.class).findByCode("PROMO").orElseThrow().getCurrentUses());
    }

    @Test void adminFindsAccountAndRecordsOneAdjustmentWithPersonalDiscounts() {
        UUID account = accountId(10);
        bean(WebUserRepository.class).saveAndFlush(WebUser.builder().accountId(account)
                .email("buyer@example.com").passwordHash("test").build());
        var admin = bean(AdminAccountService.class);
        assertEquals(account, admin.find("BUYER@example.com").id());
        assertEquals(account, admin.find("10").id());
        assertEquals(account, admin.find(account.toString()).id());
        assertEquals(100, admin.adjustBalance(account, 100, 0).balance());
        assertEquals(60, admin.adjustBalance(account, -40, 100).balance());
        assertThrows(AdminAccountService.BalanceChangedException.class, () -> admin.adjustBalance(account, -40, 100));
        var topUps = bean(TopUpRepository.class).findAll();
        assertEquals(2, topUps.size());
        assertTrue(topUps.stream().allMatch(item -> item.getTopUpSource() == TopUpSource.ADMIN && item.getReason() == null));
        admin.setDiscounts(account, new BigDecimal("15"), new BigDecimal("12.3456"));
        var pricing = bean(AccountRepository.class);
        assertEquals(0, new BigDecimal("0.85").compareTo(pricing.subscriptionPriceRate(account)));
        assertEquals(0, new BigDecimal("0.876544").compareTo(pricing.trafficPackageRate(account)));
    }

    @Test void adminPromosCanBeDisabledAndOnlyNewActivationsExpire() {
        UUID account = accountId(10);
        UUID other = user(20).getAccount().getId();
        var admin = bean(AdminPromoCodeService.class);
        var promos = bean(PromoCodeService.class);
        var regular = admin.create("credit", 25L, null, 2, null);
        assertEquals("CREDIT", regular.code());
        promos.activatePromoCode("credit", account, null);
        assertEquals(account, admin.uses(regular.id(), 0).getContent().getFirst().accountId());
        admin.setEnabled(regular.id(), false);
        assertThrows(PromoCodeEndedException.class, () -> promos.activatePromoCode("credit", other, null));
        assertEquals(25, balance.balance(account));
        assertEquals(0, balance.balance(other));

        var days = admin.create("DAYS07", null, 7, null, Instant.now().plusSeconds(3600));
        var subscriptionId = buyer.getSubscription().getId();
        var first = promos.activatePromoCode(days.code(), account, subscriptionId);
        jdbc.update("update promo_codes set expires_at = now() - interval '1 minute' where id = ?", days.id());
        assertEquals(first, promos.activatePromoCode(days.code(), account, subscriptionId));
        assertThrows(PromoCodeEndedException.class,
                () -> promos.activatePromoCode(days.code(), other, bean(SubscriptionAccessService.class).list(other).getFirst().id()));
        assertEquals(2, admin.list(0).getTotalElements());
    }

    @Test void advertisingPaginationIncludesUnusedCodesAndExcludesOtherTypes() {
        var admin = bean(AdminPromoCodeService.class);
        admin.create("REGULAR", null, 15, null, null);
        bean(ReferralService.class).createReferralCode(accountId(10), "INVITE");
        for (int i = 0; i < 21; i++) admin.createAdvertisingCode("AD_" + i, null);
        var page = admin.advertisingCodes(0);
        assertEquals(21, page.getTotalElements());
        assertEquals(20, page.getNumberOfElements());
        assertEquals(2, page.getTotalPages());
        assertEquals(1, admin.advertisingCodes(1).getNumberOfElements());
    }

    @Test void advertisingAndReferralsShareOneBonusButOnlyReferralsCreateLinks() {
        var admin = bean(AdminPromoCodeService.class);
        var promos = bean(PromoCodeService.class);
        var referrals = bean(ReferralService.class);
        var account = accountId(10);
        var sub = buyer.getSubscription().getId();
        var friend = user(20);
        var friendId = friend.getAccount().getId();
        var friendSub = friend.getSubscription().getId();
        var first = admin.createAdvertisingCode("first", "  Channel  ");
        var second = admin.createAdvertisingCode("second", null);
        var regular = admin.create("CREDIT", 10L, null, null, null);
        referrals.createReferralCode(friendId, "INVITE");
        assertEquals("Channel", first.description());
        assertEquals(1, admin.list(0).getTotalElements());
        assertEquals(List.of(second, first), admin.advertisingCodes(0).getContent());
        assertThrows(PromoCodeNotFoundException.class, () -> admin.setEnabled(first.id(), false));
        assertThrows(PromoCodeNotFoundException.class, () -> admin.setAdvertisingEnabled(regular.id(), false));
        admin.setAdvertisingEnabled(first.id(), false);
        assertThrows(PromoCodeEndedException.class, () -> promos.activateRegistrationPromo("FIRST", account, sub));
        admin.setAdvertisingEnabled(first.id(), true);
        assertThrows(SubscriptionAccessException.class, () -> promos.activatePromoCode("first", account, friendSub));

        var activation = (AccessDays) promos.activatePromoCode(" first ", account, sub);
        assertEquals(15, activation.days());
        assertFalse(activation.referral());
        assertEquals(activation, promos.activateRegistrationPromo("FIRST", account, sub));
        assertTrue(referrals.getReferrerId(account).isEmpty());
        assertEquals(0, bean(ReferralRepository.class).count());
        admin.setAdvertisingEnabled(first.id(), false);
        assertThrows(ReferralPromoCodeAlreadyUsedException.class, () -> promos.activatePromoCode("INVITE", account, sub));
        assertThrows(ReferralPromoCodeAlreadyUsedException.class, () -> promos.activatePromoCode("SECOND", account, sub));
        promos.activatePromoCode("CREDIT", account);
        assertEquals(10, balance.balance(account));

        referrals.createReferralCode(account, "MYCODE");
        promos.activatePromoCode("MYCODE", friendId, friendSub);
        assertEquals(account, referrals.getReferrerId(friendId).orElseThrow());
        assertThrows(ReferralPromoCodeAlreadyUsedException.class, () -> promos.activatePromoCode("SECOND", friendId, friendSub));
        var ads = admin.advertisingCodes(0).getContent();
        assertEquals(0, ads.getFirst().activations());
        assertEquals(1, ads.getLast().activations());
        assertFalse(ads.getLast().enabled());
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void advertisingOnEitherMergedAccountPreventsInheritingAReferrer(boolean keepAd) {
        var admin = bean(AdminPromoCodeService.class);
        UUID keep = accountId(10);
        UUID move = user(20).getAccount().getId();
        UUID parent = user(30).getAccount().getId();
        UUID child = user(40).getAccount().getId();
        link(parent, keepAd ? move : keep);
        link(move, child);
        var ad = admin.createAdvertisingCode("CHANNEL", null);
        jdbc.update("INSERT INTO promo_code_uses(account_id, promo_code_id) VALUES (?, ?)", keepAd ? keep : move, ad.id());
        new TransactionTemplate(bean(PlatformTransactionManager.class))
                .executeWithoutResult(tx -> bean(AccountMergeService.class).merge(keep, move));

        var referrals = bean(ReferralService.class);
        assertTrue(referrals.getReferrerId(keep).isEmpty());
        assertEquals(keep, referrals.getReferrerId(child).orElseThrow());
        assertEquals(1, admin.advertisingCodes(0).getContent().getFirst().activations());
        referrals.createReferralCode(parent, "INVITE");
        assertThrows(ReferralPromoCodeAlreadyUsedException.class, () -> bean(PromoCodeService.class)
                .activatePromoCode("INVITE", keep, buyer.getSubscription().getId()));
    }

    @Test void mergedProfilesCountOncePerAdvertisingCode() {
        var admin = bean(AdminPromoCodeService.class);
        var ad = admin.createAdvertisingCode("CHANNEL", null);
        UUID keep = accountId(10);
        UUID move = user(20).getAccount().getId();
        jdbc.update("INSERT INTO promo_code_uses(account_id, promo_code_id) VALUES (?, ?), (?, ?)", keep, ad.id(), move, ad.id());
        assertEquals(2, admin.advertisingCodes(0).getContent().getFirst().activations());
        new TransactionTemplate(bean(PlatformTransactionManager.class))
                .executeWithoutResult(tx -> bean(AccountMergeService.class).merge(keep, move));
        assertEquals(1, admin.advertisingCodes(0).getContent().getFirst().activations());
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void accessDaysExtendOnlySelectedSubscriptionAndRecoverAfterTimeout(boolean expired) {
        UUID owner = accountId(10);
        jdbc.update("update accounts set subscription_price_rate = 0.75 where id = ?", owner);
        var selected = buyer.getSubscription();
        var other = user(11).getSubscription();
        var panel = bean(RemnawaveClient.class);
        var remoteExpiry = new AtomicReference<>(
                Instant.parse(expired ? "2020-01-01T00:00:00Z" : "2090-01-01T00:00:00Z"));
        var initialExpiry = remoteExpiry.get();
        when(panel.getUser(selected.remnawaveRef())).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return RemnawaveUserResponse.builder().id(10L).expireAt(remoteExpiry.get()).build();
        });
        when(panel.updateSubscription(eq(selected.remnawaveRef()), any(), isNull())).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            remoteExpiry.set(call.getArgument(1));
            throw new ResourceAccessException("timeout after applying");
        });
        jdbc.update("insert into promo_codes(code, access_days, max_uses) values ('FREE11', 11, 1)");

        var promos = bean(PromoCodeService.class);
        var activation = assertInstanceOf(AccessDays.class,
                promos.activatePromoCode(" free11 ", owner, selected.getId()));
        assertEquals(11, activation.days());
        assertEquals(AccessDays.Status.PENDING, activation.status());
        assertEquals(activation, promos.activatePromoCode("FREE11", owner, selected.getId()));
        assertThrows(PromoCodeAlreadyUsedException.class,
                () -> promos.activatePromoCode("FREE11", owner, other.getId()));
        assertTrue(promos.activationStatus(activation.operationId(), UUID.randomUUID()).isEmpty());
        assertTrue(bean(SubscriptionChangeService.class)
                .renewalStatus(activation.operationId(), owner, selected.getId()).isEmpty());
        assertThrows(SubscriptionChangeInProgressException.class, () -> bean(SubscriptionChangeService.class)
                .renewQuoted(UUID.randomUUID(), owner, selected.getId(), 30, 0, 179));
        verifyNoInteractions(panel);

        long bonusSeconds = 11 * 86400L;
        var earliestExpiry = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).plusSeconds(bonusSeconds);
        var worker = bean(SubscriptionChangeWorker.class);
        worker.retryPending();
        var target = remoteExpiry.get();
        if (expired) {
            assertFalse(target.isBefore(earliestExpiry));
            assertFalse(target.isAfter(Instant.now().plusSeconds(bonusSeconds)));
        } else {
            assertEquals(initialExpiry.plusSeconds(bonusSeconds), target);
        }
        assertEquals(AccessDays.Status.PENDING, promos.activationStatus(activation.operationId(), owner).orElseThrow().status());

        jdbc.update("update subscription_changes set next_attempt_at = now() where id = ?", activation.operationId());
        worker.retryPending();
        assertEquals(AccessDays.Status.APPLIED, promos.activationStatus(activation.operationId(), owner).orElseThrow().status());
        verify(panel).updateSubscription(selected.remnawaveRef(), target, null);
        verify(panel, never()).getUser(other.remnawaveRef());
        verify(bean(tg.configshop.quartz.services.SchedulerService.class))
                .rescheduleSubscriptionNotifications(owner, selected.getId(), target);
        assertEquals(0, bean(PurchaseRepository.class).count());
        assertEquals(0, bean(BalanceLogRepository.class).count());
        assertEquals(1, bean(PromoCodeUseRepository.class).count());
        assertEquals(1, bean(PromoCodeRepository.class).findByCode("FREE11").orElseThrow().getCurrentUses());
    }

    @Test void failedDaysActivationDoesNotConsumeUseAndRegistrationRejectsOrdinaryCodes() {
        var other = user(20);
        UUID owner = accountId(10);
        UUID ownSubscription = buyer.getSubscription().getId();
        jdbc.update("insert into promo_codes(code, access_days, max_uses) values ('DAYS', 7, 1), ('SECOND', 3, 1)");
        bean(ReferralService.class).createReferralCode(other.getAccount().getId(), "REFERRAL");
        var promos = bean(PromoCodeService.class);
        assertThrows(PromoSubscriptionRequiredException.class, () -> promos.activatePromoCode("DAYS", owner, null));
        assertThrows(SubscriptionAccessException.class,
                () -> promos.activatePromoCode("DAYS", owner, other.getSubscription().getId()));
        assertThrows(PromoCodeNotFoundException.class, () -> promos.activateRegistrationPromo("DAYS", owner, ownSubscription));
        assertEquals(0, bean(PromoCodeUseRepository.class).count());

        promos.activatePromoCode("DAYS", owner, ownSubscription);
        assertThrows(PromoCodeEndedException.class,
                () -> promos.activatePromoCode("DAYS", other.getAccount().getId(), other.getSubscription().getId()));
        assertThrows(SubscriptionChangeInProgressException.class,
                () -> promos.activatePromoCode("SECOND", owner, ownSubscription));
        assertEquals(1, bean(PromoCodeUseRepository.class).count());
        assertEquals(0, bean(PromoCodeRepository.class).findByCode("SECOND").orElseThrow().getCurrentUses());
    }

    @Test void concurrentLastPromoUseIsGrantedOnce() throws Exception {
        user(20);
        bean(PromoCodeRepository.class).saveAndFlush(PromoCode.builder().code("LAST").amount(100L).maxUses(1).build());
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = new ArrayList<Future<Boolean>>();
            for (long id : new long[]{10,20}) tasks.add(pool.submit(() -> {
                start.await();
                try { bean(PromoCodeService.class).activatePromoCode("LAST", accountId(id)); return true; }
                catch (PromoCodeEndedException e) { return false; }
            }));
            start.countDown();
            assertNotEquals(tasks.get(0).get(15,TimeUnit.SECONDS), tasks.get(1).get(15,TimeUnit.SECONDS));
        }
        assertEquals(1, bean(BalanceLogRepository.class).count());
        assertEquals(1, bean(PromoCodeUseRepository.class).count());
    }
    @Test void withdrawalRefundIsOnceAndLegacyButtonResolvesUuid() {
        var source = user(20);
        balance.credit(TopUp.builder().account(buyer.getAccount()).value(2000L).topUpSource(TopUpSource.REFERRAL).referral(source.getAccount()).build());
        var input = new WithdrawalRequest(WithdrawalType.CARD, 1000, "test");
        var service = bean(WithdrawalService.class);
        var w = service.createWithdrawal(accountId(10), input);
        jdbc.update("insert into migration_id_map(entity,old_id,new_id) values ('withdrawals','123',?)", w.getId());
        assertEquals(w.getId(), service.getWithdrawal("123").getId());
        service.rejectWithdrawal("123");
        assertThrows(IllegalStateException.class, () -> service.rejectWithdrawal(w.getId().toString()));
        assertThrows(IllegalStateException.class, () -> service.approveWithdrawal("123"));
        assertEquals(2000, balance.balance(buyer.getAccount().getId()));
        assertEquals(3, bean(BalanceLogRepository.class).count());
    }
    private void link(UUID parent, UUID child) {
        jdbc.update("INSERT INTO referrals(referrer_id, referral_id) VALUES (?, ?)", parent, child);
    }

    @Test void historyAndReferralProjectionUseNewSchemaWithoutPanelCalls() {
        var referrer = user(20);
        link(accountId(20), accountId(10));
        credit(buyer, 100);
        balance.purchase(purchase(buyer, 30));
        credit(referrer, 500);
        var operations = bean(OperationsService.class);
        var page = operations.getOperations(accountId(10), 0, 1);
        assertEquals(2, page.getTotalElements());
        assertEquals(2, page.getTotalPages());
        var purchase = page.getContent().getFirst();
        assertEquals(PurchaseType.DEVICE, purchase.getPurchaseType());
        assertEquals(-30L, purchase.getAmount());
        assertNotNull(purchase.getDate());
        assertEquals(jdbc.queryForObject("select id from balance_log where type = 'DEVICE_PURCHASE'", UUID.class),
                purchase.getId());
        var deposit = operations.getOperations(accountId(10), 1, 1).getContent().getFirst();
        assertEquals(100L, deposit.getAmount());
        assertTrue(operations.getOperations(accountId(10), 2, 1).isEmpty());
        assertEquals(1, bean(ReferralService.class).getOverview(accountId(20)).levels().getFirst().count());
        verifyNoInteractions(bean(PlategaClient.class));
    }

    @ParameterizedTest @ValueSource(ints = {0, 1, 2})
    void referralMenuWorksOnVirtualThreadWithoutCallerTransaction(int codeCount) throws Exception {
        for (int i = 0; i < codeCount; i++) {
            bean(PromoCodeRepository.class).saveAndFlush(PromoCode.builder().code("REF_TEST_" + i)
                    .accessDays(15).type(PromoCodeType.REFERRAL).referrer(buyer.getAccount()).build());
        }
        var callback = new ReferralCallback(bean(ReferralService.class), new TelegramUserService(bean(BotUserRepository.class), balance, bean(SubscriptionAccessService.class)));
        ReflectionTestUtils.setField(callback, "botUsername", "test_bot");
        var message = mock(Message.class);
        when(message.getChatId()).thenReturn(10L);
        when(message.getMessageId()).thenReturn(1);
        var query = new CallbackQuery();
        query.setFrom(new User(10L, "Test", false));
        query.setMessage(message);
        query.setData(CallbackName.REFERRAL.getCallbackName());
        var telegram = mock(TelegramClient.class);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            executor.submit(() -> {
                assertTrue(Thread.currentThread().isVirtual());
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                callback.processCallback(query, telegram);
            }).get(15, TimeUnit.SECONDS);
        }
        var edit = ArgumentCaptor.forClass(EditMessageText.class);
        verify(telegram).execute(edit.capture());
        assertEquals("10", edit.getValue().getChatId());
        assertFalse(edit.getValue().getText().contains("https://t.me/test_bot?start=10"));
        for (int i = 0; i < codeCount; i++) {
            assertTrue(edit.getValue().getText().contains("https://t.me/test_bot?start=REF_TEST_" + i));
        }
        verifyNoInteractions(bean(PlategaClient.class));
    }

    @Test void referralCodesCanBeCreatedWithoutCallerTransaction() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        var referrals = bean(ReferralService.class);
        referrals.createReferralCode(accountId(10));
        referrals.createReferralCode(accountId(10));
        referrals.createReferralCode(accountId(10), "custom_ref");
        var codes = referrals.getOverview(accountId(10)).codes();
        assertEquals(2, codes.size());
        assertTrue(codes.stream().anyMatch(c -> c.code().equals("CUSTOM_REF") && c.activations() == 0));
        assertEquals(2, bean(PromoCodeRepository.class).count());
        assertEquals(buyer.getAccount().getId(), bean(PromoCodeRepository.class)
                .findByCode("CUSTOM_REF").orElseThrow().getReferrer().getId());
    }


    @Test void accountWithoutChannelCanReadBalanceHistoryAndEmptySubscriptions() {
        UUID id = bean(AccountService.class).createAccount();
        assertEquals(0, bean(AccountService.class).getAccount(id).balance());
        assertTrue(bean(SubscriptionAccessService.class).list(id).isEmpty());
        balance.adjustAsAdmin(id, 150);
        assertEquals(150, bean(AccountService.class).getAccount(id).balance());
        assertEquals(1, bean(OperationsService.class).getOperations(id, 0, 20).getTotalElements());
        assertTrue(bean(BotUserRepository.class).findFirstByAccount_IdOrderByTelegramIdAsc(id).isEmpty());
        assertEquals(0, context.getBeanNamesForType(TelegramClient.class).length);
        verifyNoInteractions(bean(tg.configshop.external_api.remnawave.RemnawaveClient.class));
    }

    @Test void accountOnlyPaymentRewardsMixedChainAndProjectionDoesNotDuplicateProfiles() {
        var accounts = bean(AccountService.class);
        UUID payer = accounts.createAccount(), first = accounts.createAccount(), third = accounts.createAccount();
        UUID second = buyer.getAccount().getId();
        var referrals = bean(ReferralService.class);
        link(first, payer); link(second, first); link(third, second);
        var payment = bean(PaymentAttemptRepository.class).saveAndFlush(PaymentAttempt.builder()
                .account(accounts.requireAccount(payer)).transactionId("web-payment").amount(new BigDecimal("1000"))
                .currency("RUB").paymentMethod(PaymentMethod.SBP).status(PaymentStatus.PENDING).build());
        when(bean(PlategaClient.class).getPayment("web-payment")).thenReturn(confirmedPayment("web-payment"));
        bean(PaymentPollingService.class).checkPendingPayments();
        assertEquals(PaymentResult.CONFIRMED, bean(PaymentService.class).checkPayment("web-payment", payer));
        context.publishEvent(new PaymentConfirmedEvent(payer, 1000, payment.getId()));
        assertEquals(1000, balance.balance(payer)); assertEquals(350, balance.balance(first));
        assertEquals(200, balance.balance(second)); assertEquals(100, balance.balance(third));
        for (long id : new long[]{101,102}) bean(BotUserRepository.class).saveAndFlush(BotUser.builder()
                .telegramId(id).name("Profile").account(accounts.requireAccount(payer)).build());
        var level = referrals.getOverview(first).levels().getFirst();
        assertEquals(1, level.count());
        assertEquals(350, level.earned());
        assertEquals(200, referrals.getOverview(second).levels().get(1).earned());
        assertEquals(100, referrals.getOverview(third).levels().get(2).earned());
    }

    @Test void lateReferralActivationIncludesExistingBranchAndKeepsHistoricalIncomeSeparate() {
        var owner = user(20).getAccount();
        var child = user(30).getAccount();
        var grandchild = user(40).getAccount();
        var fourth = user(50).getAccount();
        var legacy = user(60).getAccount();
        var service = bean(ReferralService.class);
        var promos = bean(PromoCodeService.class);
        var member = buyer.getAccount();
        link(member.getId(), child.getId());
        link(child.getId(), grandchild.getId());
        link(grandchild.getId(), fourth.getId());
        link(owner.getId(), legacy.getId());
        service.createReferralCode(owner.getId(), "FRIENDS");
        service.createReferralCode(owner.getId(), "CHANNEL");
        service.createReferralCode(fourth.getId(), "CYCLE");
        service.createReferralCode(member.getId(), "MYSELF");
        UUID sub = buyer.getSubscription().getId();
        assertThrows(SelfReferralException.class, () -> promos.activatePromoCode("MYSELF", member.getId(), sub));
        assertThrows(CyclicReferralException.class, () -> promos.activatePromoCode("CYCLE", member.getId(), sub));
        assertThrows(ReferralPromoCodeAlreadyUsedException.class,
                () -> promos.activatePromoCode("CHANNEL", legacy.getId(), sub));
        assertThrows(SubscriptionAccessException.class,
                () -> promos.activatePromoCode("CHANNEL", member.getId(), UUID.randomUUID()));
        assertEquals(0, bean(PromoCodeUseRepository.class).count());

        var activation = (AccessDays) promos.activatePromoCode(" friends ", member.getId(), sub);
        assertEquals(activation, promos.activatePromoCode("FRIENDS", member.getId(), sub));
        assertEquals(activation, promos.activationStatus(activation.operationId(), member.getId()).orElseThrow());
        assertThrows(ReferralPromoCodeAlreadyUsedException.class,
                () -> promos.activatePromoCode("CHANNEL", member.getId(), sub));
        for (long amount : List.of(20L, 30L)) {
            balance.credit(TopUp.builder().account(owner).value(amount)
                    .topUpSource(TopUpSource.REFERRAL).referral(child).build());
        }
        var summary = service.getOverview(owner.getId());
        assertEquals(List.of(2L, 1L, 1L), summary.levels().stream().map(l -> l.count()).toList());
        assertEquals(List.of(0L, 50L, 0L), summary.levels().stream().map(l -> l.earned()).toList());
        assertEquals(2, summary.codes().size());
        for (var code : summary.codes()) assertEquals(code.code().equals("FRIENDS") ? 1 : 0, code.activations());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM subscription_changes", Integer.class));
    }

    @ParameterizedTest @CsvSource({"true,false", "false,false", "false,true"})
    void concurrentCodesCannotCreateCyclesOrGrantTwoBonuses(boolean reciprocal, boolean advertising) throws Exception {
        var other = user(20);
        var service = bean(ReferralService.class);
        service.createReferralCode(other.getAccount().getId(), "OTHER");
        if (advertising) bean(AdminPromoCodeService.class).createAdvertisingCode("SECOND", null);
        else service.createReferralCode(reciprocal ? accountId(10) : user(30).getAccount().getId(), "SECOND");
        var promos = bean(PromoCodeService.class);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var tasks = new ArrayList<Future<Boolean>>();
            for (String code : List.of("OTHER", "SECOND")) {
                var target = reciprocal && code.equals("SECOND") ? other : buyer;
                tasks.add(pool.submit(() -> {
                    start.await();
                    try {
                        promos.activatePromoCode(code, target.getAccount().getId(), target.getSubscription().getId());
                        return true;
                    } catch (CyclicReferralException | ReferralPromoCodeAlreadyUsedException expected) {
                        return false;
                    }
                }));
            }
            start.countDown();
            boolean secondWon = tasks.getLast().get(15, TimeUnit.SECONDS);
            assertNotEquals(tasks.getFirst().get(15, TimeUnit.SECONDS), secondWon);
            assertEquals(advertising && secondWon ? 0 : 1, bean(ReferralRepository.class).count());
        }
        assertEquals(1, bean(PromoCodeUseRepository.class).count());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM subscription_changes", Integer.class));
    }

    @Test void accountOnlyReferralPromoAndWithdrawalNeedNoProfile() {
        UUID owner = bean(AccountService.class).createAccount(), member = bean(AccountService.class).createAccount();
        var referrals = bean(ReferralService.class);
        referrals.createReferralCode(owner, "WEB_REF");
        var sub = bean(RemnawaveSubscriptionRepository.class).saveAndFlush(RemnawaveSubscription.builder()
                .account(bean(AccountService.class).requireAccount(member)).remnawaveId(234L).build());
        var result = (AccessDays) bean(PromoCodeService.class).activatePromoCode("WEB_REF", member, sub.getId());
        assertTrue(result.referral());
        assertEquals(15, result.days());
        assertEquals(owner, referrals.getReferrerId(member).orElseThrow());
        assertEquals(0, balance.balance(member));
        balance.credit(TopUp.builder().account(bean(AccountService.class).requireAccount(owner)).value(2000L)
                .topUpSource(TopUpSource.REFERRAL).referral(bean(AccountService.class).requireAccount(member)).build());
        var withdrawal = bean(WithdrawalService.class);
        assertThrows(IllegalStateException.class, () -> withdrawal.createWithdrawal(owner,new WithdrawalRequest(WithdrawalType.CARD,999,"test")));
        var created=withdrawal.createWithdrawal(owner,new WithdrawalRequest(WithdrawalType.CARD,1000,"test"));
        assertEquals(owner,created.accountId()); assertEquals(1000,balance.balance(owner));
        withdrawal.rejectWithdrawal(created.id().toString());
        assertEquals(2000,balance.balance(owner));
    }

    @Test void paymentConstraintsAreEnforcedBeforeProviderCall() {
        UUID id=bean(AccountService.class).createAccount(); var payments=bean(PaymentService.class);
        for(long amount:new long[]{0,99,10001}) assertThrows(IllegalArgumentException.class,
                () -> payments.createTopUp(UUID.randomUUID(), amount,2,id,"buyer@example.com","https://example.invalid/ok","https://example.invalid/fail"));
        assertThrows(IllegalArgumentException.class, () -> payments.createTopUp(UUID.randomUUID(), 100L,999,id,"buyer@example.com","https://example.invalid/ok","https://example.invalid/fail"));
        assertThrows(IllegalArgumentException.class, () -> payments.createTopUp(UUID.randomUUID(), 100L,2,UUID.randomUUID(),"buyer@example.com","https://example.invalid/ok","https://example.invalid/fail"));
        verifyNoInteractions(bean(PlategaClient.class));
        assertEquals(0,bean(PaymentAttemptRepository.class).count());
    }

    @Test void purchaseChangesOnlySelectedSubscriptionWithoutChannel() {
        UUID id=bean(AccountService.class).createAccount(); var account=bean(AccountService.class).requireAccount(id);
        var first = buyer.getSubscription();
        var second=bean(RemnawaveSubscriptionRepository.class).saveAndFlush(RemnawaveSubscription.builder().account(account).remnawaveId(502L).build());
        balance.adjustAsAdmin(id,1000);
        var client=bean(tg.configshop.external_api.remnawave.RemnawaveClient.class);
        var expiry=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).plusSeconds(86400);
        when(client.getUser(second.remnawaveRef())).thenReturn(RemnawaveUserResponse.builder()
                .id(502L).expireAt(expiry).hwidDeviceLimit(1).build());
        when(client.updateSubscription(second.remnawaveRef(), expiry.plusSeconds(30L * 86400), 0))
                .thenReturn(RemnawaveUserResponse.builder().id(502L).expireAt(expiry.plusSeconds(30L * 86400))
                        .hwidDeviceLimit(0).build());
        assertEquals(SubscriptionChangeStatus.COMPLETED, bean(SubscriptionService.class)
                .renewSubscription(UUID.randomUUID(), id, second.getId(), 30, 0, 179).status());
        assertEquals(821,balance.balance(id));
        var purchase=bean(PurchaseRepository.class).findAll().getFirst();
        assertEquals(second.getId(),purchase.getRemnawaveSubscription().getId());
        verify(client).updateSubscription(second.remnawaveRef(),expiry.plusSeconds(30L*86400),0);
        verify(client,never()).getUser(first.remnawaveRef());
        assertEquals(1,bean(SubscriptionAccessService.class).list(id).size());
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void renewalRecoversAfterTimeoutWithoutChargingOrExtendingTwice(boolean appliedBeforeTimeout) {
        var operation = UUID.randomUUID();
        var owner = accountId(10);
        var subscription = buyer.getSubscription();
        credit(buyer, 400);
        var panel = bean(RemnawaveClient.class);
        var expiry = Instant.parse("2090-01-01T12:00:00Z");
        var target = expiry.plusSeconds(30 * 86400L);
        var remotelyApplied = new AtomicBoolean();
        when(panel.getUser(subscription.remnawaveRef())).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return RemnawaveUserResponse.builder().id(10L)
                    .expireAt(remotelyApplied.get() ? target : expiry)
                    .hwidDeviceLimit(remotelyApplied.get() ? 0 : null).build();
        });
        when(panel.updateSubscription(subscription.remnawaveRef(), target, 0)).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            remotelyApplied.set(appliedBeforeTimeout);
            throw new ResourceAccessException("timeout");
        }).thenAnswer(invocation -> {
            remotelyApplied.set(true);
            return RemnawaveUserResponse.builder().id(10L).expireAt(target).hwidDeviceLimit(0).build();
        });

        var subscriptions = bean(SubscriptionService.class);
        assertEquals(SubscriptionChangeStatus.APPLYING,
                subscriptions.renewSubscription(operation, owner, subscription.getId(), 30, 0, 179).status());
        assertEquals(SubscriptionChangeStatus.APPLYING,
                subscriptions.renewSubscription(operation, owner, subscription.getId(), 30, 0, 179).status());
        assertThrows(tg.configshop.exceptions.subscription.SubscriptionChangeInProgressException.class,
                () -> subscriptions.renewSubscription(UUID.randomUUID(), owner, subscription.getId(), 30, 0, 179));
        assertEquals(221, balance.balance(owner));
        assertEquals(1, bean(PurchaseRepository.class).count());

        assertThrows(SubscriptionChangeInProgressException.class, () -> moveAccount(owner));
        UUID currentOwner = owner;
        jdbc.update("update subscription_changes set next_attempt_at = now() where id = ?", operation);
        var restartedService = new SubscriptionChangeService(bean(PlatformTransactionManager.class),
                bean(SubscriptionChangeRepository.class), bean(SubscriptionAccessService.class),
                bean(RemnawaveSubscriptionRepository.class), bean(RegistrationService.class),
                bean(AccountRepository.class), balance, bean(SubscriptionPricing.class), panel,
                bean(tg.configshop.external_api.remnawave.config.RemnawaveApiVersion.class),
                bean(tg.configshop.quartz.services.SchedulerService.class));
        new SubscriptionChangeWorker(bean(SubscriptionChangeRepository.class), restartedService).retryPending();
        assertEquals(SubscriptionChangeStatus.COMPLETED,
                subscriptions.renewSubscription(operation, currentOwner, subscription.getId(), 30, 0, 179).status());
        assertThrows(IllegalArgumentException.class,
                () -> subscriptions.renewSubscription(operation, currentOwner, subscription.getId(), 30, 0, 180));
        assertEquals(221, balance.balance(currentOwner));
        assertEquals(1, bean(PurchaseRepository.class).count());
        assertTrue(remotelyApplied.get());
        verify(panel, times(appliedBeforeTimeout ? 1 : 2)).updateSubscription(subscription.remnawaveRef(), target, 0);
        verify(bean(tg.configshop.quartz.services.SchedulerService.class))
                .rescheduleSubscriptionNotifications(currentOwner, subscription.getId(), target);
    }

    @Test void previouslyChargedRenewalStillUsesItsRecordedRemnawaveTargets() {
        var owner = accountId(10);
        var subscription = buyer.getSubscription();
        var operation = UUID.randomUUID();
        var expiry = Instant.parse("2090-01-01T12:00:00Z");
        var target = expiry.plusSeconds(30 * 86400L);
        credit(buyer, 400);
        var oldPurchase = Purchase.builder().account(buyer.getAccount()).remnawaveSubscription(subscription)
                .paidAmount(110L).subDevices(2).subDays(30).build();
        balance.purchase(oldPurchase);
        jdbc.update("""
                INSERT INTO subscription_changes(id, subscription_id, days, devices, price, status,
                    purchase_id, previous_expiry, previous_devices, target_expiry, target_devices)
                VALUES (?, ?, 30, 2, 110, 'APPLYING', ?, ?, 1, ?, 2)
                """, operation, subscription.getId(), oldPurchase.getId(), java.sql.Timestamp.from(expiry),
                java.sql.Timestamp.from(target));
        var panel = bean(RemnawaveClient.class);
        when(panel.getUser(subscription.remnawaveRef())).thenReturn(
                RemnawaveUserResponse.builder().id(10L).expireAt(expiry).hwidDeviceLimit(1).build());
        when(panel.updateSubscription(subscription.remnawaveRef(), target, 2)).thenReturn(
                RemnawaveUserResponse.builder().id(10L).expireAt(target).hwidDeviceLimit(2).build());

        var completed = bean(SubscriptionService.class)
                .resumeLegacyRenewal(operation, owner, subscription.getId(), 30, 2).orElseThrow();

        assertEquals(SubscriptionChangeStatus.COMPLETED, completed.status());
        assertEquals(290, balance.balance(owner));
        assertEquals(1, bean(PurchaseRepository.class).count());
        verify(panel).updateSubscription(subscription.remnawaveRef(), target, 2);
    }

    @Test void migrationLetsPreviouslyReservedChangesFinishBeforeReadingSource() {
        var source = buyer.getSubscription();
        var owner = accountId(10);
        var panel = bean(RemnawaveClient.class);
        var start = Instant.parse("2090-01-01T00:00:00Z");
        jdbc.update("INSERT INTO promo_codes(code, access_days) VALUES ('DAYS1', 1)");
        bean(PromoCodeService.class).activatePromoCode("DAYS1", owner, source.getId());
        jdbc.update("UPDATE remnawave_subscriptions SET archived=true WHERE id=?", source.getId());
        var target = jdbc.queryForObject("""
                INSERT INTO remnawave_subscriptions(account_id, remnawave_id) VALUES (?, 55) RETURNING id
                """, UUID.class, owner);
        jdbc.update("INSERT INTO subscription_merges(source_id, target_id, combine) VALUES (?, ?, true)",
                source.getId(), target);
        var merges = bean(SubscriptionMergeRepository.class);
        assertTrue(merges.claim().isEmpty());
        when(panel.getUser(source.remnawaveRef())).thenReturn(
                RemnawaveUserResponse.builder().id(10L).expireAt(start).build());
        when(panel.updateSubscription(source.remnawaveRef(), start.plusSeconds(86400), null)).thenReturn(
                RemnawaveUserResponse.builder().id(10L).expireAt(start.plusSeconds(86400)).build());
        bean(SubscriptionChangeWorker.class).retryPending();
        assertEquals("COMPLETED", jdbc.queryForObject("SELECT status FROM subscription_changes", String.class));
        assertEquals(source.getId(), merges.claim().orElseThrow().sourceId());
        verifyNoInteractions(bean(tg.configshop.quartz.services.SchedulerService.class));
    }

    @Test void onlyUnpaidSubscriptionCannotBeTransferredToAnEmptyPayingAccount() {
        var retained = bean(AccountService.class).createAccount();
        externalTopUp(retained);
        var result = new TransactionTemplate(bean(PlatformTransactionManager.class))
                .execute(tx -> bean(AccountMergeService.class).merge(accountId(10), retained));
        assertEquals(retained, result);
        assertTrue(bean(SubscriptionAccessService.class).list(result).isEmpty());
        var job = bean(SubscriptionMergeRepository.class).claim().orElseThrow();
        assertNull(job.targetId());
        assertFalse(job.combine());
        assertEquals(buyer.getSubscription().getId(), job.sourceId());
    }

    private void externalTopUp(UUID account) {
        jdbc.update("""
                WITH payment AS (
                    INSERT INTO platega_payments(provider_payment_id, account_id, amount, currency, status, payment_method)
                    VALUES (?, ?, 100, 'RUB', 'CONFIRMED', 'SBPQR') RETURNING id, account_id
                )
                INSERT INTO top_ups(account_id, value, top_up_source, platega_id)
                SELECT account_id, 100, 'EXTERNAL', id FROM payment
                """, UUID.randomUUID().toString(), account);
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void mergeDiscardsNewerTrialWithoutChangingMainSubscription(boolean olderPaid) {
        var retained = accountId(10);
        var trial = user(20);
        if (olderPaid) externalTopUp(retained);
        credit(trial, 150);
        var source = trial.getSubscription();
        var panel = bean(RemnawaveClient.class);
        when(panel.getUser(source.remnawaveRef())).thenReturn(
                RemnawaveUserResponse.builder().id(20L).status("ACTIVE").build(),
                RemnawaveUserResponse.builder().id(20L).status("DISABLED").build());
        var result = new TransactionTemplate(bean(PlatformTransactionManager.class))
                .execute(tx -> bean(AccountMergeService.class).merge(trial.getAccount().getId(), retained));
        assertEquals(retained, result);
        assertEquals(150L, balance.balance(result));
        assertEquals(buyer.getSubscription().getId(), bean(SubscriptionAccessService.class).list(result).getFirst().id());
        verifyNoInteractions(panel);
        bean(SubscriptionMergeService.class).processPending();
        verify(panel).disableUser(source.remnawaveRef());
        verify(panel, never()).getUser(buyer.remnawaveRef());
        verify(panel, never()).updateMergedSubscription(any(), any(), anyLong(), any());
        assertEquals("COMPLETED", jdbc.queryForObject("select status from subscription_merges", String.class));
    }

    @Test void paidMergeRecoversLostResponseAndDoesNotRepeatCreditOrDisable() {
        var owner = accountId(10);
        var other = user(20);
        externalTopUp(owner);
        externalTopUp(other.getAccount().getId());
        var kept = buyer.getSubscription();
        var source = other.getSubscription();
        var panel = bean(RemnawaveClient.class);
        var secondaryExpiry = Instant.parse("2090-02-01T00:00:00.123Z");
        var before = RemnawaveUserResponse.builder().id(10L).expireAt(Instant.EPOCH).trafficLimitBytes(500L)
                .activeInternalSquads(List.of(new tg.configshop.external_api.remnawave.dto.squads.InternalSquad("limited", "limit")))
                .build();
        var after = RemnawaveUserResponse.builder().id(10L).expireAt(secondaryExpiry).trafficLimitBytes(800L).build();
        var secondary = RemnawaveUserResponse.builder().id(20L).status("ACTIVE").expireAt(secondaryExpiry)
                .trafficLimitBytes(400L).userTraffic(new tg.configshop.external_api.remnawave.dto.user.UserTraffic(100L, 100L)).build();
        when(panel.getUser(kept.remnawaveRef())).thenReturn(before, after);
        when(panel.getUser(source.remnawaveRef())).thenReturn(secondary, secondary,
                RemnawaveUserResponse.builder().id(20L).status("DISABLED").build());
        when(panel.updateMergedSubscription(kept.remnawaveRef(), secondaryExpiry, 800L, List.of("whitelist")))
                .thenAnswer(call -> {
                    assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                    assertEquals(800L, jdbc.queryForObject("select target_limit from subscription_merges", Long.class));
                    throw new ResourceAccessException("timeout after applying");
                });
        assertEquals(owner, new TransactionTemplate(bean(PlatformTransactionManager.class))
                .execute(tx -> bean(AccountMergeService.class).merge(owner, other.getAccount().getId())));
        assertThrows(SubscriptionChangeInProgressException.class, () -> bean(TrafficPackageService.class)
                .buyTraffic(owner, kept.getId(), UUID.randomUUID(), 10, 10));
        assertThrows(SubscriptionChangeInProgressException.class, () -> bean(SubscriptionChangeService.class)
                .renewQuoted(UUID.randomUUID(), owner, kept.getId(), 30, 0, 179));
        var worker = bean(SubscriptionMergeService.class);
        worker.processPending();
        assertEquals("PREPARED", jdbc.queryForObject("select status from subscription_merges", String.class));
        var scheduler = bean(tg.configshop.quartz.services.SchedulerService.class);
        doThrow(new IllegalStateException("scheduler unavailable")).doNothing()
                .when(scheduler).rescheduleSubscriptionNotifications(owner, kept.getId(), secondaryExpiry);
        jdbc.update("update subscription_merges set next_attempt_at=now()");
        worker.processPending();
        assertEquals("APPLIED", jdbc.queryForObject("select status from subscription_merges", String.class));
        jdbc.update("update subscription_merges set next_attempt_at=now()");
        worker.processPending();
        worker.processPending();
        assertEquals("COMPLETED", jdbc.queryForObject("select status from subscription_merges", String.class));
        verify(panel).updateMergedSubscription(kept.remnawaveRef(), secondaryExpiry, 800L, List.of("whitelist"));
        verify(panel).disableUser(source.remnawaveRef());
        verify(panel, never()).resetUserTraffic(any());
        verify(scheduler, times(2)).rescheduleSubscriptionNotifications(owner, kept.getId(), secondaryExpiry);
    }

    private UUID moveAccount(UUID currentOwner) {
        UUID retained = user(20).getAccount().getId();
        jdbc.update("update accounts set created_at = now() - interval '1 day' where id = ?", retained);
        return new TransactionTemplate(bean(PlatformTransactionManager.class))
                .execute(tx -> bean(AccountMergeService.class).merge(retained, currentOwner));
    }

    @Test void unsuccessfulRenewalDoesNotDebitOrCallPanelUpdate() {
        var owner = accountId(10);
        var subscription = buyer.getSubscription();
        var panel = bean(RemnawaveClient.class);
        when(panel.getUser(subscription.remnawaveRef())).thenReturn(RemnawaveUserResponse.builder().id(10L)
                .expireAt(Instant.now().plusSeconds(86400)).hwidDeviceLimit(1).build());
        var operation = UUID.randomUUID();
        var service = bean(SubscriptionService.class);
        assertEquals(SubscriptionChangeStatus.INSUFFICIENT_BALANCE,
                service.renewSubscription(operation, owner, subscription.getId(), 30, 0, 179).status());
        assertEquals(SubscriptionChangeStatus.INSUFFICIENT_BALANCE,
                service.renewSubscription(operation, owner, subscription.getId(), 30, 0, 179).status());
        assertEquals(0, bean(PurchaseRepository.class).count());
        assertEquals(0, bean(BalanceLogRepository.class).count());
        verify(panel, never()).updateSubscription(any(), any(), anyInt());
    }

    @ParameterizedTest @ValueSource(strings = {"expiry", "rate"})
    void webRenewalRejectsChangedTermsDuringBackgroundPreparation(String changedTerm) {
        var owner = accountId(10);
        var subscription = buyer.getSubscription();
        credit(buyer, 400);
        var renewal = bean(SubscriptionChangeService.class);
        var panel = bean(RemnawaveClient.class);
        var expiry = Instant.parse("2090-01-01T00:00:00Z");
        var initial = RemnawaveUserResponse.builder().id(10L).expireAt(expiry).hwidDeviceLimit(2).build();
        var updated = RemnawaveUserResponse.builder().id(10L)
                .expireAt(changedTerm.equals("expiry") ? expiry.plusSeconds(86400) : expiry)
                .hwidDeviceLimit(3).build();
        when(panel.getUser(subscription.remnawaveRef())).thenReturn(initial)
                .thenThrow(new ResourceAccessException("timeout")).thenReturn(updated);

        var quote = renewal.renewalOptions(owner, subscription.getId());
        var option = quote.options().getFirst();
        assertEquals(List.of(30, 90, 180, 360), quote.options().stream().map(item -> item.days()).toList());
        assertEquals(179, option.price());
        assertEquals(expiry.plusSeconds(30L * 86400), option.expiresAt());
        var terms = new RenewalTerms(option.days(), option.price(), quote.currentExpiresAt());
        var operation = UUID.randomUUID();
        assertEquals(SubscriptionChangeStatus.PREPARING, renewal.confirmRenewal(operation, owner, subscription.getId(), terms).status());

        if (changedTerm.equals("rate")) {
            jdbc.update("update accounts set subscription_price_rate = 0.75 where id = ?", owner);
        }
        jdbc.update("update subscription_changes set next_attempt_at = now() where id = ?", operation);
        bean(SubscriptionChangeWorker.class).retryPending();

        var result = renewal.renewalStatus(operation, owner, subscription.getId()).orElseThrow();
        assertEquals(SubscriptionChangeStatus.TERMS_CHANGED, result.status());
        assertFalse(result.charged());
        assertFalse(bean(SubscriptionChangeRepository.class)
                .existsBySubscriptionIdAndStatusIn(subscription.getId(), SubscriptionChangeStatus.ACTIVE));
        assertEquals(400, balance.balance(owner));
        assertEquals(0, bean(PurchaseRepository.class).count());
        verify(panel, never()).updateSubscription(any(), any(), anyInt());
    }

    @Test void webRenewalIsChargedOnceAndArchivedStatusIsHiddenAfterMerge() {
        var owner = accountId(10);
        var first = user(11).getSubscription();
        var second = buyer.getSubscription();
        jdbc.update("update accounts set subscription_price_rate = 0.75 where id = ?", owner);
        credit(buyer, 400);
        var panel = bean(RemnawaveClient.class);
        var expiry = Instant.parse("2020-01-01T00:00:00Z");
        when(panel.getUser(second.remnawaveRef())).thenReturn(
                RemnawaveUserResponse.builder().id(10L).expireAt(expiry).hwidDeviceLimit(2).build());
        when(panel.updateSubscription(eq(second.remnawaveRef()), any(), eq(0))).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return RemnawaveUserResponse.builder().id(10L).expireAt(call.getArgument(1)).hwidDeviceLimit(0).build();
        });

        var renewal = bean(SubscriptionChangeService.class);
        var quote = renewal.renewalOptions(owner, second.getId());
        assertTrue(quote.estimated());
        assertEquals(134, quote.options().getFirst().price());
        assertEquals(134, bean(SubscriptionService.class).getBaseSubscriptionPrices(owner).get(30));
        var operation = UUID.randomUUID();
        var terms = new RenewalTerms(30, 134, expiry);
        var earliest = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).plusSeconds(30L * 86400);
        var confirmed = renewal.confirmRenewal(operation, owner, second.getId(), terms);
        assertEquals(SubscriptionChangeStatus.COMPLETED, confirmed.status());
        assertTrue(confirmed.charged());
        assertFalse(confirmed.expiresAt().isBefore(earliest));
        assertFalse(confirmed.expiresAt().isAfter(Instant.now().plusSeconds(30L * 86400)));
        assertEquals(confirmed, renewal.confirmRenewal(operation, owner, second.getId(), terms));
        assertThrows(IllegalArgumentException.class, () -> renewal.confirmRenewal(operation, owner, second.getId(),
                new RenewalTerms(30, 179, expiry)));
        assertTrue(renewal.renewalStatus(operation, owner, first.getId()).isEmpty());
        assertTrue(renewal.renewalStatus(operation, UUID.randomUUID(), second.getId()).isEmpty());
        var currentOwner = moveAccount(owner);
        assertTrue(renewal.renewalStatus(operation, owner, second.getId()).isEmpty());
        assertTrue(renewal.renewalStatus(operation, currentOwner, second.getId()).isEmpty());
        assertThrows(SubscriptionAccessException.class, () -> bean(SubscriptionAccessService.class)
                .requireOwned(currentOwner, second.getId()));
        assertEquals(266, balance.balance(currentOwner));
        assertEquals(1, bean(PurchaseRepository.class).count());
        var purchase = bean(PurchaseRepository.class).findAll().getFirst();
        assertEquals(134, purchase.getPaidAmount());
        assertNull(purchase.getSubDevices());
        assertEquals(0, new BigDecimal("0.75").compareTo(purchase.getAccountPriceRate()));
        verify(panel).updateSubscription(second.remnawaveRef(), confirmed.expiresAt(), 0);
        verify(panel, never()).getUser(first.remnawaveRef());
    }

    @Test void initialPurchaseRecoversLostProvisioningResponseAndAppliesOnlyOnce() {
        var owner = bean(AccountService.class).createAccount();
        var key = "a_" + owner.toString().replace("-", "");
        var ref = new tg.configshop.external_api.remnawave.RemnawaveUserRef(null, 601L);
        var operation = UUID.randomUUID();
        balance.adjustAsAdmin(owner, 500);
        var panel = bean(RemnawaveClient.class);
        var dormant = RemnawaveUserResponse.builder().id(601L).shortUuid("new-link")
                .expireAt(Instant.EPOCH).hwidDeviceLimit(0).build();
        when(panel.createExpiredUser(key)).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            throw new ResourceAccessException("created remotely, response lost");
        }).thenThrow(new HttpClientErrorException(HttpStatus.CONFLICT, "duplicate",
                "{\"errorCode\":\"A019\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                java.nio.charset.StandardCharsets.UTF_8));
        when(panel.getUserByUsername(key)).thenReturn(dormant);
        when(panel.getUser(ref)).thenReturn(dormant);
        when(panel.updateSubscription(eq(ref), any(), eq(0))).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return RemnawaveUserResponse.builder().id(601L).expireAt(call.getArgument(1)).hwidDeviceLimit(0).build();
        });

        var service = bean(SubscriptionChangeService.class);
        var quote = service.initialOptions(owner);
        assertNull(quote.currentExpiresAt());
        assertEquals(List.of(179L, 469L, 919L, 1729L), quote.options().stream().map(option -> option.price()).toList());
        var terms = new RenewalTerms(30, 179, null);
        assertThrows(ResourceAccessException.class, () -> service.confirmInitialPurchase(operation, owner, terms));
        assertEquals(500, balance.balance(owner));
        assertTrue(service.initialPurchaseStatus(operation, owner).isEmpty());

        var completed = service.confirmInitialPurchase(operation, owner, terms);
        assertEquals(SubscriptionChangeStatus.COMPLETED, completed.status());
        assertTrue(completed.charged());
        assertEquals(completed, service.confirmInitialPurchase(operation, owner, terms));
        assertEquals(completed, service.initialPurchaseStatus(operation, owner).orElseThrow());
        assertTrue(service.initialPurchaseStatus(operation, UUID.randomUUID()).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> service.confirmInitialPurchase(UUID.randomUUID(), owner, terms));
        assertEquals(1, bean(SubscriptionAccessService.class).list(owner).size());
        assertEquals(321, balance.balance(owner));
        assertEquals(1, bean(PurchaseRepository.class).count());
        verify(panel).updateSubscription(ref, completed.expiresAt(), 0);
    }

    @Test void openingAnOldConnectionDisablesHwidWithoutExtendingOrCharging() {
        var owner = accountId(10);
        var subscription = buyer.getSubscription();
        var panel = bean(RemnawaveClient.class);
        var url = "https://example.net/subscription/token";
        when(panel.getUser(subscription.remnawaveRef())).thenReturn(RemnawaveUserResponse.builder()
                .id(10L).expireAt(Instant.now().plusSeconds(86400)).hwidDeviceLimit(2).subscriptionUrl(url).build());

        var result = bean(ExternalSubscriptionService.class).getExternalUserWithConnection(owner, subscription.getId());
        assertEquals(url, result.subscriptionUrl());
        verify(panel).updateDeviceCount(subscription.remnawaveRef(), 0);
        verify(panel, never()).updateSubscription(any(), any(), any());
        assertEquals(0, bean(PurchaseRepository.class).count());
    }

    @Test void reissueRequiresNewCredentialsAndTheSamePanelUser() {
        var owner = accountId(10);
        var subscription = buyer.getSubscription();
        var panel = bean(RemnawaveClient.class);
        var service = bean(ExternalSubscriptionService.class);
        var records = bean(RemnawaveSubscriptionRepository.class);
        var expiry = Instant.now().plusSeconds(86400);
        var current = RemnawaveUserResponse.builder().id(10L).expireAt(expiry)
                .shortUuid("old").subscriptionUrl("https://example.net/old").build();
        var version = RemnawaveUser.linkVersion(current.subscriptionUrl());
        var wrongUser = RemnawaveUserResponse.builder().id(42L).expireAt(expiry)
                .shortUuid("other").subscriptionUrl("https://example.net/other").build();
        var unsafe = RemnawaveUserResponse.builder().id(10L).expireAt(expiry)
                .shortUuid("unsafe").subscriptionUrl("http://example.net/unsafe").build();
        var updated = RemnawaveUserResponse.builder().id(10L).expireAt(expiry)
                .shortUuid("new").subscriptionUrl("https://example.net/new").build();
        when(panel.getUser(subscription.remnawaveRef())).thenReturn(current);
        when(panel.revokeSubscription(subscription.remnawaveRef())).thenReturn(current, wrongUser, unsafe, updated);

        for (int attempt = 0; attempt < 3; attempt++) {
            assertThrows(IllegalStateException.class, () -> service.reissueLink(owner, subscription.getId(), version));
            assertNull(records.findById(subscription.getId()).orElseThrow().getShortId());
        }
        var result = service.reissueLink(owner, subscription.getId(), version);
        assertEquals(updated.subscriptionUrl(), result.subscriptionUrl());
        assertEquals("new", records.findById(subscription.getId()).orElseThrow().getShortId());
        assertEquals(0, bean(PurchaseRepository.class).count());
        assertEquals(0, bean(BalanceLogRepository.class).count());
    }

    @Test void everySubscriptionEntryPointRejectsForeignOwnerBeforeSideEffects() {
        UUID id=bean(AccountService.class).createAccount(), foreign=buyer.getSubscription().getId();
        List<Runnable> attempts=List.of(
                () -> bean(SubscriptionService.class).renewSubscription(UUID.randomUUID(), id, foreign, 30, 0, 179),
                () -> bean(TrafficPackageService.class).buyTraffic(id, foreign, UUID.randomUUID(), 10, 10),
                () -> bean(ExternalSubscriptionService.class).reissueLink(id, foreign, "stale"),
                () -> bean(ExternalSubscriptionService.class).getExternalUserWithConnection(id,foreign),
                () -> bean(ExternalSubscriptionService.class).getExternalUser(id,foreign));
        for(var attempt:attempts) assertThrows(IllegalArgumentException.class,attempt::run);
        verifyNoInteractions(bean(tg.configshop.external_api.remnawave.RemnawaveClient.class));
        assertEquals(0,bean(PurchaseRepository.class).count()); assertEquals(0,bean(BalanceLogRepository.class).count());
    }

    @Test void trafficPurchaseRetryDuringGrantReturnsTheSameDebitAndAppliesOnce() throws Exception {
        var account = accountId(10);
        jdbc.update("update accounts set traffic_package_rate = 0.5 where id = ?", account);
        var subscription = buyer.getSubscription();
        var request = UUID.randomUUID();
        var traffic = bean(TrafficPackageService.class);
        var panel = bean(RemnawaveClient.class);
        var granting = new CountDownLatch(1);
        var proceed = new CountDownLatch(1);
        credit(buyer, 100);
        when(panel.getUser(subscription.remnawaveRef())).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            granting.countDown();
            assertTrue(proceed.await(5, TimeUnit.SECONDS));
            return RemnawaveUserResponse.builder().trafficLimitBytes(1000L).build();
        });

        var catalog = traffic.getAvailableTrafficPackages(account);
        assertEquals(List.of(10, 30, 50, 100, 250, 500), catalog.stream().map(TrafficPackage::getTrafficGb).toList());
        assertEquals(24L, catalog.get(1).getCost());
        assertEquals(24L, traffic.getTrafficPackageByGb(account, 30).getCost());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> traffic.buyTraffic(account, subscription.getId(), request, 30, 24));
            try {
                assertTrue(granting.await(5, TimeUnit.SECONDS));
                jdbc.update("update accounts set traffic_package_rate = 0.75 where id = ?", account);
                assertEquals(TrafficPurchase.Status.APPLYING,
                        traffic.buyTraffic(account, subscription.getId(), request, 30, 24).status());
            } finally {
                proceed.countDown();
            }
            assertEquals(new TrafficPurchase(request, 30, 24, TrafficPurchase.Status.COMPLETED),
                    first.get(5, TimeUnit.SECONDS));
        }
        assertEquals(TrafficPurchase.Status.COMPLETED,
                traffic.buyTraffic(account, subscription.getId(), request, 30, 24).status());
        assertThrows(TrafficPurchaseConflictException.class,
                () -> traffic.buyTraffic(account, subscription.getId(), request, 10, 10));
        assertThrows(TrafficPurchaseConflictException.class,
                () -> traffic.buyTraffic(account, subscription.getId(), UUID.randomUUID(), 30, 24));
        assertEquals(76, balance.balance(account));
        assertEquals(1, bean(PurchaseRepository.class).count());
        var charge = bean(PurchaseRepository.class).findAll().getFirst();
        assertEquals(0, new BigDecimal("0.5").compareTo(charge.getAccountPriceRate()));
        verify(panel).resetUserTraffic(subscription.remnawaveRef());
        verify(panel).updateTrafficLimitAndInternalSquads(subscription.remnawaveRef(),
                1000L + 30L * 1024 * 1024 * 1024, List.of("whitelist"));
    }

    @Test void trafficPurchaseRejectsChangedPriceAndInsufficientBalanceThenRecordsAnUncertainGrant() {
        var account = accountId(10);
        var subscription = buyer.getSubscription();
        var request = UUID.randomUUID();
        var traffic = bean(TrafficPackageService.class);
        var panel = bean(RemnawaveClient.class);
        assertThrows(TrafficPackageNotFoundException.class,
                () -> traffic.buyTraffic(account, subscription.getId(), request, 7, 35));
        assertThrows(TrafficPurchaseConflictException.class,
                () -> traffic.buyTraffic(account, subscription.getId(), request, 30, 46));
        assertThrows(InsufficientBalanceException.class,
                () -> traffic.buyTraffic(account, subscription.getId(), request, 30, 47));
        assertEquals(0, bean(PurchaseRepository.class).count());
        verifyNoInteractions(panel);

        credit(buyer, 100);
        when(panel.getUser(subscription.remnawaveRef())).thenReturn(
                RemnawaveUserResponse.builder().trafficLimitBytes(1000L).build());
        when(panel.updateTrafficLimitAndInternalSquads(eq(subscription.remnawaveRef()), anyLong(), anyList()))
                .thenThrow(new ResourceAccessException("timeout after sending the update"));
        var review = new TrafficPurchase(request, 30, 47, TrafficPurchase.Status.MANUAL_REVIEW);
        assertEquals(review, traffic.buyTraffic(account, subscription.getId(), request, 30, 47));
        assertEquals(review, traffic.buyTraffic(account, subscription.getId(), request, 30, 47));
        assertEquals(53, balance.balance(account));
        assertEquals(1, bean(PurchaseRepository.class).count());
        verify(panel).resetUserTraffic(subscription.remnawaveRef());
    }

    @Test void trialCreationWithoutChannelIsIdempotentAndPreservesOtherAccounts() {
        UUID id=bean(AccountService.class).createAccount(); String key="a_"+id.toString().replace("-","");
        var client=bean(tg.configshop.external_api.remnawave.RemnawaveClient.class);
        when(client.createBasicUser(key)).thenReturn(tg.configshop.external_api.remnawave.dto.user.RemnawaveUserResponse.builder()
                .id(601L).shortUuid("short-web").expireAt(java.time.Instant.now().plusSeconds(86400)).build());
        var initial=bean(RegistrationService.class).createTrialSubscription(id);
        assertEquals(initial,bean(RegistrationService.class).createTrialSubscription(id));
        assertEquals(id,initial.accountId()); verify(client,times(1)).createBasicUser(key);
        verify(bean(tg.configshop.quartz.services.SchedulerService.class)).scheduleTrialTrafficChecks(id,initial.id());
        assertTrue(bean(BotUserRepository.class).findFirstByAccount_IdOrderByTelegramIdAsc(id).isEmpty());
        assertEquals(1,bean(SubscriptionAccessService.class).list(buyer.getAccount().getId()).size());
    }

    @Test void referralFailureRollsBackPaymentAndEveryLedgerEntry() {
        UUID payer=bean(AccountService.class).createAccount(), referrer=bean(AccountService.class).createAccount();
        link(referrer,payer);
        var payment=bean(PaymentAttemptRepository.class).saveAndFlush(PaymentAttempt.builder()
                .account(bean(AccountService.class).requireAccount(payer)).transactionId("rollback-payment")
                .amount(new BigDecimal("1000")).currency("RUB").paymentMethod(PaymentMethod.SBP).status(PaymentStatus.PENDING).build());
        when(bean(PlategaClient.class).getPayment("rollback-payment")).thenReturn(confirmedPayment("rollback-payment"));
        var failOnce = new AtomicBoolean(true);
        context.addApplicationListener(event -> {
            if(event instanceof org.springframework.context.PayloadApplicationEvent<?> payload
                    && payload.getPayload() instanceof tg.configshop.events.ReferralRewardEvent
                    && failOnce.getAndSet(false)) throw new IllegalStateException("test failure");
        });
        assertThrows(IllegalStateException.class, () -> bean(PaymentService.class).checkPayment("rollback-payment",payer));
        assertEquals(PaymentStatus.PENDING,bean(PaymentAttemptRepository.class).findById(payment.getId()).orElseThrow().getStatus());
        assertEquals(0,balance.balance(payer)); assertEquals(0,balance.balance(referrer));
        assertEquals(0,bean(TopUpRepository.class).count()); assertEquals(0,bean(BalanceLogRepository.class).count());
        bean(PaymentPollingService.class).checkPendingPayments();
        assertEquals(PaymentStatus.CONFIRMED,bean(PaymentAttemptRepository.class).findById(payment.getId()).orElseThrow().getStatus());
        assertEquals(1000,balance.balance(payer)); assertEquals(350,balance.balance(referrer));
        assertEquals(2,bean(TopUpRepository.class).count()); assertEquals(2,bean(BalanceLogRepository.class).count());
    }

    @org.springframework.boot.test.context.TestConfiguration @EnableTransactionManagement
    @EnableJpaRepositories(basePackages = "tg.configshop.repositories")
    @Import({BalanceServiceImpl.class, AccountService.class, SubscriptionAccessService.class, ReferralServiceImpl.class, PromoCodeServiceImpl.class,
            WithdrawalService.class, PaymentServiceImpl.class, PaymentPollingService.class, PaymentConfirmedListener.class, OperationsService.class,
            SubscriptionServiceImpl.class, SubscriptionPricing.class, TrafficPackageServiceImpl.class,
            ExternalSubscriptionService.class, ExternalTrafficServiceImpl.class, RegistrationServiceImpl.class, SubscriptionChangeService.class,
            SubscriptionChangeWorker.class, AccountMergeService.class, SubscriptionMergeRepository.class, SubscriptionMergeService.class,
            TrafficLocks.class, AdminAccountService.class, AdminPromoCodeService.class})
    static class Config {
        @Bean LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource ds) {
            var factory = new LocalContainerEntityManagerFactoryBean(); factory.setDataSource(ds);
            factory.setPackagesToScan("tg.configshop.model", "tg.configshop.external_api.pay");
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto","validate", "hibernate.physical_naming_strategy",
                    "org.hibernate.boot.model.naming.PhysicalNamingStrategySnakeCaseImpl")); return factory;
        }
        @Bean JpaTransactionManager transactionManager(EntityManagerFactory emf) { return new JpaTransactionManager(emf); }
        @Bean JdbcTemplate jdbcTemplate(DataSource ds) { return new JdbcTemplate(ds); }
        @Bean org.springframework.jdbc.core.simple.JdbcClient jdbcClient(DataSource ds) {
            return org.springframework.jdbc.core.simple.JdbcClient.create(ds);
        }
        @Bean tg.configshop.external_api.remnawave.RemnawaveClient remnawaveClient() { return mock(tg.configshop.external_api.remnawave.RemnawaveClient.class); }
        @Bean tg.configshop.external_api.remnawave.config.RemnawaveApiVersion apiVersion() { return new tg.configshop.external_api.remnawave.config.RemnawaveApiVersion(3); }
        @Bean tg.configshop.quartz.services.SchedulerService scheduler() { return mock(tg.configshop.quartz.services.SchedulerService.class); }
        @Bean PlategaClient plategaClient() { return mock(PlategaClient.class); }
        @Bean YooKassaClient yooKassaClient() { return mock(YooKassaClient.class); }
    }
}
