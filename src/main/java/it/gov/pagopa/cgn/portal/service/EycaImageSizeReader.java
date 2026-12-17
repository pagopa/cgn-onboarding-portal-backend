package it.gov.pagopa.cgn.portal.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.time.Duration;
import java.util.OptionalLong;

@Slf4j
@Component
public class EycaImageSizeReader {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

    private final RestTemplate restTemplate;

    @Autowired
    public EycaImageSizeReader(RestTemplateBuilder restTemplateBuilder) {
        this(restTemplateBuilder.setConnectTimeout(CONNECT_TIMEOUT).setReadTimeout(READ_TIMEOUT).build());
    }

    EycaImageSizeReader(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    public OptionalLong contentLength(String imageUrl) {
        try {
            long contentLength = restTemplate.headForHeaders(URI.create(imageUrl)).getContentLength();
            if (contentLength < 0) {
                log.warn("EYCA image size not available, no Content-Length: {}", imageUrl);
                return OptionalLong.empty();
            }
            return OptionalLong.of(contentLength);
        } catch (RestClientException | IllegalArgumentException e) {
            log.warn("EYCA image size not available for {}: {}", imageUrl, e.getMessage());
            return OptionalLong.empty();
        }
    }
}
