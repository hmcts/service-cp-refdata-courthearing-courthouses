package uk.gov.hmcts.cp.integration;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import uk.gov.hmcts.cp.filters.tracing.CorrelationId;
import uk.gov.hmcts.cp.security.TestJwksConfig;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultHandlers.print;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static uk.gov.hmcts.cp.filters.tracing.CorrelationId.HEADER;

// Captures System.out and asserts on the exact log lines one request emits, so it needs a
// context of its own - the marker property below keeps it out of the shared one.
@SpringBootTest(properties = {
    "auth.mode=ENFORCE",
    "auth.tenant-id=11111111-1111-1111-1111-111111111111",
    "auth.audience=22222222-2222-2222-2222-222222222222",
    "auth.roles=CourtHouses.Read.All",
    "test.stdout-capture=tracing"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestJwksConfig.class)
@Slf4j
public class TracingIntegrationTest {

    public static final String TRACE_ID = "traceId";
    public static final String SPAN_ID = "spanId";

    private static final String ROOT_CONTROLLER = "uk.gov.hmcts.cp.controllers.RootController";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Autowired
    private MockMvc mockMvc;

    @Value("${spring.application.name}")
    private String springApplicationName;

    private PrintStream originalStdOut = System.out;

    @AfterEach
    void afterEach() {
        System.setOut(originalStdOut);
    }

    @Test
    void incoming_request_should_add_new_tracing() throws Exception {
        final ByteArrayOutputStream capturedStdOut = captureStdOut();
        final MvcResult result = mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andReturn();

        final Map<String, Object> capturedFields = rootControllerLogLine(capturedStdOut);

        assertThat(capturedFields.get("applicationName")).isEqualTo(springApplicationName);
        assertThat(capturedFields.get("message")).isEqualTo("START\n");
        assertThat(CorrelationId.isValid((String) capturedFields.get(HEADER))).isTrue();
        assertThat(result.getResponse().getHeader(HEADER)).isEqualTo(capturedFields.get(HEADER));
    }

    @Test
    void a_request_that_sends_no_trace_id_should_not_pick_up_the_previous_requests() throws Exception {
        mockMvc.perform(get("/").header(TRACE_ID, "1234-1234").header(SPAN_ID, "567-567"))
                .andExpect(status().isOk());

        final ByteArrayOutputStream capturedStdOut = captureStdOut();
        mockMvc.perform(get("/")).andExpect(status().isOk());

        final Map<String, Object> capturedFields = rootControllerLogLine(capturedStdOut);

        assertThat(capturedFields.get(TRACE_ID)).isNotEqualTo("1234-1234");
        assertThat(capturedFields.get(SPAN_ID)).isNotEqualTo("567-567");
    }

    @Test
    void incoming_request_with_traceId_should_pass_through() throws Exception {
        final ByteArrayOutputStream capturedStdOut = captureStdOut();
        final MvcResult result = mockMvc.perform(get("/")
                        .header(TRACE_ID, "1234-1234")
                        .header(SPAN_ID, "567-567"))
                .andExpect(status().isOk())
                .andDo(print())
                .andReturn();

        final Map<String, Object> capturedFields = rootControllerLogLine(capturedStdOut);

        assertThat(capturedFields.get(TRACE_ID)).isEqualTo("1234-1234");
        assertThat(capturedFields.get(SPAN_ID)).isEqualTo("567-567");
        assertThat(capturedFields.get("applicationName")).isEqualTo(springApplicationName);

        assertThat(result.getResponse().getHeader(TRACE_ID)).isEqualTo(capturedFields.get(TRACE_ID));
        assertThat(result.getResponse().getHeader(SPAN_ID)).isEqualTo(capturedFields.get(SPAN_ID));
    }

    @Test
    void a_caller_supplied_correlation_id_should_be_logged_and_echoed() throws Exception {
        final String correlationId = "abc.123_XYZ-7.abc.123_XYZ-7.abc1";
        final ByteArrayOutputStream capturedStdOut = captureStdOut();
        final MvcResult result = mockMvc.perform(get("/").header(HEADER, correlationId))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(rootControllerLogLine(capturedStdOut).get(HEADER)).isEqualTo(correlationId);
        assertThat(result.getResponse().getHeader(HEADER)).isEqualTo(correlationId);
    }

    private ByteArrayOutputStream captureStdOut() {
        final ByteArrayOutputStream capturedStdOut = new ByteArrayOutputStream();
        System.setOut(new PrintStream(capturedStdOut, true, StandardCharsets.UTF_8));
        return capturedStdOut;
    }

    private Map<String, Object> rootControllerLogLine(final ByteArrayOutputStream capturedStdOut) throws Exception {
        for (final String line : capturedStdOut.toString(StandardCharsets.UTF_8).split("\\R")) {
            if (line.startsWith("{") && line.contains(ROOT_CONTROLLER)) {
                return OBJECT_MAPPER.readValue(line, new TypeReference<>() {
                });
            }
        }
        throw new IllegalStateException("No " + ROOT_CONTROLLER + " log line on STDOUT");
    }
}
