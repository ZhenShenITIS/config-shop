package tg.configshop.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tg.configshop.web.dto.MeResponse;
import tg.configshop.web.security.WebPrincipal;

@RestController
public class MeController {
    @GetMapping("/api/me")
    public MeResponse me(@AuthenticationPrincipal WebPrincipal user, Authentication authentication) {
        boolean admin = authentication.getAuthorities().stream().anyMatch(role -> role.getAuthority().equals("ROLE_ADMIN"));
        return new MeResponse(user.webUserId(), user.accountId(), user.email(), user.emailVerifiedAt(), admin);
    }
}
