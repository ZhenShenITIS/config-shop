package tg.configshop.web.security;

import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

public final class BotApiKeys implements AuthorizationManager<RequestAuthorizationContext> {
    public static final String BOT_NAME = "crump.botName";
    private final Map<String, String> keys = new HashMap<>();

    BotApiKeys(String config) {
        if (config.isBlank()) return;
        for (String entry : config.split(",", -1)) {
            String[] pair = entry.strip().split(":", 2);
            if (pair.length != 2 || !pair[0].matches("[a-zA-Z0-9_-]+") || pair[1].isBlank()
                    || keys.containsKey(pair[0]) || keys.containsValue(pair[1])) {
                throw new IllegalArgumentException("Invalid or duplicate entry in CRUMP_API_KEYS");
            }
            keys.put(pair[0], pair[1]);
        }
    }

    @Override
    public AuthorizationDecision authorize(Supplier<? extends Authentication> authentication,
                                           RequestAuthorizationContext context) {
        var request = context.getRequest();
        var headers = request.getHeaders("X-API-Key");
        if (!headers.hasMoreElements()) return new AuthorizationDecision(false);
        byte[] key = headers.nextElement().getBytes(StandardCharsets.UTF_8);
        if (headers.hasMoreElements()) return new AuthorizationDecision(false);
        for (var entry : keys.entrySet()) {
            if (MessageDigest.isEqual(entry.getValue().getBytes(StandardCharsets.UTF_8), key)) {
                request.setAttribute(BOT_NAME, entry.getKey());
                return new AuthorizationDecision(true);
            }
        }
        return new AuthorizationDecision(false);
    }
}
