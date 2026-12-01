package com.devlens.backend.auth;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AllowedUserServiceTest {

    @Test
    void listedUserEntersRegardlessOfLetterCase() {
        assertThat(load("Izinli-Kisi", List.of("izinli-kisi")).<String>getAttribute("login"))
                .isEqualTo("Izinli-Kisi");
    }

    @Test
    void otherUsersAndEmptyListAreRejected() {
        for (List<String> allowed : List.of(List.of("baska"), List.<String>of())) {
            assertThatThrownBy(() -> load("yabanci", allowed)).isInstanceOf(OAuth2AuthenticationException.class);
        }
    }

    @Test
    void settingsIgnoreBlanksAndNeedBothValues() {
        AuthProperties properties = new AuthProperties(URI.create("http://localhost:5173"),
                List.of(" a ", ""), new AuthProperties.Github("id", " "));

        assertThat(properties.allowedUsers()).containsExactly("a");
        assertThat(properties.enabled()).isFalse();
        assertThat(new AuthProperties.Github("id", "cok-gizli").toString()).doesNotContain("cok-gizli");
    }

    private static OAuth2User load(String login, List<String> allowed) {
        OAuth2User user = new DefaultOAuth2User(AuthorityUtils.NO_AUTHORITIES, Map.of("login", login), "login");
        return new AllowedUserService(request -> user, allowed).loadUser(null);
    }
}
