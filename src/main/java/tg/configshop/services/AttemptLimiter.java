package tg.configshop.services;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Refill;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public class AttemptLimiter {
    private final Cache<String, Bucket> buckets = CacheBuilder.newBuilder()
            .maximumSize(10_000).expireAfterAccess(Duration.ofHours(1)).build();

    public boolean exceeded(String key, int capacity, Duration period) {
        var bucket = buckets.asMap().computeIfAbsent(key, ignored -> Bucket.builder()
                .addLimit(Bandwidth.classic(capacity, Refill.greedy(capacity, period))).build());
        return !bucket.tryConsume(1);
    }
}
