package com.devlens.backend.auth;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Arayuzun giris durumunu sordugu uc. Giris baslatma ve cikis Spring Security'dedir. */
@RestController
@RequiredArgsConstructor
public class AuthController {

    private final AuthProperties properties;

    /** enabled false ise giris gerekmez. */
    public record Session(boolean enabled, boolean authenticated, String login, String avatarUrl) {
    }

    @GetMapping("/api/v1/auth/me")
    public Session me(@AuthenticationPrincipal OAuth2User user, HttpServletRequest request) {
        // Token okununca CSRF cerezi yazilir; cikis istegi onu kullanir.
        if (request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken token) {
            token.getToken();
        }
        if (user == null) {
            return new Session(properties.enabled(), false, null, null);
        }
        return new Session(properties.enabled(), true, user.getAttribute("login"),
                user.getAttribute("avatar_url"));
    }
}
