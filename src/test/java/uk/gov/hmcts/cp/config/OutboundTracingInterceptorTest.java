package uk.gov.hmcts.cp.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;
import uk.gov.hmcts.cp.filters.tracing.UUIDService;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static uk.gov.hmcts.cp.filters.tracing.TracingFilter.CORRELATION_ID_KEY;

class OutboundTracingInterceptorTest {

    private static final String MDC_ID = "inbound-correlation-id-1234";
    private static final String GENERATED_ID = "11111111-2222-3333-4444-555555555555";
    private static final URI BACKEND_URI = URI.create("http://backend.invalid/courtrooms/1");
    private static final ClientHttpRequestExecution OK_EXECUTION =
        (request, body) -> new MockClientHttpResponse(new byte[0], HttpStatus.OK);

    private final UUIDService uuidService = mock(UUIDService.class);
    private final OutboundTracingInterceptor interceptor = new OutboundTracingInterceptor(uuidService);

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    @DisplayName("The correlation ID in MDC is sent on the outbound request")
    void mdc_value_is_sent_on_the_outbound_request() throws Exception {
        MDC.put(CORRELATION_ID_KEY, MDC_ID);
        final MockClientHttpRequest request = new MockClientHttpRequest(HttpMethod.GET, BACKEND_URI);

        interceptor.intercept(request, new byte[0], OK_EXECUTION);

        assertThat(request.getHeaders().get(CORRELATION_ID_KEY)).containsExactly(MDC_ID);
        verify(uuidService, never()).randomString();
    }

    @Test
    @DisplayName("With nothing in MDC an ID is generated, sent and kept in MDC")
    void empty_mdc_generates_and_sends_an_id() throws Exception {
        when(uuidService.randomString()).thenReturn(GENERATED_ID);
        final MockClientHttpRequest request = new MockClientHttpRequest(HttpMethod.GET, BACKEND_URI);

        interceptor.intercept(request, new byte[0], OK_EXECUTION);

        assertThat(request.getHeaders().get(CORRELATION_ID_KEY)).containsExactly(GENERATED_ID);
        assertThat(MDC.get(CORRELATION_ID_KEY)).isEqualTo(GENERATED_ID);
    }

    @Test
    @DisplayName("A blank MDC value is never sent; an ID is generated instead")
    void blank_mdc_generates_and_sends_an_id() throws Exception {
        MDC.put(CORRELATION_ID_KEY, " ");
        when(uuidService.randomString()).thenReturn(GENERATED_ID);
        final MockClientHttpRequest request = new MockClientHttpRequest(HttpMethod.GET, BACKEND_URI);

        interceptor.intercept(request, new byte[0], OK_EXECUTION);

        assertThat(request.getHeaders().get(CORRELATION_ID_KEY)).containsExactly(GENERATED_ID);
        assertThat(MDC.get(CORRELATION_ID_KEY)).isEqualTo(GENERATED_ID);
    }

    @Test
    @DisplayName("A caller-supplied header value is replaced by the MDC value, never duplicated")
    void existing_header_is_replaced_not_duplicated() throws Exception {
        MDC.put(CORRELATION_ID_KEY, MDC_ID);
        final MockClientHttpRequest request = new MockClientHttpRequest(HttpMethod.GET, BACKEND_URI);
        request.getHeaders().add(CORRELATION_ID_KEY, "stale-value");

        interceptor.intercept(request, new byte[0], OK_EXECUTION);

        assertThat(request.getHeaders().get(CORRELATION_ID_KEY)).containsExactly(MDC_ID);
    }
}
