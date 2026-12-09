package tg.configshop.web.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@ConfigurationProperties("web.auth")
public record WebAuthProperties(String jwtSecretBase64, String issuer, String audience, Set<String> adminEmails) {
    public WebAuthProperties {
        adminEmails = adminEmails == null ? Set.of() : adminEmails.stream()
                .map(WebAuthProperties::normalizeEmail)
                .filter(email -> !email.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    boolean isAdminEmail(String email) {
        return email != null && adminEmails.contains(normalizeEmail(email));
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
