package tg.configshop.services.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import tg.configshop.constants.PaymentProvider;
import tg.configshop.constants.PaymentResult;
import tg.configshop.constants.TopUpSource;
import tg.configshop.dto.PaymentLimits;
import tg.configshop.dto.PaymentView;
import tg.configshop.dto.PlategaCallback;
import tg.configshop.dto.TopUpView;
import tg.configshop.events.PaymentConfirmedEvent;
import tg.configshop.external_api.pay.PlategaClient;
import tg.configshop.external_api.pay.YooKassaClient;
import tg.configshop.external_api.pay.constants.PaymentMethod;
import tg.configshop.external_api.pay.constants.PaymentStatus;
import tg.configshop.external_api.pay.dto.CreatePaymentRequest;
import tg.configshop.external_api.pay.dto.PaymentDetails;
import tg.configshop.external_api.pay.dto.PaymentStatusResponse;
import tg.configshop.model.PaymentAttempt;
import tg.configshop.repositories.PaymentAttemptRepository;
import tg.configshop.model.TopUp;
import tg.configshop.model.YooKassaRefund;
import tg.configshop.repositories.AccountRepository;
import tg.configshop.repositories.TopUpRepository;
import tg.configshop.repositories.YooKassaRefundRepository;
import tg.configshop.services.BalanceService;
import tg.configshop.services.PaymentService;
import tg.configshop.services.PlategaCallbackService;
import tg.configshop.services.YooKassaNotificationService;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentServiceImpl implements PaymentService, PlategaCallbackService, YooKassaNotificationService {
    private static final String CURRENCY = "RUB";
    private static final String PAYLOAD_PREFIX = "config-shop:";
    private static final Duration YOOKASSA_IDEMPOTENCE_WINDOW = Duration.ofHours(24);
    private static final Duration YOOKASSA_REQUEST_LEASE = Duration.ofSeconds(30);
    private final PlategaClient plategaClient;
    private final YooKassaClient yooKassa;
    private final YooKassaRefundRepository refunds;
    private final PaymentAttemptRepository payments;
    private final AccountRepository accounts;
    private final BalanceService balanceService;
    private final TopUpRepository topUps;
    private final ApplicationEventPublisher events;
    private final PlatformTransactionManager transactionManager;
    @Value("${payments.new-provider:PLATEGA}")
    private PaymentProvider newProvider;
    @Value("${payments.platega.enabled:true}")
    private boolean plategaEnabled;
    private volatile Instant retryStatusAfter = Instant.MIN;

    @Override
    public PaymentLimits limits() {
        return new PaymentLimits(100, 10000);
    }

    @Override
    public boolean supportsNewTopUpMethod(int methodCode) {
        return newProvider == PaymentProvider.PLATEGA || yooKassaMethod(PaymentMethod.fromIntMethod(methodCode)) != null;
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PaymentView createTopUp(UUID requestId, Long amount, int methodCode, UUID accountId, String plategaBuyerEmail,
                                   String returnUrl, String failedUrl) {
        if (requestId == null || amount == null || amount < limits().minimum() || amount > limits().maximum()) {
            throw new IllegalArgumentException("Payment amount or request ID is invalid");
        }
        var method = PaymentMethod.fromIntMethod(methodCode);
        validateHttps(returnUrl);
        validateHttps(failedUrl);

        var reservation = transaction().execute(tx -> {
            accounts.findByIdWithLock(accountId).orElseThrow(() -> new IllegalArgumentException("Account not found"));
            boolean reserved = false;
            if (payments.findForRequest(requestId).isEmpty()) {
                if (!supportsNewTopUpMethod(methodCode)) {
                    throw new IllegalArgumentException("Payment method is unavailable");
                }
                if (newProvider == PaymentProvider.PLATEGA && !plategaEnabled) {
                    throw new IllegalStateException("Platega is disabled");
                }
                reserved = payments.reserve(accountId, requestId, amount, method.getTextMethod(),
                        newProvider.name(), newProvider == PaymentProvider.YOOKASSA ? returnUrl : null) == 1;
            }
            var payment = payments.findByRequestIdAndAccount_Id(requestId, accountId)
                    .orElseThrow(() -> new IllegalArgumentException("Payment request ID is unavailable"));
            if (payment.getAmount().longValueExact() != amount || payment.getPaymentMethod() != method) {
                throw new IllegalArgumentException("Payment request parameters changed");
            }
            return new Reservation(payment.getProvider(), reserved, paymentView(payment));
        });
        if (reservation.provider() == PaymentProvider.YOOKASSA) return continueYooKassa(requestId, accountId);
        if (!reservation.created()) return reservation.view();
        return createWithPlatega(requestId, method, amount, plategaBuyerEmail, returnUrl, failedUrl);
    }

    private record Reservation(PaymentProvider provider, boolean created, PaymentView view) {}

    private PaymentView createWithPlatega(UUID requestId, PaymentMethod method, Long amount, String buyerEmail,
                                          String returnUrl, String failedUrl) {
        String providerId;
        String redirect;
        PaymentStatus providerStatus;
        try {
            var response = plategaClient.createPayment(new CreatePaymentRequest(
                    method.getIntMethod(), new PaymentDetails(amount.doubleValue(), CURRENCY), "Пополнение баланса",
                    returnUrl, failedUrl, PAYLOAD_PREFIX + requestId, new CreatePaymentRequest.Metadata(buyerEmail)));
            var details = response.paymentDetails().trim().split("\\s+");
            validateHttps(response.redirect());
            if (response.transactionId() == null || response.transactionId().isBlank()
                    || !isPlategaStatus(response.status())
                    || details.length != 2 || !CURRENCY.equals(details[1]) || response.paymentMethod() != method
                    || new BigDecimal(details[0]).compareTo(BigDecimal.valueOf(amount)) != 0) {
                throw new IllegalStateException("Invalid Platega creation response");
            }
            providerId = response.transactionId();
            providerStatus = response.status();
            redirect = response.redirect();
        } catch (RuntimeException exception) {
            log.warn("Platega creation failed for request {} ({})", requestId, exception.getClass().getSimpleName());
            boolean rejected = exception instanceof RestClientException error && creationRejected(error);
            return transaction().execute(tx -> {
                var payment = lockByRequest(requestId);
                if (payment.getStatus() == PaymentStatus.CREATING) {
                    setStatus(payment, rejected ? PaymentStatus.CREATION_FAILED : PaymentStatus.CREATION_UNCERTAIN);
                }
                return paymentView(payment);
            });
        }

        return transaction().execute(tx -> {
            var payment = lockByRequest(requestId);
            if (payment.getTransactionId() == null) {
                payment.setTransactionId(providerId);
                setStatus(payment, PaymentStatus.PENDING);
                applyStatus(payment, providerStatus);
            } else if (!payment.getTransactionId().equals(providerId)) {
                throw new IllegalStateException("Platega returned a different ID for payment request " + requestId);
            }
            payment.setRedirect(redirect);
            return paymentView(payment);
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TopUpView> getTopUp(UUID requestId, UUID accountId) {
        return payments.findByRequestIdAndAccount_Id(requestId, accountId)
                .map(payment -> new TopUpView(requestId, payment.getAmount().longValueExact(),
                        switch (payment.getStatus()) {
                            case CREATING -> payment.getProvider() == PaymentProvider.YOOKASSA
                                    || payment.getCreatedAt().isAfter(Instant.now().minusSeconds(60))
                                    ? TopUpView.State.CREATING : TopUpView.State.MANUAL_REVIEW;
                            case CREATION_UNCERTAIN -> payment.getProvider() == PaymentProvider.YOOKASSA
                                    ? TopUpView.State.CREATING : TopUpView.State.MANUAL_REVIEW;
                            case PENDING -> TopUpView.State.PENDING;
                            case CONFIRMED -> result(payment) == PaymentResult.CONFIRMED
                                    ? TopUpView.State.CONFIRMED : TopUpView.State.MANUAL_REVIEW;
                            case CANCELED -> TopUpView.State.CANCELED;
                            case CREATION_FAILED -> TopUpView.State.FAILED;
                            default -> TopUpView.State.MANUAL_REVIEW;
                        }, payment.getRedirect()));
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PaymentResult checkTopUp(UUID requestId, UUID accountId) {
        var snapshot = payments.findForRequest(requestId).orElse(null);
        if (snapshot == null) return PaymentResult.MANUAL_REVIEW;
        checkOwner(accountId, snapshot.getAccountId());
        if (snapshot.getProvider() == PaymentProvider.PLATEGA) {
            return snapshot.getProviderPaymentId() == null ? PaymentResult.MANUAL_REVIEW
                    : checkPayment(snapshot.getProviderPaymentId(), accountId);
        }
        var view = continueYooKassa(requestId, accountId);
        return switch (view.status()) {
            case CREATING, CREATION_UNCERTAIN, PENDING -> PaymentResult.PROCESSING;
            case CONFIRMED -> PaymentResult.CONFIRMED;
            case CANCELED -> PaymentResult.CANCELED;
            default -> PaymentResult.MANUAL_REVIEW;
        };
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PaymentResult checkPayment(String providerId, UUID accountId) {
        var snapshot = payments.findForCheck(PaymentProvider.PLATEGA, providerId).orElse(null);
        if (snapshot == null) return PaymentResult.MANUAL_REVIEW;
        checkOwner(accountId, snapshot.getAccountId());
        var current = readOnlyTransaction().execute(tx -> payments.findById(snapshot.getId())
                .map(this::result).orElse(PaymentResult.MANUAL_REVIEW));
        if (current != PaymentResult.PROCESSING && snapshot.getStatus() != PaymentStatus.DISPUTED) return current;

        var checked = fetchStatus(providerId);
        if (checked == null) return current;
        var response = checked.response();
        return transaction().execute(tx -> {
            var payment = lockByProvider(providerId);
            checkOwner(accountId, payment.getAccount().getId());
            if (!snapshot.getUpdatedAt().equals(payment.getUpdatedAt())) return result(payment);
            if (!matches(payment, response)) {
                log.error("Invalid status response for Platega payment {}", providerId);
                return PaymentResult.MANUAL_REVIEW;
            }
            return applyStatus(payment, response.status());
        });
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void applyCallback(PlategaCallback callback) {
        PaymentStatus status = switch (callback.status()) {
            case "CONFIRMED" -> PaymentStatus.CONFIRMED;
            case "CANCELED" -> PaymentStatus.CANCELED;
            case "CHARGEBACKED" -> PaymentStatus.CHARGEBACKED;
            case "PARTIALLY_REFUNDED" -> PaymentStatus.PARTIALLY_REFUNDED;
            case "DISPUTED" -> PaymentStatus.DISPUTED;
            default -> null;
        };
        if (status == null) {
            log.info("Ignoring unsupported Platega callback for {}", callback.providerPaymentId());
            return;
        }
        var snapshot = payments.findForCheck(PaymentProvider.PLATEGA, callback.providerPaymentId()).orElse(null);
        var requestId = requestId(callback.payload());
        if (snapshot == null && (requestId == null || payments.findForRequest(requestId)
                .filter(p -> p.getProvider() == PaymentProvider.PLATEGA).isEmpty())) {
            log.info("Ignoring callback for unknown Platega payment {}", callback.providerPaymentId());
            return;
        }

        // A confirmation for a disputed payment can be either a late original callback or a resolved dispute.
        var checked = snapshot != null && snapshot.getStatus() == PaymentStatus.DISPUTED
                && status == PaymentStatus.CONFIRMED ? fetchStatus(callback.providerPaymentId()) : null;
        transaction().executeWithoutResult(tx -> {
            var payment = snapshot != null ? lockByProvider(callback.providerPaymentId()) : lockByRequest(requestId);
            if (payment.getProvider() != PaymentProvider.PLATEGA || payment.getAmount().compareTo(callback.amount()) != 0 || !payment.getCurrency().equals(callback.currency())
                    || !CURRENCY.equals(callback.currency()) || payment.getPaymentMethod().getIntMethod() != callback.paymentMethod()
                    || (payment.getRequestId() != null && !payment.getRequestId().equals(requestId))
                    || (payment.getTransactionId() != null && !payment.getTransactionId().equals(callback.providerPaymentId()))) {
                log.warn("Platega callback did not match stored payment {}", payment.getId());
                throw new IllegalArgumentException("Callback payment details do not match");
            }
            if (payment.getStatus() == PaymentStatus.DISPUTED && status == PaymentStatus.CONFIRMED) {
                if (checked == null || !snapshot.getUpdatedAt().equals(payment.getUpdatedAt())
                        || !matches(payment, checked.response())) {
                    throw new IllegalStateException("Platega dispute confirmation needs reconciliation");
                }
                applyStatus(payment, checked.response().status());
                return;
            }
            if (payment.getTransactionId() == null) {
                payment.setTransactionId(callback.providerPaymentId());
                setStatus(payment, PaymentStatus.PENDING);
            }
            applyStatus(payment, status);
        });
    }

    private PaymentView continueYooKassa(UUID requestId, UUID accountId) {
        var claim = transaction().execute(tx -> {
            var payment = lockByRequest(requestId);
            checkOwner(accountId, payment.getAccount().getId());
            boolean create = mayCreateYooKassa(payment);
            return new YooKassaClaim(paymentView(payment), create, payment.getUpdatedAt(), payment.getFirstRequestAt(),
                    payment.getAmount(), payment.getReturnUrl(), yooKassaMethod(payment.getPaymentMethod()));
        });
        try {
            if (claim.create()) {
                var response = yooKassa.create(requestId, claim.amount(), claim.method(), claim.returnUrl());
                if (response == null || !isProviderId(response.id())) {
                    throw new RestClientException("Missing YooKassa payment ID");
                }
                return applyYooKassaPayment(requestId, response);
            }
            if (claim.view().status() == PaymentStatus.PENDING) {
                return applyYooKassaPayment(requestId, getYooKassaPayment(claim.view().transactionId()));
            }
        } catch (RestClientException error) {
            log.warn("YooKassa request {} needs another check ({})", requestId, error.getClass().getSimpleName());
            if (claim.create()) {
                return transaction().execute(tx -> {
                    var payment = lockByRequest(requestId);
                    if (payment.getStatus() == PaymentStatus.CREATING && payment.getUpdatedAt().equals(claim.startedAt())) {
                        boolean rejected = claim.startedAt().equals(claim.firstRequestAt()) && creationRejected(error);
                        setStatus(payment, rejected ? PaymentStatus.CREATION_FAILED : PaymentStatus.CREATION_UNCERTAIN);
                    }
                    return paymentView(payment);
                });
            }
        }
        return claim.view();
    }

    private static boolean mayCreateYooKassa(PaymentAttempt payment) {
        var status = payment.getStatus();
        if (status != PaymentStatus.CREATING && status != PaymentStatus.CREATION_UNCERTAIN) return false;

        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var firstRequest = payment.getFirstRequestAt();
        if (firstRequest == null) {
            payment.setFirstRequestAt(now);
        } else {
            if (status == PaymentStatus.CREATING && now.isBefore(payment.getUpdatedAt().plus(YOOKASSA_REQUEST_LEASE))) {
                return false;
            }
            var expiresAt = firstRequest.plus(YOOKASSA_IDEMPOTENCE_WINDOW);
            if (!now.isBefore(expiresAt)) {
                setStatus(payment, PaymentStatus.CREATION_EXPIRED);
                log.warn("YooKassa creation needs manual review for request {}", payment.getRequestId());
                return false;
            }
            // Leave time for the request to reach YooKassa before their idempotence window ends.
            if (!now.plus(YOOKASSA_REQUEST_LEASE).isBefore(expiresAt)) return false;
        }
        payment.setStatus(PaymentStatus.CREATING);
        payment.setUpdatedAt(now);
        return true;
    }

    private record YooKassaClaim(PaymentView view, boolean create, Instant startedAt, Instant firstRequestAt,
                                BigDecimal amount, String returnUrl, String method) {}

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void reconcileYooKassaPayment(String paymentId) {
        applyVerifiedYooKassaPayment(getYooKassaPayment(paymentId));
    }

    private Optional<PaymentView> applyVerifiedYooKassaPayment(YooKassaClient.Payment response) {
        var known = payments.findForCheck(PaymentProvider.YOOKASSA, response.id());
        UUID requestId = response.metadata() == null ? null : response.metadata().topUpId();
        if (known.isPresent()) {
            requestId = known.get().getRequestId();
        } else if (requestId == null || payments.findForRequest(requestId)
                .filter(p -> p.getProvider() == PaymentProvider.YOOKASSA).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(applyYooKassaPayment(requestId, response));
    }

    private YooKassaClient.Payment getYooKassaPayment(String id) {
        var payment = yooKassa.payment(id);
        if (payment == null || !id.equals(payment.id())) throw new RestClientException("Unexpected YooKassa payment ID");
        return payment;
    }

    private PaymentView applyYooKassaPayment(UUID requestId, YooKassaClient.Payment response) {
        var status = switch (response.status() == null ? "" : response.status()) {
            case "pending" -> PaymentStatus.PENDING;
            case "succeeded" -> PaymentStatus.CONFIRMED;
            case "canceled" -> PaymentStatus.CANCELED;
            case "waiting_for_capture" -> PaymentStatus.MANUAL_REVIEW;
            default -> throw new RestClientException("Unknown YooKassa payment status");
        };
        var amount = yooKassaAmount(response.amount());
        var confirmation = response.confirmation();
        String redirect = confirmation != null && "redirect".equals(confirmation.type()) && isHttps(confirmation.url())
                ? confirmation.url() : null;
        return transaction().execute(tx -> {
            var payment = lockByRequest(requestId);
            String expectedMethod = yooKassaMethod(payment.getPaymentMethod());
            String actualMethod = response.method() == null ? null : response.method().type();
            boolean methodMatches = actualMethod == null && status != PaymentStatus.CONFIRMED
                    || expectedMethod != null && expectedMethod.equals(actualMethod)
                    || "bank_card".equals(expectedMethod) && "sberbank".equals(actualMethod);
            if (payment.getProvider() != PaymentProvider.YOOKASSA || response.metadata() == null
                    || !requestId.equals(response.metadata().topUpId()) || payment.getAmount().compareTo(amount) != 0
                    || !payment.getCurrency().equals(response.amount().currency()) || !methodMatches
                    || payment.getTransactionId() != null && !payment.getTransactionId().equals(response.id())) {
                throw new RestClientException("YooKassa payment details do not match");
            }
            if (payment.getTransactionId() == null) {
                payment.setTransactionId(response.id());
                setStatus(payment, PaymentStatus.PENDING);
            }
            if (redirect != null && payment.getRedirect() == null) payment.setRedirect(redirect);
            applyStatus(payment, status);
            return paymentView(payment);
        });
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void recordYooKassaRefund(String refundId) {
        var refund = yooKassa.refund(refundId);
        if (refund == null || !refundId.equals(refund.id()) || !"succeeded".equals(refund.status())
                || !isProviderId(refund.paymentId())) {
            throw new RestClientException("Unexpected YooKassa refund");
        }
        var amount = yooKassaAmount(refund.amount());
        var original = getYooKassaPayment(refund.paymentId());
        if (!"succeeded".equals(original.status()) || amount.signum() <= 0
                || amount.compareTo(yooKassaAmount(original.amount())) > 0) {
            throw new RestClientException("YooKassa refund does not match the original payment");
        }
        if (applyVerifiedYooKassaPayment(original).isEmpty()) return;
        var snapshot = payments.findForCheck(PaymentProvider.YOOKASSA, refund.paymentId()).orElseThrow();
        transaction().executeWithoutResult(tx -> {
            var payment = lockByRequest(snapshot.getRequestId());
            var existing = refunds.findById(refundId).orElse(null);
            if (existing != null) {
                if (!existing.getPaymentAttempt().getId().equals(payment.getId()) || existing.getAmount().compareTo(amount) != 0) {
                    throw new RestClientException("YooKassa refund changed");
                }
                return;
            }
            refunds.save(new YooKassaRefund(refundId, payment, amount, refund.amount().currency(), Instant.now()));
            setStatus(payment, PaymentStatus.REFUNDED);
            log.warn("YooKassa refund {} for payment {} needs manual review", refundId, payment.getId());
        });
    }

    private static String yooKassaMethod(PaymentMethod method) {
        return switch (method) {
            case SBP -> "sbp";
            case CARD, CARD_RU -> "bank_card";
            default -> null;
        };
    }

    private static BigDecimal yooKassaAmount(YooKassaClient.Amount amount) {
        if (amount == null || amount.value() == null || !CURRENCY.equals(amount.currency())) {
            throw new RestClientException("Invalid YooKassa amount");
        }
        try {
            return new BigDecimal(amount.value()).setScale(2, RoundingMode.UNNECESSARY);
        } catch (IllegalArgumentException | ArithmeticException e) {
            throw new RestClientException("Invalid YooKassa amount", e);
        }
    }

    private static boolean isProviderId(String id) {
        try {
            return id != null && UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean creationRejected(RestClientException exception) {
        return exception instanceof HttpClientErrorException error
                && switch (error.getStatusCode().value()) {
                    case 400, 401, 403, 422 -> true;
                    default -> false;
                };
    }

    private static void checkOwner(UUID expected, UUID actual) {
        if (!actual.equals(expected)) throw new IllegalArgumentException("Payment belongs to another account");
    }

    private ProviderCheck fetchStatus(String providerId) {
        if (!plategaEnabled || Instant.now().isBefore(retryStatusAfter)) return null;
        try {
            return new ProviderCheck(plategaClient.getPayment(providerId));
        } catch (HttpClientErrorException.TooManyRequests error) {
            retryStatusAfter = retryAfter(error.getResponseHeaders());
            log.warn("Platega status checks paused until {}", retryStatusAfter);
        } catch (RuntimeException error) {
            log.warn("Could not fetch Platega payment {} ({})", providerId, error.getClass().getSimpleName());
        }
        return null;
    }

    private record ProviderCheck(PaymentStatusResponse response) {}

    private static boolean matches(PaymentAttempt payment, PaymentStatusResponse response) {
        return response != null && isPlategaStatus(response.status())
                && payment.getTransactionId().equals(response.id()) && response.paymentDetails() != null
                && response.paymentDetails().amount() != null
                && payment.getAmount().compareTo(response.paymentDetails().amount()) == 0
                && payment.getCurrency().equals(response.paymentDetails().currency()) && CURRENCY.equals(payment.getCurrency());
    }

    private static boolean isPlategaStatus(PaymentStatus status) {
        return status != null && switch (status) {
            case PENDING, CANCELED, CONFIRMED, CHARGEBACKED, PARTIALLY_REFUNDED, DISPUTED -> true;
            default -> false;
        };
    }

    private PaymentResult applyStatus(PaymentAttempt payment, PaymentStatus status) {
        var old = payment.getStatus();
        if (status == PaymentStatus.PENDING || old == PaymentStatus.CHARGEBACKED || old == PaymentStatus.REFUNDED
                || old == PaymentStatus.MANUAL_REVIEW
                || (status == PaymentStatus.MANUAL_REVIEW && old != PaymentStatus.PENDING)
                || (old == PaymentStatus.PARTIALLY_REFUNDED && status != PaymentStatus.CHARGEBACKED)
                || (status == PaymentStatus.CANCELED && (old == PaymentStatus.CONFIRMED || old.requiresReview()
                    || topUps.existsByPaymentAttempt_Id(payment.getId())))) {
            return result(payment);
        }
        if (status != old) {
            setStatus(payment, status);
            if (status.requiresReview()) log.warn("{} payment {} requires manual review ({})", payment.getProvider(), payment.getId(), status);
        }
        if (status == PaymentStatus.CONFIRMED && !topUps.existsByPaymentAttempt_Id(payment.getId())) {
            var account = payment.getAccount();
            long amount = payment.getAmount().longValueExact();
            balanceService.credit(TopUp.builder().account(account).value(amount).topUpSource(TopUpSource.EXTERNAL)
                    .paymentAttempt(payment).build());
            events.publishEvent(new PaymentConfirmedEvent(account.getId(), amount, payment.getId()));
            return PaymentResult.CONFIRMED;
        }
        return result(payment);
    }

    private PaymentResult result(PaymentAttempt payment) {
        var status = payment.getStatus();
        if (status.requiresReview()) return PaymentResult.MANUAL_REVIEW;
        if (topUps.existsByPaymentAttempt_Id(payment.getId())) {
            return status == PaymentStatus.CANCELED ? PaymentResult.MANUAL_REVIEW : PaymentResult.CONFIRMED;
        }
        return switch (status) {
            case PENDING, CREATING -> PaymentResult.PROCESSING;
            case CANCELED -> PaymentResult.CANCELED;
            default -> PaymentResult.MANUAL_REVIEW;
        };
    }

    private PaymentAttempt lockByProvider(String providerId) {
        var owner = payments.findForCheck(PaymentProvider.PLATEGA, providerId).orElseThrow().getAccountId();
        accounts.findByIdWithLock(owner).orElseThrow();
        var payment = payments.findByProviderIdWithLock(PaymentProvider.PLATEGA, providerId).orElseThrow();
        if (!owner.equals(payment.getAccount().getId())) throw new IllegalStateException("Payment ownership changed");
        return payment;
    }

    private PaymentAttempt lockByRequest(UUID requestId) {
        var owner = payments.findOwnerByRequestId(requestId).orElseThrow();
        accounts.findByIdWithLock(owner).orElseThrow();
        var payment = payments.findByRequestIdWithLock(requestId).orElseThrow();
        if (!owner.equals(payment.getAccount().getId())) throw new IllegalStateException("Payment ownership changed");
        return payment;
    }

    private TransactionTemplate transaction() {
        return new TransactionTemplate(transactionManager);
    }

    private TransactionTemplate readOnlyTransaction() {
        var read = transaction();
        read.setReadOnly(true);
        return read;
    }

    private static void setStatus(PaymentAttempt payment, PaymentStatus status) {
        payment.setStatus(status);
        payment.setUpdatedAt(Instant.now());
    }

    private static PaymentView paymentView(PaymentAttempt payment) {
        return new PaymentView(payment.getId(), payment.getTransactionId(), payment.getAmount().longValueExact(),
                payment.getStatus(), payment.getRedirect());
    }

    private static UUID requestId(String payload) {
        if (payload == null || !payload.startsWith(PAYLOAD_PREFIX)) return null;
        try {
            return UUID.fromString(payload.substring(PAYLOAD_PREFIX.length()));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static void validateHttps(String url) {
        if (!isHttps(url)) throw new IllegalArgumentException("Payment URL must be an absolute HTTPS URL");
    }

    private static boolean isHttps(String url) {
        if (url == null) return false;
        try {
            var uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private Instant retryAfter(HttpHeaders headers) {
        String value = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value != null) {
            try {
                return Instant.now().plusSeconds(Math.max(1, Long.parseLong(value)));
            } catch (NumberFormatException exception) {
                try {
                    return ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                } catch (DateTimeParseException ignored) {
                    // Use the default pause for an invalid Retry-After value.
                }
            }
        }
        return Instant.now().plusSeconds(60);
    }
}
