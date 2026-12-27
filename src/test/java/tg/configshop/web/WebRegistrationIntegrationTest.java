package tg.configshop.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.ResourceAccessException;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tg.configshop.external_api.remnawave.RemnawaveClient;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserResponse;
import tg.configshop.external_api.remnawave.dto.user.UserTraffic;
import tg.configshop.model.Account;
import tg.configshop.model.EmailConfirmation;
import tg.configshop.model.PromoCode;
import tg.configshop.model.RemnawaveSubscription;
import tg.configshop.model.WebUser;
import tg.configshop.quartz.services.SchedulerService;
import tg.configshop.repositories.*;
import tg.configshop.services.BalanceService;
import tg.configshop.services.ReferralService;
import tg.configshop.services.RegistrationService;
import tg.configshop.web.registration.RegistrationRateLimiter;
import tg.configshop.services.AccountLinkService;
import tg.configshop.exceptions.AccountLinkException;
import tg.configshop.telegram.TelegramUserService;
import tg.configshop.constants.CallbackName;
import tg.configshop.constants.PromoCodeType;
import tg.configshop.telegram.handlers.CallbackQueryHandler;
import tg.configshop.telegram.handlers.MessageHandler;
import tg.configshop.telegram.message_body.StartCommandBody;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource("classpath:web-registration.properties")
@Testcontainers(disabledWithoutDocker = true)
class WebRegistrationIntegrationTest {
    private static final Instant NOW = Instant.parse("2026-11-15T12:00:00Z");
    private static final String PASSWORD = "my-test-password";
    private static final String REFRESH_COOKIE = "__Host-config_shop_refresh";
    private static final String CSRF_HEADER = "X-CSRF-Protection";
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");
    @TempDir static Path supportPhotos;
    @MockitoBean TelegramClient telegram;
    @MockitoBean RemnawaveClient remote;
    @MockitoBean JavaMailSender sender;
    @MockitoBean SchedulerService scheduler;
    @MockitoBean tg.configshop.services.SubscriptionMergeService mergeWorker;
    @MockitoBean RegistrationRateLimiter limits;
    @MockitoBean tg.configshop.services.AttemptLimiter attempts;
    @MockitoBean Clock clock;
    @MockitoSpyBean EmailConfirmationRepository confirmations;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebUserRepository users;
    @Autowired AccountRepository accounts;
    @Autowired PromoCodeRepository promoCodes;
    @Autowired ReferralRepository referralRepository;
    @Autowired RemnawaveSubscriptionRepository subscriptions;
    @Autowired ReferralService referrals;
    @Autowired RegistrationService registration;
    @Autowired tg.configshop.services.WithdrawalService withdrawals;
    @Autowired BalanceService balances;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired WebRefreshTokenRepository refreshTokens;
    @Autowired WebPasswordResetRepository resets;
    @Autowired TelegramUserService telegramUsers;
    @Autowired CallbackQueryHandler callbackHandler;
    @Autowired MessageHandler messageHandler;
    @Autowired StartCommandBody startMenu;
    @Autowired AccountLinkService telegramLinks;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("support.photos.directory", () -> supportPhotos.toString());
        registry.add("web.auth.admin-emails", () -> "support-operator@example.com");
        registry.add("CRUMP_API_KEYS", () -> "ocr:ocr-key,pdf:pdf-key");
    }

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE TABLE accounts CASCADE");
        when(clock.instant()).thenReturn(NOW);
        when(remote.createBasicUser(anyString())).thenReturn(RemnawaveUserResponse.builder()
                .id(1234L).uuid("panel-uuid").shortUuid("short-web").expireAt(NOW.plusSeconds(432000)).build());
        doAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive(), "SMTP must run after commit");
            return null;
        }).when(sender).send(any(SimpleMailMessage.class));
    }

    @Test
    void registrationNormalizesEmailAndStoresOnlyPasswordAndTokenHashes() throws Exception {
        register("  USER@Example.com  ", PASSWORD, null);
        var user = users.findByEmailIgnoreCase("user@example.com").orElseThrow();
        assertEquals("user@example.com", user.getEmail());
        assertEquals(1, accounts.count());
        assertTrue(accounts.existsById(user.getAccountId()));
        assertTrue(passwordEncoder.matches(PASSWORD, user.getPasswordHash()));
        assertNotEquals(PASSWORD, user.getPasswordHash());
        assertNull(user.getEmailVerifiedAt());
        var confirmation = confirmations.findFirstByWebUserIdOrderByCreatedAtDescIdDesc(user.getId()).orElseThrow();
        assertEquals(NOW.plusSeconds(86400), confirmation.getExpiresAt());
        assertTrue(confirmation.getTokenHash().matches("[a-f0-9]{64}"));
        assertFalse(confirmation.getTokenHash().contains(lastToken()));
        assertEquals(0, balances.balance(user.getAccountId()));
        assertEquals(0, promoCodes.count());
        verifyNoInteractions(remote, scheduler);
        mvc.perform(get("/api/auth/confirm-email").param("token", lastToken())).andExpect(status().isUnauthorized());
        assertNull(users.findById(user.getId()).orElseThrow().getEmailVerifiedAt());
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void confirmsOnceCreatesTrialAndReferralWithoutCreditingBalance() throws Exception {
        UUID referrer = accounts.saveAndFlush(Account.builder().build()).getId();
        referrals.createReferralCode(referrer);
        String code = referrals.createReferralCode(referrer, "FRIENDS");
        register("user@example.com", PASSWORD, code.toLowerCase());
        assertEquals(0, referralRepository.count());
        String token = lastToken();
        var user = users.findByEmailIgnoreCase("user@example.com").orElseThrow();
        mvc.perform(postJson("/api/auth/confirm-email", Map.of("token", token, "referralCode", "friends")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.promoMessage").value(containsString("15")))
                .andExpect(jsonPath("$.emailVerified").value(true))
                .andExpect(jsonPath("$.trialCreated").value(true))
                .andExpect(jsonPath("$.accountId").value(user.getAccountId().toString()));
        confirm(token).andExpect(status().isOk()).andExpect(jsonPath("$.trialCreated").value(true));
        assertEquals(NOW, users.findById(user.getId()).orElseThrow().getEmailVerifiedAt());
        assertEquals(NOW, confirmations.findFirstByWebUserIdOrderByCreatedAtDescIdDesc(user.getId()).orElseThrow().getUsedAt());
        assertEquals(referrer, referrals.getReferrerId(user.getAccountId()).orElseThrow());
        assertEquals(1, referralRepository.count());
        assertEquals(1, referrals.getOverview(user.getAccountId()).codes().size());
        assertEquals(1, subscriptions.count());
        assertEquals(0, balances.balance(user.getAccountId()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM promo_code_uses", Integer.class));
        assertEquals(15, jdbc.queryForObject("select days from subscription_changes", Integer.class));
        assertEquals(1, referrals.getOverview(referrer).codes().stream().filter(c -> c.code().equals(code))
                .findFirst().orElseThrow().activations());
        verify(remote, times(1)).createBasicUser("a_" + user.getAccountId().toString().replace("-", ""));
        verify(scheduler, times(1)).scheduleTrialTrafficChecks(eq(user.getAccountId()), any());
    }

    @Test
    void adminTracksAdvertisingRegistrationWithoutCreatingAReferral() throws Exception {
        when(clock.instant()).thenReturn(Instant.now());
        var operator = verifiedWebUser(accounts.saveAndFlush(Account.builder().build()).getId(), "support-operator@example.com");
        String admin = authorization(operator.getEmail());
        String path = "/api/admin/advertising";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(postJson(path, Map.of("code", "a!")).header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isBadRequest());
        var created = mvc.perform(postJson(path, Map.of("code", "news", "description", "Channel"))
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.code").value("NEWS"))
                .andExpect(jsonPath("$.activations").value(0)).andReturn().getResponse();
        var id = new ObjectMapper().readTree(created.getContentAsString()).get("id").asText();
        assertEquals(1, accounts.count());
        mvc.perform(postJson(path, Map.of("code", "NEWS")).header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isConflict());

        register("user@example.com", PASSWORD, "news");
        String token = lastToken();
        mvc.perform(postJson("/api/auth/confirm-email", Map.of("token", token, "referralCode", "news")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.promoMessage").value(containsString("15")));
        confirm(token).andExpect(status().isOk());
        assertEquals(0, referralRepository.count());
        assertEquals(15, jdbc.queryForObject("SELECT days FROM subscription_changes", Integer.class));
        String customer = authorization("user@example.com");
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, customer)).andExpect(status().isForbidden());
        mvc.perform(postJson(path, Map.of("code", "OTHER")).header(HttpHeaders.AUTHORIZATION, customer))
                .andExpect(status().isForbidden());
        mvc.perform(patch(path + "/" + id).header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isNoContent());
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].description").value("Channel"))
                .andExpect(jsonPath("$.items[0].enabled").value(false)).andExpect(jsonPath("$.items[0].activations").value(1));
    }

    @Test
    void panelFailurePreservesConfirmationAndDoesNotRetry() throws Exception {
        register("user@example.com", PASSWORD, null);
        String token = lastToken();
        when(remote.createBasicUser(anyString())).thenThrow(new IllegalStateException("panel unavailable"));
        confirm(token).andExpect(status().isOk())
                .andExpect(jsonPath("$.emailVerified").value(true))
                .andExpect(jsonPath("$.trialCreated").value(false))
                .andExpect(jsonPath("$.message").value(containsString("купить доступ в личном кабинете")));
        var user = users.findByEmailIgnoreCase("user@example.com").orElseThrow();
        assertNotNull(user.getEmailVerifiedAt());
        assertEquals(1, accounts.count());
        assertEquals(0, subscriptions.count());
        assertEquals(1, referrals.getOverview(user.getAccountId()).codes().size());
        confirm(token).andExpect(status().isOk()).andExpect(jsonPath("$.trialCreated").value(false));
        verify(remote, times(1)).createBasicUser(anyString());
        verifyNoInteractions(scheduler);
    }

    @Test
    void resendReplacesTokenPreservesReferrerAndEnforcesCooldown() throws Exception {
        UUID referrer = accounts.saveAndFlush(Account.builder().build()).getId();
        referrals.createReferralCode(referrer);
        String code = referrals.getOverview(referrer).codes().getFirst().code();
        register("user@example.com", PASSWORD, code);
        String oldToken = lastToken();
        resend("USER@example.com").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("confirmation_cooldown"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "60"));
        when(clock.instant()).thenReturn(NOW.plusSeconds(61));
        mvc.perform(postJson("/api/auth/resend-confirmation", Map.of("email", "  USER@EXAMPLE.com  ", "referralCode", code)))
                .andExpect(status().isAccepted());
        verify(sender, times(2)).send(argThat((SimpleMailMessage m) -> m.getText().contains("&ref=" + code)));
        String newToken = lastToken();
        assertNotEquals(oldToken, newToken);
        assertEquals(1, confirmations.count());
        confirm(oldToken).andExpect(status().isBadRequest());
        mvc.perform(postJson("/api/auth/confirm-email", Map.of("token", newToken, "referralCode", code)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.trialCreated").value(true));
        UUID accountId = users.findByEmailIgnoreCase("user@example.com").orElseThrow().getAccountId();
        assertEquals(referrer, referrals.getReferrerId(accountId).orElseThrow());
    }

    @Test
    void resendWithoutCodeDoesNotInferAnInviterFromThePreviousEmail() throws Exception {
        UUID owner = accounts.saveAndFlush(Account.builder().build()).getId();
        referrals.createReferralCode(owner, "FRIENDS");
        register("user@example.com", PASSWORD, "FRIENDS");
        when(clock.instant()).thenReturn(NOW.plusSeconds(61));
        resend("user@example.com").andExpect(status().isAccepted());
        String token = lastToken();
        verify(sender).send(argThat((SimpleMailMessage mail) -> mail.getText().contains("#token=" + token + "\n")));
        confirm(token).andExpect(status().isOk()).andExpect(jsonPath("$.trialCreated").value(true));
        mvc.perform(postJson("/api/auth/confirm-email", Map.of("token", token, "referralCode", "FRIENDS")))
                .andExpect(status().isOk());
        assertEquals(0, referralRepository.count());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM promo_code_uses", Integer.class));
    }

    @Test
    void smtpFailureKeepsAccountAndAllowsResendingWithoutChangingPassword() throws Exception {
        doAnswer(invocation -> {
            when(clock.instant()).thenReturn(NOW.plusSeconds(5));
            throw new MailSendException("smtp down");
        }).when(sender).send(any(SimpleMailMessage.class));
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(payload("user@example.com", PASSWORD, null)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "55"))
                .andExpect(jsonPath("$.error").value("confirmation_delivery_failed"));
        var user = users.findByEmailIgnoreCase("user@example.com").orElseThrow();
        assertEquals(1, accounts.count());
        assertNull(user.getEmailVerifiedAt());
        assertTrue(passwordEncoder.matches(PASSWORD, user.getPasswordHash()));
        when(clock.instant()).thenReturn(NOW.plusMillis(20500));
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(payload("USER@example.com", "different-password", null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("email_not_confirmed"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "40"));
        assertEquals(1, accounts.count());
        assertEquals(1, users.count());
        verify(sender, times(1)).send(any(SimpleMailMessage.class));
        doNothing().when(sender).send(any(SimpleMailMessage.class));
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        resend(user.getEmail()).andExpect(status().isAccepted());
        confirm(lastToken()).andExpect(status().isOk()).andExpect(jsonPath("$.trialCreated").value(true));
        assertEquals(user.getPasswordHash(), users.findById(user.getId()).orElseThrow().getPasswordHash());
        assertEquals(1, subscriptions.count());
    }

    @Test
    void failedResendPreservesWorkingLinkAndLimitsFurtherAttempts() throws Exception {
        register("user@example.com", PASSWORD, null);
        String original = lastToken();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        doThrow(new MailSendException("smtp down")).when(sender).send(any(SimpleMailMessage.class));
        resend("user@example.com").andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "60"))
                .andExpect(jsonPath("$.error").value("confirmation_delivery_failed"));
        when(clock.instant()).thenReturn(NOW.plusSeconds(110));
        resend("user@example.com").andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "10"));
        confirm(original).andExpect(status().isOk()).andExpect(jsonPath("$.trialCreated").value(true));
        verify(remote, times(1)).createBasicUser(anyString());
    }

    @Test
    void successfulResendAfterFailuresReplacesAllPreviousLinks() throws Exception {
        register("user@example.com", PASSWORD, null);
        String original = lastToken();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        doThrow(new MailSendException("smtp down")).when(sender).send(any(SimpleMailMessage.class));
        resend("user@example.com").andExpect(status().isServiceUnavailable());
        String firstRetry = lastToken();
        when(clock.instant()).thenReturn(NOW.plusSeconds(120));
        resend("user@example.com").andExpect(status().isServiceUnavailable());
        String secondRetry = lastToken();
        when(clock.instant()).thenReturn(NOW.plusSeconds(180));
        doNothing().when(sender).send(any(SimpleMailMessage.class));
        resend("user@example.com").andExpect(status().isAccepted());
        assertEquals(1, confirmations.count());
        for (String token : List.of(original, firstRetry, secondRetry)) {
            confirm(token).andExpect(status().isBadRequest());
        }
        confirm(lastToken()).andExpect(status().isOk());
        verify(remote, times(1)).createBasicUser(anyString());
    }

    @Test
    void confirmationDuringResendStaysValidAndDoesNotIssueAnotherTrial() throws Exception {
        register("user@example.com", PASSWORD, null);
        String original = lastToken();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        doAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            confirm(original).andExpect(status().isOk());
            return null;
        }).when(sender).send(any(SimpleMailMessage.class));
        resend("user@example.com").andExpect(status().isAccepted());
        confirm(original).andExpect(status().isOk());
        confirm(lastToken()).andExpect(status().isOk());
        verify(remote, times(1)).createBasicUser(anyString());
    }

    @Test
    void duplicateEmailDoesNotCreateAccountOrReplacePassword() throws Exception {
        register("user@example.com", PASSWORD, null);
        when(clock.instant()).thenReturn(NOW.plusSeconds(61));
        String hash = users.findByEmailIgnoreCase("user@example.com").orElseThrow().getPasswordHash();
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(payload("USER@EXAMPLE.COM", "another-password", null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("email_not_confirmed"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "0"));
        confirm(lastToken()).andExpect(status().isOk());
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(payload("user@example.com", "another-password", null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("email_already_registered"))
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));
        assertEquals(1, accounts.count());
        assertEquals(1, users.count());
        assertEquals(1, confirmations.count());
        assertEquals(hash, users.findByEmailIgnoreCase("user@example.com").orElseThrow().getPasswordHash());
        verify(sender, times(1)).send(any(SimpleMailMessage.class));
    }

    @Test
    void persistenceFailureRollsBackAccountProfileAndConfirmation() {
        doThrow(new DataIntegrityViolationException("forced failure"))
                .when(confirmations).saveAndFlush(any(EmailConfirmation.class));
        assertThrows(ServletException.class, () -> register("user@example.com", PASSWORD, null));
        assertEquals(0, accounts.count());
        assertEquals(0, users.count());
        assertEquals(0, confirmations.count());
        verifyNoInteractions(sender, remote);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"UNKNOWN", "ORDINARY"})
    void invalidReferralAndOrdinaryPromoLeaveTheTrialIntact(String code) throws Exception {
        promoCodes.saveAndFlush(PromoCode.builder().code("ORDINARY").amount(100L).build());
        register("user@example.com", PASSWORD, code);
        mvc.perform(postJson("/api/auth/confirm-email", Map.of("token", lastToken(), "referralCode", code)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.trialCreated").value(true))
                .andExpect(jsonPath("$.promoMessage").value(containsString("Не удалось")));
        assertEquals(0, referralRepository.count());
        assertEquals(0, jdbc.queryForObject("select count(*) from promo_code_uses", Integer.class));
    }

    @Test
    void expiredAndUnknownTokensDoNotConfirmOrIssueTrial() throws Exception {
        register("user@example.com", PASSWORD, null);
        String token = lastToken();
        confirm("A".repeat(43)).andExpect(status().isBadRequest());
        when(clock.instant()).thenReturn(NOW.plusSeconds(86400));
        confirm(token).andExpect(status().isBadRequest());
        assertNull(users.findByEmailIgnoreCase("user@example.com").orElseThrow().getEmailVerifiedAt());
        verifyNoInteractions(remote);
    }

    @Test
    void resendForMissingAndConfirmedAddressesHasSameResponseAndSendsNothing() throws Exception {
        register("user@example.com", PASSWORD, null);
        confirm(lastToken()).andExpect(status().isOk());
        clearInvocations(sender);
        String missing = resend("missing@example.com").andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String confirmed = resend("user@example.com").andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        assertEquals(missing, confirmed);
        verifyNoInteractions(sender);
    }

    @Test
    void concurrentRegistrationsLeaveExactlyOneAccount() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var attempts = Stream.generate(() -> pool.submit(() -> {
                start.await();
                return mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(payload("user@example.com", PASSWORD, null))).andReturn().getResponse();
            })).limit(2).toList();
            start.countDown();
            var responses = List.of(attempts.getFirst().get(15, TimeUnit.SECONDS), attempts.getLast().get(15, TimeUnit.SECONDS));
            assertTrue(responses.stream().anyMatch(response -> response.getStatus() == 201));
            var conflict = responses.stream().filter(response -> response.getStatus() == 409).findFirst().orElseThrow();
            assertTrue(conflict.getContentAsString().contains("email_not_confirmed"));
        }
        assertEquals(1, accounts.count());
        assertEquals(1, users.count());
        assertEquals(1, confirmations.count());
        verify(sender, times(1)).send(any(SimpleMailMessage.class));
    }

    @Test
    void concurrentConfirmationsMakeOnePanelRequest() throws Exception {
        register("user@example.com", PASSWORD, null);
        String token = lastToken();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var attempts = Stream.generate(() -> pool.submit(() -> {
                start.await();
                return confirm(token).andReturn().getResponse().getStatus();
            })).limit(2).toList();
            start.countDown();
            for (var attempt : attempts) assertEquals(200, attempt.get(15, TimeUnit.SECONDS));
        }
        assertEquals(1, subscriptions.count());
        verify(remote, times(1)).createBasicUser(anyString());
    }

    @ParameterizedTest
    @MethodSource("invalidRegistrations")
    void validatesRegistrationWithoutLeakingPassword(String body) throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_request"));
        assertEquals(0, accounts.count());
        verifyNoInteractions(sender, remote);
    }

    static Stream<String> invalidRegistrations() throws Exception {
        return Stream.of("{}", "{broken-json", payload("not-an-email", PASSWORD, null),
                payload("user@example.com", "short", null), payload("user@example.com", "a".repeat(73), null),
                payload("user@example.com", "я".repeat(37), null), payload("user@example.com", " ".repeat(12), null));
    }

    @Test
    void returnsJsonForRateLimits() throws Exception {
        doThrow(new tg.configshop.web.registration.WebAuthException(
                org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "rate_limit_exceeded", "Попробуйте позже."))
                .when(limits).register(anyString());
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(payload("user@example.com", PASSWORD, null)))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.error").value("rate_limit_exceeded"));
        assertEquals(0, accounts.count());
    }

    @Test
    void loginIssuesJwtAndProtectsCookieRotationAndLogoutFromCsrf() throws Exception {
        register("user@example.com", PASSWORD, null);
        login("user@example.com", PASSWORD).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("invalid_credentials"));
        confirm(lastToken()).andExpect(status().isOk());
        UUID accountId = users.findByEmailIgnoreCase("user@example.com").orElseThrow().getAccountId();
        when(clock.instant()).thenReturn(Instant.now());

        var login = login(" USER@example.com ", PASSWORD).andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(600))
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("SameSite=Lax")))
                .andExpect(cookie().httpOnly(REFRESH_COOKIE, true))
                .andExpect(cookie().secure(REFRESH_COOKIE, true))
                .andExpect(cookie().path(REFRESH_COOKIE, "/")).andReturn().getResponse();
        String accessToken = new ObjectMapper().readTree(login.getContentAsString()).get("accessToken").asText();
        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountId").value(accountId.toString()));
        Cookie first = login.getCookie(REFRESH_COOKIE);
        assertEquals(WebTokens.hash(first.getValue()), refreshTokens.findAll().getFirst().getTokenHash());
        mvc.perform(post("/api/auth/refresh").cookie(first)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout").cookie(first)).andExpect(status().isForbidden());
        mvc.perform(options("/api/auth/refresh").header(HttpHeaders.ORIGIN, "https://another.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, CSRF_HEADER))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));

        Cookie second = mvc.perform(post("/api/auth/refresh").header(CSRF_HEADER, "1").cookie(first)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer expired"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(REFRESH_COOKIE);
        assertNotEquals(first.getValue(), second.getValue());
        var original = refreshTokens.findByTokenHash(WebTokens.hash(first.getValue())).orElseThrow();
        var replacement = refreshTokens.findByTokenHash(WebTokens.hash(second.getValue())).orElseThrow();
        assertEquals(original.getFamilyId(), replacement.getFamilyId());
        assertEquals(original.getExpiresAt(), replacement.getExpiresAt());
        assertEquals(replacement.getId(), original.getReplacedById());
        mvc.perform(post("/api/auth/logout").header(CSRF_HEADER, "1").cookie(second)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer expired"))
                .andExpect(status().isNoContent()).andExpect(cookie().maxAge(REFRESH_COOKIE, 0));
        refresh(second).andExpect(status().isUnauthorized());
    }

    @Test
    void concurrentRefreshMakesOneReplacementAndRevokesItsFamilyOnReplay() throws Exception {
        register("user@example.com", PASSWORD, null);
        confirm(lastToken()).andExpect(status().isOk());
        Cookie first = loginCookie("user@example.com", PASSWORD);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var attempts = Stream.generate(() -> pool.submit(() -> {
                start.await();
                return refresh(first).andReturn().getResponse();
            })).limit(2).toList();
            start.countDown();
            var a = attempts.get(0).get(15, TimeUnit.SECONDS);
            var b = attempts.get(1).get(15, TimeUnit.SECONDS);
            assertEquals(List.of(200, 401), Stream.of(a.getStatus(), b.getStatus()).sorted().toList());
            Cookie replacement = (a.getStatus() == 200 ? a : b).getCookie(REFRESH_COOKIE);
            assertTrue(refreshTokens.findAll().stream().allMatch(token -> token.getRevokedAt() != null));
            assertEquals(2, refreshTokens.count());
            refresh(replacement).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void passwordResetIsOneTimeAndRevokesRefreshTokensAcrossDevices() throws Exception {
        register("user@example.com", PASSWORD, null);
        confirm(lastToken()).andExpect(status().isOk());
        Cookie first = loginCookie("user@example.com", PASSWORD);
        Cookie second = loginCookie("user@example.com", PASSWORD);
        String unknown = mvc.perform(postJson("/api/auth/forgot-password", Map.of("email", "unknown@example.com")))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String known = mvc.perform(postJson("/api/auth/forgot-password", Map.of("email", "user@example.com")))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        assertEquals(unknown, known);
        verify(sender, timeout(5000).times(2)).send(any(SimpleMailMessage.class));
        String oldToken = lastMailToken("reset-password");
        when(clock.instant()).thenReturn(NOW.plusSeconds(61));
        mvc.perform(postJson("/api/auth/forgot-password", Map.of("email", "user@example.com")))
                .andExpect(status().isAccepted());
        verify(sender, timeout(5000).times(3)).send(any(SimpleMailMessage.class));
        String newToken = lastMailToken("reset-password");
        assertEquals(WebTokens.hash(newToken), resets.findAll().getFirst().getTokenHash());

        String password = "new-test-password";
        mvc.perform(postJson("/api/auth/reset-password", Map.of("token", oldToken, "password", password)))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson("/api/auth/reset-password", Map.of("token", newToken, "password", password)))
                .andExpect(status().isNoContent());
        mvc.perform(postJson("/api/auth/reset-password", Map.of("token", newToken, "password", password)))
                .andExpect(status().isBadRequest());
        refresh(first).andExpect(status().isUnauthorized());
        refresh(second).andExpect(status().isUnauthorized());
        login("user@example.com", PASSWORD).andExpect(status().isUnauthorized());
        login("user@example.com", password).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void codeKeepsYoungerPayingAccountAndMovesDependentRecords(boolean telegramIsOlder) throws Exception {
        when(clock.instant()).thenReturn(Instant.now());
        var older = accounts.saveAndFlush(Account.builder().createdAt(NOW.minusSeconds(60)).build());
        var newer = accounts.saveAndFlush(Account.builder().createdAt(NOW).build());
        UUID keep = newer.getId();
        UUID move = older.getId();
        var telegramAccount = telegramIsOlder ? older : newer;
        var webAccount = telegramIsOlder ? newer : older;
        jdbc.update("INSERT INTO bot_users(telegram_id, account_id) VALUES (?, ?)", 42L, telegramAccount.getId());
        var webUser = verifiedWebUser(webAccount.getId(), "user@example.com");
        UUID telegramSubscription = subscriptions.saveAndFlush(RemnawaveSubscription.builder().account(telegramAccount)
                .remnawaveId(42L).build()).getId();
        UUID webSubscription = subscriptions.saveAndFlush(RemnawaveSubscription.builder().account(webAccount)
                .remnawaveId(43L).build()).getId();
        UUID movedSubscription = telegramIsOlder ? telegramSubscription : webSubscription;
        UUID keptSubscription = telegramIsOlder ? webSubscription : telegramSubscription;

        balances.adjustAsAdmin(keep, 100);
        UUID payment = jdbc.queryForObject("""
                INSERT INTO platega_payments(provider_payment_id, account_id, amount, currency, status, payment_method)
                VALUES ('payment-merge', ?, 200, 'RUB', 'CONFIRMED', 'SBPQR') RETURNING id
                """, UUID.class, keep);
        UUID topUp = jdbc.queryForObject("""
                INSERT INTO top_ups (account_id, value, top_up_source, platega_id)
                VALUES (?, 200, 'EXTERNAL', ?) RETURNING id
                """, UUID.class, keep, payment);
        UUID referralTopUp = jdbc.queryForObject("""
                INSERT INTO top_ups (account_id, value, top_up_source, referral_id, source_payment_id, referral_level)
                VALUES (?, 30, 'REFERRAL', ?, ?, 1) RETURNING id
                """, UUID.class, keep, keep, payment);
        UUID movedReferralTopUp = jdbc.queryForObject("""
                INSERT INTO top_ups (account_id, value, top_up_source, referral_id, source_payment_id, referral_level)
                VALUES (?, 25, 'REFERRAL', ?, ?, 1) RETURNING id
                """, UUID.class, move, keep, payment);
        UUID purchase = jdbc.queryForObject("""
                INSERT INTO purchases (account_id, remnawave_subscription_id, paid_amount, type, traffic_gb)
                VALUES (?, ?, 50, 'TRAFFIC', 10) RETURNING id
                """, UUID.class, move, movedSubscription);
        UUID withdrawal = jdbc.queryForObject("""
                INSERT INTO withdrawals (account_id, amount, status, type, requisites)
                VALUES (?, 40, 'IN_PROGRESS', 'CARD', 'test') RETURNING id
                """, UUID.class, move);
        jdbc.update("INSERT INTO balance_log (account_id, amount, type, top_up_id) VALUES (?, 200, 'TOP_UP_EXTERNAL', ?)", keep, topUp);
        jdbc.update("INSERT INTO balance_log (account_id, amount, type, top_up_id) VALUES (?, 30, 'TOP_UP_REFERRAL', ?)", keep, referralTopUp);
        jdbc.update("INSERT INTO balance_log (account_id, amount, type, top_up_id) VALUES (?, 25, 'TOP_UP_REFERRAL', ?)", move, movedReferralTopUp);
        jdbc.update("INSERT INTO balance_log (account_id, amount, type, purchase_id) VALUES (?, -50, 'TRAFFIC_PURCHASE', ?)", move, purchase);
        jdbc.update("INSERT INTO balance_log (account_id, amount, type, withdrawal_id) VALUES (?, -40, 'WITHDRAWAL', ?)", move, withdrawal);

        UUID parent = accounts.saveAndFlush(Account.builder().build()).getId();
        UUID otherParent = accounts.saveAndFlush(Account.builder().build()).getId();
        UUID child = accounts.saveAndFlush(Account.builder().build()).getId();
        jdbc.update("INSERT INTO referrals (referrer_id, referral_id) VALUES (?, ?), (?, ?), (?, ?)",
                parent, keep, otherParent, move, move, child);
        UUID promo = jdbc.queryForObject("""
                INSERT INTO promo_codes (code, access_days, current_uses, type, referrer_id)
                VALUES ('moved-code', 15, 2, 'REFERRAL', ?) RETURNING id
                """, UUID.class, move);
        jdbc.update("INSERT INTO promo_code_uses (promo_code_id, account_id) VALUES (?, ?), (?, ?)", promo, keep, promo, move);

        mvc.perform(post("/api/auth/link-telegram")).andExpect(status().isUnauthorized());
        var session = login("user@example.com", PASSWORD).andExpect(status().isOk()).andReturn().getResponse();
        String accessToken = new ObjectMapper().readTree(session.getContentAsString()).get("accessToken").asText();
        String code = codeFrom(accessToken);
        assertTrue(code.matches("[0-9]{6}"));
        assertNotEquals(code, jdbc.queryForObject("SELECT code_hash FROM web_telegram_links", String.class));

        enterCodeInBot(code);
        assertThrows(AccountLinkException.class, () -> telegramLinks.redeem(42L, code));
        assertFalse(accounts.existsById(move));
        assertEquals(keep, users.findById(webUser.getId()).orElseThrow().getAccountId());
        assertEquals(keep, telegramUsers.accountId(42L));
        assertEquals(keptSubscription, telegramUsers.subscriptionId(42L));
        assertEquals(1, subscriptions.findByAccount_IdOrderByCreatedAtAscIdAsc(keep).size());
        assertEquals(265, balances.balance(keep));
        assertEquals(keep, jdbc.queryForObject("SELECT account_id FROM platega_payments WHERE id = ?", UUID.class, payment));
        assertEquals(keep, jdbc.queryForObject("SELECT referral_id FROM top_ups WHERE id = ?", UUID.class, referralTopUp));
        assertEquals(move, jdbc.queryForObject("SELECT original_reward_account_id FROM top_ups WHERE id = ?", UUID.class, movedReferralTopUp));
        assertEquals(keep, jdbc.queryForObject("SELECT account_id FROM withdrawals WHERE id = ?", UUID.class, withdrawal));
        assertEquals(parent, jdbc.queryForObject("SELECT referrer_id FROM referrals WHERE referral_id = ?", UUID.class, keep));
        assertEquals(keep, jdbc.queryForObject("SELECT referrer_id FROM referrals WHERE referral_id = ?", UUID.class, child));
        assertEquals(keep, jdbc.queryForObject("SELECT referrer_id FROM promo_codes WHERE id = ?", UUID.class, promo));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM promo_code_uses WHERE promo_code_id = ?", Integer.class, promo));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM web_telegram_links", Integer.class));
        var refreshed = refresh(session.getCookie(REFRESH_COOKIE)).andExpect(status().isOk()).andReturn().getResponse();
        String newToken = new ObjectMapper().readTree(refreshed.getContentAsString()).get("accessToken").asText();
        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + newToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountId").value(keep.toString()));
        mvc.perform(get("/api/me/dashboard").header(HttpHeaders.AUTHORIZATION, "Bearer " + newToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(265))
                .andExpect(jsonPath("$.telegramLinked").value(true))
                .andExpect(jsonPath("$.subscriptions.length()").value(1))
                .andExpect(jsonPath("$.subscriptions[0].id").value(keptSubscription.toString()))
                .andExpect(jsonPath("$.mergeStatus").value("PENDING"));
        mvc.perform(post("/api/auth/link-telegram").header(HttpHeaders.AUTHORIZATION, "Bearer " + newToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("telegram_already_linked"))
                .andExpect(jsonPath("$.message").value("Telegram уже подключён к этому аккаунту."));
        assertEquals("telegram_already_linked", assertThrows(AccountLinkException.class,
                () -> telegramLinks.issue(webUser.getId())).getError());
        verifyNoInteractions(remote, scheduler, sender);
    }

    @Test
    void botKeysOnlyAuthorizeSubscriptionChecks() throws Exception {
        String path = "/internal/v1/subscription/5000000000";
        mvc.perform(get(path)).andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "ApiKey"));
        mvc.perform(get("/internal/v1/subscription/0").header("X-API-Key", "pdf-key"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(path).header("X-API-Key", "invalid")).andExpect(status().isUnauthorized());
        mvc.perform(get(path).header("X-API-Key", "ocr-key", "pdf-key")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").header("X-API-Key", "ocr-key")).andExpect(status().isUnauthorized());
        mvc.perform(get(path).header("X-API-Key", "ocr-key"))
                .andExpect(status().isOk()).andExpect(content().string("{\"active\":false}"));
        assertEquals(0, accounts.count());
        verifyNoInteractions(remote);
    }

    @Test
    void botSeesTrialAndExpiryWithoutCaching() throws Exception {
        var account = accounts.saveAndFlush(Account.builder().build());
        jdbc.update("INSERT INTO bot_users(telegram_id, account_id) VALUES (?, ?)", 5000000000L, account.getId());
        String path = "/internal/v1/subscription/5000000000";
        mvc.perform(get(path).header("X-API-Key", "pdf-key"))
                .andExpect(status().isOk()).andExpect(content().string("{\"active\":false}"));
        verifyNoInteractions(remote);

        var trial = registration.createTrialSubscription(account.getId());
        var ref = subscriptions.findById(trial.id()).orElseThrow().remnawaveRef();
        when(remote.getUser(ref)).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return RemnawaveUserResponse.builder().id(ref.id()).expireAt(Instant.now().plusSeconds(3600)).build();
        }).thenReturn(RemnawaveUserResponse.builder().id(ref.id()).expireAt(Instant.EPOCH).build());
        mvc.perform(get(path).header("X-API-Key", "pdf-key"))
                .andExpect(status().isOk()).andExpect(content().string("{\"active\":true}"));
        mvc.perform(get(path).header("X-API-Key", "pdf-key"))
                .andExpect(status().isOk()).andExpect(content().string("{\"active\":false}"));
        verify(remote, times(2)).getUser(ref);
    }

    @Test
    void botIgnoresArchivedSubscriptionsAndDistinguishesPanelFailureFromExpiry() throws Exception {
        var account = accounts.saveAndFlush(Account.builder().build());
        jdbc.update("INSERT INTO bot_users(telegram_id, account_id) VALUES (?, ?)", 42L, account.getId());
        subscriptions.saveAndFlush(RemnawaveSubscription.builder().account(account)
                .remnawaveId(1L).archived(true).build());
        String path = "/internal/v1/subscription/42";
        mvc.perform(get(path).header("X-API-Key", "ocr-key"))
                .andExpect(status().isOk()).andExpect(content().string("{\"active\":false}"));
        verifyNoInteractions(remote);

        var current = subscriptions.saveAndFlush(RemnawaveSubscription.builder().account(account)
                .remnawaveId(2L).build());
        when(remote.getUser(current.remnawaveRef())).thenThrow(new ResourceAccessException("timeout"));
        mvc.perform(get(path).header("X-API-Key", "ocr-key"))
                .andExpect(status().isServiceUnavailable()).andExpect(content().string(""));
        verify(remote).getUser(current.remnawaveRef());
    }

    @Test
    void onlyReturnsOwnedSubscriptionAndKeepsDashboardAvailableWhenRemnawaveFails() throws Exception {
        when(clock.instant()).thenReturn(Instant.now());
        var account = accounts.saveAndFlush(Account.builder().build());
        var otherAccount = accounts.saveAndFlush(Account.builder().build());
        var owned = subscriptions.saveAndFlush(RemnawaveSubscription.builder().account(account)
                .remnawaveId(10L).remnawaveUuid(UUID.randomUUID().toString()).build());
        var foreign = subscriptions.saveAndFlush(RemnawaveSubscription.builder().account(otherAccount)
                .remnawaveId(20L).remnawaveUuid(UUID.randomUUID().toString()).build());
        verifiedWebUser(account.getId(), "dashboard@example.com");
        var session = login("dashboard@example.com", PASSWORD).andExpect(status().isOk()).andReturn().getResponse();
        var authorization = "Bearer " + new ObjectMapper().readTree(session.getContentAsString()).get("accessToken").asText();
        String detailsPath = "/api/me/subscriptions/" + owned.getId();

        mvc.perform(get("/api/me/dashboard")).andExpect(status().isUnauthorized());
        mvc.perform(get(detailsPath)).andExpect(status().isUnauthorized());
        for (UUID id : List.of(foreign.getId(), UUID.randomUUID())) {
            mvc.perform(get("/api/me/subscriptions/" + id).header(HttpHeaders.AUTHORIZATION, authorization))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("subscription_not_found"));
        }
        verifyNoInteractions(remote);

        long gigabyte = 1024L * 1024 * 1024;
        when(remote.getUser(owned.remnawaveRef())).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive(),
                    "Remnawave must be called outside a database transaction");
            throw new ResourceAccessException("timeout");
        })
                .thenReturn(RemnawaveUserResponse.builder().id(10L).expireAt(Instant.now().plusSeconds(86400))
                        .trafficLimitBytes(10 * gigabyte).userTraffic(new UserTraffic(2 * gigabyte, 2 * gigabyte))
                        .subscriptionUrl("https://example.com/sub").build());
        mvc.perform(get(detailsPath).header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.error").value("subscription_unavailable"));
        mvc.perform(get("/api/me/dashboard").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isOk()).andExpect(jsonPath("$.telegramLinked").value(false))
                .andExpect(jsonPath("$.telegramBotUrl").value("https://t.me/test"))
                .andExpect(jsonPath("$.subscriptions[0].id").value(owned.getId().toString()));
        mvc.perform(get(detailsPath).header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.trafficLimitGb").value(10.0))
                .andExpect(jsonPath("$.usedTrafficGb").value(2.0))
                .andExpect(jsonPath("$.connectionUrl").value("https://example.com/sub"));
    }

    @Test
    void reissuesOnlyAnOwnedCurrentLinkAndRecoversAfterLostResponse() throws Exception {
        when(clock.instant()).thenReturn(Instant.now());
        var account = accounts.saveAndFlush(Account.builder().build());
        var other = accounts.saveAndFlush(Account.builder().build());
        var owned = subscriptions.saveAndFlush(RemnawaveSubscription.builder().account(account)
                .remnawaveId(10L).remnawaveUuid("panel-user").shortId("old").build());
        var foreign = subscriptions.saveAndFlush(RemnawaveSubscription.builder().account(other)
                .remnawaveId(20L).remnawaveUuid("other").build());
        var user = verifiedWebUser(account.getId(), "rotate@example.com");
        var auth = authorization(user.getEmail());
        var path = "/api/me/subscriptions/" + owned.getId();
        var reissue = path + "/reissue-link";
        var expiry = Instant.now().plusSeconds(86400);
        var old = RemnawaveUserResponse.builder().id(10L).uuid("panel-user").expireAt(expiry).hwidDeviceLimit(0)
                .shortUuid("old").subscriptionUrl("https://example.net/old").build();
        var updated = RemnawaveUserResponse.builder().id(10L).uuid("panel-user").expireAt(expiry).hwidDeviceLimit(0)
                .shortUuid("new").subscriptionUrl("https://example.net/new").build();
        var recovered = RemnawaveUserResponse.builder().id(10L).uuid("panel-user").expireAt(expiry).hwidDeviceLimit(0)
                .shortUuid("final").subscriptionUrl("https://example.net/final").build();

        mvc.perform(post(reissue)).andExpect(status().isUnauthorized());
        mvc.perform(postJson(reissue, Map.of()).header(HttpHeaders.AUTHORIZATION, auth)).andExpect(status().isBadRequest());
        mvc.perform(postJson("/api/me/subscriptions/" + foreign.getId() + "/reissue-link",
                Map.of("linkVersion", "a".repeat(43))).header(HttpHeaders.AUTHORIZATION, auth)).andExpect(status().isNotFound());
        verifyNoInteractions(remote);

        when(remote.getUser(owned.remnawaveRef())).thenReturn(old, old, updated, updated, recovered);
        when(remote.revokeSubscription(owned.remnawaveRef())).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return updated;
        }).thenThrow(new ResourceAccessException("timeout"));

        var details = mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk()).andReturn().getResponse();
        var version = new ObjectMapper().readTree(details.getContentAsString()).get("linkVersion").asText();
        var request = Map.of("linkVersion", version);
        var response = mvc.perform(postJson(reissue, request).header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.connectionUrl").value(updated.subscriptionUrl()))
                .andReturn().getResponse();
        assertEquals("new", subscriptions.findById(owned.getId()).orElseThrow().getShortId());
        mvc.perform(postJson(reissue, request).header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("link_changed"));
        verify(remote).revokeSubscription(owned.remnawaveRef());

        var next = new ObjectMapper().readTree(response.getContentAsString()).get("linkVersion").asText();
        mvc.perform(postJson(reissue, Map.of("linkVersion", next)).header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.connectionUrl").value(recovered.subscriptionUrl()));
        assertEquals("final", subscriptions.findById(owned.getId()).orElseThrow().getShortId());
        verify(remote, times(2)).revokeSubscription(owned.remnawaveRef());
    }

    @Test
    void supportChatExchangesPrivatePhotosAndSurvivesAccountMerge() throws Exception {
        when(clock.instant()).thenReturn(Instant.now());
        UUID telegramAccount = accounts.saveAndFlush(Account.builder().build()).getId();
        UUID customerAccount = accounts.saveAndFlush(Account.builder().build()).getId();
        UUID otherAccount = accounts.saveAndFlush(Account.builder().build()).getId();
        jdbc.update("UPDATE accounts SET created_at = created_at - interval '1 day' WHERE id = ?", telegramAccount);
        jdbc.update("INSERT INTO bot_users(telegram_id, account_id) VALUES (?, ?)", 42L, telegramAccount);
        var customer = verifiedWebUser(customerAccount, "support-client@example.com");
        var operator = verifiedWebUser(accounts.saveAndFlush(Account.builder().build()).getId(), "support-operator@example.com");
        var other = verifiedWebUser(otherAccount, "support-other@example.com");
        String customerToken = authorization(customer.getEmail());
        String adminToken = authorization(operator.getEmail());
        String otherToken = authorization(other.getEmail());
        String clientMessages = "/api/me/support/messages";
        String adminList = "/api/admin/support/chats";
        String adminMessages = adminList + "/" + customerAccount + "/messages";

        mvc.perform(get(clientMessages)).andExpect(status().isUnauthorized());
        mvc.perform(get(adminList).header(HttpHeaders.AUTHORIZATION, customerToken)).andExpect(status().isForbidden());
        mvc.perform(multipart(adminMessages).param("requestId", UUID.randomUUID().toString()).param("text", "Hello")
                .header(HttpHeaders.AUTHORIZATION, customerToken)).andExpect(status().isForbidden());
        mvc.perform(multipart(clientMessages).file(new MockMultipartFile("photo", "fake.png", "image/png", new byte[]{1, 2}))
                .param("requestId", UUID.randomUUID().toString()).header(HttpHeaders.AUTHORIZATION, customerToken))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_photo"));

        var png = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(new BufferedImage(12, 12, BufferedImage.TYPE_INT_RGB), "png", png));
        byte[] image = png.toByteArray();
        var photo = new MockMultipartFile("photo", "screen.png", "image/png", image);
        String requestId = UUID.randomUUID().toString();
        var firstResponse = mvc.perform(multipart(clientMessages).file(photo).param("requestId", requestId)
                        .param("text", "Проверьте оплату").header(HttpHeaders.AUTHORIZATION, customerToken))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.sender").value("CUSTOMER"))
                .andExpect(jsonPath("$.hasPhoto").value(true)).andReturn().getResponse();
        String message = new ObjectMapper().readTree(firstResponse.getContentAsString()).get("id").asText();
        mvc.perform(multipart(clientMessages).file(photo).param("requestId", requestId)
                        .param("text", "Проверьте оплату").header(HttpHeaders.AUTHORIZATION, customerToken))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(message));
        try (var files = Files.list(supportPhotos)) {
            assertEquals(1, files.count());
        }

        mvc.perform(get(adminList).param("search", "support-client").param("awaitingReply", "true")
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].accountId").value(customerAccount.toString()))
                .andExpect(jsonPath("$.items[0].preview").value("Проверьте оплату"));
        mvc.perform(get(clientMessages).header(HttpHeaders.AUTHORIZATION, otherToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(clientMessages + "/" + message + "/photo").header(HttpHeaders.AUTHORIZATION, otherToken))
                .andExpect(status().isNotFound());
        mvc.perform(get(adminList + "/" + otherAccount + "/messages/" + message + "/photo")
                        .header(HttpHeaders.AUTHORIZATION, adminToken)).andExpect(status().isNotFound());
        mvc.perform(get(adminMessages + "/" + message + "/photo").header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")).andExpect(content().bytes(image));

        var replyResponse = mvc.perform(multipart(adminMessages).file(photo).param("requestId", UUID.randomUUID().toString())
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.sender").value("SUPPORT")).andReturn().getResponse();
        String reply = new ObjectMapper().readTree(replyResponse.getContentAsString()).get("id").asText();
        mvc.perform(get(adminMessages).param("before", reply).header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(message));
        mvc.perform(get(adminList).param("awaitingReply", "true").header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());

        assertEquals(telegramAccount, telegramLinks.redeem(42L, telegramLinks.issue(customer.getId()).code()));
        String mergedToken = authorization(customer.getEmail());
        mvc.perform(get(clientMessages).header(HttpHeaders.AUTHORIZATION, mergedToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(message)).andExpect(jsonPath("$.items[1].id").value(reply));
        mvc.perform(get(clientMessages + "/" + reply + "/photo").header(HttpHeaders.AUTHORIZATION, mergedToken))
                .andExpect(status().isOk()).andExpect(content().bytes(image));
    }

    @Test
    void codeExpiresAndOnlyOneTelegramProfileCanRedeemAReplacement() throws Exception {
        UUID webAccount = accounts.saveAndFlush(Account.builder().build()).getId();
        var webUser = verifiedWebUser(webAccount, "user@example.com");
        UUID firstBot = accounts.saveAndFlush(Account.builder().build()).getId();
        UUID secondBot = accounts.saveAndFlush(Account.builder().build()).getId();
        jdbc.update("INSERT INTO bot_users(telegram_id, account_id) VALUES (?, ?), (?, ?)", 42L, firstBot, 43L, secondBot);
        String first = telegramLinks.issue(webUser.getId()).code();
        String second = telegramLinks.issue(webUser.getId()).code();
        assertNotEquals(first, second);
        assertThrows(AccountLinkException.class, () -> telegramLinks.redeem(42L, first));
        when(clock.instant()).thenReturn(NOW.plusSeconds(300));
        assertThrows(AccountLinkException.class, () -> telegramLinks.redeem(42L, second));
        String current = telegramLinks.issue(webUser.getId()).code();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var attempts = Stream.of(42L, 43L).map(id -> pool.submit(() -> {
                start.await();
                try {
                    telegramLinks.redeem(id, current);
                    return true;
                } catch (AccountLinkException e) {
                    assertEquals("invalid_telegram_code", e.getError());
                    return false;
                }
            })).toList();
            start.countDown();
            assertNotEquals(attempts.get(0).get(15, TimeUnit.SECONDS), attempts.get(1).get(15, TimeUnit.SECONDS));
        }
        assertEquals(2, accounts.count());
    }

    @Test
    void mergingAccountsDropsSelfReferralAndKeepsDescendants() {
        UUID keep = accounts.saveAndFlush(Account.builder().createdAt(NOW.minusSeconds(1)).build()).getId();
        UUID move = accounts.saveAndFlush(Account.builder().createdAt(NOW).build()).getId();
        UUID descendant = accounts.saveAndFlush(Account.builder().build()).getId();
        var web = verifiedWebUser(move, "user@example.com");
        jdbc.update("INSERT INTO bot_users(telegram_id, account_id) VALUES (?, ?)", 42L, keep);
        jdbc.update("INSERT INTO referrals (referrer_id, referral_id) VALUES (?, ?), (?, ?)", keep, move, move, descendant);
        assertEquals(keep, telegramLinks.redeem(42L, telegramLinks.issue(web.getId()).code()));
        assertEquals(1, referralRepository.count());
        assertEquals(keep, jdbc.queryForObject("SELECT referrer_id FROM referrals WHERE referral_id = ?", UUID.class, descendant));
    }

    @Test
    void referralDashboardAndPendingWithdrawalsAreScopedToTheAuthenticatedAccount() throws Exception {
        when(clock.instant()).thenReturn(Instant.now());
        var owner = accounts.saveAndFlush(Account.builder().build());
        var member = accounts.saveAndFlush(Account.builder().build());
        verifiedWebUser(owner.getId(), "owner@example.com");
        verifiedWebUser(member.getId(), "member@example.com");
        var auth = authorization("owner@example.com");
        var other = authorization("member@example.com");
        String path = "/api/me/withdrawals";
        mvc.perform(get("/api/me/referrals")).andExpect(status().isUnauthorized());
        mvc.perform(get(path).param("status", "IN_PROGRESS")).andExpect(status().isUnauthorized());
        mvc.perform(postJson("/api/me/referrals/codes", Map.of("code", "friends")).header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.code").value("FRIENDS"));
        jdbc.update("INSERT INTO referrals(referrer_id, referral_id) VALUES (?, ?)", owner.getId(), member.getId());
        balances.credit(tg.configshop.model.TopUp.builder().account(owner).value(3000L)
                .topUpSource(tg.configshop.constants.TopUpSource.REFERRAL).referral(member).build());
        mvc.perform(get("/api/me/referrals").header(HttpHeaders.AUTHORIZATION, auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.levels.length()").value(3)).andExpect(jsonPath("$.levels[0].count").value(1))
                .andExpect(jsonPath("$.levels[0].earned").value(3000)).andExpect(jsonPath("$.availableAmount").value(3000))
                .andExpect(jsonPath("$.codes[0].activations").value(0))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString(member.getId().toString()))));

        var mapper = new ObjectMapper();
        var request = new LinkedHashMap<String, Object>();
        request.put("requestId", UUID.randomUUID().toString());
        request.put("amount", 1000);
        request.put("wallet", "T" + "1".repeat(33));
        var ids = new java.util.ArrayList<String>();
        for (int i = 0; i < 3; i++) {
            if (i == 2) request.put("requestId", UUID.randomUUID().toString());
            var response = mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, auth)
                            .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(request)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                    .andExpect(jsonPath("$.requisites").doesNotExist()).andReturn().getResponse();
            ids.add(mapper.readTree(response.getContentAsString()).get("id").asText());
        }
        assertEquals(ids.getFirst(), ids.get(1));
        assertEquals(1000, balances.balance(owner.getId()));
        mvc.perform(get(path).param("status", "IN_PROGRESS").header(HttpHeaders.AUTHORIZATION, other))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(path).param("status", "IN_PROGRESS").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        withdrawals.approveWithdrawal(ids.getFirst());
        mvc.perform(get(path).param("status", "IN_PROGRESS").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(ids.getLast()));
        withdrawals.rejectWithdrawal(ids.getLast());
        mvc.perform(get(path).param("status", "IN_PROGRESS").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(jsonPath("$.length()").value(0));
        assertEquals(2000, balances.balance(owner.getId()));
        mvc.perform(get("/api/me/operations").header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(jsonPath("$.items[0].type").value("WITHDRAWAL_REJECT"))
                .andExpect(jsonPath("$.items[0].withdrawalId").value(ids.getLast()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void telegramStartActivatesOnlyAfterConsentAndIgnoresOldNumericLinks(boolean advertising) throws Exception {
        var owner = accounts.saveAndFlush(Account.builder().build());
        if (advertising) {
            promoCodes.saveAndFlush(PromoCode.builder().code("FRIENDS").accessDays(15)
                    .type(PromoCodeType.ADVERTISING).build());
        } else {
            referrals.createReferralCode(owner.getId(), "FRIENDS");
        }
        var user = new User(42L, "Test", false);
        var message = mock(Message.class);
        when(message.getFrom()).thenReturn(user);
        when(message.getChatId()).thenReturn(42L);
        when(message.hasText()).thenReturn(true);
        when(message.getText()).thenReturn("/start FRIENDS");
        var panelUser = RemnawaveUserResponse.builder().id(987L).uuid("tg-uuid").shortUuid("tg-short")
                .expireAt(Instant.now().plusSeconds(432000)).build();
        when(remote.createBasicUser("42", 42L)).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return panelUser;
        });
        when(remote.getUser(any())).thenReturn(panelUser);
        messageHandler.answerMessage(message, telegram);
        var sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegram).execute(sent.capture());
        var buttons = (org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup) sent.getValue().getReplyMarkup();
        String consent = buttons.getKeyboard().getFirst().getFirst().getCallbackData();
        assertTrue(consent.endsWith(":FRIENDS"));
        assertEquals(0, referralRepository.count());
        assertEquals(0, subscriptions.count());
        var query = new CallbackQuery();
        query.setFrom(user);
        query.setMessage(message);
        query.setData(consent);
        callbackHandler.processCallbackQuery(query, telegram);
        callbackHandler.processCallbackQuery(query, telegram);
        when(message.getText()).thenReturn("/start 7654321");
        messageHandler.answerMessage(message, telegram);
        verify(telegram, times(3)).execute(sent.capture());
        assertEquals(advertising ? 0 : 1, sent.getAllValues().stream()
                .filter(m -> m.getText().contains("реферальный промокод")).count());
        assertEquals(advertising ? 0 : 1, referralRepository.count());
        assertEquals(1, subscriptions.count());
        assertEquals(15, jdbc.queryForObject("SELECT days FROM subscription_changes", Integer.class));
        assertEquals(advertising ? null : owner.getId(), referrals.getReferrerId(telegramUsers.accountId(42L)).orElse(null));
    }

    @Test
    void mainMenuHidesWebsiteButtonAfterLinking() {
        UUID telegramAccount = accounts.saveAndFlush(Account.builder().build()).getId();
        UUID webAccount = accounts.saveAndFlush(Account.builder().build()).getId();
        jdbc.update("INSERT INTO bot_users(telegram_id, account_id) VALUES (?, ?)", 42L, telegramAccount);
        var web = verifiedWebUser(webAccount, "user@example.com");
        var user = new User(42L, "Test", false);

        assertTrue(hasConnectWebsiteButton(user));
        telegramLinks.redeem(42L, telegramLinks.issue(web.getId()).code());
        assertFalse(hasConnectWebsiteButton(user));
    }

    private boolean hasConnectWebsiteButton(User user) {
        return startMenu.getMessage(user, null).inlineKeyboard().getKeyboard().stream()
                .flatMap(Collection::stream)
                .anyMatch(button -> CallbackName.CONNECT_WEBSITE.getCallbackName().equals(button.getCallbackData()));
    }

    private WebUser verifiedWebUser(UUID accountId, String email) {
        return users.saveAndFlush(WebUser.builder().accountId(accountId).email(email)
                .passwordHash(passwordEncoder.encode(PASSWORD)).emailVerifiedAt(NOW).build());
    }

    private void enterCodeInBot(String code) throws Exception {
        var from = new User(42L, "Test", false);
        var message = mock(Message.class);
        when(message.getChatId()).thenReturn(42L);
        when(message.getFrom()).thenReturn(from);
        when(message.getText()).thenReturn(code);
        when(message.hasText()).thenReturn(true);
        var query = new CallbackQuery();
        query.setId("connect-website");
        query.setFrom(from);
        query.setMessage(message);
        query.setData(CallbackName.CONNECT_WEBSITE.getCallbackName());
        callbackHandler.processCallbackQuery(query, telegram);
        messageHandler.answerMessage(message, telegram);
        var sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegram, times(2)).execute(sent.capture());
        assertTrue(sent.getAllValues().getFirst().getText().contains("шестизначный код"));
        assertEquals("Сайт и Telegram привязаны к одному аккаунту.", sent.getValue().getText());
    }

    private String codeFrom(String bearer) throws Exception {
        var response = mvc.perform(post("/api/auth/link-telegram").header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new ObjectMapper().readTree(response.getContentAsString()).get("code").asText();
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(postJson("/api/auth/login", Map.of("email", email, "password", password)));
    }

    private String authorization(String email) throws Exception {
        var response = login(email, PASSWORD).andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + new ObjectMapper().readTree(response.getContentAsString()).get("accessToken").asText();
    }

    private Cookie loginCookie(String email, String password) throws Exception {
        return login(email, password).andExpect(status().isOk()).andReturn().getResponse().getCookie(REFRESH_COOKIE);
    }

    private ResultActions refresh(Cookie token) throws Exception {
        return mvc.perform(post("/api/auth/refresh").header(CSRF_HEADER, "1").cookie(token));
    }

    private MockHttpServletRequestBuilder postJson(String path, Map<String, String> body) throws Exception {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(new ObjectMapper().writeValueAsString(body));
    }

    private void register(String email, String password, String referralCode) throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(payload(email, password, referralCode)))
                .andExpect(status().isCreated());
    }

    private org.springframework.test.web.servlet.ResultActions confirm(String token) throws Exception {
        return mvc.perform(post("/api/auth/confirm-email").contentType(MediaType.APPLICATION_JSON)
                .content(new ObjectMapper().writeValueAsString(Map.of("token", token))));
    }

    private org.springframework.test.web.servlet.ResultActions resend(String email) throws Exception {
        return mvc.perform(post("/api/auth/resend-confirmation").contentType(MediaType.APPLICATION_JSON)
                .content(new ObjectMapper().writeValueAsString(Map.of("email", email))));
    }

    private String lastToken() {
        return lastMailToken("confirm-email");
    }

    private String lastMailToken(String path) {
        var messages = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender, atLeastOnce()).send(messages.capture());
        var message = messages.getAllValues().getLast();
        assertEquals("noreply@example.com", message.getFrom());
        var matcher = Pattern.compile("https://example.com/" + path + "#token=(" + WebTokens.FORMAT + ")")
                .matcher(message.getText());
        assertTrue(matcher.find());
        return matcher.group(1);
    }

    private static String payload(String email, String password, String referralCode) throws Exception {
        var data = new LinkedHashMap<String, Object>();
        data.put("email", email);
        data.put("password", password);
        data.put("referralCode", referralCode);
        return new ObjectMapper().writeValueAsString(data);
    }
}
