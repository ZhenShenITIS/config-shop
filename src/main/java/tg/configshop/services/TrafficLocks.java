package tg.configshop.services;

import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.stream.IntStream;

/** Serialize panel writes with webhooks already in flight when the account transaction commits. */
@Component
public class TrafficLocks {
    private final Object[] locks = IntStream.range(0, 64).mapToObj(index -> new Object()).toArray();

    public Object forSubscription(UUID id) {
        return locks[Math.floorMod(id.hashCode(), locks.length)];
    }

    public void withPair(UUID source, UUID target, Runnable action) {
        int first = Math.floorMod(source.hashCode(), locks.length);
        int second = target == null ? first : Math.floorMod(target.hashCode(), locks.length);
        synchronized (locks[Math.min(first, second)]) {
            synchronized (locks[Math.max(first, second)]) {
                action.run();
            }
        }
    }
}
