package com.devlens.backend.auth;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.user.OAuth2User;

import java.util.List;

/** GitHub kimligi dogrulanan kullanicilardan yalnizca listedekileri iceri alir. */
@Slf4j
@RequiredArgsConstructor
class AllowedUserService implements OAuth2UserService<OAuth2UserRequest, OAuth2User> {

    static final String NOT_ALLOWED = "user_not_allowed";

    private final OAuth2UserService<OAuth2UserRequest, OAuth2User> delegate;
    private final List<String> allowedUsers;

    @Override
    public OAuth2User loadUser(OAuth2UserRequest request) {
        OAuth2User user = delegate.loadUser(request);
        String login = user.getAttribute("login");
        // equalsIgnoreCase sistem dilinden etkilenmez (Turkce "I" sorunu yok).
        if (login == null || allowedUsers.stream().noneMatch(login::equalsIgnoreCase)) {
            log.warn("Giris reddedildi: kullanici izin listesinde degil");
            throw new OAuth2AuthenticationException(new OAuth2Error(NOT_ALLOWED), "Kullanici izinli degil");
        }
        return user;
    }
}
