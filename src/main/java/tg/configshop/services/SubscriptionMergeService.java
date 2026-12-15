package tg.configshop.services;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tg.configshop.external_api.remnawave.RemnawaveClient;
import tg.configshop.external_api.remnawave.config.RemnawaveApiVersion;
import tg.configshop.external_api.remnawave.dto.user.RemnawaveUserResponse;
import tg.configshop.model.RemnawaveSubscription;
import tg.configshop.quartz.services.SchedulerService;
import tg.configshop.repositories.RemnawaveSubscriptionRepository;
import tg.configshop.repositories.SubscriptionMergeRepository;
import tg.configshop.repositories.SubscriptionMergeRepository.Job;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class SubscriptionMergeService {
    private final SubscriptionMergeRepository merges;
    private final RemnawaveSubscriptionRepository subscriptions;
    private final RemnawaveClient panel;
    private final RemnawaveApiVersion apiVersion;
    private final ExternalTrafficService traffic;
    private final TrafficLocks locks;
    private final SchedulerService reminders;

    @Scheduled(fixedDelayString = "${subscriptions.merges.interval:3s}")
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void processPending() {
        for (int i = 0; i < 10; i++) {
            var job = merges.claim().orElse(null);
            if (job == null) return;
            try {
                locks.withPair(job.sourceId(), job.targetId(), () -> process(job));
            } catch (RuntimeException e) {
                String status = merges.retry(job.sourceId());
                log.warn("Subscription merge {} remains {} after {}", job.sourceId(), status, e.getClass().getSimpleName());
                if (status.equals("REVIEW")) log.error("Subscription merge {} needs review", job.sourceId());
            }
        }
    }

    private void process(Job job) {
        var source = subscriptions.findById(job.sourceId()).orElseThrow();
        var target = job.targetId() == null ? null : subscriptions.findById(job.targetId()).orElseThrow();
        if (!source.isArchived() || target != null && (target.isArchived()
                || !source.getAccount().getId().equals(target.getAccount().getId()))) {
            throw new IllegalStateException("Invalid merge participants");
        }

        Instant expiry = job.targetExpiry() == null ? null : job.targetExpiry().toInstant();
        if (!job.status().equals("APPLIED")) {
            var secondary = read(source);
            if (job.combine()) {
                var primary = read(target);
                if (primary.id() != null && primary.id().equals(secondary.id())
                        || primary.uuid() != null && primary.uuid().equals(secondary.uuid())) {
                    throw new IllegalStateException("Merge references the same remote user twice");
                }
                var before = state(primary);
                State goal;
                if (job.status().equals("PENDING")) {
                    goal = calculate(primary, secondary, Instant.now().truncatedTo(ChronoUnit.MILLIS));
                    merges.prepare(job.sourceId(), before.expiry(), goal.expiry(), before.limit(), goal.limit());
                } else {
                    goal = new State(expiry, job.targetLimit());
                    var original = new State(job.previousExpiry().toInstant(), job.previousLimit());
                    if (!before.equals(original) && !before.equals(goal)) {
                        merges.status(job.sourceId(), "REVIEW");
                        log.error("Panel state conflicts with subscription merge {}", job.sourceId());
                        return;
                    }
                }
                expiry = goal.expiry();
                if (!before.equals(goal)) {
                    if (goal.limit() != before.limit() && primary.activeInternalSquads() == null) {
                        throw new IllegalStateException("Missing traffic squads");
                    }
                    var squads = goal.limit() == before.limit() ? null : traffic.squadsAfterCredit(primary);
                    var updated = panel.updateMergedSubscription(target.remnawaveRef(), expiry, goal.limit(), squads);
                    validate(target, updated);
                    if (!goal.equals(state(updated))) throw new IllegalStateException("Unconfirmed merge");
                }
            }

            if (!"DISABLED".equals(secondary.status())) {
                panel.disableUser(source.remnawaveRef());
                if (!"DISABLED".equals(read(source).status())) throw new IllegalStateException("Unconfirmed disable");
            }
            merges.status(job.sourceId(), "APPLIED");
        }
        reminders.cancelSubscriptionNotifications(job.sourceId());
        if (job.combine()) {
            reminders.rescheduleSubscriptionNotifications(target.getAccount().getId(), target.getId(), expiry);
        }
        merges.status(job.sourceId(), "COMPLETED");
    }

    private RemnawaveUserResponse read(RemnawaveSubscription subscription) {
        var user = panel.getUser(subscription.remnawaveRef());
        validate(subscription, user);
        return user;
    }

    private void validate(RemnawaveSubscription subscription, RemnawaveUserResponse user) {
        var ref = subscription.remnawaveRef();
        var selected = apiVersion.select(ref);
        if (user == null || selected.id() != null && !selected.id().equals(user.id())
                || selected.uuid() != null && !selected.uuid().equals(user.uuid())
                || ref.id() != null && user.id() != null && !ref.id().equals(user.id())
                || ref.uuid() != null && user.uuid() != null && !ref.uuid().equals(user.uuid())) {
            throw new IllegalStateException("Invalid Remnawave identity");
        }
    }

    record State(Instant expiry, long limit) {}

    private static State state(RemnawaveUserResponse user) {
        if (user.expireAt() == null || user.trafficLimitBytes() == null || user.trafficLimitBytes() < 0) {
            throw new IllegalStateException("Missing subscription data");
        }
        return new State(user.expireAt().truncatedTo(ChronoUnit.MILLIS), user.trafficLimitBytes());
    }

    static State calculate(RemnawaveUserResponse primary, RemnawaveUserResponse secondary, Instant now) {
        var keep = state(primary);
        var move = state(secondary);
        var expiry = keep.expiry();
        if (move.expiry().isAfter(now)) {
            expiry = (expiry.isAfter(now) ? expiry : now).plus(Duration.between(now, move.expiry()));
        }
        // Zero means unlimited. Keeping the main usage counter preserves traffic consumed during retries.
        if (keep.limit() == 0 || move.limit() == 0) return new State(expiry, 0);
        Long used = secondary.userTraffic() == null ? null : secondary.userTraffic().usedTrafficBytes();
        if (used == null || used < 0) throw new IllegalStateException("Missing traffic usage");
        return new State(expiry, Math.addExact(keep.limit(), Math.max(0, move.limit() - used)));
    }
}
