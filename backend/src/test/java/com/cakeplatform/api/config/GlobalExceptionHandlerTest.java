package com.cakeplatform.api.config;

import com.cakeplatform.api.modules.admin.AdminSubscriptionPlanController;
import com.cakeplatform.api.modules.subscription.SubscriptionPlanRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class GlobalExceptionHandlerTest {

    @Mock
    private SubscriptionPlanRepository planRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        AdminSubscriptionPlanController controller = new AdminSubscriptionPlanController(planRepository);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    @DisplayName("DEF-294-01: Unsupported HTTP method returns 405 Method Not Allowed without internal details")
    void unsupportedHttpMethod_returns405() throws Exception {
        mockMvc.perform(delete("/api/admin/plans/2"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error", containsString("Request method 'DELETE' is not supported")))
                .andExpect(content().string(not(containsString("HttpRequestMethodNotSupportedException"))))
                .andExpect(content().string(not(containsString("org.springframework"))));
    }

    @Test
    @DisplayName("DEF-294-01: Existing IllegalArgumentException mapping to 400 Bad Request is preserved")
    void illegalArgumentException_stillReturns400() throws Exception {
        mockMvc.perform(put("/api/admin/plans/reorder")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("Plan IDs list cannot be null or empty")));
    }
}
