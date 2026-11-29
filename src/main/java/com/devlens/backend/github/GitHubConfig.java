package com.devlens.backend.github;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Slf4j
@Configuration
@EnableConfigurationProperties(GitHubProperties.class)
public class GitHubConfig {

    @Bean
    public GitHubClient gitHubClient(RestClient.Builder builder, GitHubProperties properties) {
        GitHubClient client = GitHubClient.create(builder, properties);
        log.info("GitHub kimligi: {}", client.authMode());
        return client;
    }
}
