package com.devlens.backend.github;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public class GitHubClient {

    private static final String PULL = "/repos/{owner}/{repo}/pulls/{number}";
    private static final int PAGE_SIZE = 100;
    /** GitHub bir PR icin en fazla 3000 dosya listeler. */
    private static final int MAX_PAGES = 30;

    private final RestClient restClient;
    private final GitHubProperties properties;

    private GitHubClient(RestClient restClient, GitHubProperties properties) {
        this.restClient = restClient;
        this.properties = properties;
    }

    public static GitHubClient create(RestClient.Builder builder, GitHubProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());

        builder.baseUrl(properties.apiUrl().toString())
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeader(HttpHeaders.USER_AGENT, "devlens-backend")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28");
        if (properties.hasToken()) {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + properties.token().strip());
        }
        return new GitHubClient(builder.build(), properties);
    }

    public GitHubApi.PullRequest getPullRequest(String repo, int number) {
        RepoName name = RepoName.parse(repo);
        GitHubApi.PullRequest pullRequest = call("PR bilgisi alinamadi", () -> restClient.get()
                .uri(PULL, name.owner(), name.repo(), number)
                .retrieve()
                .body(GitHubApi.PullRequest.class));
        if (pullRequest == null || pullRequest.head() == null || pullRequest.head().sha() == null) {
            throw new GitHubException("GitHub PR yaniti eksik");
        }
        return pullRequest;
    }

    public List<GitHubApi.ChangedFile> listFiles(String repo, int number) {
        RepoName name = RepoName.parse(repo);
        List<GitHubApi.ChangedFile> files = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            int current = page;
            List<GitHubApi.ChangedFile> batch = call("PR dosyalari alinamadi", () -> restClient.get()
                    .uri(PULL + "/files?per_page={size}&page={page}",
                            name.owner(), name.repo(), number, PAGE_SIZE, current)
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<GitHubApi.ChangedFile>>() {
                    }));
            if (batch == null) {
                break;
            }
            files.addAll(batch);
            if (batch.size() < PAGE_SIZE) {
                break;
            }
        }
        return files;
    }

    /** PR'a satir yorumlu bir inceleme yazar ve adresini dondurur. */
    public String createReview(String repo, int number, GitHubApi.Review review) {
        if (!properties.hasToken()) {
            throw new GitHubException("GITHUB_TOKEN tanimli degil, yorum yazilamaz");
        }
        RepoName name = RepoName.parse(repo);
        GitHubApi.CreatedReview created = call("PR yorumu yazilamadi", () -> restClient.post()
                .uri(PULL + "/reviews", name.owner(), name.repo(), number)
                .contentType(MediaType.APPLICATION_JSON)
                .body(review)
                .retrieve()
                .body(GitHubApi.CreatedReview.class));
        if (created == null || created.htmlUrl() == null) {
            throw new GitHubException("GitHub inceleme yaniti eksik");
        }
        return created.htmlUrl();
    }

    private static <T> T call(String failure, Supplier<T> request) {
        try {
            return request.get();
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            throw new GitHubException(failure + " (HTTP " + status + ")", status, e);
        } catch (RestClientException e) {
            throw new GitHubException(failure + " (GitHub'a ulasilamadi veya yanit okunamadi)", 0, e);
        }
    }

    private record RepoName(String owner, String repo) {

        static RepoName parse(String fullName) {
            String[] parts = fullName.split("/", -1);
            if (parts.length != 2 || !valid(parts[0]) || !valid(parts[1])) {
                throw new GitHubException("Gecersiz repo adi");
            }
            return new RepoName(parts[0], parts[1]);
        }

        private static boolean valid(String part) {
            return part.matches("[A-Za-z0-9_.-]+") && !part.equals(".") && !part.equals("..");
        }
    }
}
