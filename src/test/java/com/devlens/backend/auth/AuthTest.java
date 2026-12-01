package com.devlens.backend.auth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Giris ayarliyken erisim kurallari. GitHub'a istek atilmaz. */
@SpringBootTest(properties = {
        "app.auth.github.client-id=test-client",
        "app.auth.github.client-secret=test-client-secret",
        "app.auth.allowed-users=izinli",
        "app.auth.frontend-url=http://localhost:5173",
        "app.github.webhook-secret=test-secret"
})
@AutoConfigureMockMvc
class AuthTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void analysesNeedASession() throws Exception {
        mockMvc.perform(get("/api/v1/analyses")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/analyses/{id}", "00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/analyses").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/analyses/{id}/rerun", "00000000-0000-0000-0000-000000000000").with(csrf()))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/analyses").with(oauth2Login())).andExpect(status().isOk());
    }

    @Test
    void pingAndSessionStateArePublic() throws Exception {
        mockMvc.perform(get("/api/v1/ping")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.authenticated").value(false));
        mockMvc.perform(get("/api/v1/auth/me").with(oauth2Login()
                        .attributes(attributes -> attributes.put("login", "izinli"))))
                .andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.login").value("izinli"));
    }

    @Test
    void webhookIsProtectedBySignatureInsteadOfSession() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);

        mockMvc.perform(post("/api/v1/webhooks/github").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header("X-GitHub-Event", "ping")
                        .header("X-Hub-Signature-256", sign("test-secret", body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("pong"));
        mockMvc.perform(post("/api/v1/webhooks/github").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value("imza gecersiz"));
    }

    @Test
    void loginGoesToGitHubAndComesBackThroughTheFrontend() throws Exception {
        String location = mockMvc.perform(get("/api/v1/auth/login/github"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getHeader(HttpHeaders.LOCATION);

        assertThat(location).startsWith("https://github.com/login/oauth/authorize");
        assertThat(URLDecoder.decode(location, StandardCharsets.UTF_8))
                .contains("client_id=test-client", "redirect_uri=http://localhost:5173/api/v1/auth/callback")
                .doesNotContain("test-client-secret");
    }

    @Test
    void logoutNeedsTheCsrfToken() throws Exception {
        mockMvc.perform(post("/api/v1/auth/logout").with(oauth2Login())).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/auth/logout").with(oauth2Login()).with(csrf()))
                .andExpect(status().isNoContent());
    }

    private static String sign(String secret, byte[] body) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
    }
}
