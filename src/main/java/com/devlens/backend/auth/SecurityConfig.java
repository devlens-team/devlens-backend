package com.devlens.backend.auth;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;

import static org.springframework.security.config.Customizer.withDefaults;

/**
 * API'ye erisim. Giris ayarliysa analizler yalnizca izinli GitHub kullanicilarina aciktir. Webhook
 * imzasiyla korunur, oturum istemez. Ayar yoksa yalnizca local profilinde her sey aciktir; baska
 * profilde uygulama acilmaz.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableConfigurationProperties(AuthProperties.class)
public class SecurityConfig {

    static final String LOGIN_BASE = "/api/v1/auth/login";
    static final String CALLBACK = "/api/v1/auth/callback";
    private static final String WEBHOOK = "/api/v1/webhooks/github";

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, AuthProperties auth, Environment environment)
            throws Exception {
        http.cors(withDefaults())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable);

        if (!auth.enabled()) {
            if (!environment.acceptsProfiles(Profiles.of("local"))) {
                throw new IllegalStateException("GITHUB_OAUTH_CLIENT_ID ve GITHUB_OAUTH_CLIENT_SECRET "
                        + "local profili disinda zorunludur");
            }
            log.warn("GitHub girisi ayarli degil: API herkese acik (yalnizca local profili)");
            http.authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                    .csrf(AbstractHttpConfigurer::disable);
            return http.build();
        }

        if (auth.allowedUsers().isEmpty()) {
            log.warn("DEVLENS_ALLOWED_USERS bos: kimse giris yapamaz");
        }
        String frontend = auth.frontendUrl().toString().replaceAll("/+$", "");
        ClientRegistration github = CommonOAuth2Provider.GITHUB.getBuilder("github")
                .clientId(auth.github().clientId().strip())
                .clientSecret(auth.github().clientSecret().strip())
                // Tarayici API'ye arayuzun adresi uzerinden ulasir; GitHub oraya doner.
                .redirectUri(frontend + CALLBACK)
                .build();

        SimpleUrlAuthenticationSuccessHandler success = new SimpleUrlAuthenticationSuccessHandler(frontend + "/app");
        success.setAlwaysUseDefaultTargetUrl(true);

        http.authorizeHttpRequests(requests -> requests
                        .requestMatchers("/api/v1/ping", "/api/v1/auth/**", WEBHOOK,
                                "/actuator/health", "/actuator/info", "/error").permitAll()
                        .anyRequest().authenticated())
                .csrf(csrf -> csrf.spa().ignoringRequestMatchers(WEBHOOK))
                // API yonlendirme yapmaz; arayuz 401 gorunce giris ekranini gosterir.
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .oauth2Login(login -> login
                        .clientRegistrationRepository(new InMemoryClientRegistrationRepository(github))
                        .authorizationEndpoint(endpoint -> endpoint.baseUri(LOGIN_BASE))
                        .redirectionEndpoint(endpoint -> endpoint.baseUri(CALLBACK))
                        .userInfoEndpoint(endpoint -> endpoint.userService(
                                new AllowedUserService(new DefaultOAuth2UserService(), auth.allowedUsers())))
                        .successHandler(success)
                        .failureHandler(failure(frontend)))
                .logout(logout -> logout
                        .logoutUrl("/api/v1/auth/logout")
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)));
        return http.build();
    }

    /** Arayuze yalnizca nedenin turu gider; ayrinti adrese yazilmaz. */
    private static AuthenticationFailureHandler failure(String frontend) {
        return (request, response, error) -> {
            boolean denied = error instanceof OAuth2AuthenticationException oauth
                    && AllowedUserService.NOT_ALLOWED.equals(oauth.getError().getErrorCode());
            response.sendRedirect(frontend + "/app?login=" + (denied ? "denied" : "failed"));
        };
    }
}
