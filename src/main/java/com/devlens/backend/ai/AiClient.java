package com.devlens.backend.ai;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;

/** devlens-ai servisini cagirir. */
@Slf4j
public class AiClient {

    private final RestClient restClient;
    private final AiProperties properties;

    private AiClient(RestClient restClient, AiProperties properties) {
        this.restClient = restClient;
        this.properties = properties;
    }

    public static AiClient create(RestClient.Builder builder, AiProperties properties) {
        // HTTP/1.1 sart: JDK istemcisi varsayilan olarak HTTP/2'ye yukseltmeyi dener, uvicorn bunu desteklemez.
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());

        RestClient restClient = builder
                .baseUrl(properties.baseUrl().toString())
                .requestFactory(requestFactory)
                .build();
        return new AiClient(restClient, properties);
    }

    /** retryable hatalarda en fazla maxAttempts kez dener. */
    public AiContract.AnalyzeResponse analyze(AiContract.AnalyzeRequest request) {
        return withRetry(() -> send("/v1/analyze", request, AiContract.AnalyzeResponse.class));
    }

    /** Bir bulgu icin duzeltme onerisi; retryable hatalarda analiz gibi tekrar dener. */
    public AiContract.Patch patch(AiContract.PatchRequest request) {
        return withRetry(() -> send("/v1/patch", request, AiContract.Patch.class));
    }

    /** Secilebilecek modeller. Tekrar denenmez; arayuz bekletilmez. */
    public AiContract.ModelList listModels() {
        try {
            AiContract.ModelList list = restClient.get().uri("/v1/models").retrieve()
                    .body(AiContract.ModelList.class);
            if (list == null || list.models() == null) {
                throw new AiServiceException("invalid_response", "AI servisi bos model listesi dondurdu", false);
            }
            return list;
        } catch (RestClientResponseException e) {
            throw fromErrorResponse(e);
        } catch (ResourceAccessException e) {
            throw fromConnectionError(e);
        } catch (RestClientException e) {
            throw new AiServiceException("invalid_response", "AI servisinin yaniti okunamadi", false, e);
        }
    }

    private <T> T withRetry(java.util.function.Supplier<T> call) {
        int attempt = 1;
        while (true) {
            try {
                return call.get();
            } catch (AiServiceException e) {
                if (!e.isRetryable() || attempt >= properties.maxAttempts()) {
                    throw e;
                }
                log.warn("AI servisi hatasi ({}), tekrar deneniyor: {}/{}",
                        e.getCode(), attempt + 1, properties.maxAttempts());
                pause(e);
                attempt++;
            }
        }
    }

    private <T> T send(String path, Object request, Class<T> responseType) {
        try {
            T response = restClient.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(responseType);
            if (response == null) {
                throw new AiServiceException("invalid_response", "AI servisi bos yanit dondurdu", false);
            }
            return response;
        } catch (RestClientResponseException e) {
            throw fromErrorResponse(e);
        } catch (ResourceAccessException e) {
            throw fromConnectionError(e);
        } catch (RestClientException e) {
            if (isTimeout(e)) {
                throw fromConnectionError(e);
            }
            throw new AiServiceException("invalid_response", "AI servisinin yaniti okunamadi", false, e);
        }
    }

    private AiServiceException fromErrorResponse(RestClientResponseException e) {
        AiContract.ErrorDetail detail = readError(e);
        if (detail != null && detail.code() != null && detail.message() != null) {
            return new AiServiceException(detail.code(), detail.message(),
                    Boolean.TRUE.equals(detail.retryable()), e);
        }
        // Govde kontrata uymuyor (ornegin aradaki bir proxy'den geldi): durum koduna bak.
        int status = e.getStatusCode().value();
        return new AiServiceException("internal", "AI servisi HTTP " + status + " dondurdu",
                status == 429 || status >= 500, e);
    }

    private AiContract.ErrorDetail readError(RestClientResponseException e) {
        try {
            AiContract.ErrorBody body = e.getResponseBodyAs(AiContract.ErrorBody.class);
            return body == null ? null : body.error();
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    private AiServiceException fromConnectionError(RestClientException e) {
        if (isTimeout(e)) {
            return new AiServiceException("timeout", "AI servisi zamaninda yanit vermedi", true, e);
        }
        return new AiServiceException("unreachable", "AI servisine ulasilamadi", true, e);
    }

    private static boolean isTimeout(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private void pause(AiServiceException lastError) {
        try {
            Thread.sleep(properties.retryDelay());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw lastError;
        }
    }
}
