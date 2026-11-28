package com.devlens.backend.github;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(GitHubProperties.class)
public class GitHubConfig {

    @Bean
    public GitHubClient gitHubClient(RestClient.Builder builder, GitHubProperties properties) {
        return GitHubClient.create(builder, properties);
    }
}
