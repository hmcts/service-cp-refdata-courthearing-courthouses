package uk.gov.hmcts.cp.filters.tracing;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import uk.gov.hmcts.cp.security.ExemptPathPolicy;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static uk.gov.hmcts.cp.filters.tracing.TracingFilter.APPLICATION_NAME;
import static uk.gov.hmcts.cp.filters.tracing.TracingFilter.CORRELATION_ID_KEY;

class TracingFilterTest {

    private static final String APP_NAME = "test-application";
    private static final String INBOUND_ID = "inbound-correlation-id-1234";
    private static final String GENERATED_ID = "11111111-2222-3333-4444-555555555555";
    private static final String API_PATH = "/courthouses/57323172-1083-454d-8ab7-2455a8b993e7";

    private final UUIDService uuidService = mock(UUIDService.class);
    private final TracingFilter filter = new TracingFilter(APP_NAME, uuidService, new ExemptPathPolicy());
    private final Map<String, String> mdcDuringChain = new HashMap<>();
    private final FilterChain recordingChain = (request, response) -> {
        mdcDuringChain.put(CORRELATION_ID_KEY, MDC.get(CORRELATION_ID_KEY));
        mdcDuringChain.put(APPLICATION_NAME, MDC.get(APPLICATION_NAME));
    };

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    @DisplayName("An inbound X-Correlation-Id is put in MDC and echoed on the response")
    void present_header_is_used_for_mdc_and_response() throws Exception {
        final MockHttpServletRequest request = apiRequest();
        request.addHeader(CORRELATION_ID_KEY, INBOUND_ID);
        final MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, recordingChain);

        assertThat(mdcDuringChain).containsEntry(CORRELATION_ID_KEY, INBOUND_ID);
        assertThat(response.getHeader(CORRELATION_ID_KEY)).isEqualTo(INBOUND_ID);
        verify(uuidService, never()).randomString();
    }

    @Test
    @DisplayName("A missing X-Correlation-Id is generated once and the same value goes to MDC and the response")
    void missing_header_generates_one_id_for_mdc_and_response() throws Exception {
        when(uuidService.randomString()).thenReturn(GENERATED_ID);
        final MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(apiRequest(), response, recordingChain);

        assertThat(mdcDuringChain).containsEntry(CORRELATION_ID_KEY, GENERATED_ID);
        assertThat(response.getHeader(CORRELATION_ID_KEY)).isEqualTo(GENERATED_ID);
    }

    @Test
    @DisplayName("A blank X-Correlation-Id is replaced by a generated one in MDC and the response")
    void blank_header_generates_one_id_for_mdc_and_response() throws Exception {
        when(uuidService.randomString()).thenReturn(GENERATED_ID);
        final MockHttpServletRequest request = apiRequest();
        request.addHeader(CORRELATION_ID_KEY, "   ");
        final MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, recordingChain);

        assertThat(mdcDuringChain).containsEntry(CORRELATION_ID_KEY, GENERATED_ID);
        assertThat(response.getHeader(CORRELATION_ID_KEY)).isEqualTo(GENERATED_ID);
    }

    @Test
    @DisplayName("The application name is in MDC during the request")
    void application_name_is_in_mdc_during_the_request() throws Exception {
        filter.doFilter(apiRequest(), new MockHttpServletResponse(), recordingChain);

        assertThat(mdcDuringChain).containsEntry(APPLICATION_NAME, APP_NAME);
    }

    @Test
    @DisplayName("MDC values are removed once the request completes")
    void mdc_is_cleared_after_the_request() throws Exception {
        final MockHttpServletRequest request = apiRequest();
        request.addHeader(CORRELATION_ID_KEY, INBOUND_ID);

        filter.doFilter(request, new MockHttpServletResponse(), recordingChain);

        assertThat(MDC.get(CORRELATION_ID_KEY)).isNull();
        assertThat(MDC.get(APPLICATION_NAME)).isNull();
    }

    @Test
    @DisplayName("MDC values are removed when the chain throws")
    void mdc_is_cleared_when_the_chain_throws() {
        final MockHttpServletRequest request = apiRequest();
        request.addHeader(CORRELATION_ID_KEY, INBOUND_ID);
        final FilterChain failingChain = (req, res) -> {
            throw new IllegalStateException("downstream failure");
        };

        assertThatThrownBy(
            () -> filter.doFilter(request, new MockHttpServletResponse(), failingChain))
            .isInstanceOf(IllegalStateException.class);

        assertThat(MDC.get(CORRELATION_ID_KEY)).isNull();
        assertThat(MDC.get(APPLICATION_NAME)).isNull();
    }

    @Test
    @DisplayName("An infrastructure path gets the application name but no correlation ID")
    void infrastructure_path_is_not_traced() throws Exception {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/health");
        final MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, recordingChain);

        assertThat(mdcDuringChain).containsEntry(APPLICATION_NAME, APP_NAME);
        assertThat(mdcDuringChain.get(CORRELATION_ID_KEY)).isNull();
        assertThat(response.getHeader(CORRELATION_ID_KEY)).isNull();
        verify(uuidService, never()).randomString();
    }

    private MockHttpServletRequest apiRequest() {
        return new MockHttpServletRequest("GET", API_PATH);
    }
}
