package uk.gov.hmcts.cp.integration;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.wiremock.spring.ConfigureWireMock;
import org.wiremock.spring.EnableWireMock;
import org.wiremock.spring.InjectWireMock;
import uk.gov.hmcts.cp.clients.CourtHousesClient;
import uk.gov.hmcts.cp.filters.tracing.UUIDService;
import uk.gov.hmcts.cp.security.TestJwksConfig;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static uk.gov.hmcts.cp.filters.tracing.TracingFilter.CORRELATION_ID_KEY;
import static uk.gov.hmcts.cp.security.TestTokens.validBearer;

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
@EnableWireMock(@ConfigureWireMock(
    name = "cp-backend", baseUrlProperties = "service.court-house-client.url", port = 0))
@Slf4j
public class TracingIntegrationTest {

    private static final String TRACE_ID = "traceId";
    private static final String SPAN_ID = "spanId";
    private static final String COURT_ID = "57323172-1083-454d-8ab7-2455a8b993e7";
    private static final String COURT_URL = "/courthouses/" + COURT_ID;
    private static final String INBOUND_CORRELATION_ID = "caller-correlation-id-0001";
    private static final String GENERATED_CORRELATION_ID = "99999999-8888-7777-6666-555555555555";

    @Autowired
    private MockMvc mockMvc;

    @InjectWireMock("cp-backend")
    private WireMockServer backend;

    @MockitoBean
    private UUIDService uuidService;

    @Value("${spring.application.name}")
    private String springApplicationName;

    @Value("${service.court-house-client.path}")
    private String backendPath;

    @Value("${service.court-house-client.cjscppuid}")
    private String backendCjscppuid;

    private final PrintStream originalStdOut = System.out;
    private final ListAppender<ILoggingEvent> clientLogs = new MdcCapturingListAppender();
    private final Logger clientLogger = (Logger) LoggerFactory.getLogger(CourtHousesClient.class);

    @BeforeEach
    void beforeEach() throws Exception {
        final String body = Files.readString(Path.of("src/test/resources/courtHouseResponse.json"));
        backend.stubFor(WireMock.get(urlPathEqualTo(backendPath + "/" + COURT_ID))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(body)));
        clientLogs.start();
        clientLogger.addAppender(clientLogs);
    }

    @AfterEach
    void afterEach() {
        System.setOut(originalStdOut);
        clientLogger.detachAppender(clientLogs);
        clientLogs.stop();
    }

    @Test
    void incoming_request_should_log_spring_tracing_fields_and_application_name() throws Exception {
        ByteArrayOutputStream capturedStdOut = captureStdOut();
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andReturn();

        String loggedMessage = capturedStdOut.toString();
        assertThat(loggedMessage).isNotEmpty();
        Map<String, Object> capturedFields = new ObjectMapper().readValue(loggedMessage, new TypeReference<>() {
        });
        assertThat(capturedFields.get(TRACE_ID)).isNotNull();
        assertThat(capturedFields.get(SPAN_ID)).isNotNull();
        assertThat(capturedFields.get("applicationName")).isEqualTo(springApplicationName);
        assertThat(capturedFields.get("logger_name")).isEqualTo("uk.gov.hmcts.cp.controllers.RootController");
        assertThat(capturedFields.get("message")).isEqualTo("START\n");
    }

    @Test
    void inbound_correlation_id_reaches_response_log_and_backend() throws Exception {
        final MvcResult result = mockMvc.perform(
                get(COURT_URL)
                    .header(AUTHORIZATION, validBearer())
                    .header(CORRELATION_ID_KEY, INBOUND_CORRELATION_ID))
            .andExpect(status().isOk())
            .andReturn();

        assertThat(result.getResponse().getHeader(CORRELATION_ID_KEY)).isEqualTo(INBOUND_CORRELATION_ID);
        assertThat(clientLogs.list).isNotEmpty();
        assertThat(clientLogs.list.getFirst().getMDCPropertyMap())
            .containsEntry(CORRELATION_ID_KEY, INBOUND_CORRELATION_ID);
        backend.verify(getRequestedFor(urlPathEqualTo(backendPath + "/" + COURT_ID))
            .withHeader(CORRELATION_ID_KEY, equalTo(INBOUND_CORRELATION_ID))
            .withHeader("CJSCPPUID", equalTo(backendCjscppuid)));
    }

    @Test
    void generated_correlation_id_reaches_response_log_and_backend() throws Exception {
        when(uuidService.randomString()).thenReturn(GENERATED_CORRELATION_ID);

        final MvcResult result = mockMvc.perform(
                get(COURT_URL)
                    .header(AUTHORIZATION, validBearer()))
            .andExpect(status().isOk())
            .andReturn();

        assertThat(result.getResponse().getHeader(CORRELATION_ID_KEY)).isEqualTo(GENERATED_CORRELATION_ID);
        assertThat(clientLogs.list).isNotEmpty();
        assertThat(clientLogs.list.getFirst().getMDCPropertyMap())
            .containsEntry(CORRELATION_ID_KEY, GENERATED_CORRELATION_ID);
        backend.verify(getRequestedFor(urlPathEqualTo(backendPath + "/" + COURT_ID))
            .withHeader(CORRELATION_ID_KEY, equalTo(GENERATED_CORRELATION_ID)));
    }

    private ByteArrayOutputStream captureStdOut() {
        final ByteArrayOutputStream capturedStdOut = new ByteArrayOutputStream();
        System.setOut(new PrintStream(capturedStdOut));
        return capturedStdOut;
    }

    /** Copies MDC at log time; a plain ListAppender reads it lazily, after the filter has removed it. */
    private static final class MdcCapturingListAppender extends ListAppender<ILoggingEvent> {
        @Override
        protected void append(final ILoggingEvent event) {
            event.prepareForDeferredProcessing();
            super.append(event);
        }
    }
}
