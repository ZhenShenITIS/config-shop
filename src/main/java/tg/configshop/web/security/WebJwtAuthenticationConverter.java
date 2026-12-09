package tg.configshop.web.security;

import lombok.RequiredArgsConstructor;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tg.configshop.repositories.WebUserRepository;

import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class WebJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {
    private static final List<GrantedAuthority> ADMIN_AUTHORITIES = List.of(new SimpleGrantedAuthority("ROLE_ADMIN"));

    private final WebUserRepository users;
    private final WebAuthProperties properties;

    @Override
    @Transactional(readOnly = true)
    public AbstractAuthenticationToken convert(Jwt jwt) {
        var user = users.findById(UUID.fromString(jwt.getSubject()))
                .orElseThrow(() -> new InvalidBearerTokenException("Web user does not exist"));
        if (user.getEmailVerifiedAt() == null
                || !UUID.fromString(jwt.getClaimAsString("account_id")).equals(user.getAccountId())) {
            throw new InvalidBearerTokenException("Invalid web user or account");
        }
        var principal = new WebPrincipal(user.getId(), user.getAccountId(), user.getEmail(), user.getEmailVerifiedAt());
        List<GrantedAuthority> authorities = properties.isAdminEmail(principal.email()) ? ADMIN_AUTHORITIES : List.of();
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
    }
}
