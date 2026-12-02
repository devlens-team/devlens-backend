package com.devlens.backend.validation;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
@EnableConfigurationProperties(SandboxProperties.class)
public class ValidationConfig {

    /** Dogrulamalar sirayla calisir; incelemelerin kuyrugunu bekletmez. */
    @Bean
    public TaskExecutor sandboxExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(10);
        executor.setThreadNamePrefix("sandbox-");
        return executor;
    }

    @Bean
    public SandboxRunner sandboxRunner(SandboxProperties properties) {
        return new DockerSandbox(properties);
    }
}
