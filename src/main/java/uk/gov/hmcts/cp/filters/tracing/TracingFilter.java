package uk.gov.hmcts.cp.filters.tracing;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import uk.gov.hmcts.cp.security.ExemptPathPolicy;

import java.io.IOException;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class TracingFilter extends OncePerRequestFilter {

    public static final String CORRELATION_ID_KEY = "X-Correlation-Id";
    public static final String APPLICATION_NAME = "applicationName";

    private final String applicationName;
    private final UUIDService uuidService;
    private final ExemptPathPolicy exemptPathPolicy;

    public TracingFilter(@Value("${spring.application.name}") final String applicationName,
                         final UUIDService uuidService,
                         final ExemptPathPolicy exemptPathPolicy) {
        this.applicationName = applicationName;
        this.uuidService = uuidService;
        this.exemptPathPolicy = exemptPathPolicy;
    }

    @Override
    protected void doFilterInternal(final HttpServletRequest request,
                                    final HttpServletResponse response,
                                    final FilterChain filterChain) throws ServletException, IOException {
        try {
            MDC.put(APPLICATION_NAME, applicationName);
            if (!exemptPathPolicy.isExempt(request.getRequestURI())) {
                final String correlationId = correlationIdFrom(request);
                MDC.put(CORRELATION_ID_KEY, correlationId);
                response.setHeader(CORRELATION_ID_KEY, correlationId);
            }
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(CORRELATION_ID_KEY);
            MDC.remove(APPLICATION_NAME);
        }
    }

    private String correlationIdFrom(final HttpServletRequest request) {
        String correlationId = request.getHeader(CORRELATION_ID_KEY);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = uuidService.randomString();
            log.info("No X-Correlation-Id header, generated {}", correlationId);
        }
        return correlationId;
    }
}
