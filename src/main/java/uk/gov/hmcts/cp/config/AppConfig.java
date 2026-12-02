package uk.gov.hmcts.cp.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

@Configuration
public class AppConfig {

    // The simple factory keeps the HttpURLConnection transport rather than the builder's JDK HttpClient default.
    @Bean
    public RestTemplate restTemplate(final RestTemplateBuilder restTemplateBuilder,
                                     final OutboundTracingInterceptor outboundTracingInterceptor) {
        return restTemplateBuilder
            .requestFactoryBuilder(ClientHttpRequestFactoryBuilder.simple())
            .additionalInterceptors(outboundTracingInterceptor)
            .build();
    }

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper();
    }
}
