package tg.configshop.services;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tg.configshop.dto.RemnawaveLimitedWebhookEvent;
import tg.configshop.external_api.remnawave.RemnawaveClient;
import tg.configshop.external_api.remnawave.RemnawaveUserRef;
import tg.configshop.external_api.remnawave.config.RemnawaveApiVersion;
import tg.configshop.external_api.remnawave.dto.squads.InternalSquad;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserResponse;
import tg.configshop.external_api.remnawave.dto.user.UserTraffic;
import tg.configshop.model.RemnawaveSubscription;
import tg.configshop.repositories.RemnawaveSubscriptionRepository;
import tg.configshop.services.impl.ExternalTrafficServiceImpl;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RemnawaveTrafficTest {
    private final RemnawaveSubscriptionRepository repository = mock(RemnawaveSubscriptionRepository.class);
    private final RemnawaveClient client = mock(RemnawaveClient.class);
    private final RemnawaveSubscription user = RemnawaveSubscription.builder().id(new java.util.UUID(0,736)).remnawaveUuid("uuid").remnawaveId(123L).build();

    @Test
    void handlesV3WebhookById() {
        when(repository.findByRemnawaveId(123L)).thenReturn(Optional.of(user));
        reachedLimit();
        service(3).handleLimitedWebhook(event(new RemnawaveUserRef(null, 123L)));
        verify(client).updateTrafficLimitAndInternalSquads(user.remnawaveRef(), 2000L, List.of("limited"));
        verify(repository, never()).findByRemnawaveUuid(any());
    }

    @Test
    void handlesLegacyWebhookAfterSwitchToV3UsingStoredId() {
        when(repository.findByRemnawaveUuid("uuid")).thenReturn(Optional.of(user));
        reachedLimit();
        service(3).handleLimitedWebhook(event(new RemnawaveUserRef("uuid", null)));
        verify(client).updateTrafficLimitAndInternalSquads(user.remnawaveRef(), 2000L, List.of("limited"));
    }

    @Test
    void fallsBackToUuidBeforeBackfillInV2() {
        user.setRemnawaveId(null);
        when(repository.findByRemnawaveId(123L)).thenReturn(Optional.empty());
        when(repository.findByRemnawaveUuid("uuid")).thenReturn(Optional.of(user));
        reachedLimit();
        service(2).handleLimitedWebhook(event(new RemnawaveUserRef("uuid", 123L)));
        verify(client).updateTrafficLimitAndInternalSquads(user.remnawaveRef(), 2000L, List.of("limited"));
    }

    @Test
    void rejectsConflictingUuidEvenWhenIdIsFound() {
        when(repository.findByRemnawaveId(123L)).thenReturn(Optional.of(user));
        assertThrows(IllegalStateException.class,
                () -> service(3).handleLimitedWebhook(event(new RemnawaveUserRef("another-uuid", 123L))));
        verifyNoInteractions(client);
    }

    @Test
    void rejectsConflictingIdWhenFallingBackToUuid() {
        when(repository.findByRemnawaveId(999L)).thenReturn(Optional.empty());
        when(repository.findByRemnawaveUuid("uuid")).thenReturn(Optional.of(user));
        assertThrows(IllegalStateException.class,
                () -> service(2).handleLimitedWebhook(event(new RemnawaveUserRef("uuid", 999L))));
        verifyNoInteractions(client);
    }

    @Test
    void trafficPurchaseUsesIdLookupAndPreservesCalculationAndCallOrder() {
        when(repository.findByRemnawaveId(123L)).thenReturn(Optional.of(user));
        when(client.getUser(user.remnawaveRef())).thenReturn(RemnawaveUserResponse.builder()
                .trafficLimitBytes(5000L).userTraffic(new UserTraffic(1000L, 1000L))
                .activeInternalSquads(List.of(new InternalSquad("limited", "limited"))).build());
        service(3).applyTrafficPurchase(user.remnawaveRef(), 10);
        var order = inOrder(client);
        order.verify(client).getUser(user.remnawaveRef());
        order.verify(client).resetUserTraffic(user.remnawaveRef());
        order.verify(client).updateTrafficLimitAndInternalSquads(user.remnawaveRef(),
                4000L + 10L * 1024 * 1024 * 1024, List.of("whitelist"));
    }

    @Test
    void ignoresLimitedWebhookAfterTrafficPurchase() {
        when(repository.findByRemnawaveId(123L)).thenReturn(Optional.of(user));
        when(client.getUser(user.remnawaveRef())).thenReturn(RemnawaveUserResponse.builder()
                .trafficLimitBytes(10L * 1024 * 1024 * 1024).userTraffic(new UserTraffic(0L, 1000L)).build());
        service(3).handleLimitedWebhook(event(user.remnawaveRef()));
        verify(client, never()).updateTrafficLimitAndInternalSquads(any(), any(), any());
    }

    @Test
    void ignoresLateLimitedWebhookDuringMergeAndAfterArchival() {
        when(repository.findByRemnawaveId(123L)).thenReturn(Optional.of(user));
        when(repository.webhookBlocked(user.getId())).thenReturn(true);
        var traffic = service(3);
        traffic.handleLimitedWebhook(event(user.remnawaveRef()));
        user.setArchived(true);
        traffic.handleLimitedWebhook(event(user.remnawaveRef()));
        verifyNoInteractions(client);
    }

    private void reachedLimit() {
        when(client.getUser(user.remnawaveRef())).thenReturn(RemnawaveUserResponse.builder()
                .trafficLimitBytes(1000L).userTraffic(new UserTraffic(1000L, 1000L))
                .activeInternalSquads(List.of(new InternalSquad("whitelist", "whitelist"))).build());
    }

    private ExternalTrafficServiceImpl service(int version) {
        var service = new ExternalTrafficServiceImpl(repository, client, new RemnawaveApiVersion(version), new TrafficLocks());
        ReflectionTestUtils.setField(service, "whitelistSquadUuid", "whitelist");
        ReflectionTestUtils.setField(service, "trafficLimitSquadUuid", "limited");
        ReflectionTestUtils.setField(service, "limitGraceBytes", 1000L);
        return service;
    }

    private RemnawaveLimitedWebhookEvent event(RemnawaveUserRef ref) {
        return new RemnawaveLimitedWebhookEvent("user.limited", ref, 1000L, 1000L, List.of("whitelist"));
    }
}
