package com.devlens.backend.review;

import com.devlens.backend.ai.AiClient;
import com.devlens.backend.ai.AiContract;
import com.devlens.backend.ai.AiServiceException;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Gercek veritabani, sahte AI istemcisi. Her test sonunda kayitlar geri alinir. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AnalysisApiTest {

    private static final String SHA = "a1b2c3d4";

    private static final String REQUEST = """
            {"repo":"devlens-team/demo","prNumber":7,"headSha":"a1b2c3d4","files":[
              {"path":"app/db.py","status":"modified","language":"python",
               "patch":"@@ -41,3 +41,3 @@\\n conn\\n-old\\n-old2\\n+query\\n+return"},
              {"path":"assets/logo.png","status":"added","language":"binary","patch":""}
            ]}
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EntityManager entityManager;

    @MockitoBean
    private AiClient aiClient;

    @Test
    void storesFindingsAndReadsThemBack() throws Exception {
        when(aiClient.analyze(any())).thenReturn(response(SHA, finding("f-001", "app/db.py", 42, 43)));

        String id = createAnalysis("COMPLETED");
        flushAndClear();

        mockMvc.perform(get("/api/v1/analyses/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.model").value("test-model"))
                .andExpect(jsonPath("$.findings.length()").value(1))
                .andExpect(jsonPath("$.findings[0].file").value("app/db.py"))
                .andExpect(jsonPath("$.findings[0].lineStart").value(42))
                .andExpect(jsonPath("$.skippedFiles[0].reason").value("binary"));

        mockMvc.perform(get("/api/v1/analyses"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].findingCount").value(1));

        ArgumentCaptor<AiContract.AnalyzeRequest> sent = ArgumentCaptor.forClass(AiContract.AnalyzeRequest.class);
        verify(aiClient).analyze(sent.capture());
        assertThat(sent.getValue().contextLevel()).isEqualTo("diff");
        assertThat(sent.getValue().provider()).isEqualTo("gemini");
        assertThat(sent.getValue().promptVersion()).isEqualTo("review_v1");
    }

    @Test
    void dropsFindingsThatFailValidation() throws Exception {
        when(aiClient.analyze(any())).thenReturn(response(SHA,
                finding("ok", "app/db.py", 30, 41),          // diff'teki 41. satiri kapsiyor
                finding("outside", "app/db.py", 1, 40),      // diff disinda
                finding("after", "app/db.py", 44, 50),       // diff disinda
                finding("reversed", "app/db.py", 43, 42),
                finding("unknown", "app/other.py", 42, 42),  // istekte olmayan dosya
                finding("ok", "app/db.py", 42, 42),          // tekrar eden kimlik
                null));

        String id = createAnalysis("COMPLETED");
        flushAndClear();

        mockMvc.perform(get("/api/v1/analyses/{id}", id))
                .andExpect(jsonPath("$.findings.length()").value(1))
                .andExpect(jsonPath("$.findings[0].lineStart").value(30));
    }

    @Test
    void recordsAiFailure() throws Exception {
        when(aiClient.analyze(any()))
                .thenThrow(new AiServiceException("unreachable", "AI servisine ulasilamadi", true));

        String id = createAnalysis("FAILED");
        flushAndClear();

        mockMvc.perform(get("/api/v1/analyses/{id}", id))
                .andExpect(jsonPath("$.errorCode").value("unreachable"))
                .andExpect(jsonPath("$.findings.length()").value(0));
    }

    @Test
    void rejectsResponseForAnotherCommit() throws Exception {
        when(aiClient.analyze(any())).thenReturn(response("ffffffff", finding("f-001", "app/db.py", 42, 42)));

        String id = createAnalysis("FAILED");
        flushAndClear();

        mockMvc.perform(get("/api/v1/analyses/{id}", id))
                .andExpect(jsonPath("$.errorCode").value("invalid_response"))
                .andExpect(jsonPath("$.findings.length()").value(0));
    }

    @Test
    void rejectsInvalidRequestWithoutCallingAi() throws Exception {
        for (String invalid : List.of(
                REQUEST.replace("app/db.py", "../etc/passwd"),
                REQUEST.replace(SHA, "sha-degil"),
                REQUEST.replace("modified", "copied"),
                "{\"repo\":\"o/r\",\"prNumber\":1,\"headSha\":\"a1b2c3d4\",\"files\":[]}")) {
            mockMvc.perform(post("/api/v1/analyses").contentType(MediaType.APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(aiClient);
    }

    @Test
    void unknownAnalysisReturnsNotFound() throws Exception {
        mockMvc.perform(get("/api/v1/analyses/{id}", "00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound());
    }

    private String createAnalysis(String expectedStatus) throws Exception {
        String body = mockMvc.perform(post("/api/v1/analyses")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(REQUEST))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value(expectedStatus))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    /** Veritabani kisitlari calissin ve sonraki okuma gercekten veritabanindan gelsin. */
    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private static AiContract.AnalyzeResponse response(String headSha, AiContract.Finding... findings) {
        return new AiContract.AnalyzeResponse(headSha, Arrays.asList(findings),
                List.of(new AiContract.SkippedFile("assets/logo.png", "binary")),
                "test-model", "gemini", "review_v1", new AiContract.Usage(10, 5, 100));
    }

    private static AiContract.Finding finding(String id, String file, int start, int end) {
        return new AiContract.Finding(id, file, start, end, "sql_injection", "high", "Baslik",
                "Aciklama", "query", 0.9);
    }
}
