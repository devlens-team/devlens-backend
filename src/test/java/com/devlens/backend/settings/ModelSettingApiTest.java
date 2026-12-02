package com.devlens.backend.settings;

import com.devlens.backend.ai.AiClient;
import com.devlens.backend.ai.AiContract;
import com.devlens.backend.ai.AiServiceException;
import com.devlens.backend.github.GitHubClient;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Gercek veritabani, sahte AI istemcisi. Her test sonunda kayitlar geri alinir. */
@SpringBootTest(properties = "app.auth.github.client-id=")
@AutoConfigureMockMvc
@Transactional
class ModelSettingApiTest {

    private static final AiContract.ModelList MODELS = new AiContract.ModelList("gemini", "gemini-2.5-flash",
            List.of("gemini-2.5-flash", "gemini-2.5-pro"), false);

    private static final String ANALYSIS = """
            {"repo":"devlens-team/model","prNumber":3,"headSha":"a1b2c3d4","files":[
              {"path":"app/db.py","status":"modified","language":"python","patch":"@@ -1 +1 @@\\n-a\\n+b"}
            ]}
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AiClient aiClient;

    @MockitoBean
    private GitHubClient gitHub;

    @Test
    void withoutAChoiceTheDefaultIsUsed() throws Exception {
        when(aiClient.listModels()).thenReturn(MODELS);

        mockMvc.perform(get("/api/v1/settings/model"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selected").value(nullValue()))
                .andExpect(jsonPath("$.defaultModel").value("gemini-2.5-flash"))
                .andExpect(jsonPath("$.options.length()").value(2))
                .andExpect(jsonPath("$.error").value(nullValue()));
    }

    @Test
    void chosenModelIsStoredAndSentWithAnalyses() throws Exception {
        when(aiClient.listModels()).thenReturn(MODELS);
        when(aiClient.analyze(any())).thenReturn(new AiContract.AnalyzeResponse("a1b2c3d4", List.of(),
                List.of(), "gemini-2.5-pro", "gemini", "review_v1", new AiContract.Usage(10, 5, 100)));

        mockMvc.perform(put("/api/v1/settings/model").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"gemini-2.5-pro\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selected").value("gemini-2.5-pro"))
                .andExpect(jsonPath("$.updatedBy").value("local"));

        mockMvc.perform(post("/api/v1/analyses").contentType(MediaType.APPLICATION_JSON).content(ANALYSIS));
        ArgumentCaptor<AiContract.AnalyzeRequest> sent = ArgumentCaptor.forClass(AiContract.AnalyzeRequest.class);
        verify(aiClient).analyze(sent.capture());
        assertThat(sent.getValue().model()).isEqualTo("gemini-2.5-pro");

        mockMvc.perform(put("/api/v1/settings/model").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selected").value(nullValue()));
    }

    @Test
    void unknownModelIsRejected() throws Exception {
        when(aiClient.listModels()).thenReturn(MODELS);

        mockMvc.perform(put("/api/v1/settings/model").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"gpt-4\"}"))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void unreachableAiServiceIsReported() throws Exception {
        when(aiClient.listModels()).thenThrow(new AiServiceException("ai_unavailable", "down", true));

        mockMvc.perform(get("/api/v1/settings/model"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").value("ai_unavailable"))
                .andExpect(jsonPath("$.options.length()").value(0));

        mockMvc.perform(put("/api/v1/settings/model").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"gemini-2.5-pro\"}"))
                .andExpect(status().isServiceUnavailable());
    }
}
